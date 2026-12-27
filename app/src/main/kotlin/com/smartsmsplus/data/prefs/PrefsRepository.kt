package com.smartsmsplus.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartsmsplus.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "smart_sms_prefs")

data class UserPrefs(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val useDynamicColor: Boolean = false,
    val otpAutoCopy: Boolean = false,
    val otpRetentionHours: Int = 0,
    val promoRetentionDays: Int = 0,
    val spamRetentionDays: Int = 0,
    val lastSyncTimestamp: Long = 0L,
    val categorizerVersion: Int = 0,
    val remindersScanVersion: Int = 0,
    val mutedSenders: Set<String> = emptySet()
)

class PrefsRepository(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val OTP_AUTO_COPY = booleanPreferencesKey("otp_auto_copy")
        val OTP_RETENTION_HOURS = intPreferencesKey("otp_retention_hours")
        val PROMO_RETENTION_DAYS = intPreferencesKey("promo_retention_days")
        val SPAM_RETENTION_DAYS = intPreferencesKey("spam_retention_days")
        val LAST_SYNC_TIMESTAMP = longPreferencesKey("last_sync_timestamp")
        val CATEGORIZER_VERSION = intPreferencesKey("categorizer_version")
        val REMINDERS_SCAN_VERSION = intPreferencesKey("reminders_scan_version")
        val MUTED_SENDERS = stringSetPreferencesKey("muted_senders")
    }

    val prefsFlow: Flow<UserPrefs> = context.dataStore.data.map { prefs ->
        val mode = prefs[Keys.THEME_MODE]?.let {
            ThemeMode.entries.firstOrNull { entry -> entry.name == it }
        } ?: ThemeMode.DARK

        UserPrefs(
            themeMode = mode,
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
            otpAutoCopy = prefs[Keys.OTP_AUTO_COPY] ?: false,
            otpRetentionHours = prefs[Keys.OTP_RETENTION_HOURS] ?: 0,
            promoRetentionDays = prefs[Keys.PROMO_RETENTION_DAYS] ?: 0,
            spamRetentionDays = prefs[Keys.SPAM_RETENTION_DAYS] ?: 0,
            lastSyncTimestamp = prefs[Keys.LAST_SYNC_TIMESTAMP] ?: 0L,
            categorizerVersion = prefs[Keys.CATEGORIZER_VERSION] ?: 0,
            remindersScanVersion = prefs[Keys.REMINDERS_SCAN_VERSION] ?: 0,
            mutedSenders = prefs[Keys.MUTED_SENDERS] ?: emptySet()
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setLastSyncTimestamp(timestamp: Long) {
        context.dataStore.edit { it[Keys.LAST_SYNC_TIMESTAMP] = timestamp }
    }

    suspend fun setOtpAutoCopy(enabled: Boolean) {
        context.dataStore.edit { it[Keys.OTP_AUTO_COPY] = enabled }
    }

    suspend fun setOtpRetentionHours(hours: Int) {
        context.dataStore.edit { it[Keys.OTP_RETENTION_HOURS] = hours.coerceAtLeast(0) }
    }

    suspend fun setPromoRetentionDays(days: Int) {
        context.dataStore.edit { it[Keys.PROMO_RETENTION_DAYS] = days.coerceAtLeast(0) }
    }

    suspend fun setSpamRetentionDays(days: Int) {
        context.dataStore.edit { it[Keys.SPAM_RETENTION_DAYS] = days.coerceAtLeast(0) }
    }

    suspend fun setCategorizerVersion(version: Int) {
        context.dataStore.edit { it[Keys.CATEGORIZER_VERSION] = version }
    }

    suspend fun setRemindersScanVersion(version: Int) {
        context.dataStore.edit { it[Keys.REMINDERS_SCAN_VERSION] = version }
    }

    suspend fun toggleMutedSender(normalizedSender: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.MUTED_SENDERS].orEmpty().toMutableSet()
            if (!current.add(normalizedSender)) {
                current.remove(normalizedSender)
            }
            prefs[Keys.MUTED_SENDERS] = current
        }
    }

    suspend fun setMutedSenders(senders: Set<String>) {
        context.dataStore.edit { it[Keys.MUTED_SENDERS] = senders }
    }

    companion object {
        const val CURRENT_CATEGORIZER_VERSION = 3
        const val CURRENT_REMINDERS_SCAN_VERSION = 1
    }
}
