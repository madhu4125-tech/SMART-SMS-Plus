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
import androidx.compose.runtime.LaunchedEffect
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
import com.smartsmsplus.data.backup.SmsBackupJobState
import com.smartsmsplus.data.backup.SmsBackupPreview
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
    jobState: SmsBackupJobState,
    onStartSmsExport: (Uri, String) -> Boolean,
    onPreviewSmsBackup: suspend (Uri, String) -> Result<SmsBackupPreview>,
    onStartSmsRestore: (Uri, String) -> Boolean,
    onClearSmsBackupResult: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var pendingExportPassword by remember { mutableStateOf<String?>(null) }

    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestore by remember { mutableStateOf<PendingRestore?>(null) }
    var isVerifying by remember { mutableStateOf(false) }

    LaunchedEffect(jobState) {
        when (jobState) {
            is SmsBackupJobState.Completed -> {
                snackbarHostState.showSnackbar(jobState.message)
                onClearSmsBackupResult()
            }
            is SmsBackupJobState.Failed -> {
                snackbarHostState.showSnackbar(jobState.message)
                onClearSmsBackupResult()
            }
            else -> Unit
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingExportPassword
        pendingExportPassword = null
        if (uri != null && password != null && !onStartSmsExport(uri, password)) {
            scope.launch {
                snackbarHostState.showSnackbar("Another backup or restore is already running.")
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

    val runningJob = jobState as? SmsBackupJobState.Running
    val isBusy = runningJob != null || isVerifying

    Text(
        text = "Full SMS Backup (Encrypted)",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = "Manual local backup for switching phones or resetting. Encrypted with your password " +
            "(min ${SmsBackupCodec.MIN_PASSWORD_LENGTH} characters). Runs in the background with a progress " +
            "notification even if you leave this screen. OTP, promotions, and spam messages are never backed up. " +
            "Up to ${SmsBackupCodec.MAX_SMS_RECORDS} messages are saved per file. " +
            "Rules & settings are backed up separately above.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(10.dp))

    if (isBusy) {
        val label = if (isVerifying) "Verifying backup…" else runningJob?.label.orEmpty()
        val processed = runningJob?.processed ?: 0
        val total = runningJob?.total ?: 0
        val statusText = if (!isVerifying && total > 0) "$label $processed / $total" else label
        Text(text = statusText, style = MaterialTheme.typography.labelMedium)
        Spacer(modifier = Modifier.height(6.dp))
        if (!isVerifying && total > 0) {
            LinearProgressIndicator(
                progress = { (processed.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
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
                isVerifying = true
                scope.launch {
                    val result = onPreviewSmsBackup(restoreUri, password)
                    isVerifying = false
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
                if (!onStartSmsRestore(restoreCandidate.uri, restoreCandidate.password)) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Another backup or restore is already running.")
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
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.DisposableEffect(view) {
                val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                onDispose {
                    window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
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
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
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
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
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
                } else if (requireConfirmation && password.length in SmsBackupCodec.MIN_PASSWORD_LENGTH..9) {
                    Text(
                        text = "Tip: Use 10+ characters or a passphrase for stronger protection.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
