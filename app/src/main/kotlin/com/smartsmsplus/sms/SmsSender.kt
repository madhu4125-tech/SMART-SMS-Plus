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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks per-part sent/delivered callbacks for multipart SMS so failures in early parts
 * are never masked by a successful final part.
 */
object MultipartStatusTracker {
    private data class PartState(
        val totalParts: Int,
        val sentOk: MutableSet<Int> = mutableSetOf(),
        val deliveredOk: MutableSet<Int> = mutableSetOf(),
        var anyFailed: Boolean = false
    )

    private val states = ConcurrentHashMap<Long, PartState>()

    fun recordSent(smsId: Long, partIndex: Int, totalParts: Int, ok: Boolean): DeliveryStatus? {
        if (totalParts <= 1) {
            states.remove(smsId)
            return if (ok) DeliveryStatus.SENT else DeliveryStatus.FAILED
        }
        val state = states.computeIfAbsent(smsId) { PartState(totalParts) }
        synchronized(state) {
            if (!ok) {
                state.anyFailed = true
                return DeliveryStatus.FAILED
            }
            if (state.anyFailed) return null
            state.sentOk.add(partIndex)
            return if (state.sentOk.size >= state.totalParts) DeliveryStatus.SENT else null
        }
    }

    fun recordDelivered(smsId: Long, partIndex: Int, totalParts: Int, ok: Boolean): DeliveryStatus? {
        if (totalParts <= 1) {
            states.remove(smsId)
            return if (ok) DeliveryStatus.DELIVERED else DeliveryStatus.SENT
        }
        // If the app restarted before this delayed receipt arrived, we no longer know whether
        // earlier parts succeeded, so avoid falsely marking all parts delivered.
        val state = states[smsId] ?: return null
        synchronized(state) {
            if (state.anyFailed) return null
            if (ok) {
                state.deliveredOk.add(partIndex)
            }
            if (state.deliveredOk.size >= state.totalParts) {
                states.remove(smsId)
                return DeliveryStatus.DELIVERED
            }
            return null
        }
    }

    fun clear(smsId: Long) {
        states.remove(smsId)
    }
}

class SmsSender(
    private val context: Context,
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val contactResolver: ContactResolver,
    private val simManager: SimManager
) {
    /**
     * Sends a single or multipart SMS via the selected SIM slot (or active fallback)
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

        val effectiveSubId = simManager.resolveActiveSubId(requestedSubId).getOrElse { err ->
            return@withContext Result.failure(err)
        }
        val timestamp = System.currentTimeMillis()

        val threadId = runCatching {
            Telephony.Threads.getOrCreateThreadId(context, address)
        }.getOrElse { err ->
            return@withContext Result.failure(IllegalStateException("Could not resolve SMS thread", err))
        }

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
        }.getOrNull() ?: return@withContext Result.failure(
            IllegalStateException("Could not save outgoing message to SMS provider")
        )
        val smsId = runCatching { ContentUris.parseId(insertedUri) }.getOrNull()
            ?.takeIf { it > 0L }
            ?: return@withContext Result.failure(
                IllegalStateException("SMS provider returned an invalid message ID")
            )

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
            val totalParts = parts.size.coerceAtLeast(1)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            fun buildStatusPendingIntent(action: String, partIndex: Int): PendingIntent {
                val requestCode = requestCodeCounter.getAndUpdate { cur ->
                    if (cur >= Int.MAX_VALUE - 1) 1 else cur + 1
                }
                val intent = Intent(context, SmsStatusReceiver::class.java).apply {
                    this.action = action
                    putExtra(SmsStatusReceiver.EXTRA_SMS_ID, smsId)
                    putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, partIndex)
                    putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, totalParts)
                }
                return PendingIntent.getBroadcast(context, requestCode, intent, flags)
            }

            if (totalParts <= 1) {
                smsManager.sendTextMessage(
                    address,
                    null,
                    text,
                    buildStatusPendingIntent(SmsStatusReceiver.ACTION_SMS_SENT, 0),
                    buildStatusPendingIntent(SmsStatusReceiver.ACTION_SMS_DELIVERED, 0)
                )
            } else {
                val sentList = ArrayList<PendingIntent>(totalParts)
                val deliveredList = ArrayList<PendingIntent>(totalParts)
                for (i in 0 until totalParts) {
                    sentList.add(buildStatusPendingIntent(SmsStatusReceiver.ACTION_SMS_SENT, i))
                    deliveredList.add(buildStatusPendingIntent(SmsStatusReceiver.ACTION_SMS_DELIVERED, i))
                }
                smsManager.sendMultipartTextMessage(address, null, parts, sentList, deliveredList)
            }
            threadId
        }.onFailure {
            MultipartStatusTracker.clear(smsId)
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

    companion object {
        private val requestCodeCounter = AtomicInteger(10_000)
    }
}
