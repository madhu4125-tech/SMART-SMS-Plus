package com.smartsmsplus.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ContactSuggestionTest {

    @Test
    fun deduplicatesSyncedNumbersAndPrefersLabeledEntry() {
        val raw = listOf(
            ContactSuggestion(name = "Home", number = "9876543210", label = null),
            ContactSuggestion(name = "Home", number = "+91 98765 43210", label = "Mobile"),
            ContactSuggestion(name = "home", number = "+919876543210", label = null),
            ContactSuggestion(name = "Home", number = "+91 98765 00000", label = "Home")
        )

        val result = ContactSuggestionHelper.dedupeAndRank(raw, query = "home")

        assertEquals(2, result.size)
        assertEquals("Home", result[0].name)
        assertEquals("Home", result[0].label)
        assertEquals("+91 98765 00000", result[0].number)
        assertEquals("Mobile", result[1].label)
        assertEquals("+91 98765 43210", result[1].number)
    }

    @Test
    fun ranksExactThenPrefixThenWordPrefixThenSubstring() {
        val raw = listOf(
            ContactSuggestion(name = "Myhome Builder", number = "9000000004"),
            ContactSuggestion(name = "Dad Home", number = "9000000003"),
            ContactSuggestion(name = "Home Office", number = "9000000002"),
            ContactSuggestion(name = "Home", number = "9000000001")
        )

        val result = ContactSuggestionHelper.dedupeAndRank(raw, query = "home")

        assertEquals(
            listOf("Home", "Home Office", "Dad Home", "Myhome Builder"),
            result.map { it.name }
        )
    }

    @Test
    fun skipsBlankNumbersAndEnforcesLimit() {
        val raw = listOf(
            ContactSuggestion(name = "Empty", number = "   "),
            ContactSuggestion(name = "Home 1", number = "9000000001"),
            ContactSuggestion(name = "Home 2", number = "9000000002"),
            ContactSuggestion(name = "Home 3", number = "9000000003")
        )

        val result = ContactSuggestionHelper.dedupeAndRank(raw, query = "home", limit = 2)

        assertEquals(listOf("Home 1", "Home 2"), result.map { it.name })
    }

    @Test
    fun ranksPhoneTypeLabelMatchAheadOfNumberFallback() {
        val raw = listOf(
            ContactSuggestion(name = "Rahul", number = "9876543210", label = "Mobile"),
            ContactSuggestion(name = "Mom", number = "9876500001", label = "Home"),
            ContactSuggestion(name = "Home", number = "9876500002", label = "Mobile")
        )

        val result = ContactSuggestionHelper.dedupeAndRank(raw, query = "home")

        assertEquals(listOf("Home", "Mom", "Rahul"), result.map { it.name })
    }

    @Test
    fun formatsSmsSegmentLabelsForSingleAndMultipartMessages() {
        val single = SmsSegmentHelper.fromCalculateLength(
            msgCount = 1,
            codeUnitCount = 142,
            codeUnitsRemaining = 18
        )
        assertEquals("142/160 · 1 SMS", single.label)

        val multi = SmsSegmentHelper.fromCalculateLength(
            msgCount = 2,
            codeUnitCount = 170,
            codeUnitsRemaining = 136
        )
        assertEquals("170/306 · 2 SMS", multi.label)

        val unicode = SmsSegmentHelper.estimateFallback("नमस्ते 🙏")
        assertEquals(1, unicode.count)
        assertEquals(70, unicode.used + unicode.remaining)
    }
}
