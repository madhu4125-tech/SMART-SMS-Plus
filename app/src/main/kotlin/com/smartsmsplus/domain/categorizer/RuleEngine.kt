package com.smartsmsplus.domain.categorizer

import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters

data class CategorizationResult(
    val category: Category,
    val otpCode: String?,
    val matchReason: String
)

data class BlockedKeywordRule(
    val keyword: String,
    val isRegex: Boolean = false
)

enum class DltSuffixHint(val suffix: String, val category: Category, val label: String) {
    PROMOTIONAL("P", Category.PROMOTIONS, "Promotional"),
    TRANSACTIONAL("T", Category.TRANSACTIONS, "Transactional"),
    SERVICE("S", Category.OTHERS, "Service"),
    GOVERNMENT("G", Category.OTHERS, "Government");

    companion object {
        private val suffixRegex = Regex("^[A-Za-z]{2}-[A-Za-z0-9]+-([PTSGptsg])$")

        fun parse(rawAddress: String): DltSuffixHint? {
            val match = suffixRegex.matchEntire(rawAddress.trim()) ?: return null
            val letter = match.groupValues[1].uppercase()
            return entries.firstOrNull { it.suffix == letter }
        }
    }
}

/**
 * Deterministic, transparent hybrid categorization engine:
 * 1. Manual sender override (unconditional)
 * 2. Blocked keyword match (with OTP/Transaction safety lift)
 * 3. OTP rule match (+ code extraction)
 * 4. Transaction rule match (with OTP & pre-approved loan promo guards)
 * 5. Saved contact / numeric phone number -> Personal (unless strong promo cues)
 * 6. Promotional keywords -> Promotions
 * 7. Service / utility / booking updates (non-numeric senders) -> Transactions
 * 8. India DLT suffix hint (-P -> Promotions, -T/-S/-G -> Transactions)
 * 9. Fallback: alphanumeric -> Promotions (never Personal for non-human senders)
 */
class RuleEngine {

    private val transactionVerbRegex = Regex(
        """\b(?:debited|credited|spent|paid|received|withdrawn|deposited|transferred|sent|charged|purchase|txn|transaction|upi|neft|imps|rtgs|atm|autopay|mandate|a/c|acct|account)\b""",
        RegexOption.IGNORE_CASE
    )

    private val currencyAmountRegex = Regex(
        """(?:₹|\bINR\b|\bRs\.?|\bUSD\b|\$|\bEUR\b|€)\s*[\d,]+(?:\.\d{1,2})?|[\d,]+(?:\.\d{1,2})?\s*(?:\bINR\b|\bRs\.?)""",
        RegexOption.IGNORE_CASE
    )

    private val transactionPromoGuardRegex = Regex(
        """\b(?:pre[\s-]?approved|instant\s+loan|apply\s+now|eligible\s+for|get\s+a\s+loan|personal\s+loan\s+of|credit\s+card\s+limit\s+offer|zero\s+processing\s+fee|hurry|limited\s+time\s+offer|t&c\s+apply|cashback\s+up\s+to|win\s+up\s+to)\b""",
        RegexOption.IGNORE_CASE
    )

    private val strongPromoRegex = Regex(
        """(?:\b\d{1,2}%\s*off\b|\bflat\s+(?:rs\.?|inr|₹)?\s*\d+|\bcashback\b|\bsale\b|\bdiscount\b|\bbogo\b|\bcoupon\b|\bpromo\s*code\b|\buse\s+code\b|\bshop\s+now\b|\border\s+now\b|\bbook\s+now\b|\blimited\s+time\b|\bunsubscribe\b|\bopt\s*out\b|\bt&c\b|\bexclusive\s+offer\b|\bfree\s+delivery\b)""",
        RegexOption.IGNORE_CASE
    )

    private val serviceUtilityRegex = Regex(
        """\b(?:irctc|pnr|train|coach|berth|flight|boarding|ticket|booking|booked|refill|cylinder|lpg|hp\s*gas|hpcl|indane|bharat\s*gas|electricity|power\s+supply|outage|scheduled\s+maintenance|meter\s+reading|consumer\s*(?:no|number|id)|service\s*(?:no|number|id)|bill\s+(?:is\s+)?(?:generated|due|paid)|due\s+date|recharge|plan\s+validity|dispatched|shipped|out\s+for\s+delivery|delivered|tracking\s*(?:id|no|number)|awb|statement\s+is\s+ready)\b""",
        RegexOption.IGNORE_CASE
    )

