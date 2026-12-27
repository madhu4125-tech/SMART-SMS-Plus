package com.smartsmsplus.ui.conversation

import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartsmsplus.domain.model.ContactSuggestion
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.SimInfo
import com.smartsmsplus.ui.components.SmsSegmentLabel
import com.smartsmsplus.ui.theme.LocalExtraColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewMessageScreen(
    activeSims: List<SimInfo>,
    defaultSubId: Int,
    initialRecipient: String = "",
    initialBody: String = "",
    isSending: Boolean = false,
    onSearchContacts: suspend (String) -> List<ContactSuggestion> = { emptyList() },
    onBack: () -> Unit,
    onSend: (recipient: String, body: String, subId: Int) -> Unit
) {
    val context = LocalContext.current
    val recipientFocusRequester = remember { FocusRequester() }
    var recipient by remember { mutableStateOf(initialRecipient) }
    var pickedContactName by remember { mutableStateOf<String?>(null) }
    var suggestions by remember { mutableStateOf<List<ContactSuggestion>>(emptyList()) }
    var showSuggestions by remember { mutableStateOf(false) }
    var searchedQuery by remember { mutableStateOf("") }
    var body by remember { mutableStateOf(initialBody) }
    var selectedSubId by remember {
        mutableIntStateOf(
            if (activeSims.any { it.subId == defaultSubId }) defaultSubId
            else activeSims.firstOrNull()?.subId ?: -1
        )
    }

    val hasValidRecipient = recipient.any { it.isDigit() }

    LaunchedEffect(Unit) {
        if (initialRecipient.isBlank()) {
            runCatching { recipientFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(recipient, showSuggestions) {
        val query = recipient.trim()
        if (!showSuggestions || query.isEmpty()) {
            suggestions = emptyList()
            searchedQuery = ""
            return@LaunchedEffect
        }
        delay(120)
        val matches = withContext(Dispatchers.IO) {
            onSearchContacts(query)
        }
        suggestions = matches
        searchedQuery = query
    }

    // Native Android phone-number contact picker kept as a fallback alongside inline search.
    val contactPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val contactUri = result.data?.data ?: return@rememberLauncherForActivityResult
            runCatching {
                context.contentResolver.query(
                    contactUri,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val number = cursor.getString(0)?.trim().orEmpty()
                        val name = cursor.getString(1)?.trim()?.takeIf { it.isNotEmpty() }
                        if (number.isNotEmpty()) {
                            recipient = number
                            pickedContactName = name
                            showSuggestions = false
                            suggestions = emptyList()
                            searchedQuery = ""
                        }
                    }
                }
            }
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
                title = { Text("New message") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = recipient,
                onValueChange = {
                    recipient = it
                    pickedContactName = null
                    showSuggestions = it.trim().isNotEmpty()
                },
                label = { Text("To (name, label, or number)") },
                supportingText = when {
                    pickedContactName != null -> {
                        { Text("Selected: $pickedContactName") }
                    }
                    showSuggestions &&
                        !hasValidRecipient &&
                        searchedQuery == recipient.trim() &&
                        suggestions.isEmpty() -> {
                        { Text("No matching contacts — enter a phone number or tap Contacts") }
                    }
                    else -> null
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (recipient.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    recipient = ""
                                    pickedContactName = null
                                    showSuggestions = false
                                    suggestions = emptyList()
                                    searchedQuery = ""
                                    runCatching { recipientFocusRequester.requestFocus() }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear recipient",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                val pickIntent = Intent(
                                    Intent.ACTION_PICK,
                                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                                )
                                runCatching { contactPickerLauncher.launch(pickIntent) }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Contacts,
                                contentDescription = "Choose from contacts",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(recipientFocusRequester)
            )

            AnimatedVisibility(visible = showSuggestions && suggestions.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(16.dp)
                        )
                        .verticalScroll(rememberScrollState())
                ) {
                    suggestions.forEachIndexed { index, item ->
                        ContactSuggestionRow(
                            suggestion = item,
                            onClick = {
                                recipient = item.number
                                pickedContactName = item.name
                                showSuggestions = false
                                suggestions = emptyList()
                                searchedQuery = ""
                            }
                        )
                        if (index < suggestions.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                        }
                    }
                }
            }

            if (activeSims.size > 1) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Send from SIM",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    activeSims.forEach { sim ->
                        SimSelectorChip(
                            sim = sim,
                            selected = sim.subId == selectedSubId,
                            onClick = { selectedSubId = sim.subId }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("Message") },
                supportingText = if (body.isNotEmpty()) {
                    {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            SmsSegmentLabel(
                                text = body,
                                modifier = Modifier.align(Alignment.CenterEnd)
                            )
                        }
                    }
                } else {
                    null
                },
                minLines = 4,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = { onSend(recipient, body, selectedSubId) },
                enabled = hasValidRecipient && body.isNotBlank() && !isSending,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null)
                Text(if (isSending) "  Sending…" else "  Send SMS")
            }
        }
    }
}

@Composable
private fun ContactSuggestionRow(
    suggestion: ContactSuggestion,
    onClick: () -> Unit
) {
    val subtitle = if (!suggestion.label.isNullOrBlank()) {
        "${suggestion.label} · ${suggestion.number}"
    } else {
        suggestion.number
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = DisplayFormatters.monogramInitial(suggestion.name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = suggestion.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SimSelectorChip(
    sim: SimInfo,
    selected: Boolean,
    onClick: () -> Unit
) {
    val isDark = LocalExtraColors.current.isDark
    val dotColor = when (sim.slotIndex) {
        0 -> if (isDark) Color(0xFF2DD4BF) else Color(0xFF0D9488)
        1 -> if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
        else -> MaterialTheme.colorScheme.primary
    }
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = sim.displayLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
