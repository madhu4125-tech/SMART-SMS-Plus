package com.smartsmsplus.sms

import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.smartsmsplus.SmartSmsApp
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SmsDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Default SMS role receiver for incoming SMS messages.
 * Writes directly to Telephony.Sms.Inbox and mirrors into the local Room cache.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val address = messages.first().displayOriginatingAddress.orEmpty()
        val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val timestamp = messages.first().timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
        val subId = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))

        val pendingResult = goAsync()
        val app = context.applicationContext as SmartSmsApp
        CoroutineScope(Dispatchers.IO).launch {
            try {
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
                val insertedUri = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
                val smsId = insertedUri?.let { ContentUris.parseId(it) } ?: timestamp
                val threadId = runCatching {
                    Telephony.Threads.getOrCreateThreadId(context, address)
                }.getOrDefault(address.hashCode().toLong())

                val displayName = app.container.contactResolver.resolveDisplayName(address)
                val existingThread = app.container.database.threadDao().getById(threadId)

                app.container.database.threadDao().upsert(
                    ThreadEntity(
                        threadId = threadId,
                        rawAddress = address,
                        normalizedSender = DisplayFormatters.normalizeSenderKey(address),
                        displayName = displayName,
                        category = Category.PERSONAL.name,
                        snippet = body.replace('\n', ' ').trim(),
                        lastMessageAt = timestamp,
                        unreadCount = (existingThread?.unreadCount ?: 0) + 1,
                        isPinned = existingThread?.isPinned ?: false,
                        preferredSubId = if (subId > 0) subId else (existingThread?.preferredSubId ?: -1),
                        lastOtpCode = existingThread?.lastOtpCode
                    )
                )

                app.container.database.messageDao().upsert(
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
                        category = Category.PERSONAL.name,
                        otpCode = null,
                        matchReason = "Incoming (Milestone 1)"
                    )
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
