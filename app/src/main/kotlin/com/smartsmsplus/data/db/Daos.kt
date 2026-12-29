package com.smartsmsplus.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ThreadDao {
    @Query(
        """
        SELECT * FROM threads
        ORDER BY isPinned DESC, lastMessageAt DESC
        """
    )
    fun observeAll(): Flow<List<ThreadEntity>>

    @Query(
        """
        SELECT * FROM threads
        WHERE category = :category
        ORDER BY isPinned DESC, lastMessageAt DESC
        """
    )
    fun observeByCategory(category: String): Flow<List<ThreadEntity>>

    /**
     * Keeps mixed conversations intact while ensuring the OTP tab always surfaces
     * threads containing recent OTP messages so verification codes never get buried.
     */
    @Query(
        """
        SELECT DISTINCT t.* FROM threads t
        LEFT JOIN messages m
            ON t.threadId = m.threadId
            AND m.category = 'OTP'
            AND m.timestamp >= :recentCutoff
        WHERE t.category = 'OTP' OR m.smsId IS NOT NULL
        ORDER BY t.isPinned DESC, t.lastMessageAt DESC
        """
    )
    fun observeOtpTab(recentCutoff: Long): Flow<List<ThreadEntity>>

    @Query("SELECT * FROM threads WHERE threadId = :threadId LIMIT 1")
    fun observeById(threadId: Long): Flow<ThreadEntity?>

    @Query("SELECT * FROM threads WHERE threadId = :threadId LIMIT 1")
    suspend fun getById(threadId: Long): ThreadEntity?

    @Query("SELECT * FROM threads WHERE normalizedSender = :normalizedSender")
    suspend fun getByNormalizedSender(normalizedSender: String): List<ThreadEntity>

    @Query("SELECT * FROM threads WHERE category = :category AND isPinned = 0")
    suspend fun getUnpinnedByCategory(category: String): List<ThreadEntity>

    @Upsert
    suspend fun upsertAll(threads: List<ThreadEntity>)

    @Upsert
    suspend fun upsert(thread: ThreadEntity)

    @Query("UPDATE threads SET isPinned = :isPinned WHERE threadId = :threadId")
    suspend fun setPinned(threadId: Long, isPinned: Boolean)

    @Query("SELECT normalizedSender FROM threads WHERE isPinned = 1")
    suspend fun getPinnedNormalizedSenders(): List<String>

    @Query("UPDATE threads SET isPinned = 1 WHERE normalizedSender IN (:senders)")
    suspend fun setPinnedByNormalizedSenders(senders: List<String>)

    @Query("UPDATE threads SET preferredSubId = :subId WHERE threadId = :threadId")
    suspend fun setPreferredSubId(threadId: Long, subId: Int)

    @Query("SELECT threadId FROM threads")
    suspend fun getAllIds(): List<Long>

    @Query("SELECT threadId FROM threads WHERE category = :category")
    suspend fun getIdsByCategory(category: String): List<Long>

    @Query(
        """
        SELECT DISTINCT t.threadId FROM threads t
        LEFT JOIN messages m
            ON t.threadId = m.threadId
            AND m.category = 'OTP'
            AND m.timestamp >= :recentCutoff
        WHERE t.category = 'OTP' OR m.smsId IS NOT NULL
        """
    )
    suspend fun getOtpTabThreadIds(recentCutoff: Long): List<Long>

    @Query("UPDATE threads SET unreadCount = 0 WHERE threadId = :threadId")
    suspend fun clearUnread(threadId: Long)

    @Query("UPDATE threads SET unreadCount = 0 WHERE threadId IN (:threadIds)")
    suspend fun clearUnreadByIds(threadIds: List<Long>)

    @Query("UPDATE threads SET unreadCount = :unreadCount WHERE threadId = :threadId")
    suspend fun setUnreadCount(threadId: Long, unreadCount: Int)

    @Query("UPDATE threads SET unreadCount = 0 WHERE category = :category")
    suspend fun clearUnreadByCategory(category: String)

    @Query("UPDATE threads SET unreadCount = 0")
    suspend fun clearAllUnread()

    @Query("UPDATE threads SET category = :category WHERE threadId = :threadId")
    suspend fun updateCategory(threadId: Long, category: String)

    @Query("DELETE FROM threads WHERE threadId = :threadId")
    suspend fun deleteById(threadId: Long)

    @Query("DELETE FROM threads WHERE threadId IN (:threadIds)")
    suspend fun deleteByIds(threadIds: List<Long>)

    @Query("SELECT COUNT(*) FROM threads")
    suspend fun count(): Int

    @Query("SELECT threadId, displayName FROM threads WHERE threadId IN (:threadIds)")
    suspend fun getDisplayNamesByIds(threadIds: List<Long>): List<ThreadDisplayName>
}

