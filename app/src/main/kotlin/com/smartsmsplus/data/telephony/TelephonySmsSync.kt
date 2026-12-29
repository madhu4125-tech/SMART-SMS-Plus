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
import com.smartsmsplus.data.db.SenderRuleEntity
import com.smartsmsplus.domain.categorizer.BlockedKeywordRule
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.model.SyncState
import kotlinx.coroutines.CompletableDeferred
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

    private val queueLock = Any()
    private var isWorkerActive = false
    private var pendingForceFull = false
    private var pendingSyncDeferred: CompletableDeferred<Boolean>? = null
    private var pendingReconcileDeferred: CompletableDeferred<Boolean>? = null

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
     *
     * Requests arriving while a sync or reconcile is already running are queued and coalesced
     * into a follow-up pass rather than silently dropped.
     */
    suspend fun syncInbox(forceFull: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (!hasReadSmsPermission()) return@withContext false

        val waitDeferred: CompletableDeferred<Boolean>
        val shouldStartWorker: Boolean
        synchronized(queueLock) {
            pendingForceFull = pendingForceFull || forceFull
            val deferred = pendingSyncDeferred ?: CompletableDeferred<Boolean>().also {
                pendingSyncDeferred = it
            }
            waitDeferred = deferred
            shouldStartWorker = !isWorkerActive
            if (shouldStartWorker) {
                isWorkerActive = true
            }
        }

        if (shouldStartWorker) {
            drainPendingWork()
        }
        waitDeferred.await()
    }

    private suspend fun drainPendingWork() {
        var inFlightSync: CompletableDeferred<Boolean>? = null
        var inFlightReconcile: CompletableDeferred<Boolean>? = null
        var completedNormally = false
        try {
            while (true) {
                var runForceFull = false
                synchronized(queueLock) {
                    val nextSync = pendingSyncDeferred
                    if (nextSync != null) {
                        inFlightSync = nextSync
                        runForceFull = pendingForceFull
                        pendingSyncDeferred = null
                        pendingForceFull = false
                        inFlightReconcile = null
                    } else {
                        val nextReconcile = pendingReconcileDeferred
                        if (nextReconcile != null) {
                            inFlightReconcile = nextReconcile
                            pendingReconcileDeferred = null
                            inFlightSync = null
                        } else {
                            isWorkerActive = false
                            completedNormally = true
                            return
                        }
                    }
                }

                val activeSync = inFlightSync
                val activeReconcile = inFlightReconcile
                if (activeSync != null) {
                    val ok = runSyncPass(runForceFull)
                    activeSync.complete(ok)
                    inFlightSync = null
                } else if (activeReconcile != null) {
                    val ok = reconcile()
                    activeReconcile.complete(ok)
                    inFlightReconcile = null
                }
            }
        } finally {
            if (_syncState.value.isSyncing) {
                _syncState.value = _syncState.value.copy(isSyncing = false)
            }
            if (!completedNormally) {
                val leftoverSync: CompletableDeferred<Boolean>?
                val leftoverReconcile: CompletableDeferred<Boolean>?
                synchronized(queueLock) {
                    leftoverSync = pendingSyncDeferred
                    leftoverReconcile = pendingReconcileDeferred
                    pendingSyncDeferred = null
                    pendingReconcileDeferred = null
                    pendingForceFull = false
                    isWorkerActive = false
                }
                inFlightSync?.takeIf { !it.isCompleted }?.complete(false)
                inFlightReconcile?.takeIf { !it.isCompleted }?.complete(false)
                leftoverSync?.takeIf { !it.isCompleted }?.complete(false)
                leftoverReconcile?.takeIf { !it.isCompleted }?.complete(false)
            }
        }
    }

    private suspend fun runSyncPass(forceFull: Boolean): Boolean {
        if (forceFull) {
            contactResolver.clearCache()
        }

        val snapshot = dbMutex.withLock {
            SyncSnapshot(
                lastTimestamp = if (forceFull) 0L else (messageDao.getMaxTimestamp() ?: 0L),
                manualOverrides = ruleDao.getAllSenderRules().associateBy { it.normalizedSender },
                blockedKeywords = ruleDao.getAllBlockedKeywords().map { BlockedKeywordRule(it.keyword, it.isRegex) },
                existingStarred = messageDao.getStarredIds().toHashSet()
            )
        }
        // Use >= (not >) so messages arriving within the same millisecond are never missed.
        val selection = if (snapshot.lastTimestamp > 0L) "${Telephony.Sms.DATE} >= ?" else null
        val selectionArgs = if (snapshot.lastTimestamp > 0L) arrayOf(snapshot.lastTimestamp.toString()) else null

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

        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${Telephony.Sms.DATE} ASC"
            )
        }.getOrNull() ?: return false

        cursor.use { c ->
            val total = c.count
            if (total == 0) {
                if (!forceFull) reconcile()
                return true
            }

            _syncState.value = SyncState(isSyncing = true, importedCount = 0, totalCount = total)

            val existingThreads = mutableMapOf<Long, ThreadEntity>()
            val dirtyThreadIds = LinkedHashSet<Long>()
            val ctx = SyncBatchContext(
                forceFull = forceFull,
                manualOverrides = snapshot.manualOverrides,
                blockedKeywords = snapshot.blockedKeywords,
                existingThreads = existingThreads,
                dirtyThreadIds = dirtyThreadIds,
                existingStarred = snapshot.existingStarred,
                recentOtpCutoff = System.currentTimeMillis() - RECENT_OTP_WINDOW_MS
            )
            val cols = CursorColumns(c)
            val msgBatch = ArrayList<MessageEntity>(BATCH_SIZE)
            var processed = 0

            while (c.moveToNext()) {
                msgBatch.add(processCursorRow(c, cols, ctx))
                processed++
                if (msgBatch.size >= BATCH_SIZE) {
                    val batchThreads = dirtyThreadIds.mapNotNull { existingThreads[it] }
                    dbMutex.withLock { flushBatch(batchThreads, msgBatch) }
                    msgBatch.clear()
                    dirtyThreadIds.clear()
                    _syncState.value = SyncState(
                        isSyncing = true,
                        importedCount = processed,
                        totalCount = total
                    )
                }
            }

            if (msgBatch.isNotEmpty()) {
                val batchThreads = dirtyThreadIds.mapNotNull { existingThreads[it] }
                dbMutex.withLock { flushBatch(batchThreads, msgBatch) }
                msgBatch.clear()
                dirtyThreadIds.clear()
            }

            _syncState.value = SyncState(
                isSyncing = false,
                importedCount = total,
                totalCount = total
            )
            if (!forceFull) {
                reconcile()
            }
            return true
        }
    }

    private data class SyncSnapshot(
        val lastTimestamp: Long,
        val manualOverrides: Map<String, SenderRuleEntity>,
        val blockedKeywords: List<BlockedKeywordRule>,
        val existingStarred: Set<Long>
    )

    private data class SyncBatchContext(
        val forceFull: Boolean,
        val manualOverrides: Map<String, SenderRuleEntity>,
        val blockedKeywords: List<BlockedKeywordRule>,
        val existingThreads: MutableMap<Long, ThreadEntity>,
        val dirtyThreadIds: MutableSet<Long>,
        val existingStarred: Set<Long>,
        val recentOtpCutoff: Long
    )

    private class CursorColumns(c: android.database.Cursor) {
        val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
        val threadIdx = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
        val addrIdx = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
        val bodyIdx = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
        val dateIdx = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
        val typeIdx = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
        val statusIdx = c.getColumnIndexOrThrow(Telephony.Sms.STATUS)
        val readIdx = c.getColumnIndexOrThrow(Telephony.Sms.READ)
        val subIdx = c.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)
    }

    private suspend fun processCursorRow(
        c: android.database.Cursor,
        cols: CursorColumns,
        ctx: SyncBatchContext
    ): MessageEntity {
        val smsId = c.getLong(cols.idIdx)
        val threadId = c.getLong(cols.threadIdx)
        val address = c.getString(cols.addrIdx).orEmpty()
        val body = c.getString(cols.bodyIdx).orEmpty()
        val timestamp = c.getLong(cols.dateIdx)
        val smsType = c.getInt(cols.typeIdx)
        val providerStatus = c.getInt(cols.statusIdx)
        val isRead = c.getInt(cols.readIdx) == 1
        val subId = if (cols.subIdx >= 0 && !c.isNull(cols.subIdx)) c.getInt(cols.subIdx) else -1

        val direction = resolveDirection(smsType)
        val status = resolveStatus(smsType, providerStatus, direction)
        val dbThread = ctx.existingThreads[threadId]
            ?: if (ctx.forceFull) null else threadDao.getById(threadId)
        val preservedThreadMeta = if (ctx.forceFull && !ctx.existingThreads.containsKey(threadId)) {
            threadDao.getById(threadId)
        } else {
            null
        }

        val senderRule = ctx.manualOverrides[DisplayFormatters.normalizeSenderKey(address)]
        val applicableManualOverrides = if (
            senderRule != null && (senderRule.applyToExisting || timestamp >= senderRule.updatedAt)
        ) {
            mapOf(senderRule.normalizedSender to Category.fromStored(senderRule.category))
        } else {
            emptyMap()
        }
        val result = ruleEngine.categorize(
            rawAddress = address,
            body = body,
            isSavedContact = contactResolver.isSavedContact(address),
            manualOverrides = applicableManualOverrides,
            blockedKeywords = ctx.blockedKeywords
        )
        val messageCategory = if (direction == SmsDirection.OUTGOING && dbThread != null) {
            dbThread.category
        } else {
            result.category.name
        }

        ctx.existingThreads[threadId] = buildMergedThread(
            threadId = threadId,
            address = address,
            body = body,
            timestamp = timestamp,
            isRead = isRead,
            subId = subId,
            direction = direction,
            messageCategory = messageCategory,
            otpCode = result.otpCode,
            dbThread = dbThread,
            preservedMeta = preservedThreadMeta,
            recentOtpCutoff = ctx.recentOtpCutoff
        )
        ctx.dirtyThreadIds.add(threadId)

        return MessageEntity(
            smsId = smsId,
            threadId = threadId,
            address = address,
            body = body,
            timestamp = timestamp,
            direction = direction.code,
            status = status.code,
            isRead = isRead,
            isStarred = smsId in ctx.existingStarred,
            subId = subId,
            category = messageCategory,
            otpCode = if (direction == SmsDirection.INCOMING) result.otpCode else null,
            matchReason = if (direction == SmsDirection.OUTGOING) "Outgoing" else result.matchReason
        )
    }

    private fun resolveDirection(smsType: Int): SmsDirection = when (smsType) {
        Telephony.Sms.MESSAGE_TYPE_SENT,
        Telephony.Sms.MESSAGE_TYPE_OUTBOX,
        Telephony.Sms.MESSAGE_TYPE_QUEUED,
        Telephony.Sms.MESSAGE_TYPE_FAILED -> SmsDirection.OUTGOING
        else -> SmsDirection.INCOMING
    }

    private fun resolveStatus(
        smsType: Int,
        providerStatus: Int,
        direction: SmsDirection
    ): DeliveryStatus = when {
        smsType == Telephony.Sms.MESSAGE_TYPE_FAILED -> DeliveryStatus.FAILED
        smsType == Telephony.Sms.MESSAGE_TYPE_OUTBOX ||
            smsType == Telephony.Sms.MESSAGE_TYPE_QUEUED -> DeliveryStatus.SENDING
        providerStatus == Telephony.Sms.STATUS_COMPLETE -> DeliveryStatus.DELIVERED
        direction == SmsDirection.OUTGOING -> DeliveryStatus.SENT
        else -> DeliveryStatus.NONE
    }

    private suspend fun buildMergedThread(
        threadId: Long,
        address: String,
        body: String,
        timestamp: Long,
        isRead: Boolean,
        subId: Int,
        direction: SmsDirection,
        messageCategory: String,
        otpCode: String?,
        dbThread: ThreadEntity?,
        preservedMeta: ThreadEntity?,
        recentOtpCutoff: Long
    ): ThreadEntity {
        val displayName = dbThread?.displayName
            ?: preservedMeta?.displayName
            ?: contactResolver.resolveDisplayName(address)
        val unreadDelta = if (!isRead && direction == SmsDirection.INCOMING) 1 else 0
        val isNewer = dbThread == null || timestamp >= dbThread.lastMessageAt
        val newRecentOtp = if (
            direction == SmsDirection.INCOMING &&
            otpCode != null &&
            timestamp >= recentOtpCutoff
        ) {
            otpCode
        } else {
            dbThread?.lastOtpCode
        }
        val fallbackSubId = dbThread?.preferredSubId ?: preservedMeta?.preferredSubId ?: -1
        return ThreadEntity(
            threadId = threadId,
            rawAddress = if (isNewer) address else dbThread!!.rawAddress,
            normalizedSender = dbThread?.normalizedSender
                ?: DisplayFormatters.normalizeSenderKey(address),
            displayName = displayName,
            category = if (isNewer) messageCategory else dbThread!!.category,
            snippet = if (isNewer) body.replace('\n', ' ').trim() else dbThread!!.snippet,
            lastMessageAt = if (isNewer) timestamp else dbThread!!.lastMessageAt,
            unreadCount = (dbThread?.unreadCount ?: 0) + unreadDelta,
            isPinned = dbThread?.isPinned ?: preservedMeta?.isPinned ?: false,
            preferredSubId = if (subId > 0) subId else fallbackSubId,
            lastOtpCode = newRecentOtp
        )
    }

    /**
     * Detects deletions and read-state edits performed outside the app by comparing
     * positive Telephony.Sms._ID rows against Room.
     */
    suspend fun reconcileWithProvider(): Boolean = withContext(Dispatchers.IO) {
        if (!hasReadSmsPermission()) return@withContext false

        val waitDeferred: CompletableDeferred<Boolean>
        val shouldStartWorker: Boolean
        synchronized(queueLock) {
            val deferred = pendingReconcileDeferred ?: CompletableDeferred<Boolean>().also {
                pendingReconcileDeferred = it
            }
            waitDeferred = deferred
            shouldStartWorker = !isWorkerActive
            if (shouldStartWorker) {
                isWorkerActive = true
            }
        }

        if (shouldStartWorker) {
            drainPendingWork()
        }
        waitDeferred.await()
    }

    private val localReadPrefs by lazy {
        context.getSharedPreferences(LOCAL_READ_OVERRIDES_PREFS, Context.MODE_PRIVATE)
    }

    private val localReadOverridesLock = Any()

    @Volatile
    private var localReadOverridesCache: MutableMap<Long, Boolean>? = null

    private fun getOrLoadOverridesLocked(): MutableMap<Long, Boolean> {
        localReadOverridesCache?.let { return it }
        val loaded = HashMap<Long, Boolean>()
        localReadPrefs.all.entries.forEach { (key, value) ->
            val smsId = key.toLongOrNull()
            val readState = value as? Boolean
            if (smsId != null && smsId > 0L && readState != null) {
                loaded[smsId] = readState
            }
        }
        localReadOverridesCache = loaded
        return loaded
    }

    fun recordLocalReadOverrides(smsIds: Collection<Long>, isRead: Boolean) {
        val positiveIds = smsIds.filter { it > 0L }
        if (positiveIds.isEmpty()) return
        synchronized(localReadOverridesLock) {
            val cache = getOrLoadOverridesLocked()
            positiveIds.forEach { cache[it] = isRead }
        }
        localReadPrefs.edit().apply {
            positiveIds.forEach { putBoolean(it.toString(), isRead) }
        }.apply()
    }

    fun clearLocalReadOverrides(smsIds: Collection<Long>) {
        val positiveIds = smsIds.filter { it > 0L }
        if (positiveIds.isEmpty()) return
        synchronized(localReadOverridesLock) {
            val cache = getOrLoadOverridesLocked()
            positiveIds.forEach { cache.remove(it) }
        }
        localReadPrefs.edit().apply {
            positiveIds.forEach { remove(it.toString()) }
        }.apply()
    }

    private fun snapshotLocalReadOverrides(): Map<Long, Boolean> = synchronized(localReadOverridesLock) {
        val cache = getOrLoadOverridesLocked()
        if (cache.isEmpty()) emptyMap() else HashMap(cache)
    }

    private fun queryProviderReadStates(): Pair<Map<Long, Boolean>, Long>? {
        val providerStates = HashMap<Long, Boolean>()
        var maxProviderId = 0L
        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID, Telephony.Sms.READ),
                null,
                null,
                null
            )
        }.getOrNull() ?: return null

        cursor.use { c ->
            val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val readIdx = c.getColumnIndexOrThrow(Telephony.Sms.READ)
            while (c.moveToNext()) {
                val id = c.getLong(idIdx)
                providerStates[id] = c.getInt(readIdx) == 1
                if (id > maxProviderId) maxProviderId = id
            }
        }
        return providerStates to maxProviderId
    }

    private suspend fun reconcile(): Boolean {
        val (providerStates, maxProviderId) = queryProviderReadStates() ?: return false
        return dbMutex.withLock {
            reconcileDbLocked(providerStates, maxProviderId)
        }
    }

    private suspend fun reconcileDbLocked(
        providerStates: Map<Long, Boolean>,
        maxProviderId: Long
    ): Boolean {
        val localOverrides = snapshotLocalReadOverrides()
        val clearedOverrides = ArrayList<Long>()
        val roomStates = messageDao.getAllPositiveIdStates()
        val seenRoomIds = if (localOverrides.isNotEmpty()) HashSet<Long>(roomStates.size) else null
        val deletedIds = ArrayList<Long>()
        val affectedThreads = HashSet<Long>()

        for (row in roomStates) {
            seenRoomIds?.add(row.smsId)
            val providerRead = providerStates[row.smsId]
            val localOverride = localOverrides[row.smsId]
            when {
                providerRead == null -> {
                    // Ignore rows inserted into the provider after the unlocked snapshot was taken.
                    if (maxProviderId <= 0L || row.smsId <= maxProviderId) {
                        deletedIds.add(row.smsId)
                        affectedThreads.add(row.threadId)
                    }
                }
                localOverride != null -> {
                    if (providerRead == localOverride) {
                        clearedOverrides.add(row.smsId)
                    }
                    if (row.isRead != localOverride) {
                        messageDao.setReadById(row.smsId, localOverride)
                        affectedThreads.add(row.threadId)
                    }
                }
                providerRead != row.isRead -> {
                    messageDao.setReadById(row.smsId, providerRead)
                    affectedThreads.add(row.threadId)
                }
            }
        }

        // Prune overrides whose messages no longer exist in Room (e.g. removed outside reconcile).
        if (seenRoomIds != null) {
            localOverrides.keys.forEach { smsId ->
                if (smsId !in seenRoomIds) {
                    clearedOverrides.add(smsId)
                }
            }
        }

        if (clearedOverrides.isNotEmpty()) {
            clearLocalReadOverrides(clearedOverrides)
        }

        // Safety net: a transient provider failure (empty/partial cursor) must never wipe local data,
        // including starred messages. Read-state updates above are still applied.
        val skipDeletes = shouldSkipReconcileDeletes(
            providerCount = providerStates.size,
            roomCount = roomStates.size,
            deleteCount = deletedIds.size
        )
        if (!skipDeletes && deletedIds.isNotEmpty()) {
            deletedIds.chunked(BATCH_SIZE).forEach { chunk ->
                messageDao.deleteByIds(chunk)
            }
            // Overrides for rows that no longer exist would otherwise leak in SharedPreferences.
            clearLocalReadOverrides(deletedIds)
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
            val mergedThreads = threads.map { candidate ->
                val current = threadDao.getById(candidate.threadId)
                if (current == null) candidate else mergeThreadWithLiveState(current, candidate)
            }
            threadDao.upsertAll(mergedThreads)
        }
        if (messages.isNotEmpty()) {
            val currentStarred = messageDao.getStarredIds().toHashSet()
            val mergedMessages = if (currentStarred.isEmpty()) {
                messages
            } else {
                messages.map { msg ->
                    if (!msg.isStarred && msg.smsId in currentStarred) msg.copy(isStarred = true) else msg
                }
            }
            messageDao.upsertAll(mergedMessages)
        }
        // Recompute unread counts from the persisted messages so interrupted syncs never drift.
        messages.map { it.threadId }.distinct().forEach { tid ->
            threadDao.setUnreadCount(tid, messageDao.countUnreadInThread(tid))
        }
    }

    private fun mergeThreadWithLiveState(
        current: ThreadEntity,
        candidate: ThreadEntity
    ): ThreadEntity {
        val isCandidateNewer = candidate.lastMessageAt >= current.lastMessageAt
        return ThreadEntity(
            threadId = candidate.threadId,
            rawAddress = if (isCandidateNewer) candidate.rawAddress else current.rawAddress,
            normalizedSender = current.normalizedSender,
            displayName = current.displayName,
            category = if (isCandidateNewer) candidate.category else current.category,
            snippet = if (isCandidateNewer) candidate.snippet else current.snippet,
            lastMessageAt = if (isCandidateNewer) candidate.lastMessageAt else current.lastMessageAt,
            unreadCount = current.unreadCount,
            isPinned = current.isPinned,
            preferredSubId = if (candidate.preferredSubId > 0) candidate.preferredSubId else current.preferredSubId,
            lastOtpCode = if (isCandidateNewer) {
                candidate.lastOtpCode ?: current.lastOtpCode
            } else {
                current.lastOtpCode ?: candidate.lastOtpCode
            }
        )
    }

    companion object {
        const val BATCH_SIZE = 500
        const val RECENT_OTP_WINDOW_MS = 24L * 60L * 60L * 1000L

        /** Deletions above this count are only trusted when they are a minority of local rows. */
        const val MAX_RECONCILE_DELETES = 500

        /**
         * Returns true when applying provider-side deletions to Room looks unsafe:
         * the provider reported no messages at all while Room has some, or a very large
         * share of local rows would be deleted in one pass.
         */
        fun shouldSkipReconcileDeletes(providerCount: Int, roomCount: Int, deleteCount: Int): Boolean {
            if (deleteCount <= 0) return false
            if (providerCount == 0 && roomCount > 0) return true
            return deleteCount > MAX_RECONCILE_DELETES && deleteCount * 2 > roomCount
        }

        private const val LOCAL_READ_OVERRIDES_PREFS = "local_read_overrides"
    }
}
