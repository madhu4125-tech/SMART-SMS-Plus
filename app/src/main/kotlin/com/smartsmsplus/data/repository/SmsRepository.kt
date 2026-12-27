package com.smartsmsplus.data.repository

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import com.smartsmsplus.data.db.BlockedKeywordEntity
import com.smartsmsplus.data.db.MessageDao
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.RuleDao
import com.smartsmsplus.data.db.SenderRuleEntity
import com.smartsmsplus.data.db.ThreadDao
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.data.telephony.TelephonySmsSync
import com.smartsmsplus.domain.cleanup.CleanupPolicy
import com.smartsmsplus.domain.cleanup.RetentionConfig
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.InboxFilter
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.model.SmsMessage
import com.smartsmsplus.domain.model.SyncState
import com.smartsmsplus.domain.model.ThreadSummary
import com.smartsmsplus.sms.DefaultSmsHelper
import com.smartsmsplus.sms.SmsSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SmsRepository(
    private val context: Context,
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val ruleDao: RuleDao,
    private val smsSync: TelephonySmsSync,
    private val simManager: SimManager,
    private val smsSender: SmsSender
) {
    val syncState: StateFlow<SyncState> = smsSync.syncState

    fun observeThreads(filter: InboxFilter): Flow<List<ThreadSummary>> {
        val source = when (filter) {
            InboxFilter.ALL -> threadDao.observeAll()
            InboxFilter.OTP -> threadDao.observeOtpTab(
                System.currentTimeMillis() - TelephonySmsSync.RECENT_OTP_WINDOW_MS
            )
            else -> threadDao.observeByCategory(filter.category!!.name)
        }
        return source.map { rows -> rows.map { it.toDomain() } }
    }

    fun observeThread(threadId: Long): Flow<ThreadSummary?> =
        threadDao.observeById(threadId).map { it?.toDomain() }

    fun observeMessages(threadId: Long): Flow<List<SmsMessage>> =
        messageDao.observeForThread(threadId).map { rows -> rows.map { it.toDomain() } }

    suspend fun syncInbox(forceFull: Boolean = false): Boolean =
        smsSync.syncInbox(forceFull)

    suspend fun markThreadRead(threadId: Long, isRead: Boolean = true) = withContext(Dispatchers.IO) {
        messageDao.setThreadRead(threadId, isRead = isRead)
        val unreadCount = if (isRead) 0 else messageDao.countUnreadIncoming(threadId).coerceAtLeast(1)
        threadDao.setUnreadCount(threadId, unreadCount)
        if (DefaultSmsHelper.isDefaultSmsApp(context)) {
            runCatching {
                val values = ContentValues().apply {
                    put(Telephony.Sms.READ, if (isRead) 1 else 0)
                }
                context.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms.THREAD_ID} = ?",
                    arrayOf(threadId.toString())
                )
            }
        }
    }

    suspend fun markThreadsRead(threadIds: Collection<Long>, isRead: Boolean) {
        threadIds.forEach { markThreadRead(it, isRead) }
    }

    suspend fun markFilterRead(filter: InboxFilter) = withContext(Dispatchers.IO) {
        if (filter.category == null) {
            messageDao.markAllRead()
            threadDao.clearAllUnread()
        } else {
            messageDao.markCategoryRead(filter.category.name)
            threadDao.clearUnreadByCategory(filter.category.name)
        }
    }

    suspend fun setThreadPinned(threadId: Long, pinned: Boolean) {
        threadDao.setPinned(threadId, pinned)
    }

    suspend fun setPreferredSubId(threadId: Long, subId: Int) {
        threadDao.setPreferredSubId(threadId, subId)
    }

    suspend fun setMessageStarred(smsId: Long, starred: Boolean) {
        messageDao.setStarred(smsId, starred)
    }

    /**
     * Saves a manual sender override rule and optionally recategorizes existing threads/messages.
     */
    suspend fun overrideSenderCategory(
        normalizedSender: String,
        category: Category,
        applyToExisting: Boolean,
        fallbackThreadIds: List<Long> = emptyList()
    ) = withContext(Dispatchers.IO) {
        val reason = "Matched: Manual rule ($normalizedSender → ${category.displayName})"
        ruleDao.upsertSenderRule(
            SenderRuleEntity(
                normalizedSender = normalizedSender,
                category = category.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        if (applyToExisting) {
            val matchedThreadIds = threadDao.getByNormalizedSender(normalizedSender)
                .map { it.threadId }
                .ifEmpty { fallbackThreadIds }
            if (matchedThreadIds.isNotEmpty()) {
                matchedThreadIds.forEach { threadId ->
                    threadDao.updateCategory(threadId, category.name)
                }
                messageDao.recategorizeThreads(matchedThreadIds, category.name, reason)
            }
        } else {
            fallbackThreadIds.forEach { threadId ->
                threadDao.updateCategory(threadId, category.name)
            }
            if (fallbackThreadIds.isNotEmpty()) {
                messageDao.recategorizeThreads(fallbackThreadIds, category.name, reason)
            }
        }
    }

    suspend fun deleteThreadsPermanently(threadIds: Collection<Long>): Result<Int> =
        withContext(Dispatchers.IO) {
            if (threadIds.isEmpty()) return@withContext Result.success(0)
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            val ids = threadIds.toList()
            ids.forEach { threadId ->
                runCatching {
                    context.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms.THREAD_ID} = ?",
                        arrayOf(threadId.toString())
                    )
                }
            }
            threadDao.deleteByIds(ids)
            Result.success(ids.size)
        }

    suspend fun deleteMessagePermanently(smsId: Long, threadId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            runCatching {
                val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, smsId)
                context.contentResolver.delete(uri, null, null)
            }
            messageDao.deleteById(smsId)
            recomputeThreadSummary(threadId)
            Result.success(Unit)
        }

    /**
     * Permanently deletes non-starred messages in unpinned threads for Promotions or Spam.
     */
    suspend fun cleanupCategoryNow(category: Category): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            val smsIds = messageDao.getDeletableSmsIdsByCategory(category.name)
            if (smsIds.isEmpty()) return@withContext Result.success(0)

            val affectedThreads = threadDao.getUnpinnedByCategory(category.name).map { it.threadId }
            smsIds.chunked(200).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                runCatching {
                    context.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms._ID} IN ($placeholders)",
                        args
                    )
                }
                messageDao.deleteByIds(chunk)
            }

            affectedThreads.forEach { recomputeThreadSummary(it) }
            Result.success(smsIds.size)
        }

    /**
     * Returns how many messages would be deleted right now under a proposed retention rule,
     * excluding unread messages, transactions, starred messages, and pinned threads.
     */
    suspend fun previewAutoCleanup(config: RetentionConfig): Int = withContext(Dispatchers.IO) {
        val targets = CleanupPolicy.evaluateTargets(config, System.currentTimeMillis())
        targets.sumOf { target ->
            messageDao.countDeletableOlderThan(target.category.name, target.cutoffTimestampMs)
        }
    }

    /**
     * Executes scheduled permanent cleanup for OTP, Promotions, and Spam based on retention rules.
     * Never deletes unread messages, financial transactions, starred messages, or pinned threads.
     */
    suspend fun runAutoCleanup(config: RetentionConfig): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            val targets = CleanupPolicy.evaluateTargets(config, System.currentTimeMillis())
            if (targets.isEmpty()) return@withContext Result.success(0)

            var totalDeleted = 0
            for (target in targets) {
                val smsIds = messageDao.getDeletableSmsIdsOlderThan(
                    target.category.name,
                    target.cutoffTimestampMs
                )
                if (smsIds.isEmpty()) continue

                val affectedThreads = messageDao.getDeletableThreadIdsOlderThan(
                    target.category.name,
                    target.cutoffTimestampMs
                )

                smsIds.chunked(200).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    val args = chunk.map { it.toString() }.toTypedArray()
                    val providerDeleted = runCatching {
                        context.contentResolver.delete(
                            Telephony.Sms.CONTENT_URI,
                            "${Telephony.Sms._ID} IN ($placeholders)",
                            args
                        )
                    }
                    if (providerDeleted.isSuccess) {
                        messageDao.deleteByIds(chunk)
                        totalDeleted += chunk.size
                    }
                }

                affectedThreads.forEach { recomputeThreadSummary(it) }
            }
            Result.success(totalDeleted)
        }

    /**
     * Permanently deletes read, non-starred OTP messages in unpinned threads.
     */
    suspend fun cleanupReadOtpsNow(): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            val smsIds = messageDao.getDeletableReadOtpSmsIds()
            if (smsIds.isEmpty()) return@withContext Result.success(0)

            val affectedThreads = messageDao.getDeletableReadOtpThreadIds()
            smsIds.chunked(200).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                runCatching {
                    context.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms._ID} IN ($placeholders)",
                        args
                    )
                }
                messageDao.deleteByIds(chunk)
            }

            affectedThreads.forEach { recomputeThreadSummary(it) }
            Result.success(smsIds.size)
        }

    fun observeFailedThreadIds(): Flow<Set<Long>> =
        messageDao.observeFailedThreadIds().map { it.toSet() }

    suspend fun retryFailedSms(message: SmsMessage, fallbackSubId: Int): Result<Long> =
        withContext(Dispatchers.IO) {
            val preferredSubId = if (message.subId > 0) message.subId else fallbackSubId
            val targetSubId = simManager.resolveActiveSubId(preferredSubId).getOrElse { err ->
                return@withContext Result.failure(err)
            }
            val sendResult = smsSender.sendSms(message.address, message.body, targetSubId)
            if (sendResult.isSuccess) {
                // Only remove the old failed row after the replacement send succeeded.
                runCatching {
                    val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, message.smsId)
                    context.contentResolver.delete(uri, null, null)
                }
                messageDao.deleteById(message.smsId)
            }
            sendResult
        }

    private suspend fun recomputeThreadSummary(threadId: Long) {
        val latest = messageDao.getLatestForThread(threadId)
        if (latest == null) {
            threadDao.deleteById(threadId)
            return
        }
        val existing = threadDao.getById(threadId) ?: return
        val unread = messageDao.countUnreadIncoming(threadId)
        val recentOtp = messageDao.getLatestRecentOtp(
            threadId,
            System.currentTimeMillis() - TelephonySmsSync.RECENT_OTP_WINDOW_MS
        )
        threadDao.upsert(
            existing.copy(
                rawAddress = latest.address,
                category = latest.category,
                snippet = latest.body.replace('\n', ' ').trim(),
                lastMessageAt = latest.timestamp,
                unreadCount = unread,
                lastOtpCode = recentOtp
            )
        )
    }

    suspend fun sendSms(recipient: String, body: String, subId: Int): Result<Long> =
        smsSender.sendSms(recipient, body, subId)

    fun getActiveSims(): List<SimInfo> = simManager.getActiveSims()

    fun getDefaultSmsSubId(): Int = simManager.getDefaultSmsSubId()

    fun observeStarredMessages(): Flow<List<SmsMessage>> =
        messageDao.observeStarred().map { rows -> rows.map { it.toDomain() } }

    suspend fun searchMessages(rawQuery: String, filter: InboxFilter): List<SmsMessage> =
        withContext(Dispatchers.IO) {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()

            val ftsQuery = buildFtsQuery(trimmed)
            val ftsMatches = if (ftsQuery != null) {
                runCatching { messageDao.search(ftsQuery) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            // Also match saved contact / cleaned sender display names without requiring a DB migration.
            val escapedPattern = "%${escapeLikePattern(trimmed)}%"
            val nameMatches = runCatching {
                messageDao.searchByDisplayName(escapedPattern)
            }.getOrDefault(emptyList())

            val mergedEntities = (ftsMatches + nameMatches)
                .distinctBy { it.smsId }
                .sortedByDescending { it.timestamp }
                .take(100)

            val threadIds = mergedEntities.map { it.threadId }.distinct()
            val displayNames = if (threadIds.isNotEmpty()) {
                runCatching { threadDao.getDisplayNamesByIds(threadIds) }
                    .getOrDefault(emptyList())
                    .associate { it.threadId to it.displayName }
            } else {
                emptyMap()
            }

            val merged = mergedEntities.map { entity ->
                val resolvedName = displayNames[entity.threadId]?.takeIf { it.isNotBlank() }
                entity.toDomain().copy(displayName = resolvedName)
            }

            if (filter.category == null) merged else merged.filter { it.category == filter.category }
        }

    fun observeSenderRules(): Flow<List<SenderRuleEntity>> = ruleDao.observeSenderRules()

    suspend fun saveSenderRule(normalizedSender: String, category: Category) {
        ruleDao.upsertSenderRule(
            SenderRuleEntity(
                normalizedSender = normalizedSender,
                category = category.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteSenderRule(normalizedSender: String) {
        ruleDao.deleteSenderRule(normalizedSender)
    }

    fun observeBlockedKeywords(): Flow<List<BlockedKeywordEntity>> = ruleDao.observeBlockedKeywords()

    suspend fun addBlockedKeyword(keyword: String, isRegex: Boolean): Result<Unit> = runCatching {
        val cleaned = keyword.trim()
        require(cleaned.isNotEmpty()) { "Keyword cannot be empty" }
        if (isRegex) {
            com.smartsmsplus.domain.categorizer.RuleEngine.validateRegexPattern(cleaned).getOrThrow()
        } else {
            require(cleaned.length <= com.smartsmsplus.domain.categorizer.RuleEngine.MAX_REGEX_LENGTH) {
                "Keyword is too long"
            }
        }
        ruleDao.insertBlockedKeyword(
            BlockedKeywordEntity(
                keyword = cleaned,
                isRegex = isRegex,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteBlockedKeyword(id: Long) {
        ruleDao.deleteBlockedKeyword(id)
    }

    private fun ThreadEntity.toDomain() = ThreadSummary(
        threadId = threadId,
        rawAddress = rawAddress,
        normalizedSender = normalizedSender,
        displayName = displayName,
        category = Category.fromStored(category),
        snippet = snippet,
        lastMessageAt = lastMessageAt,
        unreadCount = unreadCount,
        isPinned = isPinned,
        preferredSubId = preferredSubId,
        lastOtpCode = lastOtpCode
    )

    private fun MessageEntity.toDomain() = SmsMessage(
        smsId = smsId,
        threadId = threadId,
        address = address,
        body = body,
        timestamp = timestamp,
        direction = SmsDirection.fromCode(direction),
        status = DeliveryStatus.fromCode(status),
        isRead = isRead,
        isStarred = isStarred,
        subId = subId,
        category = Category.fromStored(category),
        otpCode = otpCode,
        matchReason = matchReason
    )

    companion object {
        fun escapeLikePattern(raw: String): String = raw
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

        fun buildFtsQuery(raw: String): String? {
            val tokens = raw.trim()
                .split(Regex("\\s+"))
                .map { it.replace(Regex("[^\\p{L}\\p{N}]"), "").trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}