    fun categorize(
        rawAddress: String,
        body: String,
        isSavedContact: Boolean,
        manualOverrides: Map<String, Category>,
        blockedKeywords: List<BlockedKeywordRule>
    ): CategorizationResult {
        val normalizedSender = DisplayFormatters.normalizeSenderKey(rawAddress)
        val otpCode = OtpExtractor.extract(body)
        val isRealTransaction = matchesTransaction(body, otpCode != null)

        // 1. Manual sender override always wins unconditionally.
        manualOverrides[normalizedSender]?.let { overrideCategory ->
            return CategorizationResult(
                category = overrideCategory,
                otpCode = otpCode,
                matchReason = "Matched: Manual rule ($normalizedSender → ${overrideCategory.displayName})"
            )
        }

        // 2. Blocked keywords — with safety lift for genuine OTPs or transactions.
        val blockedMatch = findBlockedMatch(rawAddress, body, blockedKeywords)
        if (blockedMatch != null) {
            if (otpCode != null) {
                return CategorizationResult(
                    category = Category.OTP,
                    otpCode = otpCode,
                    matchReason = "Matched: OTP safety lift (overrode blocked keyword)"
                )
            }
            if (isRealTransaction) {
                return CategorizationResult(
                    category = Category.TRANSACTIONS,
                    otpCode = null,
                    matchReason = "Matched: Transaction safety lift (overrode blocked keyword)"
                )
            }
            return CategorizationResult(
                category = Category.SPAM,
                otpCode = null,
                matchReason = "Matched: Blocked keyword ($blockedMatch)"
            )
        }

        // 3. OTP rule match.
        if (otpCode != null) {
            return CategorizationResult(
                category = Category.OTP,
                otpCode = otpCode,
                matchReason = "Matched: OTP rule"
            )
        }

        // 4. Transaction rule match.
        if (isRealTransaction) {
            return CategorizationResult(
                category = Category.TRANSACTIONS,
                otpCode = null,
                matchReason = "Matched: Transaction rule"
            )
        }

        val isNumeric = looksNumericAddress(rawAddress)
        val hasPromoCues = strongPromoRegex.containsMatchIn(body)

        // 5. Known contact or standard numeric sender (Personal is strictly for people).
        if (isSavedContact) {
            return if (hasPromoCues) {
                CategorizationResult(
                    category = Category.PROMOTIONS,
                    otpCode = null,
                    matchReason = "Matched: Promotional keywords"
                )
            } else {
                CategorizationResult(
                    category = Category.PERSONAL,
                    otpCode = null,
                    matchReason = "Matched: Saved contact"
                )
            }
        }

        if (isNumeric) {
            return if (hasPromoCues) {
                CategorizationResult(
                    category = Category.PROMOTIONS,
                    otpCode = null,
                    matchReason = "Matched: Promotional keywords"
                )
            } else {
                CategorizationResult(
                    category = Category.PERSONAL,
                    otpCode = null,
                    matchReason = "Matched: Phone number sender"
                )
            }
        }

        // 6. Strong promotional keywords from non-numeric senders.
        if (hasPromoCues) {
            return CategorizationResult(
                category = Category.PROMOTIONS,
                otpCode = null,
                matchReason = "Matched: Promotional keywords"
            )
        }

        // 7. Utility, gas, power, rail/IRCTC, courier & service updates from non-numeric senders.
        if (serviceUtilityRegex.containsMatchIn(body) || serviceUtilityRegex.containsMatchIn(normalizedSender)) {
            return CategorizationResult(
                category = Category.OTHERS,
                otpCode = null,
                matchReason = "Matched: Service / utility update"
            )
        }

        // 8. India DLT suffix hint tie-breaker (-P -> Promotions, -T -> Transactions, -S/-G -> Others).
        DltSuffixHint.parse(rawAddress)?.let { hint ->
            return CategorizationResult(
                category = hint.category,
                otpCode = null,
                matchReason = "Matched: DLT suffix (-${hint.suffix} ${hint.label})"
            )
        }

        // 9. Safe fallback: non-human alphanumeric headers never land in Personal.
        return CategorizationResult(
            category = Category.PROMOTIONS,
            otpCode = null,
            matchReason = "Fallback: Alphanumeric sender"
        )
    }

