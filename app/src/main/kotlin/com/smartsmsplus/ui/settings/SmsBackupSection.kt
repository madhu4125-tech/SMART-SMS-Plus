package com.smartsmsplus.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.smartsmsplus.data.backup.SmsBackupCodec
import com.smartsmsplus.data.backup.SmsBackupExportSummary
import com.smartsmsplus.data.backup.SmsBackupPreview
import com.smartsmsplus.data.backup.SmsBackupProgress
import com.smartsmsplus.data.backup.SmsRestoreSummary
import com.smartsmsplus.sms.DefaultSmsHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PendingRestore(
    val uri: Uri,
    val password: String,
    val preview: SmsBackupPreview
)

@Composable
internal fun SmsBackupSection(
    snackbarHostState: SnackbarHostState,
    onExportSmsBackup: suspend (Uri, String, (SmsBackupProgress) -> Unit) -> Result<SmsBackupExportSummary>,
    onPreviewSmsBackup: suspend (Uri, String) -> Result<SmsBackupPreview>,
    onRestoreSmsBackup: suspend (Uri, String, (SmsBackupProgress) -> Unit) -> Result<SmsRestoreSummary>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var pendingExportPassword by remember { mutableStateOf<String?>(null) }

    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestore by remember { mutableStateOf<PendingRestore?>(null) }

    var busyLabel by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<SmsBackupProgress?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingExportPassword
        pendingExportPassword = null
        if (uri != null && password != null) {
            busyLabel = "Exporting SMS backup…"
            progress = null
            scope.launch {
                val result = onExportSmsBackup(uri, password) { p -> progress = p }
                busyLabel = null
                progress = null
                result
                    .onSuccess { s ->
                        snackbarHostState.showSnackbar(
                            "Exported ${s.exportedCount} SMS (${s.starredCount} starred, ${s.pinnedSenderCount} pinned). " +
                                "Excluded ${s.skippedExcludedCount} OTP/Promo/Spam."
                        )
                    }
                    .onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "SMS export failed")
                    }
            }
        }
    }

    val restoreFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingRestoreUri = uri
        }
    }

    val isBusy = busyLabel != null

    Text(
        text = "Full SMS Backup (Encrypted)",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = "Manual local backup for switching phones or resetting. Encrypted with your password " +
            "(min ${SmsBackupCodec.MIN_PASSWORD_LENGTH} characters). Excludes OTP, Promotions, and Spam. " +
            "Rules & settings are backed up separately above.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(10.dp))

    if (isBusy) {
        val current = progress
        val statusText = if (current != null && current.total > 0) {
            "$busyLabel ${current.processed} / ${current.total}"
        } else {
            busyLabel.orEmpty()
        }
        Text(text = statusText, style = MaterialTheme.typography.labelMedium)
        Spacer(modifier = Modifier.height(6.dp))
        if (current != null && current.total > 0) {
            LinearProgressIndicator(
                progress = { (current.processed.toFloat() / current.total.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { showExportPasswordDialog = true }) {
                Text("Export SMS")
            }
            OutlinedButton(
                onClick = {
                    if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                "Set SMART SMS+ as default SMS app to restore SMS messages."
                            )
                        }
                    } else {
                        restoreFileLauncher.launch(arrayOf("*/*"))
                    }
                }
            ) {
                Text("Restore SMS")
            }
        }
    }

    if (showExportPasswordDialog) {
        SmsBackupPasswordDialog(
            title = "Encrypt SMS Backup",
            confirmLabel = "Choose File",
            requireConfirmation = true,
            note = "Remember this password — forgotten passwords cannot be recovered.",
            onDismiss = { showExportPasswordDialog = false },
            onConfirm = { password ->
                showExportPasswordDialog = false
                pendingExportPassword = password
                val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportLauncher.launch("smart-sms-plus-sms-$dateStamp.smssms")
            }
        )
    }

    val restoreUri = pendingRestoreUri
    if (restoreUri != null) {
        SmsBackupPasswordDialog(
            title = "Decrypt SMS Backup",
            confirmLabel = "Preview",
            requireConfirmation = false,
            note = "Enter the password used when this backup was created.",
            onDismiss = { pendingRestoreUri = null },
            onConfirm = { password ->
                pendingRestoreUri = null
                busyLabel = "Verifying backup…"
                progress = null
                scope.launch {
                    val result = onPreviewSmsBackup(restoreUri, password)
                    busyLabel = null
                    result
                        .onSuccess { preview ->
                            pendingRestore = PendingRestore(restoreUri, password, preview)
                        }
                        .onFailure { err ->
                            snackbarHostState.showSnackbar(err.message ?: "Could not open backup")
                        }
                }
            }
        )
    }

    val restoreCandidate = pendingRestore
    if (restoreCandidate != null) {
        SmsRestoreConfirmDialog(
            preview = restoreCandidate.preview,
            onDismiss = { pendingRestore = null },
            onConfirm = {
                pendingRestore = null
                busyLabel = "Restoring SMS backup…"
                progress = SmsBackupProgress(0, restoreCandidate.preview.totalCount)
                scope.launch {
                    val result = onRestoreSmsBackup(
                        restoreCandidate.uri,
                        restoreCandidate.password
                    ) { p -> progress = p }
                    busyLabel = null
                    progress = null
                    result
                        .onSuccess { s ->
                            val failNote = if (s.failedCount > 0) ", ${s.failedCount} failed" else ""
                            snackbarHostState.showSnackbar(
                                "Restored ${s.restoredCount} SMS, skipped ${s.skippedDuplicates} duplicates$failNote"
                            )
                        }
                        .onFailure { err ->
                            snackbarHostState.showSnackbar(err.message ?: "SMS restore failed")
                        }
                }
            }
        )
    }
}

@Composable
private fun SmsBackupPasswordDialog(
    title: String,
    confirmLabel: String,
    requireConfirmation: Boolean,
    note: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    val tooShort = password.isNotEmpty() && password.length < SmsBackupCodec.MIN_PASSWORD_LENGTH
    val mismatch = requireConfirmation && confirmPassword.isNotEmpty() && password != confirmPassword
    val isValid = password.length >= SmsBackupCodec.MIN_PASSWORD_LENGTH &&
        (!requireConfirmation || password == confirmPassword)
    val transformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (min ${SmsBackupCodec.MIN_PASSWORD_LENGTH} chars)") },
                    singleLine = true,
                    isError = tooShort,
                    visualTransformation = transformation,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (requireConfirmation) {
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = { Text("Confirm password") },
                        singleLine = true,
                        isError = mismatch,
                        visualTransformation = transformation,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (tooShort) {
                    Text(
                        text = "Enter at least ${SmsBackupCodec.MIN_PASSWORD_LENGTH} characters.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (mismatch) {
                    Text(
                        text = "Passwords do not match.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                TextButton(onClick = { showPassword = !showPassword }) {
                    Text(if (showPassword) "Hide password" else "Show password")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = isValid, onClick = { onConfirm(password) }) {
                Text(confirmLabel)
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
private fun SmsRestoreConfirmDialog(
    preview: SmsBackupPreview,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore SMS Backup?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Verified ${preview.totalCount} message(s) " +
                        "(${preview.starredCount} starred, ${preview.pinnedSenderCount} pinned chat(s)).",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Messages already on this phone will be skipped so no duplicates are created.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Restore")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
