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
                    val prefs = app.container.prefsRepository.prefsFlow.first()
                    val normalizedSender = DisplayFormatters.normalizeSenderKey(address)
                    if (normalizedSender !in prefs.mutedSenders) {
                        app.container.notifier.showIncomingSms(
                            smsId = smsId,
                            threadId = threadId,
                            displayName = displayName,
                            body = body,
                            category = result.category,
                            otpCode = result.otpCode,
                            autoCopyOtp = prefs.otpAutoCopy
                        )
                    }

                    app.container.smsSync.dbMutex.withLock {
                        db.withTransaction {
                            val existingThread = db.threadDao().getById(threadId)
                            db.threadDao().upsert(
                                ThreadEntity(
                                    threadId = threadId,
                                    rawAddress = address,
                                    normalizedSender = DisplayFormatters.normalizeSenderKey(address),
                                    displayName = displayName,
                                    category = result.category.name,
                                    snippet = body.replace('\n', ' ').trim(),
                                    lastMessageAt = timestamp,
                                    unreadCount = (existingThread?.unreadCount ?: 0) + 1,
                                    isPinned = existingThread?.isPinned ?: false,
                                    preferredSubId = if (subId > 0) subId else (existingThread?.preferredSubId ?: -1),
                                    lastOtpCode = result.otpCode ?: existingThread?.lastOtpCode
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
                                    isRead = false,
                                    isStarred = false,
                                    subId = subId,
                                    category = result.category.name,
                                    otpCode = result.otpCode,
                                    matchReason = result.matchReason
                                )
                            )
                        }
                    }

                    // Spam-categorized messages never create or cancel reminders.
                    if (result.category != Category.SPAM) {
                        runCatching {
                            app.container.reminderRepository.processIncomingSms(
                                smsId = smsId,
                                threadId = threadId,
                                rawAddress = address,
                                body = body,
                                timestamp = timestamp
                            )
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val RECEIVER_TIMEOUT_MS = 8_500L
    }
}
