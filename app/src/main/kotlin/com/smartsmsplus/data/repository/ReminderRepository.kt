package com.smartsmsplus.data.repository

import com.smartsmsplus.data.db.MessageDao
import com.smartsmsplus.data.db.ReminderDao
import com.smartsmsplus.data.db.ReminderEntity
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.ReminderItem
import com.smartsmsplus.domain.model.ReminderLeadTime
import com.smartsmsplus.domain.model.ReminderParseResult
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.ReminderTimeHints
import com.smartsmsplus.domain.model.ReminderType
import com.smartsmsplus.domain.reminder.ReminderParser
import com.smartsmsplus.reminder.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ReminderRepository(
    private val reminderDao: ReminderDao,
    private val messageDao: MessageDao,
    private val parser: ReminderParser,
    private val scheduler: ReminderScheduler
) {
    fun observeAll(): Flow<List<ReminderItem>> =
        reminderDao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun getById(id: Long): ReminderItem? = withContext(Dispatchers.IO) {
        reminderDao.getById(id)?.toDomain()
    }

    suspend fun processIncomingSms(
        smsId: Long,
        threadId: Long,
        rawAddress: String,
        body: String,
        timestamp: Long
    ): Boolean = withContext(Dispatchers.IO) {
        val incomingSenderKey = DisplayFormatters.normalizeSenderKey(rawAddress)
        when (val parsed = parser.parse(rawAddress, body, timestamp)) {
            is ReminderParseResult.None -> false
            is ReminderParseResult.Cancellation -> handleCancellation(parsed, incomingSenderKey)
            is ReminderParseResult.Booking -> handleBooking(
                smsId = smsId,
                threadId = threadId,
                draft = parsed.draft,
                incomingSenderKey = incomingSenderKey
            )
        }
    }

    private suspend fun handleCancellation(
        parsed: ReminderParseResult.Cancellation,
        incomingSenderKey: String
    ): Boolean {
        val refId = parsed.referenceId ?: return false
        val matches = reminderDao.findActiveByReferenceId(refId)
            .filter { isSameOriginalSender(it, incomingSenderKey) }
        matches.forEach { entity ->
            reminderDao.updateStatus(entity.id, ReminderStatus.CANCELLED.name)
            scheduler.cancel(entity.id)
        }
        return matches.isNotEmpty()
    }

    private suspend fun handleBooking(
        smsId: Long,
        threadId: Long,
        draft: com.smartsmsplus.domain.model.ParsedReminderDraft,
        incomingSenderKey: String
    ): Boolean {
        if (reminderDao.getBySmsId(smsId) != null) return false

        val now = System.currentTimeMillis()
        // Avoid creating reminders for bookings that ended long ago during syncs.
        if (draft.eventTimeMillis < now - 2 * 60 * 60_000L) return false

        val leadMinutes = draft.type.defaultLeadMinutes
        val remindAt = ReminderLeadTime.computeRemindAt(draft.eventTimeMillis, leadMinutes)
        val targetStatus = if (draft.hasAmbiguousDate || !draft.hasExplicitTime) {
            ReminderStatus.NEEDS_CONFIRMATION
        } else {
            ReminderStatus.ACTIVE
        }
        val resolvedDetails = if (draft.hasExplicitTime) {
            ReminderTimeHints.stripDefaultTimeNote(draft.details)
        } else {
            ReminderTimeHints.appendMissingTimeNote(draft.details)
        }

        // Deduplicate/update repeat confirmation SMS carrying the same PNR/booking ID from the same sender.
        val sameRefAndType = draft.referenceId?.let { ref ->
            reminderDao.findActiveByReferenceId(ref).filter { it.type == draft.type.name }
        }.orEmpty()
        val existingByRef = sameRefAndType.firstOrNull { isSameOriginalSender(it, incomingSenderKey) }

        if (existingByRef != null) {
            return updateExistingBooking(existingByRef, draft, targetStatus, resolvedDetails, remindAt)
        }

        // Never let a different/unverified sender duplicate or overwrite an active reminder with the same ref & type.
        if (sameRefAndType.isNotEmpty()) return false

        val newId = reminderDao.insert(
            ReminderEntity(
                smsId = smsId,
                threadId = threadId,
                type = draft.type.name,
                status = targetStatus.name,
                title = draft.title,
                details = resolvedDetails,
                referenceId = draft.referenceId,
                location = draft.location,
                eventTimeMillis = draft.eventTimeMillis,
                remindAtMillis = remindAt,
                leadMinutes = leadMinutes,
                isManual = false,
                createdAt = now,
                notifiedAt = null,
                normalizedSender = incomingSenderKey
            )
        )
        if (targetStatus == ReminderStatus.ACTIVE) {
            scheduler.schedule(newId, remindAt)
        }
        return true
    }

    private suspend fun updateExistingBooking(
        existing: ReminderEntity,
        draft: com.smartsmsplus.domain.model.ParsedReminderDraft,
        targetStatus: ReminderStatus,
        resolvedDetails: String,
        remindAt: Long
    ): Boolean {
        val effectiveRemindAt = if (existing.notifiedAt == null) remindAt else existing.remindAtMillis
        val hasChanges = existing.status != targetStatus.name ||
            existing.title != draft.title ||
            existing.details != resolvedDetails ||
            existing.referenceId != draft.referenceId ||
            existing.location != draft.location ||
            existing.eventTimeMillis != draft.eventTimeMillis ||
            existing.remindAtMillis != effectiveRemindAt
        if (!hasChanges) return false

        reminderDao.updateFields(
            id = existing.id,
            type = draft.type.name,
            status = targetStatus.name,
            title = draft.title,
            details = resolvedDetails,
            referenceId = draft.referenceId,
            location = draft.location,
            eventTimeMillis = draft.eventTimeMillis,
            remindAtMillis = effectiveRemindAt,
            leadMinutes = existing.leadMinutes,
            notifiedAt = existing.notifiedAt
        )
        if (targetStatus == ReminderStatus.ACTIVE && existing.notifiedAt == null) {
            scheduler.schedule(existing.id, effectiveRemindAt)
        } else if (targetStatus == ReminderStatus.NEEDS_CONFIRMATION) {
            scheduler.cancel(existing.id)
        }
        return true
    }

    /**
     * One-time scan over recent incoming SMS so upcoming tickets/bills already in the inbox
     * appear automatically after updating the app.
     */
    suspend fun scanExistingMessages(lookbackDays: Int = 60): Int = withContext(Dispatchers.IO) {
        val since = System.currentTimeMillis() - lookbackDays * 24L * 60L * 60L * 1000L
        val messages = messageDao.getIncomingSince(since)
        var addedOrUpdated = 0
        messages.forEach { msg ->
            if (processIncomingSms(msg.smsId, msg.threadId, msg.address, msg.body, msg.timestamp)) {
                addedOrUpdated++
            }
        }
        addedOrUpdated
    }

    suspend fun saveReminder(
        existingId: Long? = null,
        smsId: Long? = null,
        threadId: Long? = null,
        type: ReminderType,
        title: String,
        details: String,
        referenceId: String? = null,
        location: String? = null,
        eventTimeMillis: Long,
        leadMinutes: Int,
        isManual: Boolean = true
    ): Long = withContext(Dispatchers.IO) {
        val remindAt = ReminderLeadTime.computeRemindAt(eventTimeMillis, leadMinutes)
        if (existingId != null && existingId > 0L) {
            reminderDao.updateFields(
                id = existingId,
                type = type.name,
                status = ReminderStatus.ACTIVE.name,
                title = title.trim().ifEmpty { "${type.displayName} reminder" },
                details = details.trim(),
                referenceId = referenceId?.trim()?.takeIf { it.isNotEmpty() },
                location = location?.trim()?.takeIf { it.isNotEmpty() },
                eventTimeMillis = eventTimeMillis,
                remindAtMillis = remindAt,
                leadMinutes = leadMinutes,
                notifiedAt = null
            )
            scheduler.schedule(existingId, remindAt)
            existingId
        } else {
            val newId = reminderDao.insert(
                ReminderEntity(
                    smsId = smsId,
                    threadId = threadId,
                    type = type.name,
                    status = ReminderStatus.ACTIVE.name,
                    title = title.trim().ifEmpty { "${type.displayName} reminder" },
                    details = details.trim(),
                    referenceId = referenceId?.trim()?.takeIf { it.isNotEmpty() },
                    location = location?.trim()?.takeIf { it.isNotEmpty() },
                    eventTimeMillis = eventTimeMillis,
                    remindAtMillis = remindAt,
                    leadMinutes = leadMinutes,
                    isManual = isManual,
                    createdAt = System.currentTimeMillis(),
                    notifiedAt = null
                )
            )
            scheduler.schedule(newId, remindAt)
            newId
        }
    }

    suspend fun markDone(id: Long) = withContext(Dispatchers.IO) {
        reminderDao.updateStatus(id, ReminderStatus.DONE.name)
        scheduler.cancel(id)
    }

    suspend fun reopen(id: Long) = withContext(Dispatchers.IO) {
        val existing = reminderDao.getById(id) ?: return@withContext
        reminderDao.updateStatus(id, ReminderStatus.ACTIVE.name)
        scheduler.schedule(id, existing.remindAtMillis)
    }

    suspend fun snooze(id: Long, minutes: Int = 30) = withContext(Dispatchers.IO) {
        val newTime = System.currentTimeMillis() + minutes * 60_000L
        reminderDao.snooze(id, newTime)
        scheduler.schedule(id, newTime)
    }

    suspend fun markNotified(id: Long) = withContext(Dispatchers.IO) {
        reminderDao.markNotified(id, System.currentTimeMillis())
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        scheduler.cancel(id)
        reminderDao.deleteById(id)
    }

    suspend fun rescheduleAllActive() = withContext(Dispatchers.IO) {
        scheduler.rescheduleAll(reminderDao.getActiveFuture(System.currentTimeMillis()))
    }

    fun parseForPrefill(rawAddress: String, body: String, timestamp: Long) =
        parser.parse(rawAddress, body, timestamp)

    fun suggestType(rawAddress: String, body: String): ReminderType =
        parser.suggestType(rawAddress, body)

    private suspend fun isSameOriginalSender(
        entity: ReminderEntity,
        incomingSenderKey: String
    ): Boolean {
        if (!entity.normalizedSender.isNullOrBlank()) {
            return entity.normalizedSender == incomingSenderKey
        }
        val originalSmsId = entity.smsId ?: return false
        val originalMessage = messageDao.getById(originalSmsId) ?: return false
        return DisplayFormatters.normalizeSenderKey(originalMessage.address) == incomingSenderKey
    }

    private fun ReminderEntity.toDomain(): ReminderItem = ReminderItem(
        id = id,
        smsId = smsId,
        threadId = threadId,
        type = ReminderType.fromStored(type),
        status = ReminderStatus.fromStored(status),
        title = title,
        details = details,
        referenceId = referenceId,
        location = location,
        eventTimeMillis = eventTimeMillis,
        remindAtMillis = remindAtMillis,
        leadMinutes = leadMinutes,
        isManual = isManual,
        createdAt = createdAt,
        notifiedAt = notifiedAt
    )
}
