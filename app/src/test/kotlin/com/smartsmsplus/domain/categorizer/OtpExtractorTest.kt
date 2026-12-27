package com.smartsmsplus.domain.categorizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {
    @Test
    fun extractsStandardOtpFormats() {
        assertEquals("482913", OtpExtractor.extract("482913 is your OTP for login. Do not share."))
        assertEquals("1234", OtpExtractor.extract("Your verification code: 1234"))
        assertEquals("654321", OtpExtractor.extract("OTP for transaction of Rs. 2,500.00 on card XX1122 is 654321."))
        assertEquals("908172", OtpExtractor.extract("Your one-time password is 908172."))
    }

    @Test
    fun extractsGroupedCodes() {
        assertEquals("123456", OtpExtractor.extract("Your login code is 123-456. Valid for 5 min."))
        assertEquals("654321", OtpExtractor.extract("Your verification code: 654 321"))
    }

    @Test
    fun ignoresCurrencyAmountsAndPromoCodes() {
        assertNull(OtpExtractor.extract("Flat 50% off! Use code SAVE2026 on your order."))
        assertNull(OtpExtractor.extract("OTP offer! Cashback offer with promo code 123456 today."))
        assertNull(OtpExtractor.extract("Rs. 2,500.00 debited from your A/c XX1234 on 27-12-2026."))
    }

    @Test
    fun ignoresStandaloneYearsOrBlankText() {
        assertNull(OtpExtractor.extract(""))
        assertNull(OtpExtractor.extract("   "))
        assertNull(OtpExtractor.extract("Welcome to our annual report 2026!"))
    }
}