data class ThreadDisplayName(
    val threadId: Long,
    val displayName: String
)

data class MessageBackupMetaRow(
    val smsId: Long,
    val category: String,
    val isStarred: Boolean
)

@Dao
interface MessageDao {
    @Query("SELECT smsId, category, isStarred FROM messages WHERE smsId > 0")
    suspend fun getBackupMetaRows(): List<MessageBackupMetaRow>

    @Query(
        """
        SELECT * FROM messages
        WHERE threadId = :threadId
        ORDER BY timestamp ASC, smsId ASC
        """
    )
    fun observeForThread(threadId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY timestamp DESC, smsId DESC")
    suspend fun getForThreadDesc(threadId: Long): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY timestamp DESC, smsId DESC LIMIT 1")
    suspend fun getLatestForThread(threadId: Long): MessageEntity?

    @Query(
        """
        SELECT COUNT(*) FROM messages
        WHERE threadId = :threadId AND isRead = 0 AND direction = 1
        """
    )
    suspend fun countUnreadIncoming(threadId: Long): Int

    @Query(
        """
        SELECT otpCode FROM messages
        WHERE threadId = :threadId AND otpCode IS NOT NULL AND timestamp >= :recentCutoff
        ORDER BY timestamp DESC LIMIT 1
        """
    )
    suspend fun getLatestRecentOtp(threadId: Long, recentCutoff: Long): String?

    @Query("SELECT * FROM messages WHERE smsId = :smsId LIMIT 1")
    suspend fun getById(smsId: Long): MessageEntity?

    @Query("SELECT smsId FROM messages WHERE threadId = :threadId")
    suspend fun getSmsIdsForThread(threadId: Long): List<Long>

    @Query(
        """
        SELECT m.smsId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.category = :category
          AND m.category != 'TRANSACTIONS'
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getDeletableSmsIdsByCategory(category: String): List<Long>

    @Query(
        """
        SELECT m.smsId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.smsId IN (:smsIds)
          AND m.category = :category
          AND m.category != 'TRANSACTIONS'
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getStillDeletableSmsIdsByCategory(smsIds: List<Long>, category: String): List<Long>

    @Query(
        """
        SELECT m.smsId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.category = :category
          AND m.category != 'TRANSACTIONS'
          AND m.timestamp < :cutoffMs
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getDeletableSmsIdsOlderThan(category: String, cutoffMs: Long): List<Long>

    @Query(
        """
        SELECT m.smsId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.smsId IN (:smsIds)
          AND m.category = :category
          AND m.category != 'TRANSACTIONS'
          AND m.timestamp < :cutoffMs
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getStillDeletableSmsIdsOlderThan(
        smsIds: List<Long>,
        category: String,
        cutoffMs: Long
    ): List<Long>

    @Query(
        """
        SELECT COUNT(*) FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.category = :category
          AND m.category != 'TRANSACTIONS'
          AND m.timestamp < :cutoffMs
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun countDeletableOlderThan(category: String, cutoffMs: Long): Int

    @Query(
        """
        SELECT DISTINCT m.threadId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.category = :category
          AND m.category != 'TRANSACTIONS'
          AND m.timestamp < :cutoffMs
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getDeletableThreadIdsOlderThan(category: String, cutoffMs: Long): List<Long>

    @Query(
        """
        SELECT m.smsId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.category = 'OTP'
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getDeletableReadOtpSmsIds(): List<Long>

    @Query(
        """
        SELECT m.smsId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.smsId IN (:smsIds)
          AND m.category = 'OTP'
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getStillDeletableReadOtpSmsIds(smsIds: List<Long>): List<Long>

    @Query(
        """
        SELECT DISTINCT m.threadId FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE m.category = 'OTP'
          AND m.isRead = 1
          AND m.isStarred = 0
          AND t.isPinned = 0
        """
    )
    suspend fun getDeletableReadOtpThreadIds(): List<Long>

    @Query("SELECT DISTINCT threadId FROM messages WHERE status = 4")
    fun observeFailedThreadIds(): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(messages: List<MessageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET status = :status WHERE smsId = :smsId")
    suspend fun updateStatus(smsId: Long, status: Int)

    @Query("UPDATE messages SET isRead = :isRead WHERE threadId = :threadId")
    suspend fun setThreadRead(threadId: Long, isRead: Boolean)

    @Query("UPDATE messages SET isRead = :isRead WHERE threadId IN (:threadIds)")
    suspend fun setThreadsRead(threadIds: List<Long>, isRead: Boolean)

    @Query("UPDATE messages SET isRead = 1 WHERE category = :category")
    suspend fun markCategoryRead(category: String)

    @Query("UPDATE messages SET isRead = 1")
    suspend fun markAllRead()

    @Query("UPDATE messages SET isStarred = :isStarred WHERE smsId = :smsId")
    suspend fun setStarred(smsId: Long, isStarred: Boolean)

    @Query("UPDATE messages SET isStarred = :isStarred WHERE smsId IN (:smsIds)")
    suspend fun setStarredByIds(smsIds: List<Long>, isStarred: Boolean)

    @Query(
        """
        UPDATE messages
        SET category = :category, matchReason = :matchReason
        WHERE threadId IN (:threadIds)
        """
    )
    suspend fun recategorizeThreads(threadIds: List<Long>, category: String, matchReason: String)

    @Query("DELETE FROM messages WHERE smsId = :smsId")
    suspend fun deleteById(smsId: Long)

    @Query("DELETE FROM messages WHERE smsId IN (:smsIds)")
    suspend fun deleteByIds(smsIds: List<Long>)

    @Query("SELECT smsId FROM messages WHERE isStarred = 1")
    suspend fun getStarredIds(): List<Long>

    @Query("SELECT * FROM messages WHERE isStarred = 1 ORDER BY timestamp DESC")
    fun observeStarred(): Flow<List<MessageEntity>>

    @Query("SELECT MAX(timestamp) FROM messages")
    suspend fun getMaxTimestamp(): Long?

    @Query(
        """
        SELECT m.* FROM messages m
        JOIN messages_fts fts ON m.rowid = fts.rowid
        WHERE messages_fts MATCH :query
        ORDER BY m.timestamp DESC
        LIMIT 100
        """
    )
    suspend fun search(query: String): List<MessageEntity>

    @Query(
        """
        SELECT m.* FROM messages m
        JOIN messages_fts fts ON m.rowid = fts.rowid
        WHERE messages_fts MATCH :query
          AND m.category = :category
        ORDER BY m.timestamp DESC
        LIMIT 100
        """
    )
    suspend fun searchByCategory(query: String, category: String): List<MessageEntity>

    @Query(
        """
        SELECT m.* FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE t.displayName LIKE :pattern ESCAPE '\'
        ORDER BY m.timestamp DESC
        LIMIT 100
        """
    )
    suspend fun searchByDisplayName(pattern: String): List<MessageEntity>

    @Query(
        """
        SELECT m.* FROM messages m
        INNER JOIN threads t ON m.threadId = t.threadId
        WHERE t.displayName LIKE :pattern ESCAPE '\'
          AND m.category = :category
        ORDER BY m.timestamp DESC
        LIMIT 100
        """
    )
    suspend fun searchByDisplayNameAndCategory(pattern: String, category: String): List<MessageEntity>

    @Query(
        """
        SELECT * FROM messages
        WHERE direction = 1 AND timestamp >= :sinceMillis
        ORDER BY timestamp ASC
        """
    )
    suspend fun getIncomingSince(sinceMillis: Long): List<MessageEntity>

    @Query("SELECT smsId, threadId, isRead FROM messages WHERE smsId > 0")
    suspend fun getAllPositiveIdStates(): List<MessageSyncState>

    @Query("UPDATE messages SET isRead = :isRead WHERE smsId = :smsId")
    suspend fun setReadById(smsId: Long, isRead: Boolean)

    @Query("SELECT COUNT(*) FROM messages WHERE threadId = :threadId")
    suspend fun countInThread(threadId: Long): Int

    @Query("SELECT COUNT(*) FROM messages WHERE threadId = :threadId AND isRead = 0 AND direction = 1")
    suspend fun countUnreadInThread(threadId: Long): Int
}

data class MessageSyncState(
    val smsId: Long,
    val threadId: Long,
    val isRead: Boolean
)

@Dao
interface RuleDao {
    @Query("SELECT * FROM sender_rules ORDER BY updatedAt DESC")
    fun observeSenderRules(): Flow<List<SenderRuleEntity>>

    @Query("SELECT * FROM sender_rules")
    suspend fun getAllSenderRules(): List<SenderRuleEntity>

    @Query("SELECT * FROM sender_rules WHERE normalizedSender = :normalizedSender LIMIT 1")
    suspend fun getSenderRule(normalizedSender: String): SenderRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSenderRule(rule: SenderRuleEntity)

    @Query("DELETE FROM sender_rules WHERE normalizedSender = :normalizedSender")
    suspend fun deleteSenderRule(normalizedSender: String)

    @Query("SELECT * FROM blocked_keywords ORDER BY createdAt DESC")
    fun observeBlockedKeywords(): Flow<List<BlockedKeywordEntity>>

    @Query("SELECT * FROM blocked_keywords")
    suspend fun getAllBlockedKeywords(): List<BlockedKeywordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlockedKeyword(keyword: BlockedKeywordEntity)

    @Query("DELETE FROM blocked_keywords WHERE id = :id")
    suspend fun deleteBlockedKeyword(id: Long)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY eventTimeMillis ASC")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders ORDER BY eventTimeMillis ASC")
    suspend fun getAll(): List<ReminderEntity>

    @Query(
        """
        SELECT * FROM reminders
        WHERE status = 'ACTIVE' AND remindAtMillis > :nowMillis
        ORDER BY remindAtMillis ASC
        """
    )
    suspend fun getActiveFuture(nowMillis: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE smsId = :smsId LIMIT 1")
    suspend fun getBySmsId(smsId: Long): ReminderEntity?

    @Query(
        """
        SELECT * FROM reminders
        WHERE status = 'ACTIVE' AND UPPER(referenceId) = UPPER(:referenceId)
        """
    )
    suspend fun findActiveByReferenceId(referenceId: String): List<ReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(reminder: ReminderEntity): Long

    @Query(
        """
        UPDATE reminders
        SET type = :type,
            status = :status,
            title = :title,
            details = :details,
            referenceId = :referenceId,
            location = :location,
            eventTimeMillis = :eventTimeMillis,
            remindAtMillis = :remindAtMillis,
            leadMinutes = :leadMinutes,
            notifiedAt = :notifiedAt
        WHERE id = :id
        """
    )
    suspend fun updateFields(
        id: Long,
        type: String,
        status: String,
        title: String,
        details: String,
        referenceId: String?,
        location: String?,
        eventTimeMillis: Long,
        remindAtMillis: Long,
        leadMinutes: Int,
        notifiedAt: Long?
    )

    @Query("UPDATE reminders SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("UPDATE reminders SET remindAtMillis = :remindAtMillis, notifiedAt = NULL WHERE id = :id")
    suspend fun snooze(id: Long, remindAtMillis: Long)

    @Query("UPDATE reminders SET notifiedAt = :notifiedAt WHERE id = :id")
    suspend fun markNotified(id: Long, notifiedAt: Long)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: Long)
}

