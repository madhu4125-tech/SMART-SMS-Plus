package com.smartsmsplus.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.smartsmsplus.domain.categorizer.RuleEngine
import com.smartsmsplus.domain.model.ContactSuggestion
import com.smartsmsplus.domain.model.ContactSuggestionHelper
import com.smartsmsplus.domain.model.DisplayFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class ContactResolver(private val context: Context) {
    private val nameCache = ConcurrentHashMap<String, String>()
    private val savedCache = ConcurrentHashMap<String, Boolean>()
    private val photoCache = object : LruCache<String, Bitmap>(MAX_PHOTO_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val missingPhotoCache = LruCache<String, Boolean>(MAX_MISSING_PHOTO_ENTRIES)
    private val _photoCacheVersion = MutableStateFlow(0)
    val photoCacheVersion: StateFlow<Int> = _photoCacheVersion.asStateFlow()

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
            val escapedLabel = queryLower
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
            selectionParts.add(
                "(${ContactsContract.CommonDataKinds.Phone.TYPE} = ? AND LOWER(${ContactsContract.CommonDataKinds.Phone.LABEL}) LIKE ? ESCAPE '\\')"
            )
            selectionArgs.add(ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM.toString())
            selectionArgs.add("%$escapedLabel%")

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

    fun getCachedPhoto(rawAddress: String): Bitmap? {
        val key = photoCacheKey(rawAddress) ?: return null
        return photoCache.get(key)
    }

    fun isPhotoLookupKnownMissing(rawAddress: String): Boolean {
        val key = photoCacheKey(rawAddress) ?: return true
        if (!RuleEngine.looksNumericAddress(rawAddress.trim())) return true
        if (!hasPermission()) return true
        return missingPhotoCache.get(key) == true
    }

    suspend fun loadContactPhoto(rawAddress: String): Bitmap? = withContext(Dispatchers.IO) {
        loadContactPhotoSync(rawAddress)
    }

    fun loadContactPhotoSync(rawAddress: String): Bitmap? {
        val trimmed = rawAddress.trim()
        val key = photoCacheKey(trimmed) ?: return null
        photoCache.get(key)?.let { return it }
        if (!RuleEngine.looksNumericAddress(trimmed)) {
            missingPhotoCache.put(key, true)
            return null
        }
        // Do not cache missing photos while contacts permission is missing, otherwise photos
        // won't load after the permission is granted later.
        if (!hasPermission()) return null
        if (missingPhotoCache.get(key) == true) return null

        val photoUriString = queryContactPhotoUri(trimmed)
        val bitmap = photoUriString?.let { decodeScaledBitmap(Uri.parse(it), MAX_PHOTO_SIZE_PX) }
        if (bitmap != null) {
            photoCache.put(key, bitmap)
            missingPhotoCache.remove(key)
        } else {
            missingPhotoCache.put(key, true)
        }
        return bitmap
    }

    internal fun cachePhotoForTesting(rawAddress: String, bitmap: Bitmap) {
        val key = photoCacheKey(rawAddress) ?: return
        photoCache.put(key, bitmap)
        missingPhotoCache.remove(key)
    }

    private fun photoCacheKey(rawAddress: String): String? {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return null
        return DisplayFormatters.normalizeSenderKey(trimmed)
    }

    private fun queryContactPhotoUri(address: String): String? {
        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(address)
        )
        return runCatching {
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI),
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

    private fun decodeScaledBitmap(uri: Uri, maxSizePx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        val options = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSizePx)
        }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        }
    }.getOrNull()

    fun clearCache() {
        nameCache.clear()
        savedCache.clear()
        photoCache.evictAll()
        missingPhotoCache.evictAll()
        _photoCacheVersion.value += 1
    }

    companion object {
        private const val MAX_PHOTO_CACHE_KB = 2 * 1024
        private const val MAX_MISSING_PHOTO_ENTRIES = 512
        private const val MAX_PHOTO_SIZE_PX = 192

        internal fun computeInSampleSize(width: Int, height: Int, maxSizePx: Int): Int {
            if (width <= 0 || height <= 0 || maxSizePx <= 0) return 1
            var sampleSize = 1
            var scaledWidth = width
            var scaledHeight = height
            while (scaledWidth > maxSizePx || scaledHeight > maxSizePx) {
                sampleSize *= 2
                scaledWidth /= 2
                scaledHeight /= 2
            }
            return sampleSize
        }
    }
}
