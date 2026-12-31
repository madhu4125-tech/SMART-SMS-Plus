package com.smartsmsplus.ui.conversation

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.util.Patterns
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.Event
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.model.SmsMessage
import com.smartsmsplus.ui.components.MonogramAvatar
import com.smartsmsplus.ui.components.MoveToCategoryDialog
import com.smartsmsplus.ui.components.OtpCopyChip
import com.smartsmsplus.ui.components.SimBadge
import com.smartsmsplus.ui.reminders.ReminderDraftInput
import com.smartsmsplus.ui.reminders.ReminderEditorDialog
import com.smartsmsplus.ui.theme.LocalExtraColors
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    state: ConversationUiState,
    toastFlow: SharedFlow<String>,
    focusSmsId: Long = -1L,
    onBack: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleStar: (SmsMessage) -> Unit,
    onToggleSelectMessage: (Long) -> Unit,
    onSelectAllMessages: () -> Unit,
    onClearSelection: () -> Unit,
    onStarSelected: (Boolean) -> Unit,
    onDeleteMessage: (SmsMessage) -> Unit,
    onDeleteSelected: () -> Unit,
    onRetryMessage: (SmsMessage) -> Unit,
    onMoveSenderTo: (Category, Boolean) -> Unit,
    onBuildReminderDraft: (SmsMessage) -> ReminderDraftInput,
    onSaveReminder: (ReminderDraftInput) -> Unit,
    onCycleSim: () -> Unit,
    onSend: (String) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showWhyDialog by remember { mutableStateOf(false) }
    var showSenderDetailsDialog by remember { mutableStateOf(false) }
    var activeMessageActions by remember { mutableStateOf<SmsMessage?>(null) }
    var partialCopyMessage by remember { mutableStateOf<SmsMessage?>(null) }
    var deleteConfirmMessage by remember { mutableStateOf<SmsMessage?>(null) }
    var showDeleteSelectedDialog by remember { mutableStateOf(false) }
    var reminderDraft by remember { mutableStateOf<ReminderDraftInput?>(null) }
    var pendingOpenUrl by remember { mutableStateOf<String?>(null) }
    var didHandleFocus by remember(focusSmsId) { mutableStateOf(false) }
    var highlightedSmsId by remember(focusSmsId) { mutableStateOf(-1L) }

    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val thread = state.thread
    val inSelectionMode = state.selectedMessageIds.isNotEmpty()
    val selectedMessages = remember(state.messages, state.selectedMessageIds) {
        state.messages.filter { it.smsId in state.selectedMessageIds }
    }
    val allSelectedStarred = selectedMessages.isNotEmpty() && selectedMessages.all { it.isStarred }

    BackHandler(enabled = inSelectionMode) {
        onClearSelection()
    }

    LaunchedEffect(toastFlow) {
        toastFlow.collect { msg ->
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(state.messages.size, focusSmsId) {
        if (state.messages.isEmpty()) return@LaunchedEffect
        if (focusSmsId > 0L && !didHandleFocus) {
            val targetIdx = state.messages.indexOfFirst { it.smsId == focusSmsId }
            if (targetIdx >= 0) {
                didHandleFocus = true
                highlightedSmsId = focusSmsId
                listState.scrollToItem(targetIdx)
                kotlinx.coroutines.delay(2_200L)
                highlightedSmsId = -1L
                return@LaunchedEffect
            }
        }
        if (focusSmsId <= 0L || didHandleFocus) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            if (inSelectionMode) {
                MessageSelectionTopBar(
                    selectedCount = selectedMessages.size,
                    allSelected = selectedMessages.size == state.messages.size && state.messages.isNotEmpty(),
                    allSelectedStarred = allSelectedStarred,
                    onClearSelection = onClearSelection,
                    onSelectAll = onSelectAllMessages,
                    onCopy = {
                        val combined = selectedMessages.joinToString("\n\n") { it.body }
                        clipboardManager.setText(AnnotatedString(combined))
                        val label = if (selectedMessages.size == 1) "message" else "messages"
                        onClearSelection()
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "Copied ${selectedMessages.size} $label",
                                duration = SnackbarDuration.Short
                            )
                        }
                    },
                    onToggleStar = { onStarSelected(!allSelectedStarred) },
                    onDelete = { showDeleteSelectedDialog = true }
                )
            } else {
                ConversationTopBar(
                    thread = thread,
                    isMuted = state.isMuted,
                    showOverflowMenu = showOverflowMenu,
                    onSetOverflowMenu = { showOverflowMenu = it },
                    onBack = onBack,
                    onTogglePin = onTogglePin,
                    onToggleMute = onToggleMute,
                    onShowMoveDialog = { showMoveDialog = true },
                    onShowWhyDialog = { showWhyDialog = true },
                    onShowSenderDetails = { showSenderDetailsDialog = true }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.messages, key = { it.smsId }) { message ->
                    val isSelected = message.smsId in state.selectedMessageIds
                    MessageBubble(
                        message = message,
                        sims = state.activeSims,
                        isHighlighted = message.smsId == highlightedSmsId,
                        inSelectionMode = inSelectionMode,
                        isSelected = isSelected,
                        onClick = {
                            if (inSelectionMode) {
                                onToggleSelectMessage(message.smsId)
                            }
                        },
                        onCopyOtp = { code ->
                            if (inSelectionMode) {
                                onToggleSelectMessage(message.smsId)
                            } else {
                                com.smartsmsplus.notification.OtpClipboardHelper.copyOtp(context, code)
                                scope.launch {
                                    snackbarHostState.showSnackbar("Copied OTP (clears in 60s)", duration = SnackbarDuration.Short)
                                }
                            }
                        },
                        onConfirmUrl = { url -> pendingOpenUrl = url },
                        onRetry = { onRetryMessage(message) },
                        onLongClick = {
                            if (inSelectionMode) {
                                onToggleSelectMessage(message.smsId)
                            } else {
                                activeMessageActions = message
                            }
                        }
                    )
                }
            }

            if (!inSelectionMode) {
                ComposerBar(
                    draft = draft,
                    activeSims = state.activeSims,
                    selectedSubId = state.selectedSubId,
                    onDraftChange = { draft = it },
                    onCycleSim = onCycleSim,
                    onSend = {
                        onSend(draft)
                        draft = ""
                    }
                )
            }
        }
    }

    // Long-press action dialog for a message bubble
    activeMessageActions?.let { msg ->
        MessageActionsDialog(
            message = msg,
            onDismiss = { activeMessageActions = null },
            onSelectMessages = {
                activeMessageActions = null
                onToggleSelectMessage(msg.smsId)
            },
            onSelectText = {
                activeMessageActions = null
                partialCopyMessage = msg
            },
            onCopyAll = {
                clipboardManager.setText(AnnotatedString(msg.body))
                activeMessageActions = null
                scope.launch {
                    snackbarHostState.showSnackbar("Copied message", duration = SnackbarDuration.Short)
                }
            },
            onToggleStar = {
                onToggleStar(msg)
                activeMessageActions = null
            },
            onAddReminder = {
                activeMessageActions = null
                reminderDraft = onBuildReminderDraft(msg)
            },
            onDelete = {
                activeMessageActions = null
                deleteConfirmMessage = msg
            }
        )
    }

    // Partial copy dialog using native Android drag handles inside SelectionContainer
    partialCopyMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { partialCopyMessage = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Select text") },
            text = {
                SelectionContainer {
                    Text(
                        text = msg.body,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(msg.body))
                        partialCopyMessage = null
                        scope.launch {
                            snackbarHostState.showSnackbar("Copied full message", duration = SnackbarDuration.Short)
                        }
                    }
                ) {
                    Text("Copy all")
                }
            },
            dismissButton = {
                TextButton(onClick = { partialCopyMessage = null }) {
                    Text("Done")
                }
            }
        )
    }

    deleteConfirmMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { deleteConfirmMessage = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Delete message?") },
            text = { Text("This permanently deletes the message from your SMS inbox.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteMessage(msg)
                        deleteConfirmMessage = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmMessage = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteSelectedDialog && selectedMessages.isNotEmpty()) {
        DeleteSelectedMessagesDialog(
            count = selectedMessages.size,
            onDismiss = { showDeleteSelectedDialog = false },
            onConfirm = {
                showDeleteSelectedDialog = false
                onDeleteSelected()
            }
        )
    }

    if (showMoveDialog && thread != null) {
        MoveToCategoryDialog(
            title = "Move ${thread.displayName} to…",
            initialCategory = thread.category,
            onDismiss = { showMoveDialog = false },
            onConfirm = { cat, applyExisting ->
                showMoveDialog = false
                onMoveSenderTo(cat, applyExisting)
            }
        )
    }

    if (showWhyDialog) {
        WhyMessageDialog(
            messages = state.messages,
            thread = thread,
            onDismiss = { showWhyDialog = false }
        )
    }

    SenderDetailsDialog(
        visible = showSenderDetailsDialog,
        thread = thread,
        messages = state.messages,
        activeSims = state.activeSims,
        isMuted = state.isMuted,
        onCopySender = { value ->
            clipboardManager.setText(AnnotatedString(value))
            scope.launch {
                snackbarHostState.showSnackbar(
                    "Copied $value",
                    duration = SnackbarDuration.Short
                )
            }
        },
        onDismiss = { showSenderDetailsDialog = false }
    )

    OpenLinkConfirmDialog(
        url = pendingOpenUrl,
        onDismiss = { pendingOpenUrl = null },
        onConfirm = { url ->
            pendingOpenUrl = null
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
    )

    reminderDraft?.let { draft ->
        ReminderEditorDialog(
            initial = draft,
            dialogTitle = "Add reminder",
            onDismiss = { reminderDraft = null },
            onSave = { updated ->
                reminderDraft = null
                onSaveReminder(updated)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationTopBar(
    thread: com.smartsmsplus.domain.model.ThreadSummary?,
    isMuted: Boolean,
    showOverflowMenu: Boolean,
    onSetOverflowMenu: (Boolean) -> Unit,
    onBack: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onShowMoveDialog: () -> Unit,
    onShowWhyDialog: () -> Unit,
    onShowSenderDetails: () -> Unit
) {
    val context = LocalContext.current
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background
        ),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = thread != null, onClick = onShowSenderDetails)
                    .padding(end = 6.dp, top = 2.dp, bottom = 2.dp)
            ) {
                MonogramAvatar(
                    displayName = thread?.displayName ?: "SMS",
                    category = thread?.category ?: Category.PERSONAL,
                    size = 36.dp,
                    rawAddress = thread?.rawAddress
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = thread?.displayName ?: "Conversation",
                            style = MaterialTheme.typography.titleMedium,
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
                    if (thread != null) {
                        val subtitleAddress = formatSenderAddress(thread.rawAddress)
                        Text(
                            text = "${thread.category.displayName} · $subtitleAddress",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        actions = {
            if (thread != null && RuleEngine.looksNumericAddress(thread.rawAddress)) {
                IconButton(
                    onClick = {
                        val dialable = DisplayFormatters.formatDialableNumber(thread.rawAddress)
                        if (dialable.isNotEmpty()) {
                            val dialIntent = Intent(
                                Intent.ACTION_DIAL,
                                Uri.fromParts("tel", dialable, null)
                            )
                            runCatching { context.startActivity(dialIntent) }
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Call,
                        contentDescription = "Call",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onTogglePin) {
                Icon(
                    imageVector = Icons.Outlined.PushPin,
                    contentDescription = "Pin conversation",
                    tint = if (thread?.isPinned == true) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Box {
                IconButton(onClick = { onSetOverflowMenu(true) }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                }
                DropdownMenu(
                    expanded = showOverflowMenu,
                    onDismissRequest = { onSetOverflowMenu(false) }
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(if (isMuted) "Unmute notifications" else "Mute notifications")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isMuted) {
                                    Icons.Outlined.NotificationsActive
                                } else {
                                    Icons.Outlined.NotificationsOff
                                },
                                contentDescription = null
                            )
                        },
                        onClick = {
                            onSetOverflowMenu(false)
                            onToggleMute()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move to…") },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null)
                        },
                        onClick = {
                            onSetOverflowMenu(false)
                            onShowMoveDialog()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Why did this land here?") },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = null)
                        },
                        onClick = {
                            onSetOverflowMenu(false)
                            onShowWhyDialog()
                        }
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    allSelectedStarred: Boolean,
    onClearSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onToggleStar: () -> Unit,
    onDelete: () -> Unit
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        navigationIcon = {
            IconButton(onClick = onClearSelection) {
                Icon(Icons.Outlined.Close, contentDescription = "Cancel selection")
            }
        },
        title = {
            Text(
                text = "$selectedCount selected",
                style = MaterialTheme.typography.titleMedium
            )
        },
        actions = {
            if (!allSelected) {
                IconButton(onClick = onSelectAll) {
                    Icon(
                        imageVector = Icons.Outlined.SelectAll,
                        contentDescription = "Select all"
                    )
                }
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy selected"
                )
            }
            IconButton(onClick = onToggleStar) {
                Icon(
                    imageVector = if (allSelectedStarred) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                    contentDescription = if (allSelectedStarred) "Unstar selected" else "Star selected",
                    tint = if (allSelectedStarred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete selected",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    )
}

@Composable
private fun DeleteSelectedMessagesDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val noun = if (count == 1) "message" else "messages"
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Delete $count $noun?") },
        text = { Text("This permanently deletes the selected $noun from your SMS inbox.") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun WhyMessageDialog(
    messages: List<SmsMessage>,
    thread: com.smartsmsplus.domain.model.ThreadSummary?,
    onDismiss: () -> Unit
) {
    val latestIncoming = messages.lastOrNull { it.direction == SmsDirection.INCOMING }
    val reason = latestIncoming?.matchReason ?: "No incoming messages yet"
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Why did this land here?") },
        text = {
            Column {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodyLarge
                )
                if (thread != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Normalized sender key: ${thread.normalizedSender}\nRaw ID: ${thread.rawAddress}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it")
            }
        }
    )
}

@Composable
private fun SenderDetailsDialog(
    visible: Boolean,
    thread: com.smartsmsplus.domain.model.ThreadSummary?,
    messages: List<SmsMessage>,
    activeSims: List<SimInfo>,
    isMuted: Boolean,
    onCopySender: (String) -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible || thread == null) return
    val context = LocalContext.current
    val isNumeric = RuleEngine.looksNumericAddress(thread.rawAddress)
    val displayAddress = formatSenderAddress(thread.rawAddress)
    val matchedSim = if (thread.preferredSubId > 0) {
        activeSims.firstOrNull { it.subId == thread.preferredSubId }
    } else {
        null
    }
    val latestReason = messages.lastOrNull { it.direction == SmsDirection.INCOMING }?.matchReason
    val statusParts = buildList {
        add(thread.category.displayName)
        if (thread.isPinned) add("Pinned")
        if (isMuted) add("Muted")
    }
    val messageLabel = if (messages.size == 1) "1 message" else "${messages.size} messages"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonogramAvatar(
                    displayName = thread.displayName,
                    category = thread.category,
                    size = 52.dp,
                    isPinned = thread.isPinned,
                    rawAddress = thread.rawAddress
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    SelectionContainer {
                        Text(
                            text = thread.displayName,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = statusParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SenderDetailRow(
                        label = if (isNumeric) "Phone number" else "Sender ID",
                        value = displayAddress,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onCopySender(displayAddress) }) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Copy",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (thread.normalizedSender != thread.rawAddress) {
                    SenderDetailRow(
                        label = "Normalized key",
                        value = thread.normalizedSender
                    )
                }
                if (matchedSim != null) {
                    SenderDetailRow(
                        label = "SIM",
                        value = matchedSim.displayLabel
                    )
                }
                SenderDetailRow(
                    label = "Conversation",
                    value = messageLabel
                )
                if (!latestReason.isNullOrBlank()) {
                    SenderDetailRow(
                        label = "Category reason",
                        value = latestReason
                    )
                }
            }
        },
        dismissButton = if (isNumeric) {
            {
                TextButton(
                    onClick = {
                        val dialable = DisplayFormatters.formatDialableNumber(thread.rawAddress)
                        if (dialable.isNotEmpty()) {
                            val dialIntent = Intent(
                                Intent.ACTION_DIAL,
                                Uri.fromParts("tel", dialable, null)
                            )
                            runCatching { context.startActivity(dialIntent) }
                        }
                    }
                ) {
                    Text("Call")
                }
            }
        } else {
            null
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun SenderDetailRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SelectionContainer {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun formatSenderAddress(rawAddress: String): String =
    if (RuleEngine.looksNumericAddress(rawAddress)) {
        DisplayFormatters.formatDialableNumber(rawAddress).ifEmpty { rawAddress }
    } else {
        rawAddress
    }

@Composable
private fun OpenLinkConfirmDialog(
    url: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    if (url.isNullOrBlank()) return
    val isInsecureHttp = url.startsWith("http://", ignoreCase = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Open external link?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isInsecureHttp) {
                        "Warning: This link uses unencrypted HTTP. Only open it if you trust the sender."
                    } else {
                        "Verify the web address before opening it in your browser."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isInsecureHttp) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                SelectionContainer {
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(url) }) {
                Text("Open")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun MessageActionsDialog(
    message: SmsMessage,
    onDismiss: () -> Unit,
    onSelectMessages: () -> Unit,
    onSelectText: () -> Unit,
    onCopyAll: () -> Unit,
    onToggleStar: () -> Unit,
    onAddReminder: () -> Unit,
    onDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Message actions") },
        text = {
            Column {
                ActionRow(Icons.Outlined.CheckCircle, "Select messages", onSelectMessages)
                ActionRow(Icons.Outlined.SelectAll, "Select text (copy part)", onSelectText)
                ActionRow(Icons.Outlined.ContentCopy, "Copy all", onCopyAll)
                ActionRow(
                    if (message.isStarred) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                    if (message.isStarred) "Unstar" else "Star",
                    onToggleStar
                )
                ActionRow(Icons.Outlined.Event, "Add reminder", onAddReminder)
                ActionRow(Icons.Outlined.DeleteOutline, "Delete permanently", onDelete)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun ActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: SmsMessage,
    sims: List<SimInfo>,
    isHighlighted: Boolean,
    inSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onConfirmUrl: (String) -> Unit,
    onRetry: () -> Unit,
    onLongClick: () -> Unit
) {
    val isOutgoing = message.direction == SmsDirection.OUTGOING
    val extras = LocalExtraColors.current
    val context = LocalContext.current
    val dateText = DisplayFormatters.formatSmsDate(message.timestamp)
    val timeText = "$dateText · ${DateFormat.getTimeFormat(context).format(Date(message.timestamp))}"
    val simLabel = if (sims.size > 1 && message.subId > 0) {
        sims.firstOrNull { it.subId == message.subId }?.displayLabel
    } else {
        null
    }

    val bubbleShape = if (isOutgoing) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    }

    val linkColor = MaterialTheme.colorScheme.primary
    val annotatedBody = remember(message.body, linkColor) {
        buildLinkifiedText(message.body, linkColor) { target ->
            if (inSelectionMode) {
                onClick()
            } else if (target.startsWith("http://", true) || target.startsWith("https://", true)) {
                onConfirmUrl(target)
            } else {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                }
            }
        }
    }

    val borderModifier = if (isHighlighted || isSelected) {
        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, bubbleShape)
    } else {
        Modifier
    }

    val rowModifier = if (isSelected) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
    } else {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
    }

    Row(
        modifier = rowModifier
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(vertical = if (inSelectionMode) 4.dp else 0.dp, horizontal = if (inSelectionMode) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (inSelectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
        }

        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 304.dp)
                    .clip(bubbleShape)
                    .then(borderModifier)
                    .background(if (isOutgoing) extras.bubbleOut else extras.bubbleIn)
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = annotatedBody,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
            )
            if (!isOutgoing && !message.otpCode.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                OtpCopyChip(
                    code = message.otpCode,
                    onCopy = { onCopyOtp(message.otpCode) }
                )
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        MessageBubbleMeta(
            message = message,
            isOutgoing = isOutgoing,
            timeText = timeText,
            simLabel = simLabel
        )
        if (!inSelectionMode && isOutgoing && message.status == DeliveryStatus.FAILED) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Not sent · Tap to retry",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clickable(onClick = onRetry)
                    .padding(vertical = 2.dp, horizontal = 2.dp)
            )
        }
        }
    }
}

@Composable
private fun MessageBubbleMeta(
    message: SmsMessage,
    isOutgoing: Boolean,
    timeText: String,
    simLabel: String?
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (message.isStarred) {
            Icon(
                imageVector = Icons.Outlined.Star,
                contentDescription = "Starred",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        val meta = if (simLabel != null) "$timeText · $simLabel" else timeText
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (isOutgoing) {
            Spacer(modifier = Modifier.width(4.dp))
            val (icon, tint) = when (message.status) {
                DeliveryStatus.DELIVERED -> Icons.Outlined.DoneAll to MaterialTheme.colorScheme.primary
                DeliveryStatus.FAILED -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
                else -> Icons.Outlined.Check to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Icon(
                imageVector = icon,
                contentDescription = message.status.name,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

private fun buildLinkifiedText(
    body: String,
    linkColor: androidx.compose.ui.graphics.Color,
    onOpenUri: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    append(body)
    val style = TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            textDecoration = TextDecoration.Underline
        )
    )

    val urlMatcher = Patterns.WEB_URL.matcher(body)
    while (urlMatcher.find()) {
        val raw = urlMatcher.group() ?: continue
        val uri = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            raw
        } else {
            "https://$raw"
        }
        addLink(
            LinkAnnotation.Clickable(tag = "url", styles = style) {
                onOpenUri(uri)
            },
            start = urlMatcher.start(),
            end = urlMatcher.end()
        )
    }

    val phoneMatcher = Patterns.PHONE.matcher(body)
    while (phoneMatcher.find()) {
        val rawMatch = phoneMatcher.group().orEmpty()
        val dialable = DisplayFormatters.formatDialableNumber(rawMatch)
        if (dialable.count { it.isDigit() } >= 7) {
            addLink(
                LinkAnnotation.Clickable(tag = "tel", styles = style) {
                    onOpenUri(Uri.fromParts("tel", dialable, null).toString())
                },
                start = phoneMatcher.start(),
                end = phoneMatcher.end()
            )
        }
    }
}

@Composable
private fun ComposerBar(
    draft: String,
    activeSims: List<SimInfo>,
    selectedSubId: Int,
    onDraftChange: (String) -> Unit,
    onCycleSim: () -> Unit,
    onSend: () -> Unit
) {
    val selectedSim = if (activeSims.size > 1) {
        activeSims.firstOrNull { it.subId == selectedSubId } ?: activeSims.firstOrNull()
    } else {
        null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        if (draft.isNotEmpty()) {
            com.smartsmsplus.ui.components.SmsSegmentLabel(
                text = draft,
                modifier = Modifier
                    .align(Alignment.End)
                    .padding(end = 16.dp, top = 6.dp)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = if (draft.isNotEmpty()) 4.dp else 8.dp,
                    bottom = 8.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectedSim != null) {
                SimBadge(
                    label = selectedSim.displayLabel,
                    slotIndex = selectedSim.slotIndex,
                    modifier = Modifier
                        .clickable(onClick = onCycleSim)
                        .padding(vertical = 4.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                placeholder = { Text("Text message") },
                singleLine = false,
                maxLines = 4,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        if (draft.isNotBlank()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant
                    )
                    .clickable(enabled = draft.isNotBlank(), onClick = onSend),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Send",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
