package com.smartsmsplus.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.ContactSuggestion
import com.smartsmsplus.domain.model.ContactSuggestionHelper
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

        if (!RuleEngine.looksNumericAddress(trimmed)) {
            savedCache[trimmed] = false
            return false
        }
        // Do not cache a negative result while contacts permission is missing, otherwise saved
        // contacts stay "unknown" after the permission is granted later.
        if (!hasPermission()) return false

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
        // Only cache the fallback name when it cannot change after a permission grant.
        if (!RuleEngine.looksNumericAddress(trimmed) || hasPermission()) {
            nameCache[trimmed] = cleaned
        }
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

    fun searchContacts(query: String, limit: Int = 8): List<ContactSuggestion> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !hasPermission()) return emptyList()

        val filterUri = Uri.withAppendedPath(
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
            Uri.encode(trimmed)
        )
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL
        )

        val maxScan = (limit * 12).coerceAtLeast(100)
        val rawResults = mutableListOf<ContactSuggestion>()

        queryPhoneSuggestions(
            uri = filterUri,
            projection = projection,
            selection = null,
            selectionArgs = null,
            maxScan = maxScan,
            out = rawResults
        )

        // Android's CONTENT_FILTER_URI searches only name and number, not phone type labels
        // (e.g. typing "home" won't find Mom's number labeled "Home"). Query matching labels directly.
        val queryLower = trimmed.lowercase()
        if (trimmed.length >= 2 && trimmed.any { it.isLetter() }) {
            val matchingTypes = standardPhoneTypes.filter { type ->
                ContactsContract.CommonDataKinds.Phone
                    .getTypeLabel(context.resources, type, null)
                    ?.toString()
                    ?.lowercase()
                    ?.contains(queryLower) == true
            }

            val selectionParts = mutableListOf<String>()
            val selectionArgs = mutableListOf<String>()
            if (matchingTypes.isNotEmpty()) {
                selectionParts.add(
                    "${ContactsContract.CommonDataKinds.Phone.TYPE} IN (${matchingTypes.joinToString(",")})"
                )
            }
            selectionParts.add(
                "(${ContactsContract.CommonDataKinds.Phone.TYPE} = ? AND LOWER(${ContactsContract.CommonDataKinds.Phone.LABEL}) LIKE ?)"
            )
            selectionArgs.add(ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM.toString())
            selectionArgs.add("%$queryLower%")

            queryPhoneSuggestions(
                uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection = projection,
                selection = selectionParts.joinToString(" OR "),
                selectionArgs = selectionArgs.toTypedArray(),
                maxScan = maxScan,
                out = rawResults
            )
        }

        return ContactSuggestionHelper.dedupeAndRank(rawResults, trimmed, limit)
    }

    private fun queryPhoneSuggestions(
        uri: Uri,
        projection: Array<String>,
        selection: String?,
        selectionArgs: Array<String>?,
        maxScan: Int,
        out: MutableList<ContactSuggestion>
    ) {
        var added = 0
        runCatching {
            context.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                while (cursor.moveToNext() && added < maxScan) {
                    val number = if (numberIdx >= 0) cursor.getString(numberIdx)?.trim().orEmpty() else ""
                    if (number.isEmpty()) continue
                    val name = if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    } ?: number
                    val type = if (typeIdx >= 0) {
                        cursor.getInt(typeIdx)
                    } else {
                        ContactsContract.CommonDataKinds.Phone.TYPE_OTHER
                    }
                    val customLabel = if (labelIdx >= 0) cursor.getString(labelIdx) else null
                    val typeLabel = ContactsContract.CommonDataKinds.Phone
                        .getTypeLabel(context.resources, type, customLabel)
                        ?.toString()
                        ?.takeIf { it.isNotBlank() && !it.equals("Other", ignoreCase = true) }

                    out.add(
                        ContactSuggestion(
                            name = name,
                            number = number,
                            label = typeLabel
                        )
                    )
                    added++
                }
            }
        }
    }

    private val standardPhoneTypes = listOf(
        ContactsContract.CommonDataKinds.Phone.TYPE_HOME,
        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK,
        ContactsContract.CommonDataKinds.Phone.TYPE_FAX_WORK,
        ContactsContract.CommonDataKinds.Phone.TYPE_FAX_HOME,
        ContactsContract.CommonDataKinds.Phone.TYPE_PAGER,
        ContactsContract.CommonDataKinds.Phone.TYPE_MAIN,
        ContactsContract.CommonDataKinds.Phone.TYPE_COMPANY_MAIN,
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE,
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK_PAGER,
        ContactsContract.CommonDataKinds.Phone.TYPE_ASSISTANT,
        ContactsContract.CommonDataKinds.Phone.TYPE_CAR
    )

    fun clearCache() {
        nameCache.clear()
        savedCache.clear()
    }
}
