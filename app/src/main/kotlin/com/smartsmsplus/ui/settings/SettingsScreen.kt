package com.smartsmsplus.ui.settings

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.smartsmsplus.BuildConfig
import com.smartsmsplus.data.prefs.UserPrefs
import com.smartsmsplus.domain.cleanup.CleanupPolicy
import com.smartsmsplus.domain.model.ThemeMode
import kotlinx.coroutines.launch

private data class PendingRetentionChange(
    val label: String,
    val onConfirm: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: UserPrefs,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onOtpAutoCopyChange: (Boolean) -> Unit,
    onOtpRetentionChange: (Int) -> Unit,
    onPromoRetentionChange: (Int) -> Unit,
    onSpamRetentionChange: (Int) -> Unit,
    onRunCleanupNow: suspend () -> Result<Int>
) {
    var pendingConfirm by remember { mutableStateOf<PendingRetentionChange?>(null) }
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
                title = { Text("Settings") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SectionHeader("Appearance")

            ThemeOptionRow("AMOLED Dark", prefs.themeMode == ThemeMode.DARK) {
                onThemeModeChange(ThemeMode.DARK)
            }
            ThemeOptionRow("Light", prefs.themeMode == ThemeMode.LIGHT) {
                onThemeModeChange(ThemeMode.LIGHT)
            }
            ThemeOptionRow("Follow system", prefs.themeMode == ThemeMode.SYSTEM) {
                onThemeModeChange(ThemeMode.SYSTEM)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Material You accent", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Follows wallpaper colors while keeping AMOLED black in dark mode.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.useDynamicColor,
                        onCheckedChange = onDynamicColorChange
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SectionHeader("OTP & Notifications")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-copy incoming OTP", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Copies new OTP codes to clipboard automatically (Android 13+ shows a clipboard toast).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = prefs.otpAutoCopy,
                    onCheckedChange = onOtpAutoCopyChange
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Promotions & Spam notification channels are silent by default. Adjust sound anytime in Android App Info → Notifications.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SectionHeader("Permanent Auto-Cleanup")
            Text(
                text = "Runs periodically in the background. Starred messages and pinned threads are never auto-deleted.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))

            RetentionChipGroup(
                title = "Delete OTP messages after",
                options = CleanupPolicy.OTP_HOUR_OPTIONS,
                selectedValue = prefs.otpRetentionHours,
                labelFor = CleanupPolicy::formatHoursLabel,
                onSelect = { hours ->
                    if (hours > 0 && prefs.otpRetentionHours == 0) {
                        pendingConfirm = PendingRetentionChange(
                            label = "OTP messages older than ${CleanupPolicy.formatHoursLabel(hours)}"
                        ) { onOtpRetentionChange(hours) }
                    } else {
                        onOtpRetentionChange(hours)
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            RetentionChipGroup(
                title = "Delete Promotions after",
                options = CleanupPolicy.PROMO_DAY_OPTIONS,
                selectedValue = prefs.promoRetentionDays,
                labelFor = CleanupPolicy::formatDaysLabel,
                onSelect = { days ->
                    if (days > 0 && prefs.promoRetentionDays == 0) {
                        pendingConfirm = PendingRetentionChange(
                            label = "Promotions older than ${CleanupPolicy.formatDaysLabel(days)}"
                        ) { onPromoRetentionChange(days) }
                    } else {
                        onPromoRetentionChange(days)
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            RetentionChipGroup(
                title = "Delete Spam after",
                options = CleanupPolicy.SPAM_DAY_OPTIONS,
                selectedValue = prefs.spamRetentionDays,
                labelFor = CleanupPolicy::formatDaysLabel,
                onSelect = { days ->
                    if (days > 0 && prefs.spamRetentionDays == 0) {
                        pendingConfirm = PendingRetentionChange(
                            label = "Spam older than ${CleanupPolicy.formatDaysLabel(days)}"
                        ) { onSpamRetentionChange(days) }
                    } else {
                        onSpamRetentionChange(days)
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    scope.launch {
                        onRunCleanupNow()
                            .onSuccess { deleted ->
                                snackbarHostState.showSnackbar(
                                    if (deleted == 0) "No expired messages to clean up"
                                    else "Permanently deleted $deleted message(s)"
                                )
                            }
                            .onFailure { err ->
                                snackbarHostState.showSnackbar(err.message ?: "Cleanup failed")
                            }
                    }
                }
            ) {
                Text("Run cleanup now")
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SectionHeader("About")
            Text(
                text = "SMART SMS+ v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = "Local-only SMS processing · Built-in GitHub Releases updater lands in Milestone 4.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    pendingConfirm?.let { confirm ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Enable permanent auto-delete?") },
            text = {
                Text(
                    "SMART SMS+ will permanently delete ${confirm.label} from your inbox. " +
                        "Starred messages and pinned threads are always kept safe."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm.onConfirm()
                        pendingConfirm = null
                    }
                ) {
                    Text("Enable", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
    )
}

@Composable
private fun ThemeOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun RetentionChipGroup(
    title: String,
    options: List<Int>,
    selectedValue: Int,
    labelFor: (Int) -> String,
    onSelect: (Int) -> Unit
) {
    Column {
        Text(text = title, style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = selectedValue == option,
                    onClick = { onSelect(option) },
                    label = { Text(labelFor(option), style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
    }
}
