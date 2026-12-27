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
    val matchReason: String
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
}
