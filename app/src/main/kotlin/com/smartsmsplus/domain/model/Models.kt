package com.smartsmsplus.domain.model

data class SimInfo(
    val subId: Int,
    val slotIndex: Int,
    val displayLabel: String,
    val carrierName: String
)

data class ThreadSummary(
    val threadId: Long,
    val rawAddress: String,
    val normalizedSender: String,
    val displayName: String,
    val category: Category,
    val snippet: String,
    val lastMessageAt: Long,
    val unreadCount: Int,
    val isPinned: Boolean,
    val preferredSubId: Int,
    val lastOtpCode: String? = null
)

data class SmsMessage(
    val smsId: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val direction: SmsDirection,
    val status: DeliveryStatus,
    val isRead: Boolean,
    val isStarred: Boolean,
    val subId: Int,
    val category: Category,
    val otpCode: String?,
    val matchReason: String,
    val displayName: String? = null
)

data class SyncState(
    val isSyncing: Boolean = false,
    val importedCount: Int = 0,
    val totalCount: Int = 0
)

object DisplayFormatters {
    private val dltPrefixSuffix = Regex("^[A-Za-z]{2}-([A-Za-z0-9]+)(?:-[A-Za-z])?$")

    /**
     * Produces a clean display label from raw sender addresses (e.g. VK-HDFCBK-S -> HDFCBK).
     * Numeric phone numbers are returned as-is unless resolved via Contacts.
     */
    fun cleanSenderDisplay(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return "Unknown"
        val match = dltPrefixSuffix.matchEntire(trimmed)
        return match?.groupValues?.get(1)?.uppercase() ?: trimmed
    }

    /**
     * Returns a normalized sender key for rule matching (preserves thread_id separately).
     */
    fun normalizeSenderKey(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        val match = dltPrefixSuffix.matchEntire(trimmed)
        if (match != null) return match.groupValues[1].uppercase()

        val digits = trimmed.filter { it.isDigit() }
        return if (digits.length >= 10 && trimmed.all { it.isDigit() || it in "+- ()" }) {
            digits.takeLast(10)
        } else {
            trimmed.uppercase()
        }
    }

    /**
     * Normalizes a phone address for `tel:` URIs: keeps an existing leading `+`, strips
     * formatting characters, and adds `+` for 12-digit `91XXXXXXXXXX` numbers delivered
     * without a leading plus sign by the SMS provider.
     */
    fun formatDialableNumber(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return ""
        val hasLeadingPlus = trimmed.startsWith('+')
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        return when {
            hasLeadingPlus -> "+$digits"
            digits.length == 12 && digits.startsWith("91") && digits[2] != '0' -> "+$digits"
            else -> digits
        }
    }

    fun monogramInitial(displayName: String): String {
        val candidate = displayName.trim().firstOrNull { it.isLetterOrDigit() }
        return candidate?.uppercaseChar()?.toString() ?: "#"
    }

    private val unusableCarrierKeywords = listOf(
        "no service",
        "emergency",
        "searching",
        "unknown"
    )

    /**
     * Extracts the short first operator name for SIM badges
     * (e.g. "Jio Postpaid" -> "Jio", "BSNL Mobile" -> "BSNL", "IND-Airtel" -> "Airtel").
     */
    fun shortCarrierLabel(
        carrierName: String?,
        displayName: String?,
        slotNumber: Int
    ): String {
        val raw = listOfNotNull(carrierName, displayName)
            .map { it.trim() }
            .firstOrNull { candidate ->
                candidate.isNotEmpty() &&
                    unusableCarrierKeywords.none { candidate.contains(it, ignoreCase = true) }
            } ?: return "SIM $slotNumber"

        val withoutCountryPrefix = if (raw.startsWith("IND-", ignoreCase = true) ||
            raw.startsWith("IN-", ignoreCase = true)
        ) {
            raw.substringAfter('-')
        } else {
            raw
        }

        val firstWord = withoutCountryPrefix
            .trim()
            .split(Regex("\\s+"))
            .firstOrNull { it.isNotBlank() }
            ?.trim(',', ';', ':', '.')

        return firstWord?.takeIf { it.isNotEmpty() } ?: "SIM $slotNumber"
    }

