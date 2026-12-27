package com.smartsmsplus.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartsmsplus.data.prefs.PrefsRepository
import com.smartsmsplus.data.repository.SmsRepository
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SmsMessage
import com.smartsmsplus.domain.model.ThreadSummary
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
    val isSending: Boolean = false
)

class ConversationViewModel(
    private val threadId: Long,
    private val repository: SmsRepository,
    private val prefsRepository: PrefsRepository
) : ViewModel() {
    private val activeSims = repository.getActiveSims()
    private val selectedSubId = MutableStateFlow(repository.getDefaultSmsSubId())
    private val isSending = MutableStateFlow(false)
    private val mutedSendersFlow = prefsRepository.prefsFlow.map { it.mutedSenders }

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    val uiState: StateFlow<ConversationUiState> = combine(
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
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ConversationUiState(activeSims = activeSims)
    )

    init {
        viewModelScope.launch {
            repository.markThreadRead(threadId)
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

    fun deleteMessage(message: SmsMessage) {
        viewModelScope.launch {
            repository.deleteMessagePermanently(message.smsId, message.threadId)
                .onSuccess { _toastMessage.tryEmit("Message deleted") }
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
            _toastMessage.tryEmit("Moved to ${category.displayName}")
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
