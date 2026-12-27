package com.smartsmsplus.data.backup

import com.smartsmsplus.data.db.BlockedKeywordEntity
import com.smartsmsplus.data.db.SenderRuleEntity
import com.smartsmsplus.data.prefs.UserPrefs
import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.ThemeMode
import org.json.JSONArray
import org.json.JSONObject

data class BackupPayload(
    val schemaVersion: Int,
    val exportedAt: Long,
    val senderRules: List<SenderRuleEntity>,
    val blockedKeywords: List<BlockedKeywordEntity>,
    val prefs: UserPrefs
)

/**
 * Pure JSON serializer/deserializer for rules and settings backups (never includes SMS bodies).
 */
object BackupSerializer {
    const val CURRENT_SCHEMA_VERSION = 1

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
        val root = JSONObject(json)
        val version = root.optInt("schema_version", -1)
        require(version in 1..CURRENT_SCHEMA_VERSION) {
            "Unsupported backup schema version: $version"
        }

        val now = System.currentTimeMillis()
        val exportedAt = root.optLong("exported_at", now)

        val rules = mutableListOf<SenderRuleEntity>()
        val rulesArray = root.optJSONArray("sender_rules")
        if (rulesArray != null) {
            for (i in 0 until rulesArray.length()) {
                val obj = rulesArray.getJSONObject(i)
                val sender = DisplayFormatters.normalizeSenderKey(obj.optString("normalized_sender"))
                if (sender.isBlank()) continue
                val category = Category.fromStored(obj.optString("category")).name
                val updatedAt = obj.optLong("updated_at", now)
                rules.add(SenderRuleEntity(sender, category, updatedAt))
            }
        }

        val keywords = mutableListOf<BlockedKeywordEntity>()
        val keywordsArray = root.optJSONArray("blocked_keywords")
        if (keywordsArray != null) {
            for (i in 0 until keywordsArray.length()) {
                val obj = keywordsArray.getJSONObject(i)
                val kw = obj.optString("keyword").trim()
                if (kw.isEmpty()) continue
                keywords.add(
                    BlockedKeywordEntity(
                        keyword = kw,
                        isRegex = obj.optBoolean("is_regex", false),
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
                if (sender.isNotBlank()) mutedSenders.add(sender)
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
            prefs = prefs
        )
    }
}
