package com.smartsmsplus.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Query("SELECT * FROM threads WHERE threadId = :threadId LIMIT 1")
    fun observeById(threadId: Long): Flow<ThreadEntity?>

    @Query("SELECT * FROM threads WHERE threadId = :threadId LIMIT 1")
    suspend fun getById(threadId: Long): ThreadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(threads: List<ThreadEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(thread: ThreadEntity)

    @Query("UPDATE threads SET isPinned = :isPinned WHERE threadId = :threadId")
    suspend fun setPinned(threadId: Long, isPinned: Boolean)

    @Query("UPDATE threads SET preferredSubId = :subId WHERE threadId = :threadId")
    suspend fun setPreferredSubId(threadId: Long, subId: Int)

    @Query("UPDATE threads SET unreadCount = 0 WHERE threadId = :threadId")
    suspend fun clearUnread(threadId: Long)

    @Query("DELETE FROM threads WHERE threadId = :threadId")
    suspend fun deleteById(threadId: Long)

    @Query("SELECT COUNT(*) FROM threads")
    suspend fun count(): Int
}

@Dao
interface MessageDao {
    @Query(
        """
        SELECT * FROM messages
        WHERE threadId = :threadId
        ORDER BY timestamp ASC, smsId ASC
        """
    )
    fun observeForThread(threadId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE smsId = :smsId LIMIT 1")
    suspend fun getById(smsId: Long): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(messages: List<MessageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET status = :status WHERE smsId = :smsId")
    suspend fun updateStatus(smsId: Long, status: Int)

    @Query("UPDATE messages SET isRead = :isRead WHERE threadId = :threadId")
    suspend fun setThreadRead(threadId: Long, isRead: Boolean)

    @Query("UPDATE messages SET isStarred = :isStarred WHERE smsId = :smsId")
    suspend fun setStarred(smsId: Long, isStarred: Boolean)

    @Query("DELETE FROM messages WHERE smsId = :smsId")
    suspend fun deleteById(smsId: Long)

    @Query("SELECT smsId FROM messages WHERE isStarred = 1")
    suspend fun getStarredIds(): List<Long>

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
}

@Dao
interface RuleDao {
    @Query("SELECT * FROM sender_rules ORDER BY updatedAt DESC")
    fun observeSenderRules(): Flow<List<SenderRuleEntity>>

    @Query("SELECT * FROM sender_rules WHERE normalizedSender = :normalizedSender LIMIT 1")
    suspend fun getSenderRule(normalizedSender: String): SenderRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSenderRule(rule: SenderRuleEntity)

    @Query("DELETE FROM sender_rules WHERE normalizedSender = :normalizedSender")
    suspend fun deleteSenderRule(normalizedSender: String)

    @Query("SELECT * FROM blocked_keywords ORDER BY createdAt DESC")
    fun observeBlockedKeywords(): Flow<List<BlockedKeywordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlockedKeyword(keyword: BlockedKeywordEntity)

    @Query("DELETE FROM blocked_keywords WHERE id = :id")
    suspend fun deleteBlockedKeyword(id: Long)
}
