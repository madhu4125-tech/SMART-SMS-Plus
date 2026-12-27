package com.smartsmsplus.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.smartsmsplus.SmartSmsApp
import com.smartsmsplus.domain.cleanup.RetentionConfig
import com.smartsmsplus.sms.DefaultSmsHelper
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager job that permanently deletes expired OTP, Promotions, and Spam
 * messages while always protecting starred messages and pinned threads.
 */
class AutoCleanupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!DefaultSmsHelper.isDefaultSmsApp(applicationContext)) {
            return Result.success()
        }

        val app = applicationContext as SmartSmsApp
        val prefs = app.container.prefsRepository.prefsFlow.first()
        val config = RetentionConfig(
            otpRetentionHours = prefs.otpRetentionHours,
            promoRetentionDays = prefs.promoRetentionDays,
            spamRetentionDays = prefs.spamRetentionDays
        )

        app.container.smsRepository.runAutoCleanup(config)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "smart_sms_auto_cleanup"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<AutoCleanupWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
