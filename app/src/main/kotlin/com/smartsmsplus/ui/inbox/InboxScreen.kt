package com.smartsmsplus.ui.inbox

import com.smartsmsplus.domain.model.DisplayFormatters
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Rule
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Event
import com.smartsmsplus.R
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.InboxFilter
import com.smartsmsplus.domain.model.ReminderItem
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.ThreadSummary
import com.smartsmsplus.ui.components.MonogramAvatar
import com.smartsmsplus.ui.components.MoveToCategoryDialog
import com.smartsmsplus.ui.components.OnboardingChecklistCard
import com.smartsmsplus.ui.components.OtpCopyChip
import com.smartsmsplus.ui.components.SimBadge
import com.smartsmsplus.ui.components.SyncProgressBanner
import com.smartsmsplus.ui.reminders.ReminderDraftInput
import com.smartsmsplus.ui.reminders.ReminderEditorDialog
import com.smartsmsplus.ui.reminders.RemindersTabContent
import com.smartsmsplus.ui.theme.LocalExtraColors
import com.smartsmsplus.ui.theme.SmartSmsColors
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    state: InboxUiState,
    toastFlow: SharedFlow<String>,
    isDefaultSms: Boolean,
    hasNotifications: Boolean,
    onRequestDefaultSms: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSelectFilter: (InboxFilter) -> Unit,
    onOpenRemindersTab: () -> Unit,
    onToggleUnreadOnly: () -> Unit,
    onOpenThread: (Long) -> Unit,
    onOpenMessage: (Long, Long) -> Unit,
    onToggleSelectThread: (Long) -> Unit,
    onClearSelection: () -> Unit,
    onToggleThreadRead: (ThreadSummary) -> Unit,
    onMarkSelectedRead: (Boolean) -> Unit,
    onMarkCurrentTabRead: () -> Unit,
    onMoveSelected: (Category, Boolean) -> Unit,
    onStageDelete: (Long) -> Unit,
    onUndoDelete: (Long) -> Unit,
    onCommitPendingDelete: (Long) -> Unit,
    onFlushPendingDeletes: () -> Unit,
    onDeleteSelectedNow: () -> Unit,
    onCleanupCategoryNow: () -> Unit,
    onCleanupReadOtpsNow: () -> Unit,
    onSaveReminder: (ReminderDraftInput) -> Unit,
    onToggleReminderDone: (ReminderItem) -> Unit,
    onDeleteReminder: (ReminderItem) -> Unit,
    onRescanReminders: () -> Unit,
    onNewMessage: () -> Unit,
    onOpenStarred: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenSettings: () -> Unit,
    onSearchTap: () -> Unit
) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var showTabMenu by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var showCleanupConfirm by remember { mutableStateOf(false) }
    var showDeleteReadOtpsConfirm by remember { mutableStateOf(false) }
    var editingReminder by remember { mutableStateOf<ReminderDraftInput?>(null) }

    val inSelectionMode = state.selectedThreadIds.isNotEmpty()
    val canCleanupTab = !state.showReminders && (
        state.selectedFilter == InboxFilter.PROMOTIONS ||
            state.selectedFilter == InboxFilter.SPAM
        )
    val isOtpTab = !state.showReminders && state.selectedFilter == InboxFilter.OTP

    LaunchedEffect(toastFlow) {
        toastFlow.collect { msg ->
            snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
        }
    }

    // Flush any pending swipe-delete if the user navigates away before snackbar dismisses.
    DisposableEffect(Unit) {
        onDispose {
            onFlushPendingDeletes()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Reminders") },
                    icon = { Icon(Icons.Outlined.Event, contentDescription = null) },
                    selected = state.showReminders,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenRemindersTab()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Starred") },
                    icon = { Icon(Icons.Outlined.StarOutline, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenStarred()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Rules & Blocked") },
                    icon = { Icon(Icons.AutoMirrored.Outlined.Rule, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenRules()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Backup & Restore") },
                    icon = { Icon(Icons.Outlined.Backup, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                NavigationDrawerItem(
                    label = { Text("Settings") },
                    icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            floatingActionButton = {
                if (!inSelectionMode) {
                    FloatingActionButton(
                        onClick = {
                            if (state.showReminders) {
                                editingReminder = ReminderDraftInput()
                            } else {
                                onNewMessage()
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Icon(
                            imageVector = if (state.showReminders) Icons.Outlined.Add else Icons.Outlined.Edit,
                            contentDescription = if (state.showReminders) {
                                "Add reminder"
                            } else {
                                stringResource(R.string.new_message)
                            }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (inSelectionMode) {
                    SelectionActionBar(
                        selectedCount = state.selectedThreadIds.size,
                        onClear = onClearSelection,
                        onMarkRead = { onMarkSelectedRead(true) },
                        onMarkUnread = { onMarkSelectedRead(false) },
                        onMove = { showMoveDialog = true },
                        onDelete = { showBulkDeleteConfirm = true }
                    )
                } else {
                    // Gmail-style pill search bar (no profile icon — local-only SMS app)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .height(52.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable(onClick = onSearchTap)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(
                                imageVector = Icons.Outlined.Menu,
                                contentDescription = "Open menu",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = stringResource(R.string.search_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Box {
                            IconButton(onClick = { showTabMenu = true }) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = "Tab actions",
                                    tint = if (!state.showReminders && state.unreadOnly) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            DropdownMenu(
                                expanded = showTabMenu,
                                onDismissRequest = { showTabMenu = false }
                            ) {
                                if (state.showReminders) {
                                    DropdownMenuItem(
                                        text = { Text("Add reminder") },
                                        onClick = {
                                            showTabMenu = false
                                            editingReminder = ReminderDraftInput()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rescan SMS for reminders") },
                                        onClick = {
                                            showTabMenu = false
                                            onRescanReminders()
                                        }
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("Mark all read") },
                                        onClick = {
                                            showTabMenu = false
                                            onMarkCurrentTabRead()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Unread only") },
                                        trailingIcon = if (state.unreadOnly) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = "Active",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            showTabMenu = false
                                            onToggleUnreadOnly()
                                        }
                                    )
                                    if (isOtpTab) {
                                        DropdownMenuItem(
                                            text = { Text("Delete read OTPs") },
                                            onClick = {
                                                showTabMenu = false
                                                showDeleteReadOtpsConfirm = true
                                            }
                                        )
                                    }
                                    if (canCleanupTab) {
                                        DropdownMenuItem(
                                            text = { Text("Clean up ${state.selectedFilter.label} now") },
                                            onClick = {
                                                showTabMenu = false
                                                showCleanupConfirm = true
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // All pill, Reminders pill, and 6 category pills
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        CategoryPill(
                            label = InboxFilter.ALL.label,
                            selected = !state.showReminders && state.selectedFilter == InboxFilter.ALL,
                            unreadCount = state.unreadCounts[InboxFilter.ALL] ?: 0,
                            onClick = { onSelectFilter(InboxFilter.ALL) }
                        )
                    }
                    item {
                        CategoryPill(
                            label = "Reminders",
                            selected = state.showReminders,
                            unreadCount = state.upcomingRemindersCount,
                            onClick = onOpenRemindersTab
                        )
                    }
                    items(InboxFilter.entries.filter { it != InboxFilter.ALL }) { filter ->
                        val selected = !state.showReminders && filter == state.selectedFilter
                        val unreadCount = state.unreadCounts[filter] ?: 0
                        CategoryPill(
                            label = filter.label,
                            selected = selected,
                            unreadCount = unreadCount,
                            onClick = { onSelectFilter(filter) }
                        )
                    }
                }

                if (!state.showReminders && state.unreadOnly) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Showing unread only in ${state.selectedFilter.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Show all",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable(onClick = onToggleUnreadOnly)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                if (state.showReminders) {
                    RemindersTabContent(
                        reminders = state.reminders,
                        onOpenSms = { tid, sid ->
                            if (sid != null && sid > 0L) onOpenMessage(tid, sid)
                            else onOpenThread(tid)
                        },
                        onEdit = { item ->
                            editingReminder = ReminderDraftInput(
                                existingId = item.id,
                                smsId = item.smsId,
                                threadId = item.threadId,
                                type = item.type,
                                title = item.title,
                                details = item.details,
                                referenceId = item.referenceId,
                                location = item.location,
                                eventTimeMillis = item.eventTimeMillis,
                                leadMinutes = item.leadMinutes,
                                hasExplicitTime = !com.smartsmsplus.domain.model.ReminderTimeHints.hasMissingTimeNote(item.details),
                                hasAmbiguousDate = item.status == com.smartsmsplus.domain.model.ReminderStatus.NEEDS_CONFIRMATION,
                                ambiguityReason = if (item.status == com.smartsmsplus.domain.model.ReminderStatus.NEEDS_CONFIRMATION) {
                                    if (com.smartsmsplus.domain.model.ReminderTimeHints.hasMissingTimeNote(item.details)) {
                                        "Time not found in SMS — please set a time before scheduling."
                                    } else {
                                        "Date from SMS may be ambiguous — please confirm before scheduling."
                                    }
                                } else {
                                    null
                                }
                            )
                        },
                        onToggleDone = onToggleReminderDone,
                        onDelete = onDeleteReminder
                    )
                } else {
                    OnboardingChecklistCard(
                        isDefaultSms = isDefaultSms,
                        hasNotifications = hasNotifications,
                        onRequestDefaultSms = onRequestDefaultSms,
                        onRequestNotifications = onRequestNotifications,
                        onOpenBatterySettings = onOpenBatterySettings,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )

                    SyncProgressBanner(syncState = state.syncState)

                    if (state.threads.isEmpty() && !state.syncState.isSyncing) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (state.unreadOnly) {
                                    "No unread messages here."
                                } else {
                                    "No messages yet in ${state.selectedFilter.label}."
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                    val topThreadId = state.threads.firstOrNull()?.threadId
                    key(state.selectedFilter, state.unreadOnly) {
                        val listState = rememberLazyListState()
                        val lifecycleOwner = LocalLifecycleOwner.current

                        DisposableEffect(lifecycleOwner) {
                            val observer = LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_START) {
                                    scope.launch { listState.scrollToItem(0) }
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }

                        LaunchedEffect(topThreadId, state.syncState.isSyncing) {
                            if (state.syncState.isSyncing || listState.firstVisibleItemIndex <= 1) {
                                listState.scrollToItem(0)
                            }
                        }

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.threads, key = { it.threadId }) { thread ->
                            val isSelected = thread.threadId in state.selectedThreadIds
                            val isMuted = thread.normalizedSender in state.mutedSenders
                            val hasFailed = thread.threadId in state.failedThreadIds
                            SwipeableThreadRow(
                                thread = thread,
                                sims = state.activeSims,
                                isSelected = isSelected,
                                isMuted = isMuted,
                                hasFailed = hasFailed,
                                swipeEnabled = !inSelectionMode,
                                onToggleRead = { onToggleThreadRead(thread) },
                                onSwipeDelete = {
                                    onStageDelete(thread.threadId)
                                    scope.launch {
                                        val res = snackbarHostState.showSnackbar(
                                            message = "Conversation deleted",
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            onUndoDelete(thread.threadId)
                                        } else {
                                            onCommitPendingDelete(thread.threadId)
                                        }
                                    }
                                },
                                onCopyOtp = { code ->
                                    com.smartsmsplus.notification.OtpClipboardHelper.copyOtp(context, code)
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            message = "Copied OTP (clears in 60s)",
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                                },
                                onClick = {
                                    if (inSelectionMode) {
                                        onToggleSelectThread(thread.threadId)
                                    } else {
                                        onOpenThread(thread.threadId)
                                    }
                                },
                                onLongClick = { onToggleSelectThread(thread.threadId) }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 76.dp)
                            )
                            }
                        }
                    }
                }
                }
            }
        }
    }

    if (showMoveDialog) {
        val initial = state.threads
            .firstOrNull { it.threadId in state.selectedThreadIds }?.category
            ?: Category.PERSONAL
        MoveToCategoryDialog(
            title = "Move ${state.selectedThreadIds.size} conversation(s) to…",
            initialCategory = initial,
            onDismiss = { showMoveDialog = false },
            onConfirm = { cat, applyExisting ->
                showMoveDialog = false
                onMoveSelected(cat, applyExisting)
            }
        )
    }

    if (showBulkDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Permanently delete?") },
            text = {
                Text("Delete ${state.selectedThreadIds.size} selected conversation(s) permanently? This cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBulkDeleteConfirm = false
                        onDeleteSelectedNow()
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showCleanupConfirm) {
        AlertDialog(
            onDismissRequest = { showCleanupConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Clean up ${state.selectedFilter.label}?") },
            text = {
                Text("This permanently deletes all non-starred messages in unpinned ${state.selectedFilter.label} threads.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCleanupConfirm = false
                        onCleanupCategoryNow()
                    }
                ) {
                    Text("Delete permanently", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCleanupConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteReadOtpsConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteReadOtpsConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Delete read OTPs?") },
            text = {
                Text("This permanently deletes all read, non-starred OTP messages in unpinned threads.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteReadOtpsConfirm = false
                        onCleanupReadOtpsNow()
                    }
                ) {
                    Text("Delete permanently", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteReadOtpsConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    editingReminder?.let { draft ->
        ReminderEditorDialog(
            initial = draft,
            dialogTitle = if (draft.existingId == null) "Add reminder" else "Edit reminder",
            onDismiss = { editingReminder = null },
            onSave = { updated ->
                editingReminder = null
                onSaveReminder(updated)
            }
        )
    }
}

@Composable
private fun SelectionActionBar(
    selectedCount: Int,
    onClear: () -> Unit,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .height(52.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClear) {
            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
        }
        Text(
            text = "$selectedCount selected",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onMarkRead) {
            Icon(Icons.Outlined.MarkEmailRead, contentDescription = "Mark read")
        }
        IconButton(onClick = onMarkUnread) {
            Icon(Icons.Outlined.MarkEmailUnread, contentDescription = "Mark unread")
        }
        IconButton(onClick = onMove) {
            Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = "Move to category")
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete selected")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableThreadRow(
    thread: ThreadSummary,
    sims: List<SimInfo>,
    isSelected: Boolean,
    isMuted: Boolean,
    hasFailed: Boolean,
    swipeEnabled: Boolean,
    onToggleRead: () -> Unit,
    onSwipeDelete: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val isDark = LocalExtraColors.current.isDark
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    onToggleRead()
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    onSwipeDelete()
                    true
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = swipeEnabled,
        enableDismissFromEndToStart = swipeEnabled,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val bgColor = when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.primaryContainer
                SwipeToDismissBoxValue.EndToStart -> {
                    if (isDark) SmartSmsColors.DestructiveDark else SmartSmsColors.DestructiveLight
                }
                SwipeToDismissBoxValue.Settled -> Color.Transparent
            }
            val alignment = when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                else -> Alignment.CenterEnd
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = 24.dp),
                contentAlignment = alignment
            ) {
                when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> Icon(
                        imageVector = if (thread.unreadCount > 0) {
                            Icons.Outlined.MarkEmailRead
                        } else {
                            Icons.Outlined.MarkEmailUnread
                        },
                        contentDescription = "Toggle read",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    SwipeToDismissBoxValue.EndToStart -> Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete",
                        tint = Color.White
                    )
                    SwipeToDismissBoxValue.Settled -> Unit
                }
            }
        },
        content = {
            ThreadRow(
                thread = thread,
                sims = sims,
                isSelected = isSelected,
                isMuted = isMuted,
                hasFailed = hasFailed,
                onCopyOtp = onCopyOtp,
                onClick = onClick,
                onLongClick = onLongClick
            )
        }
    )
}

@Composable
private fun CategoryPill(
    label: String,
    selected: Boolean,
    unreadCount: Int,
    onClick: () -> Unit
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.background
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
        if (unreadCount > 0) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThreadRow(
    thread: ThreadSummary,
    sims: List<SimInfo>,
    isSelected: Boolean,
    isMuted: Boolean,
    hasFailed: Boolean,
    onCopyOtp: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val isUnread = thread.unreadCount > 0
    val matchedSim = if (sims.size > 1 && thread.preferredSubId > 0) {
        sims.firstOrNull { it.subId == thread.preferredSubId }
    } else {
        null
    }
    val rowBg = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.background
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.Top
    ) {
        MonogramAvatar(
            displayName = thread.displayName,
            category = thread.category,
            isPinned = thread.isPinned,
            rawAddress = thread.rawAddress
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (matchedSim != null) {
                    SimBadge(
                        label = matchedSim.displayLabel,
                        slotIndex = matchedSim.slotIndex
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = thread.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isMuted) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Outlined.NotificationsOff,
                            contentDescription = "Muted",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = DisplayFormatters.formatSmsDate(thread.lastMessageAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isUnread) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasFailed) {
                    Text(
                        text = "Not sent · ",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    text = thread.snippet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUnread) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (isUnread) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isUnread) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
            if (!thread.lastOtpCode.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                OtpCopyChip(
                    code = thread.lastOtpCode,
                    onCopy = { onCopyOtp(thread.lastOtpCode) }
                )
            }
        }
    }
}
