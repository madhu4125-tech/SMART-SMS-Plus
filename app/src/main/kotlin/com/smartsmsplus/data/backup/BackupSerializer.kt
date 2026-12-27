package com.smartsmsplus.data.backup

import com.smartsmsplus.data.db.BlockedKeywordEntity
import com.smartsmsplus.data.db.ReminderEntity
import com.smartsmsplus.data.db.SenderRuleEntity
import com.smartsmsplus.data.prefs.UserPrefs
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.ReminderStatus
import com.smartsmsplus.domain.model.ReminderType
import com.smartsmsplus.domain.model.ThemeMode
import org.json.JSONArray
import org.json.JSONObject

data class BackupPayload(
    val schemaVersion: Int,
    val exportedAt: Long,
    val senderRules: List<SenderRuleEntity>,
    val blockedKeywords: List<BlockedKeywordEntity>,
    val prefs: UserPrefs,
    val reminders: List<ReminderEntity> = emptyList(),
    val skippedCount: Int = 0
)

/**
 * Pure JSON serializer/deserializer for rules, settings, and reminders backups (never includes SMS bodies).
 */
object BackupSerializer {
    const val CURRENT_SCHEMA_VERSION = 1
    const val MAX_BACKUP_BYTES = 1024 * 1024 // 1 MB
    const val MAX_SENDER_RULES = 500
    const val MAX_BLOCKED_KEYWORDS = 500
    const val MAX_REMINDERS = 1_000

    fun encode(payload: BackupPayload): String {
        val root = JSONObject().apply {
            put("schema_version", payload.schemaVersion)
            put("exported_at", payload.exportedAt)

            val rulesArray = JSONArray()
            payload.senderRules.forEach { rule ->
                rulesArray.put(
                    JSONObject().apply {
                        put("normalized_sender", rule.normalizedSender)
                        put("category", rule.category)
                        put("updated_at", rule.updatedAt)
                    }
                )
            }
            put("sender_rules", rulesArray)

            val keywordsArray = JSONArray()
            payload.blockedKeywords.forEach { kw ->
                keywordsArray.put(
                    JSONObject().apply {
                        put("keyword", kw.keyword)
                        put("is_regex", kw.isRegex)
                        put("created_at", kw.createdAt)
                    }
                )
            }
            put("blocked_keywords", keywordsArray)

            val remindersArray = JSONArray()
            payload.reminders.forEach { r ->
                remindersArray.put(
                    JSONObject().apply {
                        put("type", r.type)
                        put("status", r.status)
                        put("title", r.title)
                        put("details", r.details)
                        if (r.referenceId != null) put("reference_id", r.referenceId)
                        if (r.location != null) put("location", r.location)
                        put("event_time_millis", r.eventTimeMillis)
                        put("remind_at_millis", r.remindAtMillis)
                        put("lead_minutes", r.leadMinutes)
                        put("is_manual", r.isManual)
                        put("created_at", r.createdAt)
                    }
                )
            }
            put("reminders", remindersArray)

            put(
                "preferences",
                JSONObject().apply {
                    put("theme_mode", payload.prefs.themeMode.name)
                    put("use_dynamic_color", payload.prefs.useDynamicColor)
                    put("otp_auto_copy", payload.prefs.otpAutoCopy)
                    put("otp_retention_hours", payload.prefs.otpRetentionHours)
                    put("promo_retention_days", payload.prefs.promoRetentionDays)
                    put("spam_retention_days", payload.prefs.spamRetentionDays)
                    val mutedArray = JSONArray()
                    payload.prefs.mutedSenders.sorted().forEach { mutedArray.put(it) }
                    put("muted_senders", mutedArray)
                }
            )
        }
        return root.toString(2)
    }

    fun decode(json: String): Result<BackupPayload> = runCatching {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES) {
            "Backup file is too large (max 1 MB)"
        }
        val root = JSONObject(json)
        val version = root.optInt("schema_version", -1)
        require(version in 1..CURRENT_SCHEMA_VERSION) {
            "Unsupported backup schema version: $version"
        }

        val now = System.currentTimeMillis()
        val exportedAt = root.optLong("exported_at", now)
        var skipped = 0

        val rules = mutableListOf<SenderRuleEntity>()
        val rulesArray = root.optJSONArray("sender_rules")
        if (rulesArray != null) {
            for (i in 0 until rulesArray.length()) {
                if (rules.size >= MAX_SENDER_RULES) {
                    skipped++
                    continue
                }
                val obj = rulesArray.optJSONObject(i)
                if (obj == null) {
                    skipped++
                    continue
                }
                val sender = DisplayFormatters.normalizeSenderKey(obj.optString("normalized_sender"))
                if (sender.isBlank() || sender.length > 64) {
                    skipped++
                    continue
                }
                val category = Category.fromStored(obj.optString("category")).name
                val updatedAt = obj.optLong("updated_at", now)
                rules.add(SenderRuleEntity(sender, category, updatedAt))
            }
        }

