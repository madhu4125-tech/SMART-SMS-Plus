package com.smartsmsplus.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayFormattersTest {
    @Test
    fun cleansIndianDltSenderHeaders() {
        assertEquals("HDFCBK", DisplayFormatters.cleanSenderDisplay("VK-HDFCBK-S"))
        assertEquals("SWIGGY", DisplayFormatters.cleanSenderDisplay("JD-SWIGGY-P"))
        assertEquals("AMAZON", DisplayFormatters.cleanSenderDisplay("AM-AMAZON"))
    }

    @Test
    fun normalizesPhoneNumbersToLastTenDigits() {
        assertEquals("9876543210", DisplayFormatters.normalizeSenderKey("+91 98765 43210"))
        assertEquals("9876543210", DisplayFormatters.normalizeSenderKey("9876543210"))
        assertEquals("HDFCBK", DisplayFormatters.normalizeSenderKey("vk-hdfcbk-t"))
    }

    @Test
    fun extractsMonogramInitialsSafely() {
        assertEquals("A", DisplayFormatters.monogramInitial("Ananya Sharma"))
        assertEquals("H", DisplayFormatters.monogramInitial("HDFCBK"))
        assertEquals("#", DisplayFormatters.monogramInitial("   "))
    }

    @Test
    fun inboxFiltersIncludeAllPlusSixCategories() {
        assertEquals(7, InboxFilter.entries.size)
        assertEquals(null, InboxFilter.ALL.category)
        assertEquals(6, Category.entries.size)
    }

    @Test
    fun extractsShortCarrierNames() {
        assertEquals("Jio", DisplayFormatters.shortCarrierLabel("Jio Postpaid", "SIM 1", 1))
        assertEquals("BSNL", DisplayFormatters.shortCarrierLabel("BSNL Mobile", "SIM 2", 2))
        assertEquals("Airtel", DisplayFormatters.shortCarrierLabel("IND-Airtel", "Airtel", 1))
        assertEquals("Jio", DisplayFormatters.shortCarrierLabel("No service", "Jio 4G", 1))
        assertEquals("SIM 2", DisplayFormatters.shortCarrierLabel("Emergency calls only", "", 2))
    }

    @Test
    fun disambiguatesDuplicateOperators() {
        val sims = listOf(
            SimInfo(subId = 1, slotIndex = 0, displayLabel = "Jio", carrierName = "Jio Postpaid"),
            SimInfo(subId = 2, slotIndex = 1, displayLabel = "Jio", carrierName = "Jio Prepaid")
        )
        val labeled = DisplayFormatters.disambiguateSimLabels(sims)
        assertEquals("Jio 1", labeled[0].displayLabel)
        assertEquals("Jio 2", labeled[1].displayLabel)

        val mixed = listOf(
            SimInfo(subId = 1, slotIndex = 0, displayLabel = "Jio", carrierName = "Jio Postpaid"),
            SimInfo(subId = 2, slotIndex = 1, displayLabel = "BSNL", carrierName = "BSNL Mobile")
        )
        val mixedLabeled = DisplayFormatters.disambiguateSimLabels(mixed)
        assertEquals("Jio", mixedLabeled[0].displayLabel)
        assertEquals("BSNL", mixedLabeled[1].displayLabel)
    }

    @Test
    fun formatsSmsDateAsDdMmYy() {
        val ist = java.time.ZoneId.of("Asia/Kolkata")
        val ts = java.time.LocalDateTime.of(2026, 12, 27, 14, 30)
            .atZone(ist).toInstant().toEpochMilli()
        assertEquals("27/12/26", DisplayFormatters.formatSmsDate(ts, ist))

        val earlier = java.time.LocalDateTime.of(2025, 1, 5, 9, 0)
            .atZone(ist).toInstant().toEpochMilli()
        assertEquals("05/01/25", DisplayFormatters.formatSmsDate(earlier, ist))
    }

    @Test
    fun formatsDialableNumbersWithCountryCodePlus() {
        assertEquals("+919037226098", DisplayFormatters.formatDialableNumber("919037226098"))
        assertEquals("+919037226098", DisplayFormatters.formatDialableNumber("+91 90372 26098"))
        assertEquals("+919037226098", DisplayFormatters.formatDialableNumber("91-90372-26098"))
        assertEquals("9037226098", DisplayFormatters.formatDialableNumber("9037226098"))
        assertEquals("09037226098", DisplayFormatters.formatDialableNumber("09037226098"))
        assertEquals("18001234567", DisplayFormatters.formatDialableNumber("1800-123-4567"))
        assertEquals("00919037226098", DisplayFormatters.formatDialableNumber("00919037226098"))
        assertEquals("+16505551234", DisplayFormatters.formatDialableNumber("+1 (650) 555-1234"))
        assertEquals("+914424567890", DisplayFormatters.formatDialableNumber("91 44 2456 7890"))
        assertEquals("910123456789", DisplayFormatters.formatDialableNumber("910123456789"))
        assertEquals("", DisplayFormatters.formatDialableNumber("   "))
    }
}
