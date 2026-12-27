package com.smartsmsplus.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.smartsmsplus.domain.model.DisplayFormatters
import java.util.concurrent.ConcurrentHashMap

class ContactResolver(private val context: Context) {
    private val cache = ConcurrentHashMap<String, String>()

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

    fun resolveDisplayName(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return "Unknown"

        cache[trimmed]?.let { return it }

        // Only query ContactsContract for phone-like addresses when permission is granted.
        val looksNumeric = trimmed.any { it.isDigit() } &&
            trimmed.all { it.isDigit() || it in "+- ()" }

        if (looksNumeric && hasPermission()) {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(trimmed)
            )
            runCatching {
                context.contentResolver.query(
                    lookupUri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)?.takeIf { it.isNotBlank() }
                        if (name != null) {
                            cache[trimmed] = name
                            return name
                        }
                    }
                }
            }
        }

        val cleaned = DisplayFormatters.cleanSenderDisplay(trimmed)
        cache[trimmed] = cleaned
        return cleaned
    }

    fun clearCache() {
        cache.clear()
    }
}
