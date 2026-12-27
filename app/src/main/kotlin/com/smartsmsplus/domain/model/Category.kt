package com.smartsmsplus.domain.model

enum class Category(val displayName: String) {
    PERSONAL("Personal"),
    TRANSACTIONS("Transactions"),
    OTP("OTP"),
    OTHERS("Others"),
    PROMOTIONS("Promotions"),
    SPAM("Spam");

    companion object {
        fun fromStored(value: String?): Category =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: PERSONAL
    }
}

enum class InboxFilter(val label: String, val category: Category?) {
    ALL("All", null),
    PERSONAL("Personal", Category.PERSONAL),
    TRANSACTIONS("Transactions", Category.TRANSACTIONS),
    OTP("OTP", Category.OTP),
    OTHERS("Others", Category.OTHERS),
    PROMOTIONS("Promotions", Category.PROMOTIONS),
    SPAM("Spam", Category.SPAM)
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class SmsDirection(val code: Int) {
    INCOMING(1),
    OUTGOING(2);

    companion object {
        fun fromCode(code: Int): SmsDirection =
            if (code == OUTGOING.code) OUTGOING else INCOMING
    }
}

enum class DeliveryStatus(val code: Int) {
    NONE(0),
    SENDING(1),
    SENT(2),
    DELIVERED(3),
    FAILED(4);

    companion object {
        fun fromCode(code: Int): DeliveryStatus =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}
