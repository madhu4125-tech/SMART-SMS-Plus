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
}
