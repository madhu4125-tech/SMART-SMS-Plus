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
    fun inboxFiltersIncludeAllPlusFiveCategories() {
        assertEquals(6, InboxFilter.entries.size)
        assertEquals(null, InboxFilter.ALL.category)
        assertEquals(5, Category.entries.size)
    }
}
