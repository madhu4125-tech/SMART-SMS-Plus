package com.smartsmsplus.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.smartsmsplus.data.db.MessageDao
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.RuleDao
import com.smartsmsplus.data.db.ThreadDao
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.domain.categorizer.BlockedKeywordRule
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.model.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class TelephonySmsSync(
    private val context: Context,
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val ruleDao: RuleDao,
    private val contactResolver: ContactResolver,
    private val ruleEngine: RuleEngine
) {
    /** Serializes sync batches against incoming SMS Room transactions to prevent lost/stale unread counts. */
    val dbMutex: Mutex = Mutex()

    private val _syncState = MutableStateFlow(SyncState())
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    fun hasReadSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Imports SMS messages from Telephony.Sms in batches of 500 on Dispatchers.IO,
     * applying the hybrid RuleEngine (manual overrides, blocked keywords + safety lift,
     * OTP extraction, transactions, saved contacts, promos, DLT hints).
     */
    suspend fun syncInbox(forceFull: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (!hasReadSmsPermission()) return@withContext false
        if (!dbMutex.tryLock()) return@withContext false

        try {
            if (forceFull) {
                contactResolver.clearCache()
            }

            val lastTimestamp = if (forceFull) 0L else (messageDao.getMaxTimestamp() ?: 0L)
            // Use >= (not >) so messages arriving within the same millisecond are never missed.
            val selection = if (lastTimestamp > 0L) "${Telephony.Sms.DATE} >= ?" else null
            val selectionArgs = if (lastTimestamp > 0L) arrayOf(lastTimestamp.toString()) else null

            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.STATUS,
                Telephony.Sms.READ,
                Telephony.Sms.SUBSCRIPTION_ID
            )

            val manualOverrides = ruleDao.getAllSenderRules()
                .associate { it.normalizedSender to Category.fromStored(it.category) }
            val blockedKeywords = ruleDao.getAllBlockedKeywords()
                .map { BlockedKeywordRule(it.keyword, it.isRegex) }
            val existingThreads = mutableMapOf<Long, ThreadEntity>()
            val existingStarred = messageDao.getStarredIds().toHashSet()
            val recentOtpCutoff = System.currentTimeMillis() - RECENT_OTP_WINDOW_MS

            val cursor = runCatching {
                context.contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    "${Telephony.Sms.DATE} ASC"
                )
            }.getOrNull() ?: return@withContext false

            cursor.use { c ->
                val total = c.count
                if (total == 0) {
                    if (!forceFull) reconcileLocked()
                    return@withContext true
                }

                _syncState.value = SyncState(isSyncing = true, importedCount = 0, totalCount = total)

            val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val threadIdx = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
            val addrIdx = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIdx = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val typeIdx = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
            val statusIdx = c.getColumnIndexOrThrow(Telephony.Sms.STATUS)
            val readIdx = c.getColumnIndexOrThrow(Telephony.Sms.READ)
            val subIdx = c.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

            val msgBatch = ArrayList<MessageEntity>(BATCH_SIZE)
            var processed = 0

            while (c.moveToNext()) {
                val smsId = c.getLong(idIdx)
                val threadId = c.getLong(threadIdx)
                val address = c.getString(addrIdx).orEmpty()
                val body = c.getString(bodyIdx).orEmpty()
                val timestamp = c.getLong(dateIdx)
                val smsType = c.getInt(typeIdx)
                val providerStatus = c.getInt(statusIdx)
                val isRead = c.getInt(readIdx) == 1
                val subId = if (subIdx >= 0 && !c.isNull(subIdx)) c.getInt(subIdx) else -1

                val direction = when (smsType) {
                    Telephony.Sms.MESSAGE_TYPE_SENT,
                    Telephony.Sms.MESSAGE_TYPE_OUTBOX,
                    Telephony.Sms.MESSAGE_TYPE_QUEUED,
                    Telephony.Sms.MESSAGE_TYPE_FAILED -> SmsDirection.OUTGOING
                    else -> SmsDirection.INCOMING
                }

                val status = when {
                    smsType == Telephony.Sms.MESSAGE_TYPE_FAILED -> DeliveryStatus.FAILED
                    smsType == Telephony.Sms.MESSAGE_TYPE_OUTBOX ||
                        smsType == Telephony.Sms.MESSAGE_TYPE_QUEUED -> DeliveryStatus.SENDING
                    providerStatus == Telephony.Sms.STATUS_COMPLETE -> DeliveryStatus.DELIVERED
                    direction == SmsDirection.OUTGOING -> DeliveryStatus.SENT
                    else -> DeliveryStatus.NONE
                }

                val dbThread = if (forceFull) {
                    existingThreads[threadId]
                } else {
                    existingThreads[threadId] ?: threadDao.getById(threadId)
                }
                val preservedThreadMeta = if (forceFull && !existingThreads.containsKey(threadId)) {
                    threadDao.getById(threadId)
                } else {
                    null
                }
                val isSavedContact = contactResolver.isSavedContact(address)
                val result = ruleEngine.categorize(
                    rawAddress = address,
                    body = body,
                    isSavedContact = isSavedContact,
                    manualOverrides = manualOverrides,
                    blockedKeywords = blockedKeywords
                )

                val messageCategory = if (direction == SmsDirection.OUTGOING && dbThread != null) {
                    dbThread.category
                } else {
                    result.category.name
                }

                val message = MessageEntity(
                    smsId = smsId,
                    threadId = threadId,
                    address = address,
                    body = body,
                    timestamp = timestamp,
                    direction = direction.code,
                    status = status.code,
                    isRead = isRead,
                    isStarred = smsId in existingStarred,
                    subId = subId,
                    category = messageCategory,
                    otpCode = if (direction == SmsDirection.INCOMING) result.otpCode else null,
                    matchReason = if (direction == SmsDirection.OUTGOING) "Outgoing" else result.matchReason
                )
                msgBatch.add(message)

                val displayName = dbThread?.displayName
                    ?: preservedThreadMeta?.displayName
                    ?: contactResolver.resolveDisplayName(address)
                val unreadDelta = if (!isRead && direction == SmsDirection.INCOMING) 1 else 0
                val isNewer = dbThread == null || timestamp >= dbThread.lastMessageAt
                val newRecentOtp = if (
                    direction == SmsDirection.INCOMING &&
                    result.otpCode != null &&
                    timestamp >= recentOtpCutoff
                ) {
                    result.otpCode
                } else {
                    dbThread?.lastOtpCode
                }

                existingThreads[threadId] = ThreadEntity(
                    threadId = threadId,
                    rawAddress = if (isNewer) address else dbThread!!.rawAddress,
                    normalizedSender = dbThread?.normalizedSender
                        ?: DisplayFormatters.normalizeSenderKey(address),
                    displayName = displayName,
                    category = if (isNewer) messageCategory else dbThread!!.category,
                    snippet = if (isNewer) body.replace('\n', ' ').trim() else dbThread!!.snippet,
                    lastMessageAt = if (isNewer) timestamp else dbThread!!.lastMessageAt,
                    unreadCount = (dbThread?.unreadCount ?: 0) + unreadDelta,
                    isPinned = dbThread?.isPinned ?: preservedThreadMeta?.isPinned ?: false,
                    preferredSubId = if (subId > 0) subId else (dbThread?.preferredSubId ?: preservedThreadMeta?.preferredSubId ?: -1),
                    lastOtpCode = newRecentOtp
                )

                processed++
                if (msgBatch.size >= BATCH_SIZE) {
                    flushBatch(existingThreads.values.toList(), msgBatch)
                    msgBatch.clear()
                    _syncState.value = SyncState(
                        isSyncing = true,
                        importedCount = processed,
                        totalCount = total
                    )
                }
            }

            if (msgBatch.isNotEmpty()) {
                flushBatch(existingThreads.values.toList(), msgBatch)
                msgBatch.clear()
            }

                _syncState.value = SyncState(
                    isSyncing = false,
                    importedCount = total,
                    totalCount = total
                )
                if (!forceFull) {
                    reconcileLocked()
                }
                true
            }
        } finally {
            if (_syncState.value.isSyncing) {
                _syncState.value = _syncState.value.copy(isSyncing = false)
            }
            dbMutex.unlock()
        }
    }

    /**
     * Detects deletions and read-state edits performed outside the app by comparing
     * positive Telephony.Sms._ID rows against Room.
     */
    suspend fun reconcileWithProvider(): Boolean = withContext(Dispatchers.IO) {
        if (!hasReadSmsPermission()) return@withContext false
        if (!dbMutex.tryLock()) return@withContext false
        try {
            reconcileLocked()
        } finally {
            dbMutex.unlock()
        }
    }

    private suspend fun reconcileLocked(): Boolean {
        val providerStates = HashMap<Long, Boolean>()
        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID, Telephony.Sms.READ),
                null,
                null,
                null
            )
        }.getOrNull() ?: return false

        cursor.use { c ->
            val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val readIdx = c.getColumnIndexOrThrow(Telephony.Sms.READ)
            while (c.moveToNext()) {
                providerStates[c.getLong(idIdx)] = c.getInt(readIdx) == 1
            }
        }

        val roomStates = messageDao.getAllPositiveIdStates()
        val deletedIds = ArrayList<Long>()
        val affectedThreads = HashSet<Long>()

        for (row in roomStates) {
            val providerRead = providerStates[row.smsId]
            if (providerRead == null) {
                deletedIds.add(row.smsId)
                affectedThreads.add(row.threadId)
            } else if (providerRead != row.isRead) {
                messageDao.setReadById(row.smsId, providerRead)
                affectedThreads.add(row.threadId)
            }
        }

        if (deletedIds.isNotEmpty()) {
            deletedIds.chunked(BATCH_SIZE).forEach { chunk ->
                messageDao.deleteByIds(chunk)
            }
        }

        for (threadId in affectedThreads) {
            val remaining = messageDao.countInThread(threadId)
            if (remaining == 0) {
                threadDao.deleteById(threadId)
            } else {
                threadDao.setUnreadCount(threadId, messageDao.countUnreadInThread(threadId))
            }
        }
        return true
    }

    private suspend fun flushBatch(
        threads: List<ThreadEntity>,
        messages: List<MessageEntity>
    ) {
        if (threads.isNotEmpty()) {
            threadDao.upsertAll(threads)
        }
        if (messages.isNotEmpty()) {
            messageDao.upsertAll(messages)
        }
        // Recompute unread counts from the persisted messages so interrupted syncs never drift.
        messages.map { it.threadId }.distinct().forEach { tid ->
            threadDao.setUnreadCount(tid, messageDao.countUnreadInThread(tid))
        }
    }

    companion object {
        const val BATCH_SIZE = 500
        const val RECENT_OTP_WINDOW_MS = 24L * 60L * 60L * 1000L
    }
}
