package com.smartsmsplus.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartsmsplus.SmartSmsApp
import com.smartsmsplus.sms.SmsDeliverReceiver
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Restores scheduled reminder alarms after device reboot or in-place app update.
 */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        val pendingResult = goAsync()
        val app = context.applicationContext as SmartSmsApp
        app.container.applicationScope.launch {
            try {
                withTimeout(SmsDeliverReceiver.RECEIVER_TIMEOUT_MS) {
                    app.container.reminderRepository.rescheduleAllActive()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
