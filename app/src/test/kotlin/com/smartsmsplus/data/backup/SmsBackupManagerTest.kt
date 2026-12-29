package com.smartsmsplus.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class SmsBackupManagerTest {

    @Test
    fun writeToTempThenCopyCopiesOnlyAfterSuccessAndDeletesTempFile() {
        val cacheDir = Files.createTempDirectory("sms_backup_test_ok").toFile()
        try {
            val dest = ByteArrayOutputStream()
            SmsBackupManager.writeToTempThenCopy(
                cacheDir = cacheDir,
                openDestination = { dest }
            ) { out ->
                out.write("encrypted-backup-payload".toByteArray(Charsets.UTF_8))
            }

            assertEquals("encrypted-backup-payload", dest.toString(Charsets.UTF_8.name()))
            assertTrue("Expected temp export file to be deleted", leftoverExports(cacheDir).isEmpty())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun writeToTempThenCopyLeavesDestinationUntouchedOnFailureAndDeletesTempFile() {
        val cacheDir = Files.createTempDirectory("sms_backup_test_fail").toFile()
        try {
            var destinationOpened = false
            val dest = ByteArrayOutputStream()

            val result = runCatching {
                SmsBackupManager.writeToTempThenCopy(
                    cacheDir = cacheDir,
                    openDestination = {
                        destinationOpened = true
                        dest
                    }
                ) { out ->
                    out.write("partial-bytes".toByteArray(Charsets.UTF_8))
                    error("Simulated encoding failure")
                }
            }

            assertTrue(result.isFailure)
            assertFalse("Destination must never be opened if encoding fails", destinationOpened)
            assertEquals(0, dest.size())
            assertTrue("Expected temp export file to be deleted on failure", leftoverExports(cacheDir).isEmpty())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    private fun leftoverExports(dir: File): List<File> =
        dir.listFiles()?.filter { it.name.startsWith(SmsBackupManager.EXPORT_TEMP_PREFIX) }.orEmpty()
}
