package com.smartsmsplus.domain.cleanup

import com.smartsmsplus.domain.model.Category

data class RetentionConfig(
    val otpRetentionHours: Int = 0,
    val promoRetentionDays: Int = 0,
    val spamRetentionDays: Int = 0
)

data class CleanupTarget(
    val category: Category,
    val cutoffTimestampMs: Long
)

/**
 * Computes permanent auto-cleanup cutoffs from user retention preferences.
 * A retention value <= 0 means cleanup is disabled for that category.
 */
object CleanupPolicy {
    private const val HOUR_MS = 60L * 60L * 1000L
    private const val DAY_MS = 24L * HOUR_MS

    val OTP_HOUR_OPTIONS = listOf(0, 24, 72, 168) // Off, 24h, 3d, 7d
    val PROMO_DAY_OPTIONS = listOf(0, 7, 30, 90)  // Off, 7d, 30d, 90d
    val SPAM_DAY_OPTIONS = listOf(0, 7, 30)       // Off, 7d, 30d

    fun evaluateTargets(config: RetentionConfig, nowMs: Long): List<CleanupTarget> = buildList {
        if (config.otpRetentionHours > 0) {
            add(CleanupTarget(Category.OTP, nowMs - config.otpRetentionHours * HOUR_MS))
        }
        if (config.promoRetentionDays > 0) {
            add(CleanupTarget(Category.PROMOTIONS, nowMs - config.promoRetentionDays * DAY_MS))
        }
        if (config.spamRetentionDays > 0) {
            add(CleanupTarget(Category.SPAM, nowMs - config.spamRetentionDays * DAY_MS))
        }
    }

    fun formatHoursLabel(hours: Int): String = when (hours) {
        0 -> "Never"
        24 -> "24 hours"
        72 -> "3 days"
        168 -> "7 days"
        else -> "$hours hours"
    }

    fun formatDaysLabel(days: Int): String = when (days) {
        0 -> "Never"
        else -> "$days days"
    }
}
