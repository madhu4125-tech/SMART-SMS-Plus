package com.smartsmsplus.notification

import com.smartsmsplus.domain.model.Category
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsNotifierPrivacyTest {

    @Test
    fun redactsSensitiveCategoriesAndAnyMessageWithOtpCode() {
        assertTrue(SmsNotifier.shouldRedactOnLockScreen(Category.OTP, null))
        assertTrue(SmsNotifier.shouldRedactOnLockScreen(Category.TRANSACTIONS, null))
        assertTrue(SmsNotifier.shouldRedactOnLockScreen(Category.PERSONAL, null))
        // Utility/delivery/rail/promo messages carrying an extracted OTP must still be redacted.
        assertTrue(SmsNotifier.shouldRedactOnLockScreen(Category.OTHERS, "482910"))
        assertTrue(SmsNotifier.shouldRedactOnLockScreen(Category.PROMOTIONS, "1234"))
        assertTrue(SmsNotifier.shouldRedactOnLockScreen(Category.SPAM, "987654"))
    }

    @Test
    fun leavesNonSensitiveCategoriesWithoutOtpUnredacted() {
        assertFalse(SmsNotifier.shouldRedactOnLockScreen(Category.OTHERS, null))
        assertFalse(SmsNotifier.shouldRedactOnLockScreen(Category.OTHERS, "   "))
        assertFalse(SmsNotifier.shouldRedactOnLockScreen(Category.PROMOTIONS, null))
        assertFalse(SmsNotifier.shouldRedactOnLockScreen(Category.SPAM, null))
    }
}
