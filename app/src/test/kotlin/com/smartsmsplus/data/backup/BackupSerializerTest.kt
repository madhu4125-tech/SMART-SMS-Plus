package com.smartsmsplus.data.backup

import com.smartsmsplus.data.db.BlockedKeywordEntity
import com.smartsmsplus.data.db.ReminderEntity
import com.smartsmsplus.data.db.SenderRuleEntity
import com.smartsmsplus.data.prefs.UserPrefs
import com.smartsmsplus.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSerializerTest {
    @Test
    fun roundTripsRulesKeywordsAndPrefs() {
        val original = BackupPayload(
            schemaVersion = BackupSerializer.CURRENT_SCHEMA_VERSION,
            exportedAt = 1_760_000_000_000L,
            senderRules = listOf(
                SenderRuleEntity("HDFCBK", "TRANSACTIONS", 100L),
                SenderRuleEntity("9876543210", "PERSONAL", 200L)
            ),
            blockedKeywords = listOf(
                BlockedKeywordEntity(id = 1, keyword = "casino", isRegex = false, createdAt = 300L),
                BlockedKeywordEntity(id = 2, keyword = "win\\s+cash", isRegex = true, createdAt = 400L)
            ),
            prefs = UserPrefs(
                themeMode = ThemeMode.DARK,
                useDynamicColor = true,
                otpAutoCopy = true,
                otpRetentionHours = 24,
                promoRetentionDays = 30,
                spamRetentionDays = 7,
                mutedSenders = setOf("HDFCBK", "9876543210")
            ),
            reminders = listOf(
                ReminderEntity(
                    id = 7,
                    type = "TRAIN",
                    status = "ACTIVE",
                    title = "Train 12727",
                    details = "PNR: 4521893041",
                    referenceId = "4521893041",
                    location = "Secunderabad",
                    eventTimeMillis = 1_798_545_300_000L,
                    remindAtMillis = 1_798_534_500_000L,
                    leadMinutes = 180,
                    isManual = false,
                    createdAt = 500L
                )
            )
        )

        val json = BackupSerializer.encode(original)
        val decoded = BackupSerializer.decode(json).getOrThrow()

        assertEquals(2, decoded.senderRules.size)
        assertEquals("HDFCBK", decoded.senderRules[0].normalizedSender)
        assertEquals("TRANSACTIONS", decoded.senderRules[0].category)
        assertEquals(2, decoded.blockedKeywords.size)
        assertTrue(decoded.blockedKeywords[1].isRegex)
        assertEquals(ThemeMode.DARK, decoded.prefs.themeMode)
        assertTrue(decoded.prefs.useDynamicColor)
        assertTrue(decoded.prefs.otpAutoCopy)
        assertEquals(24, decoded.prefs.otpRetentionHours)
        assertEquals(30, decoded.prefs.promoRetentionDays)
        assertEquals(7, decoded.prefs.spamRetentionDays)
        assertEquals(setOf("HDFCBK", "9876543210"), decoded.prefs.mutedSenders)
        assertEquals(1, decoded.reminders.size)
        assertEquals("Train 12727", decoded.reminders[0].title)
        assertEquals("4521893041", decoded.reminders[0].referenceId)
    }

    @Test
    fun rejectsUnsupportedSchemaVersion() {
        val bad = """{"schema_version": 99}"""
        assertTrue(BackupSerializer.decode(bad).isFailure)
    }
}
