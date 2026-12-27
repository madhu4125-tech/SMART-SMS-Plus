package com.smartsmsplus.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.DisplayFormatters
import java.util.concurrent.ConcurrentHashMap

class ContactResolver(private val context: Context) {
    private val nameCache = ConcurrentHashMap<String, String>()
    private val savedCache = ConcurrentHashMap<String, Boolean>()

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

    fun isSavedContact(rawAddress: String): Boolean {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return false
        savedCache[trimmed]?.let { return it }

        if (!RuleEngine.looksNumericAddress(trimmed) || !hasPermission()) {
            savedCache[trimmed] = false
            return false
        }

        val name = queryContactName(trimmed)
        val saved = name != null
        savedCache[trimmed] = saved
        if (name != null) {
            nameCache[trimmed] = name
        }
        return saved
    }

    fun resolveDisplayName(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return "Unknown"

        nameCache[trimmed]?.let { return it }

        if (RuleEngine.looksNumericAddress(trimmed) && hasPermission()) {
            val name = queryContactName(trimmed)
            if (name != null) {
                nameCache[trimmed] = name
                savedCache[trimmed] = true
                return name
            }
            savedCache[trimmed] = false
        }

        val cleaned = DisplayFormatters.cleanSenderDisplay(trimmed)
        nameCache[trimmed] = cleaned
        return cleaned
    }

    private fun queryContactName(address: String): String? {
        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(address)
        )
        return runCatching {
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun clearCache() {
        nameCache.clear()
        savedCache.clear()
    }
}
