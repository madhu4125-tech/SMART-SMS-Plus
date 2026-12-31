package com.smartsmsplus.data.backup

import com.smartsmsplus.domain.model.Category
import com.smartsmsplus.domain.model.DisplayFormatters
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class SmsBackupRecord(
    val address: String,
    val body: String,
    val date: Long,
    val type: Int,
    val read: Boolean,
    val seen: Boolean,
    val status: Int,
    val isStarred: Boolean = false,
    val isPinned: Boolean = false
)

data class SmsBackupPreview(
    val totalCount: Int,
    val starredCount: Int,
    val pinnedSenderCount: Int,
    val exportedAt: Long,
    val excludedCategories: List<String> = emptyList(),
    val hitRecordCap: Boolean = false
)

/**
 * Pure JVM streaming codec for manual password-encrypted SMS backups.
 *
 * File format:
 * - Magic bytes: "SMSSMS01" (8 bytes)
 * - Format version: 1 (1 byte)
 * - PBKDF2-HMAC-SHA256 iteration count (4 bytes, big-endian)
 * - Salt (16 bytes)
 * - GCM IV (12 bytes)
 * - AES-256-GCM ciphertext over gzipped UTF-8 NDJSON (meta header line + sms record lines)
 */
object SmsBackupCodec {
    private val MAGIC = "SMSSMS01".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION_V1 = 1
    const val FORMAT_VERSION_V2 = 2
    const val FORMAT_VERSION = FORMAT_VERSION_V2
    const val MIN_PASSWORD_LENGTH = 6
    const val DEFAULT_PBKDF2_ITERATIONS = 210_000
    const val MAX_SMS_RECORDS = 100_000
    const val MAX_BACKUP_MB = 50
    const val MAX_ENCRYPTED_BYTES = MAX_BACKUP_MB.toLong() * 1024L * 1024L
    const val MAX_DECOMPRESSED_BYTES = 250L * 1024L * 1024L
    const val MAX_NDJSON_LINE_CHARS = 64 * 1024
    private const val MAX_RECORD_ADDRESS_CHARS = 128
    private const val MAX_RECORD_BODY_CHARS = 16_384
    private val VALID_SMS_TYPES = 1..6
    private val VALID_SMS_STATUSES = setOf(-1, 0, 32, 64, 128)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    /** Categories excluded from manual SMS backups by design. */
    val EXCLUDED_CATEGORIES: Set<String> = setOf(
        Category.OTP.name,
        Category.PROMOTIONS.name,
        Category.SPAM.name
    )

