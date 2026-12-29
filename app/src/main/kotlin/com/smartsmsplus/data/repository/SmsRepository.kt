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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class SmsRepository(
    private val context: Context,
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val ruleDao: RuleDao,
    private val smsSync: TelephonySmsSync,
    private val simManager: SimManager,
    private val smsSender: SmsSender,
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val otpRefreshTicker: Flow<Unit> = defaultOtpRefreshTicker(),
    private val isDefaultSmsApp: () -> Boolean = { DefaultSmsHelper.isDefaultSmsApp(context) }
) {
    val syncState: StateFlow<SyncState> = smsSync.syncState

    fun observeThreads(filter: InboxFilter): Flow<List<ThreadSummary>> {
        val source = when (filter) {
            InboxFilter.ALL -> threadDao.observeAll()
            InboxFilter.OTP -> otpRefreshTicker
                .map { nowProvider() - TelephonySmsSync.RECENT_OTP_WINDOW_MS }
                .distinctUntilChanged()
                .flatMapLatest { cutoff -> threadDao.observeOtpTab(cutoff) }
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

    suspend fun markThreadRead(threadId: Long, isRead: Boolean = true): Result<Unit> =
        markThreadsRead(listOf(threadId), isRead)

    suspend fun markThreadsRead(threadIds: Collection<Long>, isRead: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val ids = threadIds.distinct()
                if (ids.isEmpty()) return@withContext Result.success(Unit)

                ids.chunked(PROVIDER_BATCH_SIZE).forEach { chunk ->
                    val wroteToProvider = isDefaultSmsApp()
                    // Update Android's source of truth first. If it rejects the write, Room stays unchanged.
                    if (wroteToProvider) {
                        val placeholders = chunk.joinToString(",") { "?" }
                        val args = chunk.map { it.toString() }.toTypedArray()
                        val values = ContentValues().apply {
                            put(Telephony.Sms.READ, if (isRead) 1 else 0)
                        }
                        context.contentResolver.update(
                            Telephony.Sms.CONTENT_URI,
                            values,
                            "${Telephony.Sms.THREAD_ID} IN ($placeholders)",
                            args
                        )
                    }

                    val smsIds = chunk.flatMap { messageDao.getSmsIdsForThread(it) }
                    messageDao.setThreadsRead(chunk, isRead = isRead)
                    if (isRead) {
                        threadDao.clearUnreadByIds(chunk)
                    } else {
                        chunk.forEach { threadId ->
                            val unreadCount = messageDao.countUnreadIncoming(threadId).coerceAtLeast(1)
                            threadDao.setUnreadCount(threadId, unreadCount)
                        }
                    }

                    if (wroteToProvider) {
                        smsSync.clearLocalReadOverrides(smsIds)
                    } else {
                        smsSync.recordLocalReadOverrides(smsIds, isRead)
                    }
                }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SecurityException) {
                Result.failure(error)
            } catch (error: IllegalArgumentException) {
                Result.failure(error)
            } catch (error: IllegalStateException) {
                Result.failure(error)
            } catch (error: android.database.SQLException) {
                Result.failure(error)
            } catch (error: UnsupportedOperationException) {
                Result.failure(error)
            }
        }

    suspend fun markFilterRead(filter: InboxFilter): Result<Unit> = withContext(Dispatchers.IO) {
        val targetThreadIds = when (filter) {
            InboxFilter.ALL -> threadDao.getAllIds()
            InboxFilter.OTP -> threadDao.getOtpTabThreadIds(
                nowProvider() - TelephonySmsSync.RECENT_OTP_WINDOW_MS
            )
            else -> threadDao.getIdsByCategory(filter.category!!.name)
        }
        markThreadsRead(targetThreadIds, isRead = true)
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

    suspend fun setMessagesStarred(smsIds: Collection<Long>, starred: Boolean) =
        withContext(Dispatchers.IO) {
            val ids = smsIds.distinct()
            if (ids.isEmpty()) return@withContext
            ids.chunked(PROVIDER_BATCH_SIZE).forEach { chunk ->
                messageDao.setStarredByIds(chunk, starred)
            }
        }

    /**
     * Saves a manual sender override rule and optionally recategorizes existing threads/messages.
     * When [applyToExisting] is false, existing threads and messages remain unchanged.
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
                updatedAt = nowProvider(),
                applyToExisting = applyToExisting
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
        }
    }

    suspend fun deleteThreadsPermanently(threadIds: Collection<Long>): Result<Int> =
        withContext(Dispatchers.IO) {
            if (threadIds.isEmpty()) return@withContext Result.success(0)
            if (!isDefaultSmsApp()) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            var deletedThreads = 0
            var failedThreads = 0
            var lastError: Throwable? = null

            threadIds.distinct().forEach { threadId ->
                val deleteAttempt = runCatching {
                    context.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms.THREAD_ID} = ?",
                        arrayOf(threadId.toString())
                    )
                }
                if (deleteAttempt.isFailure) {
                    failedThreads++
                    lastError = deleteAttempt.exceptionOrNull()
                    return@forEach
                }

                val remainingProviderIds = queryProviderIdsForThread(threadId)
                if (remainingProviderIds == null) {
                    // Provider query failed or returned null; do not risk removing live local rows.
                    failedThreads++
                    return@forEach
                }

                if (remainingProviderIds.isEmpty()) {
                    val localPositiveIds = messageDao.getSmsIdsForThread(threadId).filter { it > 0L }
                    threadDao.deleteById(threadId)
                    smsSync.clearLocalReadOverrides(localPositiveIds)
                    deletedThreads++
                } else {
                    // Partial deletion: remove only rows confirmed absent from the provider.
                    val localPositiveIds = messageDao.getSmsIdsForThread(threadId).filter { it > 0L }
                    val confirmedGone = localPositiveIds.filter { it !in remainingProviderIds }
                    if (confirmedGone.isNotEmpty()) {
                        confirmedGone.chunked(PROVIDER_BATCH_SIZE).forEach { chunk ->
                            messageDao.deleteByIds(chunk)
                        }
                        smsSync.clearLocalReadOverrides(confirmedGone)
                        recomputeThreadSummary(threadId)
                    }
                    failedThreads++
                }
            }

            formatBatchResult(
                deletedCount = deletedThreads,
                failedCount = failedThreads,
                itemLabel = "conversation(s)",
                lastError = lastError
            )
        }

    suspend fun deleteMessagePermanently(smsId: Long, threadId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isDefaultSmsApp()) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            if (smsId > 0L) {
                val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, smsId)
                val deleteAttempt = runCatching {
                    context.contentResolver.delete(uri, null, null)
                }
                if (deleteAttempt.isFailure) {
                    return@withContext Result.failure(
                        deleteAttempt.exceptionOrNull()
                            ?: IllegalStateException("Failed to delete message from Android SMS provider.")
                    )
                }
                if ((deleteAttempt.getOrNull() ?: 0) <= 0) {
                    val remaining = queryExistingProviderIds(listOf(smsId))
                    if (remaining == null || smsId in remaining) {
                        return@withContext Result.failure(
                            IllegalStateException("Android SMS provider did not delete this message.")
                        )
                    }
                }
            }
            messageDao.deleteById(smsId)
            smsSync.clearLocalReadOverrides(listOf(smsId))
            recomputeThreadSummary(threadId)
            Result.success(Unit)
        }

    suspend fun deleteMessagesPermanently(
        smsIds: Collection<Long>,
        threadId: Long
    ): Result<Int> = withContext(Dispatchers.IO) {
        val ids = smsIds.distinct()
        if (ids.isEmpty()) return@withContext Result.success(0)
        if (!isDefaultSmsApp()) {
            return@withContext Result.failure(
                IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
            )
        }
        val outcome = deleteMessagesWithVerification(ids) { chunk -> chunk }
        if (outcome.deletedCount > 0) {
            recomputeThreadSummary(threadId)
        }
        formatBatchResult(outcome.deletedCount, outcome.failedCount, "message(s)", outcome.lastError)
    }

    /**
     * Permanently deletes non-starred messages in unpinned threads for Promotions, Spam, or Others.
     * Transactions are always excluded, and eligibility is rechecked right before each delete batch.
     */
    suspend fun cleanupCategoryNow(category: Category): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!isDefaultSmsApp()) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            if (category == Category.TRANSACTIONS) return@withContext Result.success(0)
            val smsIds = messageDao.getDeletableSmsIdsByCategory(category.name)
            if (smsIds.isEmpty()) return@withContext Result.success(0)

            val affectedThreads = threadDao.getUnpinnedByCategory(category.name).map { it.threadId }
            val outcome = deleteMessagesWithVerification(smsIds) { chunk ->
                messageDao.getStillDeletableSmsIdsByCategory(chunk, category.name)
            }

            if (outcome.deletedCount > 0) {
                affectedThreads.forEach { recomputeThreadSummary(it) }
            }
            formatBatchResult(outcome.deletedCount, outcome.failedCount, "message(s)", outcome.lastError)
        }

    /**
     * Returns how many messages would be deleted right now under a proposed retention rule,
     * excluding unread messages, transactions, starred messages, and pinned threads.
     */
    suspend fun previewAutoCleanup(config: RetentionConfig): Int = withContext(Dispatchers.IO) {
        val targets = CleanupPolicy.evaluateTargets(config, nowProvider())
        targets.sumOf { target ->
            messageDao.countDeletableOlderThan(target.category.name, target.cutoffTimestampMs)
        }
    }

    /**
     * Executes scheduled permanent cleanup for OTP, Promotions, and Spam based on retention rules.
     * Never deletes unread messages, financial transactions, starred messages, or pinned threads,
     * and rechecks eligibility immediately before deleting each batch.
     */
    suspend fun runAutoCleanup(config: RetentionConfig): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!isDefaultSmsApp()) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            val targets = CleanupPolicy.evaluateTargets(config, nowProvider())
            if (targets.isEmpty()) return@withContext Result.success(0)

            var totalDeleted = 0
            var totalFailed = 0
            var lastError: Throwable? = null

            for (target in targets) {
                if (target.category != Category.TRANSACTIONS) {
                    val smsIds = messageDao.getDeletableSmsIdsOlderThan(
                        target.category.name,
                        target.cutoffTimestampMs
                    )
                    if (smsIds.isNotEmpty()) {
                        val affectedThreads = messageDao.getDeletableThreadIdsOlderThan(
                            target.category.name,
                            target.cutoffTimestampMs
                        )
                        val outcome = deleteMessagesWithVerification(smsIds) { chunk ->
                            messageDao.getStillDeletableSmsIdsOlderThan(
                                chunk,
                                target.category.name,
                                target.cutoffTimestampMs
                            )
                        }
                        totalDeleted += outcome.deletedCount
                        totalFailed += outcome.failedCount
                        if (outcome.lastError != null) lastError = outcome.lastError

                        if (outcome.deletedCount > 0) {
                            affectedThreads.forEach { recomputeThreadSummary(it) }
                        }
                    }
                }
            }

            formatBatchResult(totalDeleted, totalFailed, "message(s)", lastError)
        }

    /**
     * Permanently deletes read, non-starred OTP messages in unpinned threads.
     * Rechecks eligibility right before deleting each batch.
     */
    suspend fun cleanupReadOtpsNow(): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!isDefaultSmsApp()) {
                return@withContext Result.failure(
                    IllegalStateException("Set SMART SMS+ as default SMS app to permanently delete messages.")
                )
            }
            val smsIds = messageDao.getDeletableReadOtpSmsIds()
            if (smsIds.isEmpty()) return@withContext Result.success(0)

            val affectedThreads = messageDao.getDeletableReadOtpThreadIds()
            val outcome = deleteMessagesWithVerification(smsIds) { chunk ->
                messageDao.getStillDeletableReadOtpSmsIds(chunk)
            }

            if (outcome.deletedCount > 0) {
                affectedThreads.forEach { recomputeThreadSummary(it) }
            }
            formatBatchResult(outcome.deletedCount, outcome.failedCount, "message(s)", outcome.lastError)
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
                // Only remove the old failed row after replacement send AND provider delete succeed.
                if (message.smsId < 0L) {
                    messageDao.deleteById(message.smsId)
                } else {
                    val uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, message.smsId)
                    val deleted = runCatching {
                        context.contentResolver.delete(uri, null, null)
                    }.getOrNull()
                    if (deleted != null && deleted > 0) {
                        messageDao.deleteById(message.smsId)
                        smsSync.clearLocalReadOverrides(listOf(message.smsId))
                    } else if (deleted == 0) {
                        val remaining = queryExistingProviderIds(listOf(message.smsId))
                        if (remaining != null && message.smsId !in remaining) {
                            messageDao.deleteById(message.smsId)
                            smsSync.clearLocalReadOverrides(listOf(message.smsId))
                        }
                    }
                }
            }
            sendResult
        }

    private data class BatchDeleteOutcome(
        val deletedCount: Int,
        val failedCount: Int,
        val lastError: Throwable? = null
    )

    private suspend fun deleteMessagesWithVerification(
        candidateIds: List<Long>,
        recheckEligible: suspend (List<Long>) -> List<Long>
    ): BatchDeleteOutcome {
        var deletedCount = 0
        var failedCount = 0
        var lastError: Throwable? = null

        candidateIds.distinct().chunked(PROVIDER_BATCH_SIZE).forEach { chunk ->
            val eligible = recheckEligible(chunk)
            if (eligible.isEmpty()) return@forEach

            val localOnlyIds = eligible.filter { it < 0L }
            if (localOnlyIds.isNotEmpty()) {
                messageDao.deleteByIds(localOnlyIds)
                deletedCount += localOnlyIds.size
            }

            val providerIds = eligible.filter { it > 0L }
            if (providerIds.isEmpty()) return@forEach

            val chunkOutcome = deleteProviderChunk(providerIds)
            deletedCount += chunkOutcome.deletedCount
            failedCount += chunkOutcome.failedCount
            if (chunkOutcome.lastError != null) lastError = chunkOutcome.lastError
        }

        return BatchDeleteOutcome(deletedCount, failedCount, lastError)
    }

    private suspend fun deleteProviderChunk(providerIds: List<Long>): BatchDeleteOutcome {
        val placeholders = providerIds.joinToString(",") { "?" }
        val args = providerIds.map { it.toString() }.toTypedArray()
        val deleteAttempt = runCatching {
            context.contentResolver.delete(
                Telephony.Sms.CONTENT_URI,
                "${Telephony.Sms._ID} IN ($placeholders)",
                args
            )
        }
        if (deleteAttempt.isFailure) {
            return BatchDeleteOutcome(0, providerIds.size, deleteAttempt.exceptionOrNull())
        }

        val providerDeletedCount = deleteAttempt.getOrNull() ?: 0
        if (providerDeletedCount >= providerIds.size) {
            messageDao.deleteByIds(providerIds)
            smsSync.clearLocalReadOverrides(providerIds)
            return BatchDeleteOutcome(providerIds.size, 0, null)
        }

        // Handle 0 or partial provider delete by checking which rows actually remain.
        val stillPresent = queryExistingProviderIds(providerIds)
            ?: return BatchDeleteOutcome(0, providerIds.size, null)

        val confirmedGone = providerIds.filter { it !in stillPresent }
        if (confirmedGone.isNotEmpty()) {
            messageDao.deleteByIds(confirmedGone)
            smsSync.clearLocalReadOverrides(confirmedGone)
        }
        return BatchDeleteOutcome(confirmedGone.size, providerIds.size - confirmedGone.size, null)
    }

    private fun queryProviderIdsForThread(threadId: Long): Set<Long>? {
        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms.THREAD_ID} = ?",
                arrayOf(threadId.toString()),
                null
            )
        }.getOrNull() ?: return null

        return cursor.use { c ->
            val idIdx = c.getColumnIndex(Telephony.Sms._ID)
            if (idIdx < 0) return null
            val result = HashSet<Long>(c.count)
            while (c.moveToNext()) {
                result.add(c.getLong(idIdx))
            }
            result
        }
    }

    private fun queryExistingProviderIds(ids: List<Long>): Set<Long>? {
        if (ids.isEmpty()) return emptySet()
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids.map { it.toString() }.toTypedArray()
        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms._ID} IN ($placeholders)",
                args,
                null
            )
        }.getOrNull() ?: return null

        return cursor.use { c ->
            val idIdx = c.getColumnIndex(Telephony.Sms._ID)
            if (idIdx < 0) return null
            val result = HashSet<Long>(c.count)
            while (c.moveToNext()) {
                result.add(c.getLong(idIdx))
            }
            result
        }
    }

    private fun formatBatchResult(
        deletedCount: Int,
        failedCount: Int,
        itemLabel: String,
        lastError: Throwable?
    ): Result<Int> = when {
        failedCount == 0 -> Result.success(deletedCount)
        deletedCount == 0 -> Result.failure(
            lastError ?: IllegalStateException("Failed to delete $failedCount $itemLabel from Android SMS provider.")
        )
        else -> Result.failure(
            IllegalStateException("Deleted $deletedCount $itemLabel; $failedCount could not be deleted.")
        )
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
            nowProvider() - TelephonySmsSync.RECENT_OTP_WINDOW_MS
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

            val targetCategory = filter.category?.name
            val ftsQuery = buildFtsQuery(trimmed)
            val ftsMatches = if (ftsQuery != null) {
                runCatching {
                    if (targetCategory == null) {
                        messageDao.search(ftsQuery)
                    } else {
                        messageDao.searchByCategory(ftsQuery, targetCategory)
                    }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            // Also match saved contact / cleaned sender display names without requiring a DB migration.
            val escapedPattern = "%${escapeLikePattern(trimmed)}%"
            val nameMatches = runCatching {
                if (targetCategory == null) {
                    messageDao.searchByDisplayName(escapedPattern)
                } else {
                    messageDao.searchByDisplayNameAndCategory(escapedPattern, targetCategory)
                }
            }.getOrDefault(emptyList())

            val mergedEntities = (ftsMatches + nameMatches)
                .distinctBy { it.smsId }
                .let { list ->
                    if (targetCategory == null) list else list.filter { it.category == targetCategory }
                }
                .sortedByDescending { it.timestamp }
                .take(SEARCH_RESULT_LIMIT)

            val threadIds = mergedEntities.map { it.threadId }.distinct()
            val displayNames = if (threadIds.isNotEmpty()) {
                runCatching { threadDao.getDisplayNamesByIds(threadIds) }
                    .getOrDefault(emptyList())
                    .associate { it.threadId to it.displayName }
            } else {
                emptyMap()
            }

            mergedEntities.map { entity ->
                val resolvedName = displayNames[entity.threadId]?.takeIf { it.isNotBlank() }
                entity.toDomain().copy(displayName = resolvedName)
            }
        }

    fun observeSenderRules(): Flow<List<SenderRuleEntity>> = ruleDao.observeSenderRules()

    suspend fun saveSenderRule(normalizedSender: String, category: Category) {
        ruleDao.upsertSenderRule(
            SenderRuleEntity(
                normalizedSender = normalizedSender,
                category = category.name,
                updatedAt = nowProvider()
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
                createdAt = nowProvider()
            )
        )
    }

    suspend fun deleteBlockedKeyword(id: Long) {
        ruleDao.deleteBlockedKeyword(id)
    }

    companion object {
        const val PROVIDER_BATCH_SIZE = 200
        const val SEARCH_RESULT_LIMIT = 100
        const val OTP_REFRESH_INTERVAL_MS = 60_000L

        fun defaultOtpRefreshTicker(intervalMs: Long = OTP_REFRESH_INTERVAL_MS): Flow<Unit> = flow {
            while (true) {
                emit(Unit)
                delay(intervalMs)
            }
        }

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
