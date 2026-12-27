package com.smartsmsplus.domain.categorizer

/**
 * Extracts one-time verification codes (4–8 digits) while avoiding promo coupon codes,
 * currency amounts, account suffixes, and standalone years.
 */
object OtpExtractor {
    private val otpCueRegex = Regex(
        """\b(?:otp|one[\s-]?time[\s-]?(?:password|passcode|pin|code)|verification\s+code|security\s+code|auth(?:entication)?\s+code|login\s+code|passcode|secret\s+code|2fa\s+code|mpin\s+otp)\b""",
        RegexOption.IGNORE_CASE
    )

    private val promoCodeGuardRegex = Regex(
        """\b(?:use\s+code|promo\s*code|coupon\s*code|voucher|referral\s+code|discount\s+code|apply\s+code|flat\s+\d+%?\s*off|cashback\s+offer)\b""",
        RegexOption.IGNORE_CASE
    )

    // Avoid matching currency decimals (e.g. 2,500.00) while still allowing sentence-ending periods ("482913.").
    private val codeToken = """(?<![\d.,₹$])(\d{4,8})(?![\d]|(?:\.\d)|(?:,\d))"""

    // Code close after an OTP keyword (e.g. "OTP is 482913.", "verification code: 123456")
    private val codeAfterKeywordRegex = Regex(
        """\b(?:otp|one[\s-]?time[\s-]?(?:password|passcode|pin|code)|verification\s+code|security\s+code|auth(?:entication)?\s+code|login\s+code|passcode|secret\s+code|2fa\s+code)\b[^\d\n]{0,28}$codeToken""",
        RegexOption.IGNORE_CASE
    )

    // Code right before an OTP keyword (e.g. "482913 is your OTP for login")
    private val codeBeforeKeywordRegex = Regex(
        """$codeToken[^\d\n]{0,24}\bis\s+(?:your|the)\s+(?:otp|one[\s-]?time[\s-]?(?:password|passcode|pin|code)|verification\s+code|security\s+code|login\s+code|passcode)\b""",
        RegexOption.IGNORE_CASE
    )

    // Handles longer phrasing like "OTP for transaction of Rs. 2,500.00 on card XX1122 is 654321."
    private val codeAfterIsRegex = Regex(
        """\b(?:is|:)\s*$codeToken""",
        RegexOption.IGNORE_CASE
    )

    // Hyphenated/spaced 6-digit codes (e.g. "123-456" or "123 456")
    private val groupedCodeRegex = Regex(
        """\b(?:otp|verification\s+code|login\s+code|security\s+code|passcode)\b[^\d\n]{0,20}(\d{3})[\s-](\d{3})\b""",
        RegexOption.IGNORE_CASE
    )

    fun extract(body: String): String? {
        if (body.isBlank()) return null
        if (!otpCueRegex.containsMatchIn(body)) return null
        if (promoCodeGuardRegex.containsMatchIn(body)) return null

        groupedCodeRegex.find(body)?.let { match ->
            return match.groupValues[1] + match.groupValues[2]
        }

        codeBeforeKeywordRegex.find(body)?.let { match ->
            return match.groupValues[1]
        }

        codeAfterKeywordRegex.find(body)?.let { match ->
            return match.groupValues[1]
        }

        codeAfterIsRegex.findAll(body).firstOrNull()?.let { match ->
            return match.groupValues[1]
        }

        return null
    }
}
