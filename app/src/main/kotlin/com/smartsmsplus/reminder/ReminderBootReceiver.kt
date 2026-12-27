package com.smartsmsplus.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smartsmsplus.SmartSmsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.container.reminderRepository.rescheduleAllActive()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
