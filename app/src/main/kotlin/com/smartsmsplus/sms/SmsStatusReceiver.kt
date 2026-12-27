package com.smartsmsplus.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.smartsmsplus.SmartSmsApp
import com.smartsmsplus.domain.model.DeliveryStatus
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val smsId = intent.getLongExtra(EXTRA_SMS_ID, -1L)
        if (smsId <= 0L) return
        val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
        val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1)

        val newStatus = when (intent.action) {
            ACTION_SMS_SENT -> MultipartStatusTracker.recordSent(
                smsId = smsId,
                partIndex = partIndex,
                totalParts = partCount,
                ok = resultCode == Activity.RESULT_OK
            )
            ACTION_SMS_DELIVERED -> MultipartStatusTracker.recordDelivered(
                smsId = smsId,
                partIndex = partIndex,
                totalParts = partCount,
                ok = resultCode == Activity.RESULT_OK
            )
            else -> return
        } ?: return

        val pendingResult = goAsync()
        val app = context.applicationContext as SmartSmsApp
        app.container.applicationScope.launch {
            try {
                withTimeout(SmsDeliverReceiver.RECEIVER_TIMEOUT_MS) {
                    app.container.database.messageDao().updateStatus(smsId, newStatus.code)

                    val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, smsId)
                    val values = ContentValues().apply {
                        when (newStatus) {
                            DeliveryStatus.DELIVERED -> put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE)
                            DeliveryStatus.SENT -> put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                            DeliveryStatus.FAILED -> put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED)
                            else -> Unit
                        }
                    }
                    if (values.size() > 0) {
                        runCatching { context.contentResolver.update(uri, values, null, null) }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.smartsmsplus.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.smartsmsplus.ACTION_SMS_DELIVERED"
        const val EXTRA_SMS_ID = "extra_sms_id"
        const val EXTRA_PART_INDEX = "extra_part_index"
        const val EXTRA_PART_COUNT = "extra_part_count"
    }
}
