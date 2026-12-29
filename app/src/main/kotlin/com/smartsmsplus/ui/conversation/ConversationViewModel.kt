package com.smartsmsplus.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartsmsplus.data.prefs.PrefsRepository
import com.smartsmsplus.data.repository.ReminderRepository
import com.smartsmsplus.data.repository.SmsRepository
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.ReminderParseResult
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SmsMessage
import com.smartsmsplus.domain.model.ThreadSummary
import com.smartsmsplus.ui.reminders.ReminderDraftInput
import com.smartsmsplus.ui.reminders.defaultTomorrowMillis
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ConversationUiState(
    val thread: ThreadSummary? = null,
    val messages: List<SmsMessage> = emptyList(),
    val activeSims: List<SimInfo> = emptyList(),
    val selectedSubId: Int = -1,
    val isMuted: Boolean = false,
    val isSending: Boolean = false,
    val selectedMessageIds: Set<Long> = emptySet()
)

class ConversationViewModel(
    private val threadId: Long,
    private val repository: SmsRepository,
    private val reminderRepository: ReminderRepository,
    private val prefsRepository: PrefsRepository
) : ViewModel() {
    private val activeSims = repository.getActiveSims()
    private val selectedSubId = MutableStateFlow(repository.getDefaultSmsSubId())
    private val isSending = MutableStateFlow(false)
    private val selectedMessageIds = MutableStateFlow<Set<Long>>(emptySet())
    private val mutedSendersFlow = prefsRepository.prefsFlow.map { it.mutedSenders }

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    private val baseState = combine(
        repository.observeThread(threadId),
        repository.observeMessages(threadId),
        selectedSubId,
        isSending,
        mutedSendersFlow
    ) { thread, messages, subId, sending, mutedSenders ->
        val effectiveSubId = when {
            subId > 0 -> subId
            (thread?.preferredSubId ?: -1) > 0 -> thread!!.preferredSubId
            else -> activeSims.firstOrNull()?.subId ?: -1
        }
        ConversationUiState(
            thread = thread,
            messages = messages,
            activeSims = activeSims,
            selectedSubId = effectiveSubId,
            isMuted = thread != null && thread.normalizedSender in mutedSenders,
            isSending = sending
        )
    }

    val uiState: StateFlow<ConversationUiState> = combine(
        baseState,
        selectedMessageIds
    ) { base, selected ->
        val validIds = base.messages.mapTo(HashSet()) { it.smsId }
        base.copy(selectedMessageIds = selected.intersect(validIds))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ConversationUiState(activeSims = activeSims)
    )

    init {
        viewModelScope.launch {
            repository.markThreadRead(threadId)
                .onFailure { error ->
                    _toastMessage.tryEmit(error.message ?: "Couldn't update read status")
                }
        }
    }

    fun cycleSim() {
        if (activeSims.size < 2) return
        val currentIdx = activeSims.indexOfFirst { it.subId == uiState.value.selectedSubId }
        val next = activeSims[(currentIdx + 1) % activeSims.size]
        selectedSubId.value = next.subId
        viewModelScope.launch {
            repository.setPreferredSubId(threadId, next.subId)
        }
    }

    fun togglePinned() {
        val current = uiState.value.thread ?: return
        viewModelScope.launch {
            repository.setThreadPinned(threadId, !current.isPinned)
        }
    }

    fun toggleMuteSender() {
        val thread = uiState.value.thread ?: return
        val willMute = !uiState.value.isMuted
        viewModelScope.launch {
            prefsRepository.toggleMutedSender(thread.normalizedSender)
            _toastMessage.tryEmit(
                if (willMute) "Muted notifications from ${thread.displayName}"
                else "Unmuted ${thread.displayName}"
            )
        }
    }

    fun toggleStar(message: SmsMessage) {
        viewModelScope.launch {
            repository.setMessageStarred(message.smsId, !message.isStarred)
        }
    }

    fun toggleSelectMessage(smsId: Long) {
        val current = selectedMessageIds.value
        selectedMessageIds.value = if (smsId in current) current - smsId else current + smsId
    }

    fun selectAllMessages() {
        selectedMessageIds.value = uiState.value.messages.mapTo(LinkedHashSet()) { it.smsId }
    }

    fun clearSelection() {
        selectedMessageIds.value = emptySet()
    }

    fun starSelectedMessages(starred: Boolean) {
        val ids = uiState.value.selectedMessageIds
        if (ids.isEmpty()) return
        selectedMessageIds.value = emptySet()
        viewModelScope.launch {
            repository.setMessagesStarred(ids, starred)
            val label = if (ids.size == 1) "message" else "messages"
            _toastMessage.tryEmit(
                if (starred) "Starred ${ids.size} $label"
                else "Unstarred ${ids.size} $label"
            )
        }
    }

    fun deleteMessage(message: SmsMessage) {
        viewModelScope.launch {
            repository.deleteMessagePermanently(message.smsId, message.threadId)
                .onSuccess { _toastMessage.tryEmit("Message deleted") }
                .onFailure { err -> _toastMessage.tryEmit(err.message ?: "Delete failed") }
        }
    }

    fun deleteSelectedMessages() {
        val ids = uiState.value.selectedMessageIds
        if (ids.isEmpty()) return
        selectedMessageIds.value = emptySet()
        viewModelScope.launch {
            repository.deleteMessagesPermanently(ids, threadId)
                .onSuccess { count ->
                    val label = if (count == 1) "message" else "messages"
                    _toastMessage.tryEmit("Deleted $count $label")
                }
                .onFailure { err -> _toastMessage.tryEmit(err.message ?: "Delete failed") }
        }
    }

    fun retryMessage(message: SmsMessage) {
        viewModelScope.launch {
            repository.retryFailedSms(message, uiState.value.selectedSubId)
                .onSuccess { _toastMessage.tryEmit("Retrying message…") }
                .onFailure { err -> _toastMessage.tryEmit(err.message ?: "Retry failed") }
        }
    }

    fun moveSenderTo(category: Category, applyToExisting: Boolean) {
        val thread = uiState.value.thread ?: return
        viewModelScope.launch {
            repository.overrideSenderCategory(
                normalizedSender = thread.normalizedSender,
                category = category,
                applyToExisting = applyToExisting,
                fallbackThreadIds = listOf(thread.threadId)
            )
            _toastMessage.tryEmit(
                if (applyToExisting) "Moved to ${category.displayName}"
                else "Saved rule for future messages → ${category.displayName}"
            )
        }
    }

    fun buildReminderDraft(message: SmsMessage): ReminderDraftInput {
        val parsed = reminderRepository.parseForPrefill(message.address, message.body, message.timestamp)
        return when (parsed) {
            is ReminderParseResult.Booking -> {
                val parsedIsFuture = parsed.draft.eventTimeMillis > System.currentTimeMillis() - 60 * 60_000L
                ReminderDraftInput(
                    smsId = message.smsId,
                    threadId = message.threadId,
                    type = parsed.draft.type,
                    title = parsed.draft.title,
                    details = parsed.draft.details,
                    referenceId = parsed.draft.referenceId,
                    location = parsed.draft.location,
                    eventTimeMillis = if (parsedIsFuture) parsed.draft.eventTimeMillis else defaultTomorrowMillis(),
                    leadMinutes = parsed.draft.type.defaultLeadMinutes,
                    hasExplicitTime = parsedIsFuture && parsed.draft.hasExplicitTime,
                    hasAmbiguousDate = parsedIsFuture && parsed.draft.hasAmbiguousDate,
                    ambiguityReason = if (parsedIsFuture) parsed.draft.ambiguityReason else null,
                    alternateEventTimeMillis = if (parsedIsFuture) parsed.draft.alternateEventTimeMillis else null
                )
            }
            else -> {
                val suggestedType = reminderRepository.suggestType(message.address, message.body)
                val preview = message.body.replace(Regex("\\s+"), " ").trim().take(80)
                ReminderDraftInput(
                    smsId = message.smsId,
                    threadId = message.threadId,
                    type = suggestedType,
                    title = uiState.value.thread?.displayName?.takeIf { it.isNotBlank() }
                        ?: "${suggestedType.displayName} reminder",
                    details = preview,
                    eventTimeMillis = defaultTomorrowMillis(),
                    leadMinutes = suggestedType.defaultLeadMinutes,
                    hasExplicitTime = false
                )
            }
        }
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
                isManual = true
            )
            _toastMessage.tryEmit("Reminder saved")
        }
    }

    fun sendMessage(body: String) {
        val recipient = uiState.value.thread?.rawAddress ?: return
        if (body.isBlank()) return
        viewModelScope.launch {
            isSending.value = true
            repository.sendSms(recipient, body, uiState.value.selectedSubId)
            isSending.value = false
        }
    }
}
