package com.smartsmsplus.data.backup

import com.smartsmsplus.domain.model.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class SmsBackupCodecTest {

    @Test
    fun roundTripsEncryptedMessagesWithUnicodeStarsAndPins() {
        val sample = listOf(
            SmsBackupRecord(
                address = "+91 98765 43210",
                body = "Hi 😊\nLine 2 — ₹1,500 received!",
                date = 1_767_000_000_000L,
                type = 1,
                read = true,
                seen = true,
                status = -1,
                isStarred = true,
                isPinned = true
            ),
            SmsBackupRecord(
                address = "VM-HDFCBK-S",
                body = "Debited INR 450.00 at Metro",
                date = 1_767_000_060_000L,
                type = 1,
                read = false,
                seen = false,
                status = 0,
                isStarred = false,
                isPinned = false
            )
        )

        val out = ByteArrayOutputStream()
        val exportPreview = SmsBackupCodec.encodeStream(
            output = out,
            password = "secret",
            exportedAt = 1_767_000_123_000L,
            records = sample.asSequence(),
            iterations = 2_000
        )
        val encrypted = out.toByteArray()

        assertEquals(2, exportPreview.totalCount)
        assertEquals(1, exportPreview.starredCount)
        assertEquals(1, exportPreview.pinnedSenderCount)

        // Ensure plaintext body is NOT visible anywhere in encrypted output
        val rawText = encrypted.toString(Charsets.ISO_8859_1)
        assertFalse(rawText.contains("Metro"))
        assertFalse(rawText.contains("HDFCBK"))

        val tempFile = File.createTempFile("sms_codec_test_", ".ndjson")
        try {
            val preview = SmsBackupCodec.decryptAndVerify(
                ByteArrayInputStream(encrypted),
                password = "secret",
                verifiedPlaintextFile = tempFile
            ).getOrThrow()

            assertEquals(2, preview.totalCount)
            assertEquals(1, preview.starredCount)
            assertEquals(1, preview.pinnedSenderCount)
            assertEquals(1_767_000_123_000L, preview.exportedAt)

            val decoded = mutableListOf<SmsBackupRecord>()
            SmsBackupCodec.readVerifiedRecords(tempFile) { decoded.add(it) }
            assertEquals(sample, decoded)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun rejectsPasswordShorterThanSixCharacters() {
        val out = ByteArrayOutputStream()
        val res = runCatching {
            SmsBackupCodec.encodeStream(
                output = out,
                password = "12345",
                exportedAt = 0L,
                records = emptySequence(),
                iterations = 2_000
            )
        }
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("6") == true)
    }

    @Test
    fun wrongPasswordAndTamperedBytesFailCleanly() {
        val out = ByteArrayOutputStream()
        SmsBackupCodec.encodeStream(
            output = out,
            password = "correct",
            exportedAt = 1_000L,
            records = sequenceOf(
                SmsBackupRecord("9876543210", "Hello", 1_000L, 1, true, true, -1)
            ),
            iterations = 2_000
        )
        val encrypted = out.toByteArray()

        val wrongPass = SmsBackupCodec.decryptAndVerify(ByteArrayInputStream(encrypted), "wrong1")
        assertTrue(wrongPass.isFailure)
        assertEquals("Wrong password or corrupted backup file.", wrongPass.exceptionOrNull()?.message)

        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        val tempFile = File.createTempFile("sms_tampered_", ".ndjson")
        try {
            val tamperedRes = SmsBackupCodec.decryptAndVerify(
                ByteArrayInputStream(tampered),
                "correct",
                tempFile
            )
            assertTrue(tamperedRes.isFailure)
            assertFalse("Temp file must be deleted on GCM auth failure", tempFile.exists())
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun rejectsInvalidMagicHeader() {
        val res = SmsBackupCodec.decryptAndVerify(
            ByteArrayInputStream("NOT_A_BACKUP".toByteArray()),
            "password"
        )
        assertTrue(res.isFailure)
    }

    @Test
    fun excludesOtpPromotionsAndSpamCategories() {
        assertFalse(SmsBackupCodec.shouldIncludeCategory(Category.OTP.name))
        assertFalse(SmsBackupCodec.shouldIncludeCategory(Category.PROMOTIONS.name))
        assertFalse(SmsBackupCodec.shouldIncludeCategory(Category.SPAM.name))
        assertTrue(SmsBackupCodec.shouldIncludeCategory(Category.PERSONAL.name))
        assertTrue(SmsBackupCodec.shouldIncludeCategory(Category.TRANSACTIONS.name))
        assertTrue(SmsBackupCodec.shouldIncludeCategory(Category.OTHERS.name))
    }

    @Test
    fun dedupDigestNormalizesSenderAddress() {
        val d1 = SmsBackupCodec.dedupDigest("+91 98765 43210", 1_000L, 1, "Hi")
        val d2 = SmsBackupCodec.dedupDigest("919876543210", 1_000L, 1, "Hi")
        val d3 = SmsBackupCodec.dedupDigest("VM-HDFCBK-S", 1_000L, 1, "Alert")
        val d4 = SmsBackupCodec.dedupDigest("AD-HDFCBK-T", 1_000L, 1, "Alert")
        val d5 = SmsBackupCodec.dedupDigest("+91 98765 43210", 1_000L, 1, "Different")

        assertEquals(d1, d2)
        assertEquals(d3, d4)
        assertFalse(d1 == d5)
    }

    @Test
    fun rejectsOversizedBackupFileBeforeDecrypting() {
        val out = ByteArrayOutputStream()
        SmsBackupCodec.encodeStream(
            output = out,
            password = "secret",
            exportedAt = 1_000L,
            records = sequenceOf(
                SmsBackupRecord("9876543210", "Hello world message", 1_000L, 1, true, true, -1)
            ),
            iterations = 2_000
        )
        val encrypted = out.toByteArray()

        val tempFile = File.createTempFile("sms_oversized_", ".ndjson")
        try {
            val res = SmsBackupCodec.decryptAndVerify(
                ByteArrayInputStream(encrypted),
                password = "secret",
                verifiedPlaintextFile = tempFile,
                maxEncryptedBytes = (encrypted.size - 1).toLong()
            )
            assertTrue(res.isFailure)
            assertEquals("Backup file is too large (max 50 MB).", res.exceptionOrNull()?.message)
            assertFalse(tempFile.exists())
        } finally {
            tempFile.delete()
        }

        assertEquals(50, SmsBackupCodec.MAX_BACKUP_MB)
        assertEquals(50L * 1024L * 1024L, SmsBackupCodec.MAX_ENCRYPTED_BYTES)
        assertTrue(runCatching { SmsBackupCodec.validateBackupFileSize(SmsBackupCodec.MAX_ENCRYPTED_BYTES) }.isSuccess)
        val over = runCatching { SmsBackupCodec.validateBackupFileSize(SmsBackupCodec.MAX_ENCRYPTED_BYTES + 1L) }
        assertTrue(over.isFailure)
        assertEquals("Backup file is too large (max 50 MB).", over.exceptionOrNull()?.message)
    }

    @Test
    fun stopsCleanlyAndReportsCapWhenRecordLimitReached() {
        val records = (4 downTo 1).map { idx ->
            SmsBackupRecord("9876543210", "Msg $idx", 1_000L + idx, 1, true, true, -1)
        }
        val out = ByteArrayOutputStream()
        val exportPreview = SmsBackupCodec.encodeStream(
            output = out,
            password = "secret",
            exportedAt = 1_000L,
            records = records.asSequence(),
            iterations = 2_000,
            maxRecords = 2
        )

        assertEquals(2, exportPreview.totalCount)
        assertTrue(exportPreview.hitRecordCap)

        val tempFile = File.createTempFile("sms_capped_", ".ndjson")
        try {
            val decodedPreview = SmsBackupCodec.decryptAndVerify(
                ByteArrayInputStream(out.toByteArray()),
                password = "secret",
                verifiedPlaintextFile = tempFile
            ).getOrThrow()
            assertEquals(2, decodedPreview.totalCount)
            val decoded = mutableListOf<SmsBackupRecord>()
            SmsBackupCodec.readVerifiedRecords(tempFile) { decoded.add(it) }
            assertEquals(listOf("Msg 4", "Msg 3"), decoded.map { it.body })
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun legacyV1BackupsStillRestore() {
        val sample = listOf(
            SmsBackupRecord("9876543210", "Legacy v1 message", 1_767_000_000_000L, 1, true, true, -1, isStarred = true)
        )
        val out = ByteArrayOutputStream()
        SmsBackupCodec.encodeStream(
            output = out,
            password = "secret",
            exportedAt = 1_767_000_000_000L,
            records = sample.asSequence(),
            iterations = 2_000,
            formatVersion = SmsBackupCodec.FORMAT_VERSION_V1
        )
        val tempFile = File.createTempFile("sms_v1_", ".ndjson")
        try {
            val preview = SmsBackupCodec.decryptAndVerify(
                ByteArrayInputStream(out.toByteArray()),
                password = "secret",
                verifiedPlaintextFile = tempFile
            ).getOrThrow()
            assertEquals(1, preview.totalCount)
            val decoded = mutableListOf<SmsBackupRecord>()
            SmsBackupCodec.readVerifiedRecords(tempFile) { decoded.add(it) }
            assertEquals(sample, decoded)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun rejectsTamperedV2HeaderAndDecompressionOrLineLimits() {
        val out = ByteArrayOutputStream()
        SmsBackupCodec.encodeStream(
            output = out,
            password = "secret",
            exportedAt = 1_000L,
            records = sequenceOf(
                SmsBackupRecord("9876543210", "A".repeat(200), 1_000L, 1, true, true, -1)
            ),
            iterations = 2_000,
            formatVersion = SmsBackupCodec.FORMAT_VERSION_V2
        )
        val encrypted = out.toByteArray()

        // Downgrading the version byte in the header must fail AAD authentication.
        val downgraded = encrypted.copyOf()
        downgraded[8] = SmsBackupCodec.FORMAT_VERSION_V1.toByte()
        assertTrue(SmsBackupCodec.decryptAndVerify(ByteArrayInputStream(downgraded), "secret").isFailure)

        // Decompressed byte cap rejects gzip bombs even when encrypted size is tiny.
        val bombRes = SmsBackupCodec.decryptAndVerify(
            ByteArrayInputStream(encrypted),
            password = "secret",
            maxDecompressedBytes = 64L
        )
        assertTrue(bombRes.isFailure)
        assertTrue(bombRes.exceptionOrNull()?.message?.contains("expanded size") == true)

        // Line length cap rejects oversized single JSON records.
        val lineRes = SmsBackupCodec.decryptAndVerify(
            ByteArrayInputStream(encrypted),
            password = "secret",
            maxLineChars = 100
        )
        assertTrue(lineRes.isFailure)
        assertTrue(lineRes.exceptionOrNull()?.message?.contains("line length") == true)
    }
}
