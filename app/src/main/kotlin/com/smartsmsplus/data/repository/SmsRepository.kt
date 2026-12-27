package com.smartsmsplus.data.repository

import com.smartsmsplus.data.db.MessageDao
import com.smartsmsplus.data.db.MessageEntity
import com.smartsmsplus.data.db.ThreadDao
import com.smartsmsplus.data.db.ThreadEntity
import com.smartsmsplus.data.telephony.SimManager
import com.smartsmsplus.data.telephony.TelephonySmsSync
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.InboxFilter
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.model.SmsMessage
import com.smartsmsplus.domain.model.SyncState
import com.smartsmsplus.domain.model.ThreadSummary
import com.smartsmsplus.sms.SmsSender
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

class SmsRepository(
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val smsSync: TelephonySmsSync,
    private val simManager: SimManager,
    private val smsSender: SmsSender
) {
    val syncState: StateFlow<SyncState> = smsSync.syncState

    fun observeThreads(filter: InboxFilter): Flow<List<ThreadSummary>> {
        val source = if (filter.category == null) {
            threadDao.observeAll()
        } else {
            threadDao.observeByCategory(filter.category.name)
        }
        return source.map { rows -> rows.map { it.toDomain() } }
    }

    fun observeThread(threadId: Long): Flow<ThreadSummary?> =
        threadDao.observeById(threadId).map { it?.toDomain() }

    fun observeMessages(threadId: Long): Flow<List<SmsMessage>> =
        messageDao.observeForThread(threadId).map { rows -> rows.map { it.toDomain() } }

    suspend fun syncInbox(forceFull: Boolean = false) {
        smsSync.syncInbox(forceFull)
    }

    suspend fun markThreadRead(threadId: Long) {
        messageDao.setThreadRead(threadId, isRead = true)
        threadDao.clearUnread(threadId)
    }

    suspend fun setThreadPinned(threadId: Long, pinned: Boolean) {
        threadDao.setPinned(threadId, pinned)
    }

    suspend fun setPreferredSubId(threadId: Long, subId: Int) {
        threadDao.setPreferredSubId(threadId, subId)
    }

    suspend fun sendSms(recipient: String, body: String, subId: Int): Result<Long> =
        smsSender.sendSms(recipient, body, subId)

    fun getActiveSims(): List<SimInfo> = simManager.getActiveSims()

    fun getDefaultSmsSubId(): Int = simManager.getDefaultSmsSubId()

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
}
