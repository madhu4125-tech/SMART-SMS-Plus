package com.smartsmsplus.ui.conversation

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DeliveryStatus
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.domain.model.SmsDirection
import com.smartsmsplus.domain.model.SmsMessage
import com.smartsmsplus.ui.components.MonogramAvatar
import com.smartsmsplus.ui.components.SimBadge
import com.smartsmsplus.ui.theme.LocalExtraColors
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    state: ConversationUiState,
    onBack: () -> Unit,
    onTogglePin: () -> Unit,
    onCycleSim: () -> Unit,
    onSend: (String) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val thread = state.thread

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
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
                            Text(
                                text = thread?.displayName ?: "Conversation",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (thread != null) {
                                Text(
                                    text = "${thread.category.displayName} · ${thread.rawAddress}",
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
                    MessageBubble(message = message, sims = state.activeSims)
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
}

@Composable
private fun MessageBubble(
    message: SmsMessage,
    sims: List<SimInfo>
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

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(bubbleShape)
                .background(if (isOutgoing) extras.bubbleOut else extras.bubbleIn)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = message.body,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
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
    val selectedSimLabel = if (activeSims.size > 1) {
        activeSims.firstOrNull { it.subId == selectedSubId }?.displayLabel ?: "SIM 1"
    } else {
        null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectedSimLabel != null) {
            SimBadge(
                label = selectedSimLabel,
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
