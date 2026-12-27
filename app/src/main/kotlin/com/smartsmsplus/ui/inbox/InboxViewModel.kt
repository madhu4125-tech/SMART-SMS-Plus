package com.smartsmsplus.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartsmsplus.data.repository.SmsRepository
import com.smartsmsplus.domain.model.InboxFilter
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SyncState
import com.smartsmsplus.domain.model.ThreadSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InboxUiState(
    val selectedFilter: InboxFilter = InboxFilter.ALL,
    val unreadOnly: Boolean = false,
    val threads: List<ThreadSummary> = emptyList(),
    val unreadCounts: Map<InboxFilter, Int> = emptyMap(),
    val activeSims: List<SimInfo> = emptyList(),
    val syncState: SyncState = SyncState()
)

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModel(
    private val repository: SmsRepository
) : ViewModel() {
    private val selectedFilter = MutableStateFlow(InboxFilter.ALL)
    private val unreadOnly = MutableStateFlow(false)
    private val activeSims = MutableStateFlow(repository.getActiveSims())

    private val allThreadsFlow = repository.observeThreads(InboxFilter.ALL)
    private val filteredThreadsFlow = selectedFilter.flatMapLatest { filter ->
        repository.observeThreads(filter)
    }

    val uiState: StateFlow<InboxUiState> = combine(
        selectedFilter,
        unreadOnly,
        filteredThreadsFlow,
        allThreadsFlow,
        repository.syncState,
        activeSims
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val filter = values[0] as InboxFilter
        val onlyUnread = values[1] as Boolean
        @Suppress("UNCHECKED_CAST")
        val visible = values[2] as List<ThreadSummary>
        @Suppress("UNCHECKED_CAST")
        val all = values[3] as List<ThreadSummary>
        val sync = values[4] as SyncState
        @Suppress("UNCHECKED_CAST")
        val sims = values[5] as List<SimInfo>

        val counts = mutableMapOf<InboxFilter, Int>()
        counts[InboxFilter.ALL] = all.count { it.unreadCount > 0 }
        InboxFilter.entries.filter { it.category != null }.forEach { pill ->
            counts[pill] = all.count { it.category == pill.category && it.unreadCount > 0 }
        }

        InboxUiState(
            selectedFilter = filter,
            unreadOnly = onlyUnread,
            threads = if (onlyUnread) visible.filter { it.unreadCount > 0 } else visible,
            unreadCounts = counts,
            activeSims = sims,
            syncState = sync
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = InboxUiState()
    )

    fun selectFilter(filter: InboxFilter) {
        selectedFilter.value = filter
    }

    fun toggleUnreadOnly() {
        unreadOnly.value = !unreadOnly.value
    }

    fun refreshSimsAndSync(forceFull: Boolean = false) {
        activeSims.value = repository.getActiveSims()
        viewModelScope.launch {
            repository.syncInbox(forceFull = forceFull)
        }
    }
}
