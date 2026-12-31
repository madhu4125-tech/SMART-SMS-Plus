package com.smartsmsplus.data.backup

import android.content.Context
import android.net.Uri
import com.smartsmsplus.data.db.ReminderDao
import com.smartsmsplus.data.db.RuleDao
import com.smartsmsplus.data.prefs.PrefsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class RestoreSummary(
    val senderRulesCount: Int,
    val blockedKeywordsCount: Int,
    val skippedCount: Int = 0,
    val skippedSensitivePrefs: Boolean = false
)

class BackupManager(
    private val context: Context,
    private val ruleDao: RuleDao,
    private val reminderDao: ReminderDao,
    private val prefsRepository: PrefsRepository
) {
    suspend fun exportToUri(uri: Uri): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rules = ruleDao.getAllSenderRules()
            val keywords = ruleDao.getAllBlockedKeywords()
            val reminders = reminderDao.getAll()
            val prefs = prefsRepository.prefsFlow.first()

            val payload = BackupPayload(
                schemaVersion = BackupSerializer.CURRENT_SCHEMA_VERSION,
                exportedAt = System.currentTimeMillis(),
                senderRules = rules,
                blockedKeywords = keywords,
                prefs = prefs,
                reminders = reminders
            )
            val json = BackupSerializer.encode(payload)
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(json.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: error("Could not open destination file for writing")

            RestoreSummary(rules.size, keywords.size)
        }
    }

    suspend fun importFromUri(
        uri: Uri,
        applySensitiveSettings: Boolean = false
    ): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val json = context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    total += read
                    require(total <= BackupSerializer.MAX_BACKUP_BYTES) {
                        "Backup file is too large (max 1 MB)"
                    }
                    out.write(buf, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            } ?: error("Could not open backup file for reading")

            val payload = BackupSerializer.decode(json).getOrThrow()

            payload.senderRules.forEach { rule ->
                ruleDao.upsertSenderRule(rule)
            }

            val existingKeywords = ruleDao.getAllBlockedKeywords()
                .map { it.keyword.lowercase() to it.isRegex }
                .toHashSet()
            payload.blockedKeywords.forEach { kw ->
                val key = kw.keyword.lowercase() to kw.isRegex
                if (key !in existingKeywords) {
                    ruleDao.insertBlockedKeyword(kw.copy(id = 0))
                    existingKeywords.add(key)
                }
            }

            val existingReminders = reminderDao.getAll()
                .map { Triple(it.type, it.title.lowercase(), it.eventTimeMillis) }
                .toHashSet()
            payload.reminders.forEach { reminder ->
                val key = Triple(reminder.type, reminder.title.lowercase(), reminder.eventTimeMillis)
                if (key !in existingReminders) {
                    reminderDao.insert(reminder.copy(id = 0))
                    existingReminders.add(key)
                }
            }

            val hasSensitiveSettings = payload.prefs.otpAutoCopy ||
                payload.prefs.otpRetentionHours > 0 ||
                payload.prefs.promoRetentionDays > 0 ||
                payload.prefs.spamRetentionDays > 0

            prefsRepository.setThemeMode(payload.prefs.themeMode)
            prefsRepository.setUseDynamicColor(payload.prefs.useDynamicColor)
            prefsRepository.setMutedSenders(payload.prefs.mutedSenders)
            if (applySensitiveSettings) {
                prefsRepository.setOtpAutoCopy(payload.prefs.otpAutoCopy)
                prefsRepository.setOtpRetentionHours(payload.prefs.otpRetentionHours)
                prefsRepository.setPromoRetentionDays(payload.prefs.promoRetentionDays)
                prefsRepository.setSpamRetentionDays(payload.prefs.spamRetentionDays)
            }

            RestoreSummary(
                senderRulesCount = payload.senderRules.size,
                blockedKeywordsCount = payload.blockedKeywords.size,
                skippedCount = payload.skippedCount,
                skippedSensitivePrefs = !applySensitiveSettings && hasSensitiveSettings
            )
        }
    }
}