    fun validatePassword(password: String) {
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "Password must be at least $MIN_PASSWORD_LENGTH characters."
        }
    }

    fun validateBackupFileSize(sizeBytes: Long, maxBytes: Long = MAX_ENCRYPTED_BYTES) {
        require(sizeBytes <= maxBytes) {
            "Backup file is too large (max $MAX_BACKUP_MB MB)."
        }
    }

    fun shouldIncludeCategory(category: String?): Boolean =
        category == null || category.uppercase() !in EXCLUDED_CATEGORIES

    fun dedupDigest(address: String, date: Long, type: Int, body: String): String {
        val normalized = DisplayFormatters.normalizeSenderKey(address)
        val md = MessageDigest.getInstance("SHA-256")
        val input = "$normalized\u0000$date\u0000$type\u0000$body"
        return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun encodeStream(
        output: OutputStream,
        password: String,
        exportedAt: Long,
        records: Sequence<SmsBackupRecord>,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        maxRecords: Int = MAX_SMS_RECORDS,
        formatVersion: Int = FORMAT_VERSION_V2,
        onRecordWritten: (Int) -> Unit = {}
    ): SmsBackupPreview {
        validatePassword(password)
        require(formatVersion == FORMAT_VERSION_V1 || formatVersion == FORMAT_VERSION_V2) {
            "Unsupported SMS backup format version: $formatVersion"
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val secretKey = deriveKey(password, salt, iterations)

        val headerBytes = buildHeaderBytes(formatVersion, iterations, salt, iv)
        output.write(headerBytes)
        output.flush()

        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            if (formatVersion >= FORMAT_VERSION_V2) {
                updateAAD(headerBytes)
            }
        }

        val stats = PayloadAccumulator(exportedAt)
        CipherOutputStream(output, cipher).use { cipherOut ->
            GZIPOutputStream(cipherOut).use { gzipOut ->
                BufferedWriter(OutputStreamWriter(gzipOut, Charsets.UTF_8)).use { writer ->
                    writeNdjsonRecords(writer, exportedAt, records, stats, maxRecords, onRecordWritten, formatVersion)
                }
            }
        }

        return stats.toPreview()
    }

    private fun buildHeaderBytes(
        version: Int,
        iterations: Int,
        salt: ByteArray,
        iv: ByteArray
    ): ByteArray {
        val baos = java.io.ByteArrayOutputStream(MAGIC.size + 1 + 4 + SALT_BYTES + IV_BYTES)
        DataOutputStream(baos).use { out ->
            out.write(MAGIC)
            out.writeByte(version)
            out.writeInt(iterations)
            out.write(salt)
            out.write(iv)
        }
        return baos.toByteArray()
    }

    private fun writeNdjsonRecords(
        writer: BufferedWriter,
        exportedAt: Long,
        records: Sequence<SmsBackupRecord>,
        stats: PayloadAccumulator,
        maxRecords: Int,
        onRecordWritten: (Int) -> Unit,
        formatVersion: Int
    ) {
        val meta = JSONObject().apply {
            put("kind", "meta")
            put("schema", formatVersion)
            put("exported_at", exportedAt)
            put("excluded", JSONArray(EXCLUDED_CATEGORIES.sorted()))
        }
        writer.write(meta.toString())
        writer.newLine()

        for (rec in records) {
            if (stats.count >= maxRecords) {
                stats.hitRecordCap = true
                break
            }
            writer.write(serializeRecord(rec).toString())
            writer.newLine()
            stats.record(rec)
            onRecordWritten(stats.count)
        }
        writer.flush()
    }

    private fun serializeRecord(rec: SmsBackupRecord): JSONObject = JSONObject().apply {
        put("kind", "sms")
        put("address", rec.address)
        put("body", rec.body)
        put("date", rec.date)
        put("type", rec.type)
        put("read", rec.read)
        put("seen", rec.seen)
        put("status", rec.status)
        put("starred", rec.isStarred)
        put("pinned", rec.isPinned)
    }

    /**
     * Fully decrypts, decompresses, and authenticates the backup stream before returning preview stats.
     * Supports both legacy v1 (no AAD) and v2 (header authenticated via AES-GCM AAD).
     * When [verifiedPlaintextFile] is supplied, the authenticated NDJSON lines are written to it so
     * callers can restore row-by-row without holding the whole backup in RAM.
     */
    fun decryptAndVerify(
        input: InputStream,
        password: String,
        verifiedPlaintextFile: File? = null,
        maxEncryptedBytes: Long = MAX_ENCRYPTED_BYTES,
        maxDecompressedBytes: Long = MAX_DECOMPRESSED_BYTES,
        maxLineChars: Int = MAX_NDJSON_LINE_CHARS
    ): Result<SmsBackupPreview> = runCatching {
        validatePassword(password)
        val boundedInput = BoundedInputStream(input, maxEncryptedBytes, "Backup file is too large (max $MAX_BACKUP_MB MB).")
        val headerIn = DataInputStream(boundedInput)
        val magic = ByteArray(MAGIC.size)
        headerIn.readFully(magic)
        require(magic.contentEquals(MAGIC)) {
            "Not a valid SMART SMS+ encrypted backup file."
        }
        val version = headerIn.readUnsignedByte()
        require(version == FORMAT_VERSION_V1 || version == FORMAT_VERSION_V2) {
            "Unsupported SMS backup format version: $version"
        }
        val iterations = headerIn.readInt()
        require(iterations in 1_000..2_000_000) {
            "Invalid encryption parameters in backup file."
        }
        val salt = ByteArray(SALT_BYTES).also { headerIn.readFully(it) }
        val iv = ByteArray(IV_BYTES).also { headerIn.readFully(it) }
        val secretKey = deriveKey(password, salt, iterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            if (version >= FORMAT_VERSION_V2) {
                updateAAD(buildHeaderBytes(version, iterations, salt, iv))
            }
        }

        try {
            readAuthenticatedPayload(
                input = boundedInput,
                cipher = cipher,
                verifiedPlaintextFile = verifiedPlaintextFile,
                maxDecompressedBytes = maxDecompressedBytes,
                maxLineChars = maxLineChars
            )
        } catch (err: AEADBadTagException) {
            verifiedPlaintextFile?.delete()
            throw IllegalArgumentException(WRONG_PASSWORD_MESSAGE, err)
        } catch (err: java.util.zip.ZipException) {
            verifiedPlaintextFile?.delete()
            throw IllegalArgumentException(WRONG_PASSWORD_MESSAGE, err)
        } catch (err: java.io.EOFException) {
            verifiedPlaintextFile?.delete()
            throw IllegalArgumentException(WRONG_PASSWORD_MESSAGE, err)
        } catch (err: java.io.IOException) {
            verifiedPlaintextFile?.delete()
            if (err.cause is AEADBadTagException) {
                throw IllegalArgumentException(WRONG_PASSWORD_MESSAGE, err)
            }
            val cause = err.cause
            if (cause is IllegalArgumentException) {
                throw IllegalArgumentException(cause.message, err)
            }
            throw err
        } catch (err: IllegalArgumentException) {
            verifiedPlaintextFile?.delete()
            throw err
        } catch (err: org.json.JSONException) {
            verifiedPlaintextFile?.delete()
            throw IllegalArgumentException(WRONG_PASSWORD_MESSAGE, err)
        }
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long,
        private val errorMessage: String
    ) : InputStream() {
        private var bytesRead = 0L

        private fun track(count: Int) {
            if (count > 0) {
                bytesRead += count
                require(bytesRead <= maxBytes) { errorMessage }
            }
        }

        override fun read(): Int {
            val value = delegate.read()
            if (value != -1) track(1)
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = delegate.read(b, off, len)
            track(count)
            return count
        }

        override fun close() = delegate.close()
    }

    fun readVerifiedRecords(
        plaintextFile: File,
        onRecord: (SmsBackupRecord) -> Unit
    ) {
        plaintextFile.bufferedReader(Charsets.UTF_8).use { reader ->
            forEachBoundedLine(reader, MAX_NDJSON_LINE_CHARS) { line ->
                val obj = JSONObject(line)
                if (obj.optString("kind") == "sms") {
                    onRecord(parseRecord(obj))
                }
            }
        }
    }

    private fun readAuthenticatedPayload(
        input: InputStream,
        cipher: Cipher,
        verifiedPlaintextFile: File?,
        maxDecompressedBytes: Long,
        maxLineChars: Int
    ): SmsBackupPreview {
        val stats = PayloadAccumulator(0L)
        val writer = verifiedPlaintextFile?.bufferedWriter(Charsets.UTF_8)
        try {
            openPayloadReader(input, cipher, maxDecompressedBytes).use { reader ->
                forEachBoundedLine(reader, maxLineChars) { line ->
                    processPayloadLine(line, stats, writer)
                }
            }
            writer?.flush()
        } finally {
            writer?.close()
        }
        return stats.toPreview()
    }

    private fun openPayloadReader(
        input: InputStream,
        cipher: Cipher,
        maxDecompressedBytes: Long
    ): BufferedReader {
        val cipherIn = CipherInputStream(input, cipher)
        val gzipIn = try {
            GZIPInputStream(cipherIn)
        } catch (err: java.io.IOException) {
            runCatching { cipherIn.close() }
            throw err
        }
        val boundedPlain = BoundedInputStream(
            delegate = gzipIn,
            maxBytes = maxDecompressedBytes,
            errorMessage = "Backup expanded size exceeds safety limit."
        )
        return BufferedReader(InputStreamReader(boundedPlain, Charsets.UTF_8))
    }

    private inline fun forEachBoundedLine(
        reader: BufferedReader,
        maxChars: Int,
        onLine: (String) -> Unit
    ) {
        var line = readBoundedLine(reader, maxChars)
        while (line != null) {
            if (line.isNotBlank()) {
                onLine(line)
            }
            line = readBoundedLine(reader, maxChars)
        }
    }

    private fun readBoundedLine(reader: BufferedReader, maxChars: Int): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = reader.read()
            if (ch == -1) {
                return if (sb.isEmpty()) null else sb.toString()
            }
            if (ch == '\n'.code) {
                return sb.toString()
            }
            if (ch == '\r'.code) {
                continue
            }
            require(sb.length < maxChars) {
                "Backup record exceeds maximum allowed line length."
            }
            sb.append(ch.toChar())
        }
    }

    private fun processPayloadLine(
        line: String,
        stats: PayloadAccumulator,
        writer: BufferedWriter?
    ) {
        val obj = JSONObject(line)
        when (obj.optString("kind")) {
            "meta" -> {
                stats.exportedAt = obj.optLong("exported_at", 0L)
                val arr = obj.optJSONArray("excluded")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        stats.excluded.add(arr.optString(i))
                    }
                }
            }
            "sms" -> {
                require(stats.count < MAX_SMS_RECORDS) {
                    "Backup contains too many messages (max $MAX_SMS_RECORDS)."
                }
                stats.record(parseRecord(obj))
                writer?.apply {
                    write(line)
                    newLine()
                }
            }
        }
    }

    private class PayloadAccumulator(var exportedAt: Long) {
        val excluded = ArrayList<String>()
        var count = 0
        var hitRecordCap = false
        private var starredCount = 0
        private val pinnedSenders = HashSet<String>()

        fun record(rec: SmsBackupRecord) {
            count++
            if (rec.isStarred) starredCount++
            if (rec.isPinned) {
                pinnedSenders.add(DisplayFormatters.normalizeSenderKey(rec.address))
            }
        }

        fun toPreview(): SmsBackupPreview = SmsBackupPreview(
            totalCount = count,
            starredCount = starredCount,
            pinnedSenderCount = pinnedSenders.size,
            exportedAt = exportedAt,
            excludedCategories = if (excluded.isEmpty()) EXCLUDED_CATEGORIES.sorted() else excluded,
            hitRecordCap = hitRecordCap
        )
    }

    private const val WRONG_PASSWORD_MESSAGE = "Wrong password or corrupted backup file."

    private fun parseRecord(obj: JSONObject): SmsBackupRecord {
        val rawType = obj.optInt("type", 1)
        val rawStatus = obj.optInt("status", -1)
        return SmsBackupRecord(
            address = obj.optString("address", "").take(MAX_RECORD_ADDRESS_CHARS),
            body = obj.optString("body", "").take(MAX_RECORD_BODY_CHARS),
            date = obj.optLong("date", 0L).coerceAtLeast(0L),
            type = if (rawType in VALID_SMS_TYPES) rawType else 1,
            read = obj.optBoolean("read", true),
            seen = obj.optBoolean("seen", true),
            status = if (rawStatus in VALID_SMS_STATUSES) rawStatus else -1,
            isStarred = obj.optBoolean("starred", false),
            isPinned = obj.optBoolean("pinned", false)
        )
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        var encoded: ByteArray? = null
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            encoded = factory.generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
            encoded?.fill(0)
        }
    }
}
