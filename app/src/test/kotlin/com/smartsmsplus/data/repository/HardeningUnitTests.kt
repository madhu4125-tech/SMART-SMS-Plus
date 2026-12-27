package com.smartsmsplus.data.repository

import com.smartsmsplus.data.backup.BackupSerializer
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.domain.categorizer.BlockedKeywordRule
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.sms.MultipartStatusTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardeningUnitTests {

    @Test
    fun multipartTrackerCatchesEarlyFailureAndAggregatesDelivery() {
        val failedId = 1001L
        MultipartStatusTracker.clear(failedId)
        assertEquals(DeliveryStatus.FAILED, MultipartStatusTracker.recordSent(failedId, 0, 3, ok = false))
        assertNull(MultipartStatusTracker.recordSent(failedId, 1, 3, ok = true))
        assertNull(MultipartStatusTracker.recordSent(failedId, 2, 3, ok = true))
        assertNull(MultipartStatusTracker.recordDelivered(failedId, 2, 3, ok = true))
        MultipartStatusTracker.clear(failedId)

        val okId = 1002L
        MultipartStatusTracker.clear(okId)
        assertNull(MultipartStatusTracker.recordSent(okId, 0, 2, ok = true))
        assertEquals(DeliveryStatus.SENT, MultipartStatusTracker.recordSent(okId, 1, 2, ok = true))
        assertNull(MultipartStatusTracker.recordDelivered(okId, 0, 2, ok = true))
        assertEquals(DeliveryStatus.DELIVERED, MultipartStatusTracker.recordDelivered(okId, 1, 2, ok = true))
    }

    @Test
    fun multipartTrackerIgnoresDelayedReceiptAfterRestart() {
        val restartedId = 1003L
        MultipartStatusTracker.clear(restartedId)
        assertNull(MultipartStatusTracker.recordDelivered(restartedId, 1, 2, ok = true))
    }

    @Test
    fun simManagerChoosesActiveSubIdWithSafeFallbacks() {
        assertEquals(
            2,
            SimManager.chooseActiveSubId(requestedSubId = 2, defaultSubId = 1, activeSubIds = listOf(1, 2))
        )
        assertEquals(
            1,
            SimManager.chooseActiveSubId(requestedSubId = 99, defaultSubId = 1, activeSubIds = listOf(1, 3))
        )
        assertEquals(
            3,
            SimManager.chooseActiveSubId(requestedSubId = 99, defaultSubId = 88, activeSubIds = listOf(3, 4))
        )
        assertNull(
            SimManager.chooseActiveSubId(requestedSubId = 1, defaultSubId = 1, activeSubIds = emptyList())
        )
    }

    @Test
    fun ruleEngineValidatesUnsafeAndOversizedRegexes() {
        assertTrue(RuleEngine.validateRegexPattern("casino\\s+bonus").isSuccess)
        assertTrue(RuleEngine.validateRegexPattern("").isFailure)
        assertTrue(RuleEngine.validateRegexPattern("[").isFailure)
        assertTrue(RuleEngine.validateRegexPattern("(a+)+$").isFailure)
        assertTrue(RuleEngine.validateRegexPattern("a".repeat(RuleEngine.MAX_REGEX_LENGTH + 1)).isFailure)

        val engine = RuleEngine()
        val result = engine.categorize(
            rawAddress = "AD-PROMO",
            body = "Claim your casino bonus now",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = listOf(BlockedKeywordRule("casino\\s+bonus", isRegex = true))
        )
        assertEquals(Category.SPAM, result.category)
    }

    @Test
    fun searchHelpersEscapeLikeWildcardsAndNormalizeFtsTokens() {
        assertEquals("""100\%\_test\\path""", SmsRepository.escapeLikePattern("""100%_test\path"""))
        assertEquals("hdfc* 2500*", SmsRepository.buildFtsQuery("  hdfc!  2500,  "))
        assertNull(SmsRepository.buildFtsQuery("!!! ---"))
    }

    @Test
    fun backupSerializerRejectsInvalidRegexAndReportsSkippedRows() {
        val json = """
            {
              "schema_version": 1,
              "exported_at": 1760000000000,
              "sender_rules": [
                {"normalized_sender": "HDFCBK", "category": "TRANSACTIONS", "updated_at": 100},
                {"normalized_sender": "", "category": "SPAM", "updated_at": 100}
              ],
              "blocked_keywords": [
                {"keyword": "lottery", "is_regex": false, "created_at": 100},
                {"keyword": "(a+)+", "is_regex": true, "created_at": 100},
                {"keyword": "[unclosed", "is_regex": true, "created_at": 100}
              ],
              "preferences": {"theme_mode": "DARK"}
            }
        """.trimIndent()

        val decoded = BackupSerializer.decode(json).getOrThrow()
        assertEquals(1, decoded.senderRules.size)
        assertEquals(1, decoded.blockedKeywords.size)
        assertEquals(3, decoded.skippedCount)
    }
}
