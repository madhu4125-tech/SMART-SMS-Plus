package com.smartsmsplus.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartsmsplus.data.prefs.PrefsRepository
import com.smartsmsplus.data.repository.ReminderRepository
import com.smartsmsplus.data.repository.SmsRepository
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.InboxFilter
import com.smartsmsplus.domain.model.ReminderItem
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SyncState
import com.smartsmsplus.domain.model.ThreadSummary
import com.smartsmsplus.ui.reminders.ReminderDraftInput
import com.smartsmsplus.ui.reminders.isUpcomingReminder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InboxUiState(
    val selectedFilter: InboxFilter = InboxFilter.ALL,
    val showReminders: Boolean = false,
    val unreadOnly: Boolean = false,
    val threads: List<ThreadSummary> = emptyList(),
    val unreadCounts: Map<InboxFilter, Int> = emptyMap(),
    val reminders: List<ReminderItem> = emptyList(),
    val upcomingRemindersCount: Int = 0,
    val selectedThreadIds: Set<Long> = emptySet(),
    val pendingDeleteIds: Set<Long> = emptySet(),
    val failedThreadIds: Set<Long> = emptySet(),
    val mutedSenders: Set<String> = emptySet(),
    val activeSims: List<SimInfo> = emptyList(),
    val syncState: SyncState = SyncState()
)

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModel(
    private val repository: SmsRepository,
    private val reminderRepository: ReminderRepository,
    private val prefsRepository: PrefsRepository
) : ViewModel() {
    private val selectedFilter = MutableStateFlow(InboxFilter.ALL)
    private val showReminders = MutableStateFlow(false)
    private val unreadOnly = MutableStateFlow(false)
    private val selectedThreadIds = MutableStateFlow<Set<Long>>(emptySet())
    private val pendingDeleteIds = MutableStateFlow<Set<Long>>(emptySet())
    private val activeSims = MutableStateFlow(repository.getActiveSims())

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    private val allThreadsFlow = repository.observeThreads(InboxFilter.ALL)
    private val filteredThreadsFlow = selectedFilter.flatMapLatest { filter ->
        repository.observeThreads(filter)
    }
    private val failedThreadIdsFlow = repository.observeFailedThreadIds()
    private val mutedSendersFlow = prefsRepository.prefsFlow.map { it.mutedSenders }
    private val remindersFlow = reminderRepository.observeAll()

    val uiState: StateFlow<InboxUiState> = combine(
        selectedFilter,
        showReminders,
        unreadOnly,
        filteredThreadsFlow,
        allThreadsFlow,
        repository.syncState,
        activeSims,
        selectedThreadIds,
        pendingDeleteIds,
        failedThreadIdsFlow,
        mutedSendersFlow,
        remindersFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val filter = values[0] as InboxFilter
        val remindersTab = values[1] as Boolean
        val onlyUnread = values[2] as Boolean
        @Suppress("UNCHECKED_CAST")
        val visible = values[3] as List<ThreadSummary>
        @Suppress("UNCHECKED_CAST")
        val all = values[4] as List<ThreadSummary>
        val sync = values[5] as SyncState
        @Suppress("UNCHECKED_CAST")
        val sims = values[6] as List<SimInfo>
        @Suppress("UNCHECKED_CAST")
        val selected = values[7] as Set<Long>
        @Suppress("UNCHECKED_CAST")
        val pendingDeletes = values[8] as Set<Long>
        @Suppress("UNCHECKED_CAST")
        val failedIds = values[9] as Set<Long>
        @Suppress("UNCHECKED_CAST")
        val muted = values[10] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val reminders = values[11] as List<ReminderItem>

        val counts = mutableMapOf<InboxFilter, Int>()
        counts[InboxFilter.ALL] = all.count { it.unreadCount > 0 && it.threadId !in pendingDeletes }
        InboxFilter.entries.filter { it.category != null }.forEach { pill ->
            counts[pill] = all.count {
                it.category == pill.category && it.unreadCount > 0 && it.threadId !in pendingDeletes
            }
        }

        val cleanedVisible = visible.filter { it.threadId !in pendingDeletes }
        val now = System.currentTimeMillis()
        val upcomingCount = reminders.count { isUpcomingReminder(it, now) }

        InboxUiState(
            selectedFilter = filter,
            showReminders = remindersTab,
            unreadOnly = onlyUnread,
            threads = if (onlyUnread) cleanedVisible.filter { it.unreadCount > 0 } else cleanedVisible,
            unreadCounts = counts,
            reminders = reminders,
            upcomingRemindersCount = upcomingCount,
            selectedThreadIds = selected,
            pendingDeleteIds = pendingDeletes,
            failedThreadIds = failedIds,
            mutedSenders = muted,
            activeSims = sims,
            syncState = sync
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = InboxUiState()
    )

    fun selectFilter(filter: InboxFilter) {
        showReminders.value = false
        selectedFilter.value = filter
        selectedThreadIds.value = emptySet()
    }

    fun openRemindersTab() {
        showReminders.value = true
        selectedThreadIds.value = emptySet()
    }

    fun toggleUnreadOnly() {
        unreadOnly.value = !unreadOnly.value
    }

    fun saveReminder(draft: ReminderDraftInput) {
        viewModelScope.launch {
            reminderRepository.saveReminder(
                existingId = draft.existingId,
                smsId = draft.smsId,
                threadId = draft.threadId,
                type = draft.type,
                title = draft.title,
                details = draft.details,
                referenceId = draft.referenceId,
                location = draft.location,
                eventTimeMillis = draft.eventTimeMillis,
                leadMinutes = draft.leadMinutes,
                isManual = draft.existingId == null || draft.smsId == null
            )
            _toastMessage.tryEmit(if (draft.existingId == null) "Reminder added" else "Reminder updated")
        }
    }

    fun toggleReminderDone(item: ReminderItem) {
        viewModelScope.launch {
            if (item.status == ReminderStatus.DONE) {
                reminderRepository.reopen(item.id)
                _toastMessage.tryEmit("Reminder restored")
            } else {
                reminderRepository.markDone(item.id)
                _toastMessage.tryEmit("Marked done")
            }
        }
    }

    fun deleteReminder(item: ReminderItem) {
        viewModelScope.launch {
            reminderRepository.delete(item.id)
            _toastMessage.tryEmit("Reminder deleted")
        }
    }

    fun rescanReminders() {
        viewModelScope.launch {
            val count = reminderRepository.scanExistingMessages()
            _toastMessage.tryEmit(
                if (count == 0) "No new reminders found in recent SMS"
                else "Updated $count reminder(s) from SMS"
            )
        }
    }

    fun toggleSelectThread(threadId: Long) {
        val current = selectedThreadIds.value
        selectedThreadIds.value = if (threadId in current) current - threadId else current + threadId
    }

    fun clearSelection() {
        selectedThreadIds.value = emptySet()
    }

    fun toggleThreadRead(thread: ThreadSummary) {
        viewModelScope.launch {
            repository.markThreadRead(thread.threadId, isRead = thread.unreadCount > 0)
                .onFailure { error ->
                    _toastMessage.tryEmit(error.message ?: "Couldn't update read status")
                }
        }
    }

    fun markSelectedRead(isRead: Boolean) {
        val ids = selectedThreadIds.value
        if (ids.isEmpty()) return
        selectedThreadIds.value = emptySet()
        viewModelScope.launch {
            repository.markThreadsRead(ids, isRead)
                .onFailure { error ->
                    _toastMessage.tryEmit(error.message ?: "Couldn't update read status")
                }
        }
    }

    fun markCurrentTabRead() {
        val filter = selectedFilter.value
        viewModelScope.launch {
            repository.markFilterRead(filter)
                .onSuccess { _toastMessage.tryEmit("Marked all read in ${filter.label}") }
                .onFailure { error ->
                    _toastMessage.tryEmit(error.message ?: "Couldn't update read status")
                }
        }
    }

    fun moveSelectedThreads(category: Category, applyToExisting: Boolean) {
        val ids = selectedThreadIds.value
        if (ids.isEmpty()) return
        val targets = uiState.value.threads.filter { it.threadId in ids }
        selectedThreadIds.value = emptySet()
        viewModelScope.launch {
            targets.groupBy { it.normalizedSender }.forEach { (sender, threads) ->
                repository.overrideSenderCategory(
                    normalizedSender = sender,
                    category = category,
                    applyToExisting = applyToExisting,
                    fallbackThreadIds = threads.map { it.threadId }
                )
            }
            _toastMessage.tryEmit(
                if (applyToExisting) "Moved ${targets.size} to ${category.displayName}"
                else "Saved rule for future messages → ${category.displayName}"
            )
        }
    }

    fun stageDelete(threadId: Long) {
        pendingDeleteIds.value = pendingDeleteIds.value + threadId
    }

    fun undoDelete(threadId: Long) {
        pendingDeleteIds.value = pendingDeleteIds.value - threadId
    }

    fun commitPendingDelete(threadId: Long) {
        if (threadId !in pendingDeleteIds.value) return
        pendingDeleteIds.value = pendingDeleteIds.value - threadId
        viewModelScope.launch {
            repository.deleteThreadsPermanently(listOf(threadId)).onFailure { err ->
                _toastMessage.tryEmit(err.message ?: "Could not delete thread")
            }
        }
    }

    fun flushAllPendingDeletes() {
        val ids = pendingDeleteIds.value.toList()
        if (ids.isEmpty()) return
        pendingDeleteIds.value = emptySet()
        viewModelScope.launch {
            repository.deleteThreadsPermanently(ids).onFailure { err ->
                _toastMessage.tryEmit(err.message ?: "Could not delete thread(s)")
            }
        }
    }

    fun deleteSelectedNow() {
        val ids = selectedThreadIds.value.toList()
        if (ids.isEmpty()) return
        selectedThreadIds.value = emptySet()
        viewModelScope.launch {
            repository.deleteThreadsPermanently(ids)
                .onSuccess { count -> _toastMessage.tryEmit("Deleted $count conversation(s)") }
                .onFailure { err -> _toastMessage.tryEmit(err.message ?: "Delete failed") }
        }
    }

    fun cleanupCurrentCategoryNow() {
        val cat = selectedFilter.value.category ?: return
        viewModelScope.launch {
            repository.cleanupCategoryNow(cat)
                .onSuccess { count ->
                    _toastMessage.tryEmit(
                        if (count == 0) "Nothing to clean up in ${cat.displayName}"
                        else "Deleted $count message(s) from ${cat.displayName}"
                    )
                }
                .onFailure { err ->
                    _toastMessage.tryEmit(err.message ?: "Cleanup failed")
                }
        }
    }

    fun cleanupReadOtpsNow() {
        viewModelScope.launch {
            repository.cleanupReadOtpsNow()
                .onSuccess { count ->
                    _toastMessage.tryEmit(
                        if (count == 0) "No read OTPs to delete"
                        else "Deleted $count read OTP(s)"
                    )
                }
                .onFailure { err ->
                    _toastMessage.tryEmit(err.message ?: "Cleanup failed")
                }
        }
    }

    fun refreshSimsAndSync(forceFull: Boolean = false) {
        activeSims.value = repository.getActiveSims()
        viewModelScope.launch {
            repository.syncInbox(forceFull = forceFull)
        }
    }
}
