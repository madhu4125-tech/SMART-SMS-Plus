package com.smartsmsplus.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.smartsmsplus.SmartSmsApp

/**
 * Required by Android to qualify as a default SMS app.
 * MMS/group messaging is not yet implemented, so notify the user honestly instead of dropping silently.
 */
class WapPushDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val app = context.applicationContext as SmartSmsApp
        app.container.notifier.showMmsUnsupportedNotice()
    }
}
