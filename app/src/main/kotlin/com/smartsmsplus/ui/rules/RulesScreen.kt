package com.smartsmsplus.ui.rules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.smartsmsplus.data.db.BlockedKeywordEntity
import com.smartsmsplus.data.db.SenderRuleEntity
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(
    senderRules: List<SenderRuleEntity>,
    blockedKeywords: List<BlockedKeywordEntity>,
    onBack: () -> Unit,
    onAddSenderRule: (normalizedSender: String, category: Category) -> Unit,
    onDeleteSenderRule: (normalizedSender: String) -> Unit,
    onAddBlockedKeyword: (keyword: String, isRegex: Boolean) -> Unit,
    onDeleteBlockedKeyword: (id: Long) -> Unit,
    onReapplyRules: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddSenderDialog by remember { mutableStateOf(false) }
    var showAddKeywordDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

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
                title = { Text("Rules & Blocked") },
                actions = {
                    IconButton(
                        onClick = {
                            onReapplyRules()
                            scope.launch {
                                snackbarHostState.showSnackbar("Re-applying rules to inbox…")
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Re-apply rules")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (selectedTab == 0) showAddSenderDialog = true else showAddKeywordDialog = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add rule")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Sender rules (${senderRules.size})") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Blocked keywords (${blockedKeywords.size})") }
                )
            }

            if (selectedTab == 0) {
                if (senderRules.isEmpty()) {
                    EmptyHint("No custom sender rules yet. Use 'Move to…' on any conversation or tap + to add one.")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(senderRules, key = { it.normalizedSender }) { rule ->
                            val category = Category.fromStored(rule.category)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rule.normalizedSender,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "Always → ${category.displayName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onDeleteSenderRule(rule.normalizedSender) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete rule")
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                    }
                }
            } else {
                if (blockedKeywords.isEmpty()) {
                    EmptyHint("No blocked keywords yet. Matches go to Spam (OTPs and transactions are still safety-lifted).")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(blockedKeywords, key = { it.id }) { kw ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = kw.keyword,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = if (kw.isRegex) "Regex pattern → Spam" else "Keyword → Spam",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onDeleteBlockedKeyword(kw.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete keyword")
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }

    if (showAddSenderDialog) {
        var senderInput by remember { mutableStateOf("") }
        var category by remember { mutableStateOf(Category.TRANSACTIONS) }
        AlertDialog(
            onDismissRequest = { showAddSenderDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Add sender rule") },
            text = {
                Column {
                    OutlinedTextField(
                        value = senderInput,
                        onValueChange = { senderInput = it },
                        label = { Text("Sender ID or number (e.g. HDFCBK)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Category.entries.forEach { cat ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { category = cat }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = category == cat, onClick = { category = cat })
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(cat.displayName)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val normalized = DisplayFormatters.normalizeSenderKey(senderInput)
                        if (normalized.isNotBlank()) {
                            onAddSenderRule(normalized, category)
                        }
                        showAddSenderDialog = false
                    },
                    enabled = senderInput.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddSenderDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddKeywordDialog) {
        var keywordInput by remember { mutableStateOf("") }
        var isRegex by remember { mutableStateOf(false) }
        var errorText by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddKeywordDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Block keyword") },
            text = {
                Column {
                    OutlinedTextField(
                        value = keywordInput,
                        onValueChange = {
                            keywordInput = it
                            errorText = null
                        },
                        label = { Text(if (isRegex) "Regex pattern" else "Word or phrase") },
                        isError = errorText != null,
                        supportingText = errorText?.let { msg -> { Text(msg) } },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Use regex", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = isRegex,
                            onCheckedChange = {
                                isRegex = it
                                errorText = null
                            }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = keywordInput.trim()
                        if (isRegex) {
                            val validation = com.smartsmsplus.domain.categorizer.RuleEngine.validateRegexPattern(cleaned)
                            if (validation.isFailure) {
                                errorText = validation.exceptionOrNull()?.message ?: "Invalid regex pattern"
                                return@Button
                            }
                        } else if (cleaned.length > com.smartsmsplus.domain.categorizer.RuleEngine.MAX_REGEX_LENGTH) {
                            errorText = "Keyword is too long"
                            return@Button
                        }
                        if (cleaned.isNotEmpty()) {
                            onAddBlockedKeyword(cleaned, isRegex)
                        }
                        showAddKeywordDialog = false
                    },
                    enabled = keywordInput.isNotBlank()
                ) { Text("Block") }
            },
            dismissButton = {
                TextButton(onClick = { showAddKeywordDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
