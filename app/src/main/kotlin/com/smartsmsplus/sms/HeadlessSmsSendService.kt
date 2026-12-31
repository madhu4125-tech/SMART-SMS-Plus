package com.smartsmsplus.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import com.smartsmsplus.SmartSmsApp
import kotlinx.coroutines.launch

/**
 * Handles quick-reply SMS from the Android call screen (ACTION_RESPOND_VIA_MESSAGE).
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val message = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val recipient = intent.data?.schemeSpecificPart?.substringBefore('?')?.trim().orEmpty()
        if (recipient.isEmpty() || message.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val app = applicationContext as SmartSmsApp
        app.container.applicationScope.launch {
            try {
                // Support comma/semicolon separated recipients if provided by the dialer.
                val targets = recipient.split(',', ';')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(MAX_QUICK_REPLY_RECIPIENTS)
                targets.forEach { target ->
                    app.container.smsRepository.sendSms(
                        recipient = target,
                        body = message,
                        subId = -1
                    )
                }
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val MAX_QUICK_REPLY_RECIPIENTS = 5
    }
}
