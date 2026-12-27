package com.smartsmsplus.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.smartsmsplus.data.db.ReminderEntity

/**
 * Schedules reminder notifications using inexact Doze-safe alarms (setAndAllowWhileIdle),
 * requiring zero special "Alarms & reminders" permission on Android 12+.
 */
class ReminderScheduler(private val context: Context) {

    fun schedule(reminderId: Long, remindAtMillis: Long) {
        if (remindAtMillis <= System.currentTimeMillis()) {
            cancel(reminderId)
            return
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = buildPendingIntent(reminderId)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                remindAtMillis,
                pendingIntent
            )
        }
    }

    fun cancel(reminderId: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_FIRE_REMINDER
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminderId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCodeFor(reminderId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    fun rescheduleAll(reminders: List<ReminderEntity>) {
        val now = System.currentTimeMillis()
        reminders.forEach { entity ->
            if (entity.status == "ACTIVE" && entity.remindAtMillis > now) {
                schedule(entity.id, entity.remindAtMillis)
            } else {
                cancel(entity.id)
            }
        }
    }

    private fun buildPendingIntent(reminderId: Long): PendingIntent {
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_FIRE_REMINDER
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(reminderId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun requestCodeFor(reminderId: Long): Int =
        ((reminderId xor (reminderId ushr 32)).toInt() and 0x0FFFFFFF) + 50_000
}
