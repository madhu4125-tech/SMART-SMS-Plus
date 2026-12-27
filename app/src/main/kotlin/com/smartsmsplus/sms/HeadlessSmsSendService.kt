package com.smartsmsplus.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Minimal stub required by Android to qualify as a default SMS app (quick-reply from call screen).
 */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