    private fun matchesTransaction(body: String, hasOtp: Boolean): Boolean {
        if (hasOtp) return false
        if (transactionPromoGuardRegex.containsMatchIn(body)) return false
        return transactionVerbRegex.containsMatchIn(body) && currencyAmountRegex.containsMatchIn(body)
    }

    private fun findBlockedMatch(
        rawAddress: String,
        body: String,
        blockedKeywords: List<BlockedKeywordRule>
    ): String? {
        val totalDeadline = System.nanoTime() + TOTAL_REGEX_BUDGET_NANOS
        for (rule in blockedKeywords) {
            val pattern = rule.keyword.trim()
            if (pattern.isEmpty()) continue
            val matched = if (rule.isRegex) {
                System.nanoTime() <= totalDeadline &&
                    matchesRegexSafely(pattern, body, rawAddress, totalDeadline)
            } else {
                body.contains(pattern, ignoreCase = true) ||
                    rawAddress.contains(pattern, ignoreCase = true)
            }
            if (matched) return pattern
        }
        return null
    }

    private fun matchesRegexSafely(
        pattern: String,
        body: String,
        rawAddress: String,
        totalDeadline: Long
    ): Boolean {
        val compiled = getOrCompilePattern(pattern) ?: return false
        val deadline = minOf(System.nanoTime() + REGEX_TIMEOUT_NANOS, totalDeadline)
        return try {
            compiled.matcher(DeadlineCharSequence(body, deadline)).find() ||
                compiled.matcher(DeadlineCharSequence(rawAddress, deadline)).find()
        } catch (_: RegexTimeoutException) {
            false
        } catch (_: StackOverflowError) {
            false
        }
    }

    private fun getOrCompilePattern(pattern: String): java.util.regex.Pattern? {
        synchronized(patternCache) {
            patternCache[pattern]?.let { return it }
        }
        val compiled = validateRegexPattern(pattern).getOrNull() ?: return null
        synchronized(patternCache) {
            patternCache[pattern] = compiled
        }
        return compiled
    }

    private val patternCache = object : LinkedHashMap<String, java.util.regex.Pattern>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, java.util.regex.Pattern>?): Boolean =
            size > MAX_CACHED_PATTERNS
    }

    private class RegexTimeoutException : RuntimeException()

    private class DeadlineCharSequence(
        private val delegate: CharSequence,
        private val deadlineNanos: Long
    ) : CharSequence {
        private var checks = 0

        override val length: Int get() = delegate.length

        override fun get(index: Int): Char {
            if ((checks++ and 0xFF) == 0 && System.nanoTime() > deadlineNanos) {
                throw RegexTimeoutException()
            }
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            DeadlineCharSequence(delegate.subSequence(startIndex, endIndex), deadlineNanos)
    }

    companion object {
        const val MAX_REGEX_LENGTH = 120
        const val MAX_CACHED_PATTERNS = 128
        private const val REGEX_TIMEOUT_NANOS = 50_000_000L // 50 ms per rule check
        private const val TOTAL_REGEX_BUDGET_NANOS = 150_000_000L // 150 ms total per message

        // Reject classic nested quantifier shapes and backreferences that cause exponential backtracking (ReDoS).
        private val nestedQuantifierRegex = Regex("""\([^)]*[+*][^)]*\)\s*[+*?]|\([^)]*\|[^)]*\)\s*[+*]""")
        private val backreferenceRegex = Regex("""\\[1-9]""")

        fun validateRegexPattern(rawPattern: String): Result<java.util.regex.Pattern> {
            val pattern = rawPattern.trim()
            if (pattern.isEmpty()) {
                return Result.failure(IllegalArgumentException("Pattern cannot be empty"))
            }
            if (pattern.length > MAX_REGEX_LENGTH) {
                return Result.failure(
                    IllegalArgumentException("Regex pattern is too long (max $MAX_REGEX_LENGTH characters)")
                )
            }
            if (nestedQuantifierRegex.containsMatchIn(pattern) || backreferenceRegex.containsMatchIn(pattern)) {
                return Result.failure(
                    IllegalArgumentException("Unsafe nested quantifier or backreference in regex pattern")
                )
            }
            return runCatching {
                java.util.regex.Pattern.compile(pattern, java.util.regex.Pattern.CASE_INSENSITIVE)
            }
        }

        fun looksNumericAddress(rawAddress: String): Boolean {
            val trimmed = rawAddress.trim()
            val digits = trimmed.count { it.isDigit() }
            return digits >= 7 && trimmed.all { it.isDigit() || it in "+- ()" }
        }
    }
}