    /**
     * If two active SIMs share the same short operator name (e.g. dual Jio),
     * appends the slot number ("Jio 1", "Jio 2") so the user can tell them apart.
     */
    fun disambiguateSimLabels(sims: List<SimInfo>): List<SimInfo> {
        val counts = sims.groupingBy { it.displayLabel.lowercase() }.eachCount()
        return sims.map { sim ->
            val duplicate = (counts[sim.displayLabel.lowercase()] ?: 0) > 1
            if (duplicate && !sim.displayLabel.startsWith("SIM ", ignoreCase = true)) {
                sim.copy(displayLabel = "${sim.displayLabel} ${sim.slotIndex + 1}")
            } else {
                sim
            }
        }
    }

    private val smsDateFormatter = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yy")

    /**
     * Formats an SMS timestamp strictly as dd/MM/yy (no relative labels like Today or Yesterday).
     */
    fun formatSmsDate(
        timestampMillis: Long,
        zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault()
    ): String = java.time.Instant.ofEpochMilli(timestampMillis)
        .atZone(zoneId)
        .format(smsDateFormatter)
}

data class ContactSuggestion(
    val name: String,
    val number: String,
    val label: String? = null
)

object ContactSuggestionHelper {
    /**
     * Deduplicates synced contact duplicates (same contact name + normalized phone number),
     * prefers entries that carry a phone type label (e.g. Mobile, Home, Work),
     * ranks exact/prefix/word-prefix name matches first, and caps the result size.
     */
    fun dedupeAndRank(
        raw: List<ContactSuggestion>,
        query: String,
        limit: Int = 8
    ): List<ContactSuggestion> {
        if (limit <= 0) return emptyList()
        val normalizedQuery = query.trim().lowercase()

        val unique = LinkedHashMap<Pair<String, String>, ContactSuggestion>()
        for (item in raw) {
            val number = item.number.trim()
            if (number.isEmpty()) continue
            val name = item.name.trim().ifEmpty { number }
            val label = item.label?.trim()?.takeIf { it.isNotEmpty() }
            val cleaned = ContactSuggestion(name = name, number = number, label = label)
            val key = name.lowercase() to DisplayFormatters.normalizeSenderKey(number)

            val existing = unique[key]
            if (existing == null || (existing.label == null && cleaned.label != null)) {
                unique[key] = cleaned
            }
        }

        return unique.values
            .sortedWith(
                compareBy<ContactSuggestion>(
                    { rankScore(it, normalizedQuery) },
                    { it.name.lowercase() },
                    { it.label.orEmpty().lowercase() },
                    { it.number }
                )
            )
            .take(limit)
    }

    private fun rankScore(item: ContactSuggestion, queryLower: String): Int {
        if (queryLower.isEmpty()) return 5
        val nameLower = item.name.lowercase()
        val labelLower = item.label.orEmpty().lowercase()
        return when {
            nameLower == queryLower -> 0
            nameLower.startsWith(queryLower) -> 1
            nameLower.split(' ', '-', '_', '.').any { it.startsWith(queryLower) } -> 2
            nameLower.contains(queryLower) -> 3
            labelLower.isNotEmpty() && labelLower.contains(queryLower) -> 4
            else -> 5
        }
    }
}

data class SmsSegmentInfo(
    val count: Int,
    val used: Int,
    val remaining: Int
) {
    val label: String
        get() {
            val totalCapacity = used + remaining
            return "$used/$totalCapacity · $count SMS"
        }
}

object SmsSegmentHelper {
    /**
     * Converts Android's SmsMessage.calculateLength() triple into a readable segment summary.
     */
    fun fromCalculateLength(
        msgCount: Int,
        codeUnitCount: Int,
        codeUnitsRemaining: Int
    ): SmsSegmentInfo {
        val safeCount = msgCount.coerceAtLeast(1)
        val safeUsed = codeUnitCount.coerceAtLeast(0)
        val safeRemaining = codeUnitsRemaining.coerceAtLeast(0)
        return SmsSegmentInfo(
            count = safeCount,
            used = safeUsed,
            remaining = safeRemaining
        )
    }

    /**
     * Simple JVM-safe fallback when Android telephony APIs are unavailable.
     */
    fun estimateFallback(text: String): SmsSegmentInfo {
        val isGsmApprox = text.all { it.code < 128 }
        val singleLimit = if (isGsmApprox) 160 else 70
        val multiLimit = if (isGsmApprox) 153 else 67
        val len = text.length
        return if (len <= singleLimit) {
            SmsSegmentInfo(count = 1, used = len, remaining = singleLimit - len)
        } else {
            val count = (len + multiLimit - 1) / multiLimit
            val capacity = count * multiLimit
            SmsSegmentInfo(count = count, used = len, remaining = capacity - len)
        }
    }
}


