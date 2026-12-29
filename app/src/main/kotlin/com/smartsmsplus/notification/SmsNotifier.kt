package com.smartsmsplus.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.smartsmsplus.MainActivity
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.ReminderItem
import com.smartsmsplus.sms.DefaultSmsHelper
import java.text.DateFormat
import java.util.Date

class SmsNotifier(private val context: Context) {

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_PERSONAL,
                "Personal",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Messages from contacts and personal numbers"
            },
            NotificationChannel(
                CHANNEL_TRANSACTIONS,
                "Transactions",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Bank alerts, UPI, and card transactions"
            },
            NotificationChannel(
                CHANNEL_OTP,
                "OTP & Verification",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Verification codes with quick Copy action"
            },
            NotificationChannel(
                CHANNEL_OTHERS,
                "Others",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Utility, gas, rail/IRCTC, delivery, and government alerts"
            },
            NotificationChannel(
                CHANNEL_REMINDERS,
                "Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Upcoming movies, trains, buses, flights, and bill due dates"
            },
            NotificationChannel(
                CHANNEL_PROMOTIONS,
                "Promotions",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Offers and marketing messages (silent by default)"
                setSound(null, null)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_SPAM,
                "Spam",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Blocked senders and keyword matches (silent by default)"
                setSound(null, null)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_BACKUP,
                "Backup & Restore",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Progress updates for manual SMS backup and restore"
                setSound(null, null)
                enableVibration(false)
            }
        )
        manager.createNotificationChannels(channels)
    }

    fun showIncomingSms(
        smsId: Long,
        threadId: Long,
        displayName: String,
        body: String,
        category: Category,
        otpCode: String?,
        autoCopyOtp: Boolean,
        contactPhoto: Bitmap? = null
    ) {
        ensureChannels()

        if (category == Category.OTP && !otpCode.isNullOrBlank() && autoCopyOtp) {
            copyToClipboard(otpCode)
        }

        if (!DefaultSmsHelper.hasNotificationPermission(context)) return

        val notificationId = notificationIdFor(threadId, smsId, otpCode != null)
        val channelId = channelFor(category)
        val isOtpHero = !otpCode.isNullOrBlank()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_CONVERSATION
            this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_THREAD_ID, threadId)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            flags
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup("smart_sms_${category.name.lowercase()}")

        if (contactPhoto != null) {
            builder.setLargeIcon(cropToCircle(contactPhoto))
        }

        if (shouldRedactOnLockScreen(category, otpCode)) {
            val publicText = when {
                isOtpHero || category == Category.OTP ->
                    context.getString(com.smartsmsplus.R.string.public_otp_message)
                category == Category.TRANSACTIONS ->
                    context.getString(com.smartsmsplus.R.string.public_transaction_alert)
                else ->
                    context.getString(com.smartsmsplus.R.string.public_personal_message)
            }
            val publicVersion = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(context.getString(com.smartsmsplus.R.string.app_name))
                .setContentText(publicText)
                .build()
            builder
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
        }

        if (isOtpHero) {
            val code = otpCode!!
            builder
                .setContentTitle("$code · $displayName")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body).setBigContentTitle("OTP: $code"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(
                    0,
                    context.getString(com.smartsmsplus.R.string.action_copy_otp_code, code),
                    actionPendingIntent(
                        requestCode = notificationId + 1,
                        action = NotificationActionReceiver.ACTION_COPY_OTP,
                        notificationId = notificationId,
                        smsId = smsId,
                        threadId = threadId,
                        otpCode = code
                    )
                )
                .addAction(
                    0,
                    context.getString(com.smartsmsplus.R.string.action_mark_read),
                    actionPendingIntent(
                        requestCode = notificationId + 2,
                        action = NotificationActionReceiver.ACTION_MARK_READ,
                        notificationId = notificationId,
                        smsId = smsId,
                        threadId = threadId
                    )
                )
        } else {
            builder
                .setContentTitle(displayName)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(
                    when (category) {
                        Category.PERSONAL, Category.TRANSACTIONS -> NotificationCompat.PRIORITY_HIGH
                        Category.OTHERS -> NotificationCompat.PRIORITY_DEFAULT
                        Category.PROMOTIONS -> NotificationCompat.PRIORITY_LOW
                        Category.SPAM -> NotificationCompat.PRIORITY_MIN
                        Category.OTP -> NotificationCompat.PRIORITY_HIGH
                    }
                )
                .addAction(
                    0,
                    context.getString(com.smartsmsplus.R.string.action_mark_read),
                    actionPendingIntent(
                        requestCode = notificationId + 2,
                        action = NotificationActionReceiver.ACTION_MARK_READ,
                        notificationId = notificationId,
                        smsId = smsId,
                        threadId = threadId
                    )
                )
            if (category == Category.PROMOTIONS || category == Category.SPAM) {
                builder.setSilent(true)
            }
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }
    }

    fun showReminderNotification(reminder: ReminderItem) {
        ensureChannels()
        if (!DefaultSmsHelper.hasNotificationPermission(context)) return

        val notificationId = ((reminder.id xor (reminder.id ushr 32)).toInt() and 0x0FFFFFFF) * 4 + 90_000
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_CONVERSATION
            this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (reminder.threadId != null && reminder.threadId > 0L) {
                putExtra(EXTRA_THREAD_ID, reminder.threadId)
                if (reminder.smsId != null && reminder.smsId > 0L) {
                    putExtra(EXTRA_FOCUS_SMS_ID, reminder.smsId)
                }
            } else {
                putExtra(EXTRA_OPEN_REMINDERS, true)
            }
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            flags
        )

        val timeText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(reminder.eventTimeMillis))
        val contentLine = buildString {
            append(timeText)
            if (reminder.details.isNotBlank()) {
                append(" · ")
                append(reminder.details)
            }
        }

        val doneIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_REMINDER_DONE
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(NotificationActionReceiver.EXTRA_REMINDER_ID, reminder.id)
        }
        val snoozeIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_REMINDER_SNOOZE
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(NotificationActionReceiver.EXTRA_REMINDER_ID, reminder.id)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("${reminder.type.displayName}: ${reminder.title}")
            .setContentText(contentLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentLine))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                0,
                context.getString(com.smartsmsplus.R.string.action_mark_done),
                PendingIntent.getBroadcast(context, notificationId + 1, doneIntent, flags)
            )
            .addAction(
                0,
                context.getString(com.smartsmsplus.R.string.action_snooze_30m),
                PendingIntent.getBroadcast(context, notificationId + 2, snoozeIntent, flags)
            )
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }
    }

    fun showMmsUnsupportedNotice() {
        ensureChannels()
        if (!DefaultSmsHelper.hasNotificationPermission(context)) return

        val title = context.getString(com.smartsmsplus.R.string.mms_unsupported_title)
        val body = context.getString(com.smartsmsplus.R.string.mms_unsupported_body)
        val notification = NotificationCompat.Builder(context, CHANNEL_OTHERS)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(MMS_NOTICE_NOTIFICATION_ID, notification)
        }
    }

    fun showBackupProgress(title: String, processed: Int, total: Int) {
        ensureChannels()
        if (!DefaultSmsHelper.hasNotificationPermission(context)) return

        val text = if (total > 0) "$processed / $total messages" else "Preparing…"
        val notification = NotificationCompat.Builder(context, CHANNEL_BACKUP)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(total.coerceAtLeast(0), processed.coerceAtLeast(0), total <= 0)
            .build()

        try {
            if (canPostNotification()) {
                NotificationManagerCompat.from(context).notify(BACKUP_NOTIFICATION_ID, notification)
            }
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore non-fatal progress update.
        }
    }

    fun showBackupResult(title: String, message: String, isError: Boolean) {
        ensureChannels()
        if (!DefaultSmsHelper.hasNotificationPermission(context)) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            BACKUP_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val icon = if (isError) {
            android.R.drawable.stat_notify_error
        } else {
            android.R.drawable.stat_sys_upload_done
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_BACKUP)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        try {
            if (canPostNotification()) {
                NotificationManagerCompat.from(context).notify(BACKUP_NOTIFICATION_ID, notification)
            }
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore non-fatal result notification.
        }
    }

    fun clearBackupNotification() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(BACKUP_NOTIFICATION_ID)
        }
    }

    private fun canPostNotification(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun actionPendingIntent(
        requestCode: Int,
        action: String,
        notificationId: Int,
        smsId: Long,
        threadId: Long,
        otpCode: String? = null
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(NotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(NotificationActionReceiver.EXTRA_SMS_ID, smsId)
            putExtra(NotificationActionReceiver.EXTRA_THREAD_ID, threadId)
            if (otpCode != null) {
                putExtra(NotificationActionReceiver.EXTRA_OTP_CODE, otpCode)
            }
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun copyToClipboard(code: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText("OTP", code).apply {
            description.extras = PersistableBundle().apply {
                val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ClipDescription.EXTRA_IS_SENSITIVE
                } else {
                    "android.content.extra.IS_SENSITIVE"
                }
                putBoolean(key, true)
            }
        }
        clipboard.setPrimaryClip(clip)
    }

    private fun channelFor(category: Category): String = when (category) {
        Category.PERSONAL -> CHANNEL_PERSONAL
        Category.TRANSACTIONS -> CHANNEL_TRANSACTIONS
        Category.OTP -> CHANNEL_OTP
        Category.OTHERS -> CHANNEL_OTHERS
        Category.PROMOTIONS -> CHANNEL_PROMOTIONS
        Category.SPAM -> CHANNEL_SPAM
    }

    private fun notificationIdFor(threadId: Long, smsId: Long, isOtp: Boolean): Int {
        // Give each OTP its own notification card so back-to-back codes don't overwrite each other.
        val seed = if (isOtp) smsId else threadId
        return ((seed xor (seed ushr 32)).toInt() and 0x0FFFFFFF) * 4 + 1000
    }

    companion object {
        const val CHANNEL_PERSONAL = "channel_personal"
        const val CHANNEL_TRANSACTIONS = "channel_transactions"
        const val CHANNEL_OTP = "channel_otp"
        const val CHANNEL_OTHERS = "channel_others"
        const val CHANNEL_REMINDERS = "channel_reminders"
        const val CHANNEL_PROMOTIONS = "channel_promotions"
        const val CHANNEL_SPAM = "channel_spam"
        const val CHANNEL_BACKUP = "channel_backup"

        const val ACTION_OPEN_CONVERSATION = "com.smartsmsplus.ACTION_OPEN_CONVERSATION"
        const val EXTRA_THREAD_ID = "extra_thread_id"
        const val EXTRA_FOCUS_SMS_ID = "extra_focus_sms_id"
        const val EXTRA_OPEN_REMINDERS = "extra_open_reminders"
        private const val MMS_NOTICE_NOTIFICATION_ID = 88_001
        internal const val BACKUP_NOTIFICATION_ID = 88_002

        internal fun shouldRedactOnLockScreen(category: Category, otpCode: String?): Boolean =
            !otpCode.isNullOrBlank() ||
                category == Category.OTP ||
                category == Category.TRANSACTIONS ||
                category == Category.PERSONAL

        internal fun cropToCircle(source: Bitmap): Bitmap {
            val size = minOf(source.width, source.height).coerceAtLeast(1)
            val left = (source.width - size) / 2
            val top = (source.height - size) / 2
            val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val radius = size / 2f
            canvas.drawCircle(radius, radius, radius, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val srcRect = Rect(left, top, left + size, top + size)
            val dstRect = Rect(0, 0, size, size)
            canvas.drawBitmap(source, srcRect, dstRect, paint)
            return output
        }
    }
}
