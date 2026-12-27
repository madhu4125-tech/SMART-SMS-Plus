package com.smartsmsplus.ui.conversation

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.util.Patterns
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.Event
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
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
    onDeleteMessage: (SmsMessage) -> Unit,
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
    var activeMessageActions by remember { mutableStateOf<SmsMessage?>(null) }
    var partialCopyMessage by remember { mutableStateOf<SmsMessage?>(null) }
    var deleteConfirmMessage by remember { mutableStateOf<SmsMessage?>(null) }
    var reminderDraft by remember { mutableStateOf<ReminderDraftInput?>(null) }
    var didHandleFocus by remember(focusSmsId) { mutableStateOf(false) }
    var highlightedSmsId by remember(focusSmsId) { mutableStateOf(-1L) }

    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val thread = state.thread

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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MonogramAvatar(
                            displayName = thread?.displayName ?: "SMS",
                            category = thread?.category ?: Category.PERSONAL,
                            size = 36.dp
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
                                if (state.isMuted) {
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
                                Text(
                                    text = "${thread.category.displayName} · Raw ID: ${thread.rawAddress}",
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
                                val dialable = thread.rawAddress.trim().filter { it.isDigit() || it == '+' }
                                val dialIntent = Intent(
                                    Intent.ACTION_DIAL,
                                    Uri.parse("tel:${Uri.encode(dialable, "+")}")
                                )
                                runCatching { context.startActivity(dialIntent) }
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
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (state.isMuted) "Unmute notifications" else "Mute notifications")
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (state.isMuted) {
                                            Icons.Outlined.NotificationsActive
                                        } else {
                                            Icons.Outlined.NotificationsOff
                                        },
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onToggleMute()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Move to…") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showMoveDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Why did this land here?") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = null)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showWhyDialog = true
                                }
                            )
                        }
                    }
                }
            )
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
                    MessageBubble(
                        message = message,
                        sims = state.activeSims,
                        isHighlighted = message.smsId == highlightedSmsId,
                        onCopyOtp = { code ->
                            clipboardManager.setText(AnnotatedString(code))
                            scope.launch {
                                snackbarHostState.showSnackbar("Copied OTP $code", duration = SnackbarDuration.Short)
                            }
                        },
                        onRetry = { onRetryMessage(message) },
                        onLongClick = { activeMessageActions = message }
                    )
                }
            }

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

    // Long-press action dialog for a message bubble
    activeMessageActions?.let { msg ->
        AlertDialog(
            onDismissRequest = { activeMessageActions = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Message actions") },
            text = {
                Column {
                    ActionRow(Icons.Outlined.SelectAll, "Select text (copy part)") {
                        activeMessageActions = null
                        partialCopyMessage = msg
                    }
                    ActionRow(Icons.Outlined.ContentCopy, "Copy all") {
                        clipboardManager.setText(AnnotatedString(msg.body))
                        activeMessageActions = null
                        scope.launch {
                            snackbarHostState.showSnackbar("Copied message", duration = SnackbarDuration.Short)
                        }
                    }
                    ActionRow(
                        if (msg.isStarred) Icons.Outlined.Star else Icons.Outlined.StarOutline,
                        if (msg.isStarred) "Unstar" else "Star"
                    ) {
                        onToggleStar(msg)
                        activeMessageActions = null
                    }
                    ActionRow(Icons.Outlined.Event, "Add reminder") {
                        activeMessageActions = null
                        reminderDraft = onBuildReminderDraft(msg)
                    }
                    ActionRow(Icons.Outlined.DeleteOutline, "Delete permanently") {
                        activeMessageActions = null
                        deleteConfirmMessage = msg
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { activeMessageActions = null }) {
                    Text("Close")
                }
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
        val latestIncoming = state.messages.lastOrNull { it.direction == SmsDirection.INCOMING }
        val reason = latestIncoming?.matchReason ?: "No incoming messages yet"
        AlertDialog(
            onDismissRequest = { showWhyDialog = false },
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
                TextButton(onClick = { showWhyDialog = false }) {
                    Text("Got it")
                }
            }
        )
    }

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
    onCopyOtp: (String) -> Unit,
    onRetry: () -> Unit,
    onLongClick: () -> Unit
) {
    val isOutgoing = message.direction == SmsDirection.OUTGOING
    val extras = LocalExtraColors.current
    val context = LocalContext.current
    val timeText = DateFormat.getTimeFormat(context).format(Date(message.timestamp))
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
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
            }
        }
    }

    val borderModifier = if (isHighlighted) {
        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, bubbleShape)
    } else {
        Modifier
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 304.dp)
                .clip(bubbleShape)
                .then(borderModifier)
                .background(if (isOutgoing) extras.bubbleOut else extras.bubbleIn)
                .combinedClickable(
                    onClick = {},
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
        if (isOutgoing && message.status == DeliveryStatus.FAILED) {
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
        val digits = phoneMatcher.group().orEmpty().filter { it.isDigit() }
        if (digits.length >= 7) {
            addLink(
                LinkAnnotation.Clickable(tag = "tel", styles = style) {
                    onOpenUri("tel:${phoneMatcher.group()}")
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
