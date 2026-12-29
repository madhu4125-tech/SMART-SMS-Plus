package com.smartsmsplus.data.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SmsBackupJobKind {
    EXPORT,
    RESTORE
}

sealed interface SmsBackupJobState {
    data object Idle : SmsBackupJobState

    data class Running(
        val kind: SmsBackupJobKind,
        val label: String,
        val processed: Int = 0,
        val total: Int = 0
    ) : SmsBackupJobState

    data class Completed(
        val kind: SmsBackupJobKind,
        val message: String
    ) : SmsBackupJobState

    data class Failed(
        val kind: SmsBackupJobKind,
        val message: String
    ) : SmsBackupJobState
}

/**
 * Runs SMS backup export/restore work on the application coroutine scope so leaving Settings
 * or rotating the screen never cancels an in-progress job.
 */
class SmsBackupJobRunner(
    private val appScope: CoroutineScope,
    private val onProgressNotify: (title: String, processed: Int, total: Int) -> Unit = { _, _, _ -> },
    private val onFinishedNotify: (title: String, message: String, isError: Boolean) -> Unit = { _, _, _ -> }
) {
    private val lock = Any()
    private val _state = MutableStateFlow<SmsBackupJobState>(SmsBackupJobState.Idle)
    val state: StateFlow<SmsBackupJobState> = _state.asStateFlow()

    fun start(
        kind: SmsBackupJobKind,
        label: String,
        block: suspend (onProgress: (SmsBackupProgress) -> Unit) -> Result<String>
    ): Boolean {
        synchronized(lock) {
            if (_state.value is SmsBackupJobState.Running) return false
            _state.value = SmsBackupJobState.Running(kind = kind, label = label)
        }
        onProgressNotify(label, 0, 0)

        appScope.launch {
            var lastNotifiedAt = 0
            val result = try {
                block { p ->
                    _state.value = SmsBackupJobState.Running(
                        kind = kind,
                        label = label,
                        processed = p.processed,
                        total = p.total
                    )
                    val shouldNotify = p.processed == p.total ||
                        p.processed - lastNotifiedAt >= NOTIFY_EVERY_ITEMS
                    if (shouldNotify) {
                        lastNotifiedAt = p.processed
                        onProgressNotify(label, p.processed, p.total)
                    }
                }
            } catch (err: CancellationException) {
                _state.value = SmsBackupJobState.Idle
                throw err
            }

            result
                .onSuccess { message ->
                    val title = if (kind == SmsBackupJobKind.EXPORT) {
                        "SMS backup complete"
                    } else {
                        "SMS restore complete"
                    }
                    _state.value = SmsBackupJobState.Completed(kind, message)
                    onFinishedNotify(title, message, false)
                }
                .onFailure { err ->
                    val fallback = if (kind == SmsBackupJobKind.EXPORT) {
                        "SMS export failed"
                    } else {
                        "SMS restore failed"
                    }
                    val message = err.message ?: fallback
                    _state.value = SmsBackupJobState.Failed(kind, message)
                    onFinishedNotify(fallback, message, true)
                }
        }
        return true
    }

    fun clearFinished() {
        synchronized(lock) {
            if (_state.value !is SmsBackupJobState.Running) {
                _state.value = SmsBackupJobState.Idle
            }
        }
    }

    companion object {
        private const val NOTIFY_EVERY_ITEMS = 25
    }
}
