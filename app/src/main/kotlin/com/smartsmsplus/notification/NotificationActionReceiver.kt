package com.smartsmsplus.notification

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.smartsmsplus.SmartSmsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val smsId = intent.getLongExtra(EXTRA_SMS_ID, -1L)
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1L)
        val otpCode = intent.getStringExtra(EXTRA_OTP_CODE)

        when (intent.action) {
            ACTION_COPY_OTP -> {
                if (!otpCode.isNullOrBlank()) {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    val clip = ClipData.newPlainText("OTP", otpCode).apply {
                        description.extras = PersistableBundle().apply {
                            val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ClipDescription.EXTRA_IS_SENSITIVE
                            } else {
                                "android.content.extra.IS_SENSITIVE"
                            }
                            putBoolean(key, true)
                        }
                    }
                    clipboard?.setPrimaryClip(clip)
                    Toast.makeText(context, "OTP copied", Toast.LENGTH_SHORT).show()
                }
                if (notificationId >= 0) {
                    NotificationManagerCompat.from(context).cancel(notificationId)
                }
            }

            ACTION_MARK_READ -> {
                if (threadId <= 0L) return
                val pendingResult = goAsync()
                val app = context.applicationContext as SmartSmsApp
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        app.container.smsRepository.markThreadRead(threadId, isRead = true)
                        if (notificationId >= 0) {
                            NotificationManagerCompat.from(context).cancel(notificationId)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_DELETE_MESSAGE -> {
                if (smsId <= 0L || threadId <= 0L) return
                val pendingResult = goAsync()
                val app = context.applicationContext as SmartSmsApp
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        app.container.smsRepository.deleteMessagePermanently(smsId, threadId)
                        if (notificationId >= 0) {
                            NotificationManagerCompat.from(context).cancel(notificationId)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_REMINDER_DONE -> {
                val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                if (reminderId <= 0L) return
                val pendingResult = goAsync()
                val app = context.applicationContext as SmartSmsApp
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        app.container.reminderRepository.markDone(reminderId)
                        if (notificationId >= 0) {
                            NotificationManagerCompat.from(context).cancel(notificationId)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_REMINDER_SNOOZE -> {
                val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                if (reminderId <= 0L) return
                val pendingResult = goAsync()
                val app = context.applicationContext as SmartSmsApp
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        app.container.reminderRepository.snooze(reminderId, minutes = 30)
                        if (notificationId >= 0) {
                            NotificationManagerCompat.from(context).cancel(notificationId)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_COPY_OTP = "com.smartsmsplus.ACTION_COPY_OTP"
        const val ACTION_MARK_READ = "com.smartsmsplus.ACTION_MARK_READ"
        const val ACTION_DELETE_MESSAGE = "com.smartsmsplus.ACTION_DELETE_MESSAGE"
        const val ACTION_REMINDER_DONE = "com.smartsmsplus.ACTION_REMINDER_DONE"
        const val ACTION_REMINDER_SNOOZE = "com.smartsmsplus.ACTION_REMINDER_SNOOZE"

        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_SMS_ID = "extra_sms_id"
        const val EXTRA_THREAD_ID = "extra_thread_id"
        const val EXTRA_OTP_CODE = "extra_otp_code"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
    }
}
