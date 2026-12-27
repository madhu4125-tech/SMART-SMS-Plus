package com.smartsmsplus.data.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdaterChecksumTest {
    private val validHash = "a".repeat(64)

    @Test
    fun parseSha256HexValidatesFormat() {
        assertEquals(validHash, GitHubUpdater.parseSha256Hex("  ${validHash.uppercase()}  SMART-SMS-Plus.apk\n"))
        assertNull(GitHubUpdater.parseSha256Hex(null))
        assertNull(GitHubUpdater.parseSha256Hex(""))
        assertNull(GitHubUpdater.parseSha256Hex("z".repeat(64)))
        assertNull(GitHubUpdater.parseSha256Hex("abc123"))
    }

    @Test
    fun verifySha256FailsClosedWhenExpectedMissingOrInvalid() {
        assertTrue(GitHubUpdater.verifySha256FailClosed(validHash, null).isFailure)
        assertTrue(GitHubUpdater.verifySha256FailClosed(validHash, "").isFailure)
        assertTrue(GitHubUpdater.verifySha256FailClosed(validHash, "not-a-hash").isFailure)
        assertTrue(GitHubUpdater.verifySha256FailClosed(validHash, "b".repeat(64)).isFailure)
        assertTrue(GitHubUpdater.verifySha256FailClosed(validHash, validHash.uppercase()).isSuccess)
    }
}
