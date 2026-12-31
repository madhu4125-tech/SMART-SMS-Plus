package com.smartsmsplus.data.backup

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.smartsmsplus.data.db.MessageDao
import com.smartsmsplus.data.db.RuleDao
import com.smartsmsplus.data.db.ThreadDao
import com.smartsmsplus.data.telephony.ContactResolver
import com.smartsmsplus.data.telephony.TelephonySmsSync
import com.smartsmsplus.domain.categorizer.BlockedKeywordRule
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.sms.DefaultSmsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SmsBackupProgress(
    val processed: Int,
    val total: Int
)

data class SmsBackupExportSummary(
    val exportedCount: Int,
    val skippedExcludedCount: Int,
    val starredCount: Int,
    val pinnedSenderCount: Int,
    val unsyncedIncludedCount: Int = 0,
    val hitRecordCap: Boolean = false
)

enum class ExportRowDisposition {
    INCLUDE,
    EXCLUDE_CATEGORY,
    INCLUDE_UNSYNCED
}

data class SmsRestoreSummary(
    val restoredCount: Int,
    val skippedDuplicates: Int,
    val failedCount: Int,
    val starredRestored: Int,
    val pinnedRestored: Int
)

class SmsBackupManager(
    private val context: Context,
    private val threadDao: ThreadDao,
    private val messageDao: MessageDao,
    private val smsSync: TelephonySmsSync,
    private val ruleDao: RuleDao? = null,
    private val ruleEngine: RuleEngine? = null,
    private val contactResolver: ContactResolver? = null,
    applicationScope: kotlinx.coroutines.CoroutineScope? = null,
    notifier: com.smartsmsplus.notification.SmsNotifier? = null,
    private val isDefaultSmsApp: () -> Boolean = { DefaultSmsHelper.isDefaultSmsApp(context) },
    private val hasReadSmsPermission: () -> Boolean = {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
    },
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val fallbackScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )
    private val jobRunner = SmsBackupJobRunner(
        appScope = applicationScope ?: fallbackScope,
        onProgressNotify = { title, processed, total ->
            notifier?.showBackupProgress(title, processed, total)
        },
        onFinishedNotify = { title, message, isError ->
            notifier?.showBackupResult(title, message, isError)
        }
    )

    val jobState: kotlinx.coroutines.flow.StateFlow<SmsBackupJobState> = jobRunner.state

    fun startExport(uri: Uri, password: String): Boolean = jobRunner.start(
        kind = SmsBackupJobKind.EXPORT,
        label = "Exporting SMS backup…"
    ) { onProgress ->
        exportToUri(uri, password, onProgress).map { formatExportMessage(it) }
    }

    fun startRestore(uri: Uri, password: String): Boolean = jobRunner.start(
        kind = SmsBackupJobKind.RESTORE,
        label = "Restoring SMS backup…"
    ) { onProgress ->
        restoreFromUri(uri, password, onProgress).map { s ->
            val failNote = if (s.failedCount > 0) ", ${s.failedCount} failed" else ""
            "Restored ${s.restoredCount} SMS, skipped ${s.skippedDuplicates} duplicates$failNote"
        }
    }

    fun clearJobResult() = jobRunner.clearFinished()

    suspend fun exportToUri(
        uri: Uri,
        password: String,
        onProgress: (SmsBackupProgress) -> Unit = {}
    ): Result<SmsBackupExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            SmsBackupCodec.validatePassword(password)
            check(hasReadSmsPermission()) {
                "SMS permission is required to export messages."
            }

            // Ensure every provider SMS has a current Room category so OTP/Promotions/Spam are excluded.
            smsSync.syncInbox(forceFull = false)
            var metaById = messageDao.getBackupMetaRows().associateBy { it.smsId }
            var stillHasUnsynced = hasUnsyncedProviderRows(metaById)
            if (stillHasUnsynced) {
                smsSync.syncInbox(forceFull = false)
                metaById = messageDao.getBackupMetaRows().associateBy { it.smsId }
                stillHasUnsynced = hasUnsyncedProviderRows(metaById)
            }
            val fallbackOverrides = if (stillHasUnsynced && ruleDao != null) {
                ruleDao.getAllSenderRules().associate { it.normalizedSender to Category.fromStored(it.category) }
            } else {
                emptyMap()
            }
            val fallbackBlocked = if (stillHasUnsynced && ruleDao != null) {
                ruleDao.getAllBlockedKeywords().map { BlockedKeywordRule(it.keyword, it.isRegex) }
            } else {
                emptyList()
            }
            val pinnedSenders = threadDao.getPinnedNormalizedSenders().toHashSet()
            var skippedExcluded = 0
            var unsyncedIncluded = 0

            val projection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ,
                Telephony.Sms.SEEN,
                Telephony.Sms.STATUS
            )
            val cursor = context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                EXPORT_SORT_ORDER
            ) ?: error("Could not read messages from Android SMS provider.")

            var preview: SmsBackupPreview? = null
            cursor.use { c ->
                val total = c.count
                val cols = ExportColumns(c)
                var seen = 0

                val recordSeq = sequence {
                    while (c.moveToNext()) {
                        seen++
                        val smsId = c.getLong(cols.idIdx)
                        val meta = metaById[smsId]
                        val address = c.getString(cols.addrIdx).orEmpty()
                        val body = c.getString(cols.bodyIdx).orEmpty()
                        val fallbackCategory = if (meta == null && ruleEngine != null) {
                            val isSaved = contactResolver?.isSavedContact(address) == true
                            ruleEngine.categorize(
                                rawAddress = address,
                                body = body,
                                isSavedContact = isSaved,
                                manualOverrides = fallbackOverrides,
                                blockedKeywords = fallbackBlocked
                            ).category.name
                        } else {
                            null
                        }
                        when (classifyExportRow(meta?.category, fallbackCategory)) {
                            ExportRowDisposition.EXCLUDE_CATEGORY -> {
                                skippedExcluded++
                                onProgress(SmsBackupProgress(seen, total))
                                continue
                            }
                            ExportRowDisposition.INCLUDE_UNSYNCED -> unsyncedIncluded++
                            ExportRowDisposition.INCLUDE -> Unit
                        }
                        val normalizedSender = DisplayFormatters.normalizeSenderKey(address)
                        yield(
                            SmsBackupRecord(
                                address = address,
                                body = body,
                                date = c.getLong(cols.dateIdx),
                                type = c.getInt(cols.typeIdx),
                                read = c.getInt(cols.readIdx) == 1,
                                seen = c.getInt(cols.seenIdx) == 1,
                                status = c.getInt(cols.statusIdx),
                                isStarred = meta?.isStarred == true,
                                isPinned = normalizedSender in pinnedSenders
                            )
                        )
                        onProgress(SmsBackupProgress(seen, total))
                    }
                }

                // Only copy to the user-selected URI after encoding completes cleanly.
                writeToTempThenCopy(
                    cacheDir = context.cacheDir,
                    openDestination = { context.contentResolver.openOutputStream(uri) }
                ) { stream ->
                    preview = SmsBackupCodec.encodeStream(
                        output = stream,
                        password = password,
                        exportedAt = nowProvider(),
                        records = recordSeq
                    )
                }
            }

            val completed = requireNotNull(preview) { "Backup encoding did not complete." }
            SmsBackupExportSummary(
                exportedCount = completed.totalCount,
                skippedExcludedCount = skippedExcluded,
                starredCount = completed.starredCount,
                pinnedSenderCount = completed.pinnedSenderCount,
                unsyncedIncludedCount = unsyncedIncluded,
                hitRecordCap = completed.hitRecordCap
            )
        }.onFailure { err ->
            if (err is kotlinx.coroutines.CancellationException) throw err
        }
    }

    suspend fun previewFromUri(
        uri: Uri,
        password: String
    ): Result<SmsBackupPreview> = withContext(Dispatchers.IO) {
        runCatching {
            SmsBackupCodec.validatePassword(password)
            validateUriFileSize(uri)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                SmsBackupCodec.decryptAndVerify(stream, password).getOrThrow()
            } ?: error("Could not open backup file for reading.")
        }
    }

    suspend fun restoreFromUri(
        uri: Uri,
        password: String,
        onProgress: (SmsBackupProgress) -> Unit = {}
    ): Result<SmsRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            SmsBackupCodec.validatePassword(password)
            check(isDefaultSmsApp()) {
                "Set SMART SMS+ as default SMS app to restore SMS messages."
            }
            validateUriFileSize(uri)

            // Pass 1: authenticate GCM tag and decompression limits in memory so unauthenticated
            // plaintext never touches disk even if the process is killed mid-restore.
            val preview = context.contentResolver.openInputStream(uri)?.use { stream ->
                SmsBackupCodec.decryptAndVerify(stream, password, verifiedPlaintextFile = null).getOrThrow()
            } ?: error("Could not open backup file for reading.")

            val tempFile = File.createTempFile(RESTORE_TEMP_PREFIX, RESTORE_TEMP_SUFFIX, context.cacheDir)
            try {
                // Pass 2: stream the authenticated payload to tempFile for low-RAM row-by-row restore.
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    SmsBackupCodec.decryptAndVerify(stream, password, tempFile).getOrThrow()
                } ?: error("Could not open backup file for reading.")

                val existingDigests = loadExistingProviderDigests()
                val stats = applyRestoreRecords(tempFile, preview.totalCount, existingDigests, onProgress)

                if (stats.restored > 0) {
                    smsSync.syncInbox(forceFull = false)
                }
                if (stats.starredIds.isNotEmpty()) {
                    stats.starredIds.chunked(BATCH_SIZE).forEach { chunk ->
                        messageDao.setStarredByIds(chunk, true)
                    }
                }
                if (stats.pinnedSenders.isNotEmpty()) {
                    stats.pinnedSenders.chunked(BATCH_SIZE).forEach { chunk ->
                        threadDao.setPinnedByNormalizedSenders(chunk)
                    }
                }

                SmsRestoreSummary(
                    restoredCount = stats.restored,
                    skippedDuplicates = stats.skippedDuplicates,
                    failedCount = stats.failed,
                    starredRestored = stats.starredIds.size,
                    pinnedRestored = stats.pinnedSenders.size
                )
            } finally {
                tempFile.delete()
            }
        }
    }

    private fun applyRestoreRecords(
        plaintextFile: File,
        totalCount: Int,
        existingDigests: MutableMap<String, Long>,
        onProgress: (SmsBackupProgress) -> Unit
    ): RestoreStats {
        val stats = RestoreStats()
        var processed = 0
        SmsBackupCodec.readVerifiedRecords(plaintextFile) { rec ->
            processed++
            if (rec.isPinned) {
                stats.pinnedSenders.add(DisplayFormatters.normalizeSenderKey(rec.address))
            }
            val digest = SmsBackupCodec.dedupDigest(rec.address, rec.date, rec.type, rec.body)
            val existingId = existingDigests[digest]
            if (existingId != null) {
                stats.skippedDuplicates++
                if (rec.isStarred && existingId > 0L) {
                    stats.starredIds.add(existingId)
                }
            } else {
                val insertedId = insertSmsIntoProvider(rec)
                if (insertedId != null) {
                    existingDigests[digest] = insertedId
                    stats.restored++
                    if (rec.isStarred && insertedId > 0L) {
                        stats.starredIds.add(insertedId)
                    }
                } else {
                    stats.failed++
                }
            }
            onProgress(SmsBackupProgress(processed, totalCount))
        }
        return stats
    }

    private fun insertSmsIntoProvider(rec: SmsBackupRecord): Long? {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, rec.address)
            put(Telephony.Sms.BODY, rec.body)
            put(Telephony.Sms.DATE, rec.date)
            put(Telephony.Sms.TYPE, rec.type)
            put(Telephony.Sms.READ, if (rec.read) 1 else 0)
            put(Telephony.Sms.SEEN, if (rec.seen) 1 else 0)
            if (rec.status != -1) {
                put(Telephony.Sms.STATUS, rec.status)
            }
        }
        val uri = runCatching {
            context.contentResolver.insert(Telephony.Sms.CONTENT_URI, values)
        }.getOrNull() ?: return null
        return runCatching { ContentUris.parseId(uri) }.getOrNull()?.takeIf { it > 0L }
    }

    private fun loadExistingProviderDigests(): MutableMap<String, Long> {
        val map = HashMap<String, Long>()
        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(
                    Telephony.Sms._ID,
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE,
                    Telephony.Sms.BODY
                ),
                null,
                null,
                null
            )
        }.getOrNull() ?: return map

        cursor.use { c ->
            val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
            val addrIdx = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val dateIdx = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val typeIdx = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
            val bodyIdx = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            while (c.moveToNext()) {
                val digest = SmsBackupCodec.dedupDigest(
                    address = c.getString(addrIdx).orEmpty(),
                    date = c.getLong(dateIdx),
                    type = c.getInt(typeIdx),
                    body = c.getString(bodyIdx).orEmpty()
                )
                map.putIfAbsent(digest, c.getLong(idIdx))
            }
        }
        return map
    }

    private class ExportColumns(c: android.database.Cursor) {
        val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
        val addrIdx = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
        val bodyIdx = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
        val dateIdx = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
        val typeIdx = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
        val readIdx = c.getColumnIndexOrThrow(Telephony.Sms.READ)
        val seenIdx = c.getColumnIndexOrThrow(Telephony.Sms.SEEN)
        val statusIdx = c.getColumnIndexOrThrow(Telephony.Sms.STATUS)
    }

    private class RestoreStats {
        var restored: Int = 0
        var skippedDuplicates: Int = 0
        var failed: Int = 0
        val starredIds: MutableSet<Long> = LinkedHashSet()
        val pinnedSenders: MutableSet<String> = LinkedHashSet()
    }

    private fun hasUnsyncedProviderRows(
        metaById: Map<Long, com.smartsmsplus.data.db.MessageBackupMetaRow>
    ): Boolean {
        val cursor = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                null,
                null,
                null
            )
        }.getOrNull() ?: return false
        return cursor.use { c ->
            val idIdx = c.getColumnIndex(Telephony.Sms._ID)
            if (idIdx < 0) return@use false
            while (c.moveToNext()) {
                if (c.getLong(idIdx) !in metaById) return@use true
            }
            false
        }
    }

    private fun validateUriFileSize(uri: Uri) {
        val reportedSize = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (idx < 0 || cursor.isNull(idx)) null else cursor.getLong(idx)
            }
        }.getOrNull()
        if (reportedSize != null && reportedSize >= 0L) {
            SmsBackupCodec.validateBackupFileSize(reportedSize)
        }
    }

    companion object {
        private const val BATCH_SIZE = 200
        internal const val EXPORT_SORT_ORDER = "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC"
        internal const val EXPORT_TEMP_PREFIX = "sms_export_"
        internal const val EXPORT_TEMP_SUFFIX = ".smssms"
        internal const val RESTORE_TEMP_PREFIX = "sms_restore_"
        internal const val RESTORE_TEMP_SUFFIX = ".ndjson"

        internal fun classifyExportRow(
            roomCategory: String?,
            fallbackCategory: String? = null
        ): ExportRowDisposition = when {
            roomCategory != null && !SmsBackupCodec.shouldIncludeCategory(roomCategory) ->
                ExportRowDisposition.EXCLUDE_CATEGORY
            roomCategory != null -> ExportRowDisposition.INCLUDE
            fallbackCategory != null && !SmsBackupCodec.shouldIncludeCategory(fallbackCategory) ->
                ExportRowDisposition.EXCLUDE_CATEGORY
            else -> ExportRowDisposition.INCLUDE_UNSYNCED
        }

        internal fun formatExportMessage(summary: SmsBackupExportSummary): String = buildString {
            append("Exported ${summary.exportedCount} SMS ")
            append("(${summary.starredCount} starred, ${summary.pinnedSenderCount} pinned). ")
            append("Excluded ${summary.skippedExcludedCount} OTP/promotions/spam.")
            if (summary.unsyncedIncludedCount > 0) {
                append(" Included ${summary.unsyncedIncludedCount} not-yet-synced SMS.")
            }
            if (summary.hitRecordCap) {
                append(" Reached the ${SmsBackupCodec.MAX_SMS_RECORDS}-message cap — kept newest messages.")
            }
        }

        internal fun cleanupLeftoverTempFiles(cacheDir: File): Int {
            val stale = cacheDir.listFiles()?.filter { file ->
                file.isFile && (
                    (file.name.startsWith(RESTORE_TEMP_PREFIX) && file.name.endsWith(RESTORE_TEMP_SUFFIX)) ||
                        (file.name.startsWith(EXPORT_TEMP_PREFIX) && file.name.endsWith(EXPORT_TEMP_SUFFIX))
                    )
            }.orEmpty()
            var removed = 0
            stale.forEach { file ->
                if (file.delete()) removed++
            }
            return removed
        }

        internal fun writeToTempThenCopy(
            cacheDir: File,
            openDestination: () -> java.io.OutputStream?,
            writePayload: (java.io.OutputStream) -> Unit
        ) {
            val tempFile = File.createTempFile(EXPORT_TEMP_PREFIX, EXPORT_TEMP_SUFFIX, cacheDir)
            try {
                tempFile.outputStream().buffered().use { stream ->
                    writePayload(stream)
                }
                val dest = openDestination() ?: error("Could not open destination file for writing.")
                dest.use { out ->
                    tempFile.inputStream().buffered().use { inp -> inp.copyTo(out) }
                    out.flush()
                }
            } finally {
                tempFile.delete()
            }
        }
    }
}
