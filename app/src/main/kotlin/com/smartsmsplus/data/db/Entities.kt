package com.smartsmsplus.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "threads")
data class ThreadEntity(
    @PrimaryKey val threadId: Long,
    val rawAddress: String,
    val normalizedSender: String,
    val displayName: String,
    val category: String,
    val snippet: String,
    val lastMessageAt: Long,
    val unreadCount: Int,
    val isPinned: Boolean = false,
    val preferredSubId: Int = -1,
    val lastOtpCode: String? = null
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ThreadEntity::class,
            parentColumns = ["threadId"],
            childColumns = ["threadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["threadId", "timestamp"]),
        Index(value = ["category", "timestamp"])
    ]
)
data class MessageEntity(
    @PrimaryKey val smsId: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val direction: Int,
    val status: Int,
    val isRead: Boolean,
    val isStarred: Boolean = false,
    val subId: Int = -1,
    val category: String,
    val otpCode: String? = null,
    val matchReason: String = "Default (Milestone 1)"
)

@Fts4(contentEntity = MessageEntity::class)
@Entity(tableName = "messages_fts")
data class MessageFtsEntity(
    @ColumnInfo(name = "address") val address: String,
    @ColumnInfo(name = "body") val body: String
)

@Entity(tableName = "sender_rules")
data class SenderRuleEntity(
    @PrimaryKey val normalizedSender: String,
    val category: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "1") val applyToExisting: Boolean = true
)

@Entity(tableName = "blocked_keywords")
data class BlockedKeywordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val keyword: String,
    val isRegex: Boolean = false,
    val createdAt: Long
)

@Entity(
    tableName = "reminders",
    indices = [
        Index(value = ["eventTimeMillis"]),
        Index(value = ["smsId"]),
        Index(value = ["referenceId"])
    ]
)
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val smsId: Long? = null,
    val threadId: Long? = null,
    val type: String,
    val status: String,
    val title: String,
    val details: String = "",
    val referenceId: String? = null,
    val location: String? = null,
    val eventTimeMillis: Long,
    val remindAtMillis: Long,
    val leadMinutes: Int,
    val isManual: Boolean = false,
    val createdAt: Long,
    val notifiedAt: Long? = null,
    val normalizedSender: String? = null
)