        val keywords = mutableListOf<BlockedKeywordEntity>()
        val keywordsArray = root.optJSONArray("blocked_keywords")
        if (keywordsArray != null) {
            for (i in 0 until keywordsArray.length()) {
                if (keywords.size >= MAX_BLOCKED_KEYWORDS) {
                    skipped++
                    continue
                }
                val obj = keywordsArray.optJSONObject(i)
                if (obj == null) {
                    skipped++
                    continue
                }
                val kw = obj.optString("keyword").trim()
                val isRegex = obj.optBoolean("is_regex", false)
                val valid = if (isRegex) {
                    RuleEngine.validateRegexPattern(kw).isSuccess
                } else {
                    kw.isNotEmpty() && kw.length <= RuleEngine.MAX_REGEX_LENGTH
                }
                if (!valid) {
                    skipped++
                    continue
                }
                keywords.add(
                    BlockedKeywordEntity(
                        keyword = kw,
                        isRegex = isRegex,
                        createdAt = obj.optLong("created_at", now)
                    )
                )
            }
        }

        val reminders = mutableListOf<ReminderEntity>()
        val remindersArray = root.optJSONArray("reminders")
        if (remindersArray != null) {
            for (i in 0 until remindersArray.length()) {
                if (reminders.size >= MAX_REMINDERS) {
                    skipped++
                    continue
                }
                val obj = remindersArray.optJSONObject(i)
                if (obj == null) {
                    skipped++
                    continue
                }
                val title = obj.optString("title").trim()
                val eventTime = obj.optLong("event_time_millis", 0L)
                if (title.isEmpty() || eventTime <= 0L) {
                    skipped++
                    continue
                }
                val type = ReminderType.fromStored(obj.optString("type"))
                val status = ReminderStatus.fromStored(obj.optString("status"))
                val leadMinutes = obj.optInt("lead_minutes", type.defaultLeadMinutes).coerceAtLeast(0)
                val remindAt = obj.optLong("remind_at_millis", eventTime - leadMinutes * 60_000L)
                reminders.add(
                    ReminderEntity(
                        type = type.name,
                        status = status.name,
                        title = title.take(120),
                        details = obj.optString("details").take(300),
                        referenceId = obj.optString("reference_id").takeIf { it.isNotBlank() }?.take(64),
                        location = obj.optString("location").takeIf { it.isNotBlank() }?.take(120),
                        eventTimeMillis = eventTime,
                        remindAtMillis = remindAt,
                        leadMinutes = leadMinutes,
                        isManual = obj.optBoolean("is_manual", true),
                        createdAt = obj.optLong("created_at", now)
                    )
                )
            }
        }

        val prefsObj = root.optJSONObject("preferences")
        val theme = prefsObj?.optString("theme_mode")?.let { raw ->
            ThemeMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        } ?: ThemeMode.DARK

        val mutedSenders = mutableSetOf<String>()
        val mutedArray = prefsObj?.optJSONArray("muted_senders")
        if (mutedArray != null) {
            for (i in 0 until mutedArray.length()) {
                val sender = DisplayFormatters.normalizeSenderKey(mutedArray.optString(i))
                if (sender.isNotBlank() && mutedSenders.size < MAX_SENDER_RULES) {
                    mutedSenders.add(sender)
                }
            }
        }

        val prefs = UserPrefs(
            themeMode = theme,
            useDynamicColor = prefsObj?.optBoolean("use_dynamic_color", false) ?: false,
            otpAutoCopy = prefsObj?.optBoolean("otp_auto_copy", false) ?: false,
            otpRetentionHours = (prefsObj?.optInt("otp_retention_hours", 0) ?: 0).coerceAtLeast(0),
            promoRetentionDays = (prefsObj?.optInt("promo_retention_days", 0) ?: 0).coerceAtLeast(0),
            spamRetentionDays = (prefsObj?.optInt("spam_retention_days", 0) ?: 0).coerceAtLeast(0),
            mutedSenders = mutedSenders
        )

        BackupPayload(
            schemaVersion = version,
            exportedAt = exportedAt,
            senderRules = rules,
            blockedKeywords = keywords,
            prefs = prefs,
            reminders = reminders,
            skippedCount = skipped
        )
    }
}
