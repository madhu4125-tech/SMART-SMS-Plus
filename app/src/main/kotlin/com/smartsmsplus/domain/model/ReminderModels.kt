package com.smartsmsplus.domain.model

enum class ReminderType(
    val displayName: String,
    val defaultLeadMinutes: Int
) {
    MOVIE("Movie", 120),
    TRAIN("Train", 180),
    BUS("Bus", 120),
    FLIGHT("Flight", 180),
    BILL("Bill", 24 * 60);

    companion object {
        fun fromStored(value: String?): ReminderType =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: BILL
    }
}

enum class ReminderStatus {
    ACTIVE,
    NEEDS_CONFIRMATION,
    DONE,
    CANCELLED;

    companion object {
        fun fromStored(value: String?): ReminderStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: ACTIVE
    }
}

object ReminderTimeHints {
    const val TIME_NOT_FOUND_NOTE = "Time not found"
    const val DEFAULT_TIME_NOTE = "Default 9:00 AM"

    fun appendMissingTimeNote(details: String): String {
        val cleaned = stripDefaultTimeNote(details)
        return when {
            cleaned.contains(TIME_NOT_FOUND_NOTE, ignoreCase = true) -> cleaned
            cleaned.isEmpty() -> TIME_NOT_FOUND_NOTE
            else -> "$cleaned · $TIME_NOT_FOUND_NOTE"
        }
    }

    fun appendDefaultTimeNote(details: String): String = appendMissingTimeNote(details)

    fun stripDefaultTimeNote(details: String): String =
        details
            .replace(Regex("\\s*·?\\s*(?:Time not found|Default 9:00 AM)\\s*", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("^\\s*·\\s*|\\s*·\\s*$"), "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

    fun hasMissingTimeNote(details: String): Boolean =
        details.contains(TIME_NOT_FOUND_NOTE, ignoreCase = true) ||
            details.contains(DEFAULT_TIME_NOTE, ignoreCase = true)

    fun hasDefaultTimeNote(details: String): Boolean = hasMissingTimeNote(details)
}

data class ReminderItem(
    val id: Long = 0L,
    val smsId: Long? = null,
    val threadId: Long? = null,
    val type: ReminderType,
    val status: ReminderStatus = ReminderStatus.ACTIVE,
    val title: String,
    val details: String = "",
    val referenceId: String? = null,
    val location: String? = null,
    val eventTimeMillis: Long,
    val remindAtMillis: Long,
    val leadMinutes: Int = type.defaultLeadMinutes,
    val isManual: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val notifiedAt: Long? = null
)

data class ParsedReminderDraft(
    val type: ReminderType,
    val title: String,
    val details: String,
    val referenceId: String? = null,
    val location: String? = null,
    val eventTimeMillis: Long,
    val hasExplicitTime: Boolean = true,
    val hasAmbiguousDate: Boolean = false,
    val ambiguityReason: String? = null,
    val alternateEventTimeMillis: Long? = null
)

sealed interface ReminderParseResult {
    data object None : ReminderParseResult
    data class Booking(val draft: ParsedReminderDraft) : ReminderParseResult
    data class Cancellation(
        val referenceId: String?,
        val typeHint: ReminderType?
    ) : ReminderParseResult
}

object ReminderLeadTime {
    val presets: List<Pair<Int, String>> = listOf(
        0 to "At event time",
        30 to "30 min before",
        60 to "1 hour before",
        120 to "2 hours before",
        180 to "3 hours before",
        360 to "6 hours before",
        1440 to "1 day before"
    )

    fun labelFor(minutes: Int): String =
        presets.firstOrNull { it.first == minutes }?.second ?: when {
            minutes < 60 -> "$minutes min before"
            minutes % 1440 == 0 -> "${minutes / 1440} day(s) before"
            minutes % 60 == 0 -> "${minutes / 60} hour(s) before"
            else -> "${minutes / 60}h ${minutes % 60}m before"
        }

    fun computeRemindAt(eventTimeMillis: Long, leadMinutes: Int): Long =
        eventTimeMillis - leadMinutes.coerceAtLeast(0) * 60_000L
}
