package com.smartsmsplus.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Minimal no-op stub required by Android to qualify as a default SMS app.
 * MMS handling is intentionally out of scope for v1.
 */
class WapPushDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
