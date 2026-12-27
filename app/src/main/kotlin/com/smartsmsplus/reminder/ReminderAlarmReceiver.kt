package com.smartsmsplus.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartsmsplus.SmartSmsApp
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.sms.SmsDeliverReceiver
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE_REMINDER) return
        val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val pendingResult = goAsync()
        val app = context.applicationContext as SmartSmsApp
        app.container.applicationScope.launch {
            try {
                withTimeout(SmsDeliverReceiver.RECEIVER_TIMEOUT_MS) {
                    val repo = app.container.reminderRepository
                    val item = repo.getById(reminderId) ?: return@withTimeout
                    if (item.status != ReminderStatus.ACTIVE) return@withTimeout
                    app.container.notifier.showReminderNotification(item)
                    repo.markNotified(reminderId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_FIRE_REMINDER = "com.smartsmsplus.ACTION_FIRE_REMINDER"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
    }
}
