package com.smartsmsplus.domain.cleanup

import com.smartsmsplus.domain.model.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPolicyTest {
    private val now = 1_760_000_000_000L
    private val hourMs = 60L * 60L * 1000L
    private val dayMs = 24L * hourMs

    @Test
    fun returnsEmptyWhenAllRetentionsDisabled() {
        val targets = CleanupPolicy.evaluateTargets(RetentionConfig(), now)
        assertTrue(targets.isEmpty())
    }

    @Test
    fun computesExactCutoffsForEnabledCategories() {
        val config = RetentionConfig(
            otpRetentionHours = 24,
            promoRetentionDays = 30,
            spamRetentionDays = 7
        )
        val targets = CleanupPolicy.evaluateTargets(config, now).associateBy { it.category }

        assertEquals(3, targets.size)
        assertEquals(now - 24 * hourMs, targets[Category.OTP]?.cutoffTimestampMs)
        assertEquals(now - 30 * dayMs, targets[Category.PROMOTIONS]?.cutoffTimestampMs)
        assertEquals(now - 7 * dayMs, targets[Category.SPAM]?.cutoffTimestampMs)
    }

    @Test
    fun ignoresNegativeOrZeroRetentionValues() {
        val config = RetentionConfig(
            otpRetentionHours = -5,
            promoRetentionDays = 0,
            spamRetentionDays = 30
        )
        val targets = CleanupPolicy.evaluateTargets(config, now)
        assertEquals(1, targets.size)
        assertEquals(Category.SPAM, targets.first().category)
    }

    @Test
    fun formatsLabelsCleanly() {
        assertEquals("Never", CleanupPolicy.formatHoursLabel(0))
        assertEquals("24 hours", CleanupPolicy.formatHoursLabel(24))
        assertEquals("3 days", CleanupPolicy.formatHoursLabel(72))
        assertEquals("7 days", CleanupPolicy.formatHoursLabel(168))
        assertEquals("Never", CleanupPolicy.formatDaysLabel(0))
        assertEquals("90 days", CleanupPolicy.formatDaysLabel(90))
    }
}
