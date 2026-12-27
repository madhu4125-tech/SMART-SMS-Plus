package com.smartsmsplus.sms

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import com.smartsmsplus.data.db.MessageDao
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.ThreadDao
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.data.telephony.ContactResolver
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SmsDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SmsSender(
    private val context: Context,
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val contactResolver: ContactResolver,
    private val simManager: SimManager
) {
    /**
     * Sends a single or multipart SMS via the selected SIM slot (or system default)
     * and persists it in both Telephony.Sms and Room.
     */
    suspend fun sendSms(
        recipient: String,
        body: String,
        requestedSubId: Int = -1
    ): Result<Long> = withContext(Dispatchers.IO) {
        val address = recipient.trim()
        val text = body.trim()
        if (address.isEmpty() || text.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Recipient and message required"))
        }

        val effectiveSubId = if (requestedSubId > 0) requestedSubId else simManager.getDefaultSmsSubId()
        val timestamp = System.currentTimeMillis()

        val threadId = runCatching {
            Telephony.Threads.getOrCreateThreadId(context, address)
        }.getOrDefault(address.hashCode().toLong())

        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, text)
            put(Telephony.Sms.DATE, timestamp)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            if (effectiveSubId > 0) {
                put(Telephony.Sms.SUBSCRIPTION_ID, effectiveSubId)
            }
        }

        val insertedUri = runCatching {
            context.contentResolver.insert(Telephony.Sms.CONTENT_URI, values)
        }.getOrNull()
        val smsId = insertedUri?.let { ContentUris.parseId(it) } ?: timestamp

        val existingThread = threadDao.getById(threadId)
        val displayName = existingThread?.displayName ?: contactResolver.resolveDisplayName(address)

        threadDao.upsert(
            ThreadEntity(
                threadId = threadId,
                rawAddress = address,
                normalizedSender = existingThread?.normalizedSender
                    ?: DisplayFormatters.normalizeSenderKey(address),
                displayName = displayName,
                category = existingThread?.category ?: Category.PERSONAL.name,
                snippet = text.replace('\n', ' ').trim(),
                lastMessageAt = timestamp,
                unreadCount = 0,
                isPinned = existingThread?.isPinned ?: false,
                preferredSubId = if (effectiveSubId > 0) effectiveSubId else (existingThread?.preferredSubId ?: -1),
                lastOtpCode = existingThread?.lastOtpCode
            )
        )

        messageDao.upsert(
            MessageEntity(
                smsId = smsId,
                threadId = threadId,
                address = address,
                body = text,
                timestamp = timestamp,
                direction = SmsDirection.OUTGOING.code,
                status = DeliveryStatus.SENDING.code,
                isRead = true,
                isStarred = false,
                subId = effectiveSubId,
                category = existingThread?.category ?: Category.PERSONAL.name,
                otpCode = null,
                matchReason = "Outgoing"
            )
        )

        runCatching {
            val smsManager = getSmsManager(effectiveSubId)
            val parts = smsManager.divideMessage(text)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val sentIntent = PendingIntent.getBroadcast(
                context,
                smsId.toInt(),
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_SENT
                    putExtra(SmsStatusReceiver.EXTRA_SMS_ID, smsId)
                },
                flags
            )
            val deliveredIntent = PendingIntent.getBroadcast(
                context,
                smsId.toInt() + 100_000,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_SMS_DELIVERED
                    putExtra(SmsStatusReceiver.EXTRA_SMS_ID, smsId)
                },
                flags
            )

            if (parts.size <= 1) {
                smsManager.sendTextMessage(address, null, text, sentIntent, deliveredIntent)
            } else {
                val sentList = ArrayList<PendingIntent?>(parts.size).apply {
                    repeat(parts.size - 1) { add(null) }
                    add(sentIntent)
                }
                val deliveredList = ArrayList<PendingIntent?>(parts.size).apply {
                    repeat(parts.size - 1) { add(null) }
                    add(deliveredIntent)
                }
                smsManager.sendMultipartTextMessage(address, null, parts, sentList, deliveredList)
            }
            threadId
        }.onFailure {
            messageDao.updateStatus(smsId, DeliveryStatus.FAILED.code)
        }
    }

    @Suppress("DEPRECATION")
    private fun getSmsManager(subId: Int): SmsManager {
        return if (subId > 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
            } else {
                SmsManager.getSmsManagerForSubscriptionId(subId)
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }
        }
    }
}
