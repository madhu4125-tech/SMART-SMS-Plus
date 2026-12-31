package com.smartsmsplus.domain.categorizer

import com.smartsmsplus.domain.model.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {
    private val engine = RuleEngine()

    @Test
    fun extractsStandardAndBeforeKeywordOtps() {
        val r1 = engine.categorize(
            rawAddress = "VK-AMAZON-S",
            body = "Your Amazon verification code is 482913. Do not share this code. Valid for 10 mins.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTP, r1.category)
        assertEquals("482913", r1.otpCode)
        assertTrue(r1.matchReason.contains("OTP"))

        val r2 = engine.categorize(
            rawAddress = "AD-HDFCBK-T",
            body = "7391 is your OTP for netbanking login at HDFC Bank.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTP, r2.category)
        assertEquals("7391", r2.otpCode)

        val r3 = engine.categorize(
            rawAddress = "JM-GOOGLE-S",
            body = "G-123456 is your Google verification code: 123-456",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTP, r3.category)
        assertEquals("123456", r3.otpCode)
    }

    @Test
    fun ignoresPromoCouponCodes() {
        val result = engine.categorize(
            rawAddress = "JD-SWIGGY-P",
            body = "Flat 50% off! Use code 5050 for your next order. T&C apply.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.PROMOTIONS, result.category)
        assertNull(result.otpCode)
    }

    @Test
    fun detectsTransactionsAndGuardsAgainstLoanOffersAndOtps() {
        val debit = engine.categorize(
            rawAddress = "VK-HDFCBK-T",
            body = "Rs. 1,450.00 debited from a/c XX4821 on 27-12-26 via UPI. Bal: Rs. 24,500.00",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.TRANSACTIONS, debit.category)
        assertNull(debit.otpCode)

        val credit = engine.categorize(
            rawAddress = "AD-ICICIB-S",
            body = "Your account XX9012 is credited with INR 25,000.00 via NEFT.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.TRANSACTIONS, credit.category)

        val loanOffer = engine.categorize(
            rawAddress = "JM-BAJAJF-P",
            body = "Pre-approved instant loan of Rs. 5,00,000 credited in 5 mins! Apply now.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.PROMOTIONS, loanOffer.category)

        val otpForPayment = engine.categorize(
            rawAddress = "VK-HDFCBK-T",
            body = "OTP for transaction of Rs. 2,500.00 on card XX1122 is 654321. Do not share.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTP, otpForPayment.category)
        assertEquals("654321", otpForPayment.otpCode)
    }

    @Test
    fun respectsBlockedKeywordsAndAppliesSafetyLift() {
        val blockedRules = listOf(
            BlockedKeywordRule("casino"),
            BlockedKeywordRule("alert"),
            BlockedKeywordRule("[invalid-regex", isRegex = true)
        )

        val spam = engine.categorize(
            rawAddress = "AD-WINPRZ-P",
            body = "Claim your casino bonus now!",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = blockedRules
        )
        assertEquals(Category.SPAM, spam.category)
        assertTrue(spam.matchReason.contains("Blocked keyword"))

        val liftedTxn = engine.categorize(
            rawAddress = "VK-HDFCBK-T",
            body = "Alert: INR 999.00 debited from your a/c XX4821.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = blockedRules
        )
        assertEquals(Category.TRANSACTIONS, liftedTxn.category)
        assertTrue(liftedTxn.matchReason.contains("safety lift"))

        val liftedOtp = engine.categorize(
            rawAddress = "VK-SBIINB-S",
            body = "Alert: Your OTP is 998877 for login.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = blockedRules
        )
        assertEquals(Category.OTP, liftedOtp.category)
        assertEquals("998877", liftedOtp.otpCode)
    }

    @Test
    fun manualOverrideIsUnconditional() {
        val overrides = mapOf("HDFCBK" to Category.SPAM)
        val result = engine.categorize(
            rawAddress = "VK-HDFCBK-T",
            body = "OTP is 123456 for your card payment.",
            isSavedContact = false,
            manualOverrides = overrides,
            blockedKeywords = emptyList()
        )
        assertEquals(Category.SPAM, result.category)
        assertTrue(result.matchReason.contains("Manual rule"))
    }

    @Test
    fun usesDltSuffixHintsWhenContentIsAmbiguous() {
        val promo = engine.categorize(
            rawAddress = "JD-MYSHOP-P",
            body = "Check out our new winter collection in stores.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.PROMOTIONS, promo.category)
        assertTrue(promo.matchReason.contains("-P"))

        val txn = engine.categorize(
            rawAddress = "VK-AXISBK-T",
            body = "Your latest summary has been uploaded.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.TRANSACTIONS, txn.category)
        assertTrue(txn.matchReason.contains("-T"))

        val govt = engine.categorize(
            rawAddress = "AD-DIGILK-G",
            body = "Your document verification update is available.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTHERS, govt.category)
        assertTrue(govt.matchReason.contains("-G"))

        val service = engine.categorize(
            rawAddress = "VK-SOMECO-S",
            body = "Your service request has been updated.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTHERS, service.category)
        assertTrue(service.matchReason.contains("-S"))
    }

    @Test
    fun classifiesUtilitiesIrctcAndHpGasUnderOthersNotPersonalOrTransactions() {
        val powerBill = engine.categorize(
            rawAddress = "VK-BESCOM-S",
            body = "Dear Consumer, scheduled power supply maintenance in your area tomorrow 10 AM to 2 PM.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTHERS, powerBill.category)

        val irctc = engine.categorize(
            rawAddress = "AD-IRCTCI",
            body = "PNR 4512345678 Train 12627 DOJ 28-12-26 Confirmed Coach B2 Berth 34.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTHERS, irctc.category)

        val hpGas = engine.categorize(
            rawAddress = "VM-HPGASL",
            body = "Your HP Gas LPG refill booking is registered. Cylinder will be delivered shortly.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.OTHERS, hpGas.category)

        val unknownAlpha = engine.categorize(
            rawAddress = "VK-UNKNOWN",
            body = "Hello from our team with an update.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.PROMOTIONS, unknownAlpha.category)
    }

    @Test
    fun classifiesSavedContactsAndNumericSendersAsPersonal() {
        val contact = engine.categorize(
            rawAddress = "+91 98765 43210",
            body = "Are we still on for dinner at 8?",
            isSavedContact = true,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.PERSONAL, contact.category)
        assertTrue(contact.matchReason.contains("Saved contact"))

        val unknownNumber = engine.categorize(
            rawAddress = "9123456789",
            body = "Reached home safely.",
            isSavedContact = false,
            manualOverrides = emptyMap(),
            blockedKeywords = emptyList()
        )
        assertEquals(Category.PERSONAL, unknownNumber.category)
    }

    @Test
    fun rejectsUnsafeBackreferenceRegexPatterns() {
        assertTrue(RuleEngine.validateRegexPattern("""(\w+)\1+""").isFailure)
        assertTrue(RuleEngine.validateRegexPattern("""(a+)\1""").isFailure)
        assertTrue(RuleEngine.validateRegexPattern("""free\s+offer""").isSuccess)
    }
}
