package com.smartsmsplus.sms

import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.room.withTransaction
import com.smartsmsplus.SmartSmsApp
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.domain.categorizer.BlockedKeywordRule
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SmsDirection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Default SMS role receiver for incoming SMS messages.
 * Writes directly to Telephony.Sms.Inbox, categorizes via RuleEngine, updates Room atomically,
 * and posts category-aware notifications (silent for Promotions & Spam).
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val address = messages.first().displayOriginatingAddress.orEmpty()
        val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val timestamp = messages.first().timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val subId = intent.getIntExtra(
            "subscription",
            intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
        )

        val pendingResult = goAsync()
        val app = context.applicationContext as SmartSmsApp
        app.container.applicationScope.launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    val values = ContentValues().apply {
                        put(Telephony.Sms.ADDRESS, address)
                        put(Telephony.Sms.BODY, body)
                        put(Telephony.Sms.DATE, timestamp)
                        put(Telephony.Sms.READ, 0)
                        put(Telephony.Sms.SEEN, 0)
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                        if (subId > 0) {
                            put(Telephony.Sms.SUBSCRIPTION_ID, subId)
                        }
                    }
                    val insertedUri = runCatching {
                        context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
                    }.getOrNull()
                    val smsId = insertedUri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
                        ?.takeIf { it > 0L }
                        ?: -(System.nanoTime() and Long.MAX_VALUE).coerceAtLeast(1L)
                    val threadId = runCatching {
                        Telephony.Threads.getOrCreateThreadId(context, address)
                    }.getOrDefault(address.hashCode().toLong())

                    val db = app.container.database
                    val manualOverrides = db.ruleDao().getAllSenderRules()
                        .associate { it.normalizedSender to Category.fromStored(it.category) }
                    val blockedKeywords = db.ruleDao().getAllBlockedKeywords()
                        .map { BlockedKeywordRule(it.keyword, it.isRegex) }
                    val isSavedContact = app.container.contactResolver.isSavedContact(address)
                    val result = app.container.ruleEngine.categorize(
                        rawAddress = address,
                        body = body,
                        isSavedContact = isSavedContact,
                        manualOverrides = manualOverrides,
                        blockedKeywords = blockedKeywords
                    )

                    val displayName = app.container.contactResolver.resolveDisplayName(address)

                    // Notify BEFORE waiting on the sync lock. A long full sync holds dbMutex for its whole
                    // import, and the notification (esp. OTPs) must never be lost to the receiver timeout.
                    // The message is already in the system provider, so the ContentObserver-driven sync
                    // will import it into Room if the write below is cut short.
                    val prefs = runCatching { app.container.prefsRepository.prefsFlow.first() }.getOrNull()
                    val normalizedSender = DisplayFormatters.normalizeSenderKey(address)
                    val (shouldNotify, autoCopyOtp) = resolveNotificationDefaults(normalizedSender, prefs)

                    processIncomingSms(
                        notify = {
                            if (shouldNotify) {
                                val contactPhoto = if (result.category != Category.SPAM) {
                                    runCatching {
                                        app.container.contactResolver.loadContactPhotoSync(address)
                                    }.getOrNull()
                                } else {
                                    null
                                }
                                app.container.notifier.showIncomingSms(
                                    smsId = smsId,
                                    threadId = threadId,
                                    displayName = displayName,
                                    body = body,
                                    category = result.category,
                                    otpCode = result.otpCode,
                                    autoCopyOtp = autoCopyOtp,
                                    contactPhoto = contactPhoto
                                )
                            }
                        },
                        saveToRoom = {
                            app.container.smsSync.dbMutex.withLock {
                                upsertIncomingPreservingState(
                                    db = db,
                                    threadId = threadId,
                                    address = address,
                                    normalizedSender = normalizedSender,
                                    displayName = displayName,
                                    body = body,
                                    timestamp = timestamp,
                                    subId = subId,
                                    smsId = smsId,
                                    category = result.category,
                                    otpCode = result.otpCode,
                                    matchReason = result.matchReason
                                )
                            }
                        },
                        processReminder = {
                            // Spam-categorized messages never create or cancel reminders.
                            if (result.category != Category.SPAM) {
                                app.container.reminderRepository.processIncomingSms(
                                    smsId = smsId,
                                    threadId = threadId,
                                    rawAddress = address,
                                    body = body,
                                    timestamp = timestamp
                                )
                            }
                        }
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val RECEIVER_TIMEOUT_MS = 8_500L

        /**
         * Returns (shouldNotify, autoCopyOtp). When preferences fail to load, default to
         * notifying (not muted) with OTP auto-copy off so OTP alerts are never silently dropped.
         */
        internal fun resolveNotificationDefaults(
            normalizedSender: String,
            prefs: com.smartsmsplus.data.prefs.UserPrefs?
        ): Pair<Boolean, Boolean> = if (prefs == null) {
            true to false
        } else {
            (normalizedSender !in prefs.mutedSenders) to prefs.otpAutoCopy
        }

        /**
         * Atomically inserts an incoming SMS while preserving existing star/read flags and
         * avoiding unread double-counting if the same `smsId` is delivered more than once.
         */
        internal suspend fun upsertIncomingPreservingState(
            db: com.smartsmsplus.data.db.SmartSmsDatabase,
            threadId: Long,
            address: String,
            normalizedSender: String,
            displayName: String,
            body: String,
            timestamp: Long,
            subId: Int,
            smsId: Long,
            category: Category,
            otpCode: String?,
            matchReason: String
        ) {
            db.withTransaction {
                val existingMessage = db.messageDao().getById(smsId)
                val existingThread = db.threadDao().getById(threadId)
                val isNewer = existingThread == null || timestamp >= existingThread.lastMessageAt
                val unreadDelta = if (existingMessage == null) 1 else 0
                db.threadDao().upsert(
                    ThreadEntity(
                        threadId = threadId,
                        rawAddress = if (isNewer) address else existingThread!!.rawAddress,
                        normalizedSender = existingThread?.normalizedSender ?: normalizedSender,
                        displayName = existingThread?.displayName ?: displayName,
                        category = if (isNewer) category.name else existingThread!!.category,
                        snippet = if (isNewer) body.replace('\n', ' ').trim() else existingThread!!.snippet,
                        lastMessageAt = if (isNewer) timestamp else existingThread!!.lastMessageAt,
                        unreadCount = (existingThread?.unreadCount ?: 0) + unreadDelta,
                        isPinned = existingThread?.isPinned ?: false,
                        preferredSubId = if (subId > 0) subId else (existingThread?.preferredSubId ?: -1),
                        lastOtpCode = otpCode ?: existingThread?.lastOtpCode
                    )
                )
                db.messageDao().upsert(
                    MessageEntity(
                        smsId = smsId,
                        threadId = threadId,
                        address = address,
                        body = body,
                        timestamp = timestamp,
                        direction = SmsDirection.INCOMING.code,
                        status = DeliveryStatus.NONE.code,
                        isRead = existingMessage?.isRead ?: false,
                        isStarred = existingMessage?.isStarred ?: false,
                        subId = subId,
                        category = category.name,
                        otpCode = otpCode,
                        matchReason = matchReason
                    )
                )
            }
        }

        /**
         * Runs notification, Room persistence, and reminder processing in order while isolating
         * notification and reminder failures so the incoming message is always saved to Room.
         */
        internal suspend fun processIncomingSms(
            notify: suspend () -> Unit,
            saveToRoom: suspend () -> Unit,
            processReminder: suspend () -> Unit
        ) {
            // Notify BEFORE waiting on the sync lock. A long full sync may hold dbMutex, and the
            // notification (esp. OTPs) must never be lost to the receiver timeout or break saving.
            runCatching { notify() }
            saveToRoom()
            runCatching { processReminder() }
        }
    }
}
