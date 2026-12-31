package com.smartsmsplus.notification

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/**
 * Copies OTP codes with Android's sensitive-content flag set and schedules a safe
 * auto-clear so verification codes do not linger on the clipboard indefinitely.
 */
object OtpClipboardHelper {
    const val AUTO_CLEAR_DELAY_MS = 60_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingClear: Runnable? = null

    fun copyOtp(
        context: Context,
        code: String,
        autoClearDelayMs: Long = AUTO_CLEAR_DELAY_MS
    ) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val appContext = context.applicationContext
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
        scheduleClear(appContext, code, autoClearDelayMs)
    }

    private fun scheduleClear(appContext: Context, expectedCode: String, delayMs: Long) {
        if (delayMs <= 0L) return
        pendingClear?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            runCatching {
                val cm = appContext.getSystemService(ClipboardManager::class.java) ?: return@runCatching
                val current = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                if (current == expectedCode) {
                    clearClipboard(cm)
                }
            }
            pendingClear = null
        }
        pendingClear = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun clearClipboard(clipboard: ClipboardManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            clipboard.clearPrimaryClip()
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
}
