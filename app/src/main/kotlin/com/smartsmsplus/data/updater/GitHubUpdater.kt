package com.smartsmsplus.data.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val tagName: String,
    val notes: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256DownloadUrl: String?
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Strictly user-initiated GitHub Releases updater using plain HttpURLConnection.
 * Never runs in the background and never transmits SMS, contacts, or device identifiers.
 */
class GitHubUpdater(private val context: Context) {

    suspend fun checkForUpdate(
        repo: String,
        currentVersion: String
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (!repoSlugRegex.matches(repo)) {
            return@withContext UpdateCheckResult.Error("Invalid repository identifier.")
        }
        try {
            val conn = openValidatedHttpsConnection(
                rawUrl = "https://api.github.com/repos/$repo/releases/latest",
                accept = "application/vnd.github+json",
                connectTimeoutMs = 10_000,
                readTimeoutMs = 10_000
            )
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                    return@withContext UpdateCheckResult.UpToDate(currentVersion)
                }
                if (code !in 200..299) {
                    return@withContext UpdateCheckResult.Error("GitHub returned HTTP $code")
                }

                val body = readBoundedUtf8(conn.inputStream, MAX_RELEASE_JSON_BYTES)
                val json = JSONObject(body)
                val tagName = json.optString("tag_name").trim()
                val notes = json.optString("body").trim().ifEmpty { "Bug fixes and improvements." }

                if (!VersionComparator.isNewerVersion(tagName, currentVersion)) {
                    return@withContext UpdateCheckResult.UpToDate(currentVersion)
                }

                val assets = json.optJSONArray("assets")
                var apkName: String? = null
                var apkUrl: String? = null
                var apkSize = 0L
                var shaUrl: String? = null

                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name")
                        val downloadUrl = asset.optString("browser_download_url")
                        when {
                            name.endsWith(".apk", ignoreCase = true) &&
                                !name.contains("unsigned", ignoreCase = true) -> {
                                apkName = name
                                apkUrl = downloadUrl
                                apkSize = asset.optLong("size", 0L)
                            }
                            name.endsWith(".sha256", ignoreCase = true) -> {
                                shaUrl = downloadUrl
                            }
                        }
                    }
                }

                if (apkName == null || apkUrl == null) {
                    return@withContext UpdateCheckResult.Error("Release $tagName has no signed APK yet.")
                }
                if (shaUrl.isNullOrBlank()) {
                    return@withContext UpdateCheckResult.Error("Release $tagName is missing its SHA-256 checksum.")
                }
                validateHttpsGitHubUrl(apkUrl).getOrElse {
                    return@withContext UpdateCheckResult.Error("Release $tagName has an untrusted APK URL.")
                }
                validateHttpsGitHubUrl(shaUrl).getOrElse {
                    return@withContext UpdateCheckResult.Error("Release $tagName has an untrusted checksum URL.")
                }
                if (apkSize > MAX_APK_BYTES) {
                    return@withContext UpdateCheckResult.Error("Update APK exceeds maximum allowed size.")
                }

                UpdateCheckResult.UpdateAvailable(
                    ReleaseInfo(
                        tagName = tagName,
                        notes = notes,
                        apkName = apkName,
                        apkDownloadUrl = apkUrl,
                        apkSizeBytes = apkSize,
                        sha256DownloadUrl = shaUrl
                    )
                )
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Could not check for updates")
        }
    }

    suspend fun downloadAndVerifyApk(
        release: ReleaseInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val shaUrl = release.sha256DownloadUrl?.takeIf { it.isNotBlank() }
                ?: error("Missing SHA-256 checksum URL — update aborted.")
            validateHttpsGitHubUrl(release.apkDownloadUrl).getOrThrow()
            validateHttpsGitHubUrl(shaUrl).getOrThrow()

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val targetFile = resolveSafeApkFile(updatesDir, release.apkName).getOrThrow()
            // Keep only the latest downloaded APK.
            updatesDir.listFiles()?.forEach { it.delete() }

            val conn = openValidatedHttpsConnection(
                rawUrl = release.apkDownloadUrl,
                connectTimeoutMs = 15_000,
                readTimeoutMs = 30_000
            )

            try {
                val code = conn.responseCode
                check(code in 200..299) { "Download failed (HTTP $code)" }
                val reportedLength = conn.contentLengthLong
                check(reportedLength <= MAX_APK_BYTES) { "Update APK exceeds maximum allowed size." }
                val totalBytes = if (reportedLength > 0) reportedLength else release.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L

                conn.inputStream.use { input ->
                    targetFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            downloaded += read
                            check(downloaded <= MAX_APK_BYTES) { "Update APK exceeds maximum allowed size." }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            if (totalBytes > 0) {
                                onProgress((downloaded.toFloat() / totalBytes).coerceIn(0f, 1f))
                            }
                        }
                    }
                }

                val expectedHex = fetchExpectedSha256(shaUrl)
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                verifySha256FailClosed(actualHex, expectedHex).getOrThrow()
                verifyDownloadedApkPackage(targetFile).getOrThrow()

                onProgress(1f)
                targetFile
            } catch (e: Throwable) {
                targetFile.delete()
                throw e
            } finally {
                conn.disconnect()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyDownloadedApkPackage(apkFile: File): Result<Unit> = runCatching {
        val pm = context.packageManager
        val flags = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            android.content.pm.PackageManager.GET_SIGNATURES
        }

        val installedInfo = pm.getPackageInfo(context.packageName, flags)
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.path, flags)
            ?: error("Downloaded file is not a valid Android APK — update aborted.")

        val installedVersion = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(installedInfo)
        val archiveVersion = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(archiveInfo)
        val installedCerts = extractSigningCertDigests(installedInfo)
        val archiveCerts = extractSigningCertDigests(archiveInfo)

        verifyApkMetadata(
            expectedPackage = context.packageName,
            installedVersionCode = installedVersion,
            installedCertDigests = installedCerts,
            archivePackage = archiveInfo.packageName,
            archiveVersionCode = archiveVersion,
            archiveCertDigests = archiveCerts
        ).getOrThrow()
    }

    @Suppress("DEPRECATION")
    private fun extractSigningCertDigests(pkgInfo: android.content.pm.PackageInfo): Set<String> {
        val signatures = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            pkgInfo.signatures
        } ?: return emptySet()

        return signatures.mapNotNull { sig ->
            runCatching {
                MessageDigest.getInstance("SHA-256")
                    .digest(sig.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }.toSet()
    }

    private fun fetchExpectedSha256(shaUrl: String): String? = runCatching {
        val conn = openValidatedHttpsConnection(
            rawUrl = shaUrl,
            connectTimeoutMs = 10_000,
            readTimeoutMs = 10_000
        )
        try {
            if (conn.responseCode !in 200..299) return null
            val text = readBoundedUtf8(conn.inputStream, MAX_SHA256_BYTES)
            parseSha256Hex(text)
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun openValidatedHttpsConnection(
        rawUrl: String,
        accept: String? = null,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        var currentUrl = rawUrl
        repeat(MAX_REDIRECTS + 1) {
            val validated = validateHttpsGitHubUrl(currentUrl).getOrThrow()
            val conn = (validated.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "SMART-SMS-Plus")
                if (accept != null) {
                    setRequestProperty("Accept", accept)
                }
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                require(!location.isNullOrBlank()) { "Redirect missing Location header." }
                currentUrl = URL(validated, location).toString()
            } else {
                return conn
            }
        }
        error("Too many redirects while contacting GitHub.")
    }

    private fun readBoundedUtf8(input: java.io.InputStream, maxBytes: Int): String = input.use { stream ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            check(total <= maxBytes) { "Response exceeds maximum allowed size." }
            out.write(buf, 0, read)
        }
        out.toString(Charsets.UTF_8.name())
    }

    companion object {
        private val sha256HexRegex = Regex("^[0-9a-fA-F]{64}$")
        private val repoSlugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val MAX_REDIRECTS = 5
        internal const val MAX_RELEASE_JSON_BYTES = 1 * 1024 * 1024
        internal const val MAX_SHA256_BYTES = 4 * 1024
        internal const val MAX_APK_BYTES = 50L * 1024L * 1024L

        fun validateHttpsGitHubUrl(rawUrl: String): Result<URL> = runCatching {
            val url = URL(rawUrl.trim())
            require(url.protocol.equals("https", ignoreCase = true)) {
                "Only HTTPS update URLs are allowed."
            }
            val host = url.host.lowercase()
            val allowed = host == "github.com" ||
                host == "api.github.com" ||
                host.endsWith(".githubusercontent.com")
            require(allowed) { "Untrusted update host: $host" }
            require(url.userInfo.isNullOrEmpty()) { "Credentials are not allowed in update URLs." }
            url
        }

        fun resolveSafeApkFile(updatesDir: File, rawName: String): Result<File> = runCatching {
            val trimmed = rawName.trim()
            require(trimmed.isNotEmpty()) { "Update APK filename is empty." }
            require(!trimmed.contains('/') && !trimmed.contains('\\') && !trimmed.contains("..")) {
                "Invalid update APK filename."
            }
            require(trimmed.endsWith(".apk", ignoreCase = true)) {
                "Update asset must be an .apk file."
            }
            val baseDir = updatesDir.canonicalFile
            val target = File(baseDir, trimmed).canonicalFile
            require(target.path.startsWith(baseDir.path + File.separator)) {
                "Update APK path escaped cache directory."
            }
            target
        }

        fun parseSha256Hex(raw: String?): String? {
            val token = raw?.trim()?.split(Regex("\\s+"))?.firstOrNull() ?: return null
            return token.takeIf { sha256HexRegex.matches(it) }?.lowercase()
        }

        fun verifySha256FailClosed(actualHex: String, expectedHex: String?): Result<Unit> {
            val normalizedExpected = parseSha256Hex(expectedHex)
                ?: return Result.failure(IllegalStateException("Could not verify SHA-256 checksum — download aborted."))
            val normalizedActual = parseSha256Hex(actualHex)
                ?: return Result.failure(IllegalStateException("Computed SHA-256 checksum is invalid — download aborted."))
            return if (normalizedActual == normalizedExpected) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("SHA-256 checksum mismatch — download aborted."))
            }
        }

        fun verifyApkMetadata(
            expectedPackage: String,
            installedVersionCode: Long,
            installedCertDigests: Set<String>,
            archivePackage: String?,
            archiveVersionCode: Long,
            archiveCertDigests: Set<String>
        ): Result<Unit> {
            if (archivePackage.isNullOrBlank() || archivePackage != expectedPackage) {
                return Result.failure(
                    IllegalStateException("Update package name mismatch — install aborted.")
                )
            }
            if (archiveVersionCode <= installedVersionCode) {
                return Result.failure(
                    IllegalStateException("Update version code is not newer than installed app — install aborted.")
                )
            }
            if (installedCertDigests.isEmpty() || archiveCertDigests.isEmpty()) {
                return Result.failure(
                    IllegalStateException("Could not verify signing certificate — install aborted.")
                )
            }
            if (installedCertDigests != archiveCertDigests) {
                return Result.failure(
                    IllegalStateException("Update signing certificate mismatch — install aborted.")
                )
            }
            return Result.success(Unit)
        }
    }

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownAppsSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }

    fun createInstallApkIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        }
    }
}
