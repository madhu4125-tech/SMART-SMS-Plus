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

    @Test
    fun verifyApkMetadataEnforcesPackageVersionAndSigningCert() {
        val cert = setOf(validHash)
        val otherCert = setOf("c".repeat(64))

        assertTrue(
            GitHubUpdater.verifyApkMetadata(
                expectedPackage = "com.smartsmsplus",
                installedVersionCode = 201L,
                installedCertDigests = cert,
                archivePackage = "com.smartsmsplus",
                archiveVersionCode = 202L,
                archiveCertDigests = cert
            ).isSuccess
        )
        // Wrong package name
        assertTrue(
            GitHubUpdater.verifyApkMetadata("com.smartsmsplus", 201L, cert, "com.evil.app", 202L, cert).isFailure
        )
        // Downgrade or same version
        assertTrue(
            GitHubUpdater.verifyApkMetadata("com.smartsmsplus", 201L, cert, "com.smartsmsplus", 201L, cert).isFailure
        )
        assertTrue(
            GitHubUpdater.verifyApkMetadata("com.smartsmsplus", 201L, cert, "com.smartsmsplus", 200L, cert).isFailure
        )
        // Missing or mismatched signing certificate
        assertTrue(
            GitHubUpdater.verifyApkMetadata("com.smartsmsplus", 201L, cert, "com.smartsmsplus", 202L, emptySet()).isFailure
        )
        assertTrue(
            GitHubUpdater.verifyApkMetadata("com.smartsmsplus", 201L, emptySet(), "com.smartsmsplus", 202L, cert).isFailure
        )
        assertTrue(
            GitHubUpdater.verifyApkMetadata("com.smartsmsplus", 201L, cert, "com.smartsmsplus", 202L, otherCert).isFailure
        )
    }
}
