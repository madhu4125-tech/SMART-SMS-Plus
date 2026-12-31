package com.smartsmsplus.ui.settings

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.smartsmsplus.BuildConfig
import com.smartsmsplus.data.backup.RestoreSummary
import com.smartsmsplus.data.backup.SmsBackupJobState
import com.smartsmsplus.data.backup.SmsBackupPreview
import com.smartsmsplus.data.prefs.UserPrefs
import com.smartsmsplus.data.updater.GitHubUpdater
import com.smartsmsplus.data.updater.ReleaseInfo
import com.smartsmsplus.data.updater.UpdateCheckResult
import com.smartsmsplus.domain.cleanup.CleanupPolicy
import com.smartsmsplus.domain.cleanup.RetentionConfig
import com.smartsmsplus.domain.model.ThemeMode
import kotlinx.coroutines.launch

private data class PendingRetentionChange(
    val label: String,
    val previewCount: Int,
    val onConfirm: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: UserPrefs,
    updater: GitHubUpdater,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onOtpAutoCopyChange: (Boolean) -> Unit,
    onOtpRetentionChange: (Int) -> Unit,
    onPromoRetentionChange: (Int) -> Unit,
    onSpamRetentionChange: (Int) -> Unit,
    onPreviewCleanup: suspend (RetentionConfig) -> Int,
    onRunCleanupNow: suspend () -> Result<Int>,
    onExportBackup: suspend (Uri) -> Result<RestoreSummary>,
    onImportBackup: suspend (Uri) -> Result<RestoreSummary>,
    smsBackupJobState: SmsBackupJobState,
    onStartSmsExport: (Uri, String) -> Boolean,
    onPreviewSmsBackup: suspend (Uri, String) -> Result<SmsBackupPreview>,
    onStartSmsRestore: (Uri, String) -> Boolean,
    onClearSmsBackupResult: () -> Unit
) {
    val context = LocalContext.current
    var pendingConfirm by remember { mutableStateOf<PendingRetentionChange?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                onExportBackup(uri)
                    .onSuccess { summary ->
                        snackbarHostState.showSnackbar(
                            "Exported ${summary.senderRulesCount} rules & ${summary.blockedKeywordsCount} blocked keywords"
                        )
                    }
                    .onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "Export failed")
                    }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                onImportBackup(uri)
                    .onSuccess { summary ->
                        val base = "Imported ${summary.senderRulesCount} rules & ${summary.blockedKeywordsCount} blocked keywords"
                        val skipped = if (summary.skippedCount > 0) " (${summary.skippedCount} skipped)" else ""
                        val sensitive = if (summary.skippedSensitivePrefs) {
                            ". OTP auto-copy & cleanup timers were not changed — review them manually."
                        } else {
                            ""
                        }
                        snackbarHostState.showSnackbar(base + skipped + sensitive)
                    }
                    .onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "Import failed")
                    }
            }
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

            AutoCleanupSection(
                prefs = prefs,
                onOtpRetentionChange = onOtpRetentionChange,
                onPromoRetentionChange = onPromoRetentionChange,
                onSpamRetentionChange = onSpamRetentionChange,
                onRequestConfirm = { label, config, onConfirm ->
                    scope.launch {
                        val count = onPreviewCleanup(config)
                        pendingConfirm = PendingRetentionChange(label, count, onConfirm)
                    }
                },
                onRunCleanupNow = {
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
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SectionHeader("Backup & Restore (Rules & Settings)")
            Text(
                text = "Exports manual sender rules, blocked keywords, preferences, and reminders (including booking details) as an unencrypted local JSON file. SMS messages are not included. OTP auto-copy and auto-cleanup timers are never auto-enabled on import.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { exportLauncher.launch("smart-sms-plus-backup.json") }
                ) {
                    Text("Export JSON")
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }
                ) {
                    Text("Import JSON")
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SmsBackupSection(
                snackbarHostState = snackbarHostState,
                jobState = smsBackupJobState,
                onStartSmsExport = onStartSmsExport,
                onPreviewSmsBackup = onPreviewSmsBackup,
                onStartSmsRestore = onStartSmsRestore,
                onClearSmsBackupResult = onClearSmsBackupResult
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SectionHeader("About & Updates")
            Text(
                text = "SMART SMS+ v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = "Local-only SMS processing. The only network request happens when you tap Check for Updates below (GitHub Releases: ${BuildConfig.GITHUB_REPO}).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (isDownloadingUpdate) {
                Text(
                    text = "Downloading & verifying update… ${(downloadProgress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium
                )
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Button(
                    enabled = !isCheckingUpdate,
                    onClick = {
                        isCheckingUpdate = true
                        scope.launch {
                            when (val result = updater.checkForUpdate(BuildConfig.GITHUB_REPO, BuildConfig.VERSION_NAME)) {
                                is UpdateCheckResult.UpdateAvailable -> {
                                    availableRelease = result.release
                                }
                                is UpdateCheckResult.UpToDate -> {
                                    snackbarHostState.showSnackbar("You're up to date (v${result.currentVersion})")
                                }
                                is UpdateCheckResult.Error -> {
                                    snackbarHostState.showSnackbar(result.message)
                                }
                            }
                            isCheckingUpdate = false
                        }
                    }
                ) {
                    Text(if (isCheckingUpdate) "Checking…" else "Check for Updates")
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    availableRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { availableRelease = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Update available: ${release.tagName}") },
            text = {
                Column {
                    Text(release.notes, style = MaterialTheme.typography.bodyMedium)
                    if (release.sha256DownloadUrl != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "SHA-256 checksum will be verified before installing.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        availableRelease = null
                        if (!updater.canInstallPackages()) {
                            scope.launch {
                                snackbarHostState.showSnackbar("Allow 'Install unknown apps' for SMART SMS+, then tap Check for Updates again.")
                            }
                            context.startActivity(updater.createUnknownAppsSettingsIntent())
                        } else {
                            isDownloadingUpdate = true
                            downloadProgress = 0f
                            scope.launch {
                                updater.downloadAndVerifyApk(release) { p ->
                                    downloadProgress = p
                                }.onSuccess { apk ->
                                    isDownloadingUpdate = false
                                    context.startActivity(updater.createInstallApkIntent(apk))
                                }.onFailure { err ->
                                    isDownloadingUpdate = false
                                    snackbarHostState.showSnackbar(err.message ?: "Update failed")
                                }
                            }
                        }
                    }
                ) {
                    Text("Download & Update")
                }
            },
            dismissButton = {
                TextButton(onClick = { availableRelease = null }) {
                    Text("Later")
                }
            }
        )
    }

    pendingConfirm?.let { confirm ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Enable permanent auto-delete?") },
            text = {
                val previewLine = if (confirm.previewCount == 0) {
                    "Right now, 0 messages match."
                } else {
                    "Right now, ${confirm.previewCount} message(s) would be permanently deleted."
                }
                Text(
                    "SMART SMS+ will permanently delete ${confirm.label} from your inbox. " +
                        "$previewLine Unread messages, financial transactions, starred messages, " +
                        "and pinned threads are always kept safe."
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
private fun AutoCleanupSection(
    prefs: UserPrefs,
    onOtpRetentionChange: (Int) -> Unit,
    onPromoRetentionChange: (Int) -> Unit,
    onSpamRetentionChange: (Int) -> Unit,
    onRequestConfirm: (String, RetentionConfig, () -> Unit) -> Unit,
    onRunCleanupNow: () -> Unit
) {
    SectionHeader("Permanent Auto-Cleanup")
    Text(
        text = "Off by default. Unread messages, financial transactions, starred messages, and pinned threads are never auto-deleted.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(10.dp))

    RetentionChipGroup(
        title = "Delete read OTP messages after",
        options = CleanupPolicy.OTP_HOUR_OPTIONS,
        selectedValue = prefs.otpRetentionHours,
        labelFor = CleanupPolicy::formatHoursLabel,
        onSelect = { hours ->
            if (hours > 0 && hours != prefs.otpRetentionHours) {
                onRequestConfirm(
                    "read OTP messages older than ${CleanupPolicy.formatHoursLabel(hours)}",
                    RetentionConfig(otpRetentionHours = hours)
                ) { onOtpRetentionChange(hours) }
            } else {
                onOtpRetentionChange(hours)
            }
        }
    )

    Spacer(modifier = Modifier.height(10.dp))

    RetentionChipGroup(
        title = "Delete read Promotions after",
        options = CleanupPolicy.PROMO_DAY_OPTIONS,
        selectedValue = prefs.promoRetentionDays,
        labelFor = CleanupPolicy::formatDaysLabel,
        onSelect = { days ->
            if (days > 0 && days != prefs.promoRetentionDays) {
                onRequestConfirm(
                    "read Promotions older than ${CleanupPolicy.formatDaysLabel(days)}",
                    RetentionConfig(promoRetentionDays = days)
                ) { onPromoRetentionChange(days) }
            } else {
                onPromoRetentionChange(days)
            }
        }
    )

    Spacer(modifier = Modifier.height(10.dp))

    RetentionChipGroup(
        title = "Delete read Spam after",
        options = CleanupPolicy.SPAM_DAY_OPTIONS,
        selectedValue = prefs.spamRetentionDays,
        labelFor = CleanupPolicy::formatDaysLabel,
        onSelect = { days ->
            if (days > 0 && days != prefs.spamRetentionDays) {
                onRequestConfirm(
                    "read Spam older than ${CleanupPolicy.formatDaysLabel(days)}",
                    RetentionConfig(spamRetentionDays = days)
                ) { onSpamRetentionChange(days) }
            } else {
                onSpamRetentionChange(days)
            }
        }
    )

    Spacer(modifier = Modifier.height(12.dp))
    OutlinedButton(onClick = onRunCleanupNow) {
        Text("Run cleanup now")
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
        Spacer(modifier = Modifier.width(4.dp))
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
