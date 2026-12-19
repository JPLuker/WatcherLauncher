package io.github.jpluker.watcherlauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/**
 * Release versions are compared as SemVer, not lexicographically.
 * Untested builds are NEVER included in the update feed.
 */
internal data class ReleaseVersion(
    val major: Int, val minor: Int, val patch: Int,
    val qualifier: String = "", val qualifierNumber: Int = 0
) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int {
        for (pair in listOf(major to other.major, minor to other.minor, patch to other.patch)) {
            if (pair.first != pair.second) return pair.first.compareTo(pair.second)
        }
        fun weight(q: String) = when (q) { "beta" -> 0; "rc" -> 1; else -> 2 }
        val qualifierComparison = weight(qualifier).compareTo(weight(other.qualifier))
        return if (qualifierComparison == 0) qualifierNumber.compareTo(other.qualifierNumber)
        else qualifierComparison
    }

    override fun toString(): String =
        "$major.$minor.$patch" + if (qualifier.isBlank()) "" else "-$qualifier.$qualifierNumber"

    companion object {
        private val PATTERN = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-(beta|rc)\.(\d+))?$""")
        fun parse(value: String): ReleaseVersion? {
            val match = PATTERN.matchEntire(value) ?: return null
            return try {
                ReleaseVersion(
                    match.groupValues[1].toInt(),
                    match.groupValues[2].toInt(),
                    match.groupValues[3].toInt(),
                    match.groupValues[4],
                    match.groupValues[5].ifBlank { "0" }.toInt()
                )
            } catch (_: NumberFormatException) { null }
        }
    }
}

internal data class UpdateRelease(
    val version: ReleaseVersion,
    val tag: String,
    val notes: String,
    val apkName: String,
    val apkId: Long,
    val apkBytes: Long,
    val checksumId: Long
)

/** The GitHub API supports both public repos and private repos with a read-only Contents token. */
internal class GitHubUpdateClient(private val context: Context) {
    companion object {
        private const val API = "https://api.github.com/repos/JPLuker/WatcherLauncher-Alpha"
        private const val APK_MAX_BYTES = 200L * 1024L * 1024L
        private const val JSON_MAX_BYTES = 3L * 1024L * 1024L
        private const val SUMS_MAX_BYTES = 128L * 1024L
    }

    suspend fun checkLatest(readToken: String?, beta: Boolean): UpdateRelease? =
        withContext(Dispatchers.IO) {
            val payload = fetchSmall("$API/releases?per_page=30", readToken, "application/vnd.github+json", JSON_MAX_BYTES)
            val releases = JSONArray(payload.toString(Charsets.UTF_8))
            val installed = ReleaseVersion.parse(BuildConfig.VERSION_NAME)
                ?: throw IOException("Current version is not supported by the updater.")
            val candidates = mutableListOf<UpdateRelease>()
            for (i in 0 until releases.length()) {
                val release = releases.getJSONObject(i)
                if (release.optBoolean("draft", true)) continue
                val tag = release.optString("tag_name")
                if (tag.contains("untested", ignoreCase = true)) continue
                val version = ReleaseVersion.parse(tag) ?: continue
                val prerelease = release.optBoolean("prerelease", false)
                if (!beta && (prerelease || version.qualifier.isNotBlank())) continue
                if (prerelease && version.qualifier.isBlank()) continue
                if (version <= installed) continue
                val assets = release.optJSONArray("assets") ?: continue
                var apkId: Long? = null
                var apkName = ""
                var apkBytes = 0L
                var sumsId: Long? = null
                for (j in 0 until assets.length()) {
                    val asset = assets.getJSONObject(j)
                    val name = asset.optString("name")
                    val id = asset.optLong("id")
                    if (id <= 0L) continue
                    if (name == "SHA256SUMS.txt") {
                        sumsId = id
                    } else if (name == "WatcherLauncher-${version}-AndroidTV-universal.apk") {
                        apkId = id
                        apkName = name
                        apkBytes = asset.optLong("size")
                    }
                }
                if (apkId != null && sumsId != null && apkBytes in 1..APK_MAX_BYTES) {
                    candidates += UpdateRelease(
                        version = version, tag = tag,
                        notes = release.optString("body").take(6000),
                        apkName = apkName, apkId = apkId,
                        apkBytes = apkBytes, checksumId = sumsId
                    )
                }
            }
            candidates.maxByOrNull { it.version }
        }

    suspend fun downloadVerified(
        release: UpdateRelease,
        readToken: String?,
        onProgress: suspend (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val checksumBytes = fetchSmall(
            "$API/releases/assets/${release.checksumId}", readToken,
            "application/octet-stream", SUMS_MAX_BYTES
        )
        val expected = Sha256Sums.lookup(checksumBytes.toString(Charsets.UTF_8), release.apkName)
            ?: throw IOException("The release checksum does not include the Android TV APK.")
        val folder = File(context.cacheDir, "watcher-updates")
        if (!folder.exists() && !folder.mkdirs()) throw IOException("Unable to create update cache.")
        val partFile = File(folder, "download.part")
        val finalFile = File(folder, "WatcherLauncher-update.apk")
        partFile.delete()
        finalFile.delete()
        try {
            val connection = openGithub(
                "$API/releases/assets/${release.apkId}",
                readToken, "application/octet-stream"
            )
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                var reported = -1
                connection.inputStream.use { input ->
                    partFile.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            written += count
                            if (written > APK_MAX_BYTES || written > release.apkBytes) {
                                throw IOException("APK exceeds expected size.")
                            }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            val percent = ((written * 100) / release.apkBytes).toInt().coerceIn(0, 100)
                            if (percent >= reported + 5 || percent == 100) {
                                reported = percent
                                withContext(Dispatchers.Main) { onProgress(percent) }
                            }
                        }
                    }
                }
                if (written != release.apkBytes) throw IOException("The APK download is incomplete.")
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expected, ignoreCase = true)) {
                    throw IOException("SHA-256 verification failed. The APK was discarded.")
                }
                if (!partFile.renameTo(finalFile)) throw IOException("Unable to finalize verified download.")
                ApkUpdateInstaller.validate(context, finalFile)
                finalFile
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            partFile.delete()
            finalFile.delete()
            throw e
        }
    }

    private fun fetchSmall(url: String, token: String?, accept: String, maxBytes: Long): ByteArray {
        val connection = openGithub(url, token, accept)
        try {
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val length = input.read(buffer)
                    if (length < 0) break
                    if (output.size().toLong() + length > maxBytes) throw IOException("GitHub response too large.")
                    output.write(buffer, 0, length)
                }
                return output.toByteArray()
            }
        } finally { connection.disconnect() }
    }

    /**
     * GitHub may redirect asset requests to its signed asset CDN.
     * NEVER forward a private GitHub token to any redirected host.
     */
    private fun openGithub(url: String, token: String?, accept: String): HttpsURLConnection {
        var next = URL(url)
        for (redirectCount in 0..3) {
            if (next.protocol != "https") throw IOException("Non-HTTPS update address was blocked.")
            val host = next.host.lowercase()
            val isApi = host == "api.github.com"
            val trustedAssetHost = host == "release-assets.githubusercontent.com" ||
                    host == "objects.githubusercontent.com"
            if (!isApi && !trustedAssetHost) throw IOException("Unexpected update download host.")
            val connection = next.openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 35_000
            connection.setRequestProperty("Accept", if (isApi) accept else "application/octet-stream")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", "WatcherLauncher/${BuildConfig.VERSION_NAME}")
            if (isApi && !token.isNullOrBlank()) {
                connection.setRequestProperty("Authorization", "Bearer ${token.trim()}")
            }
            val status = try { connection.responseCode } catch (e: Exception) {
                connection.disconnect()
                throw e
            }
            if (status in listOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("GitHub returned an empty redirect.")
                next = URL(next, location)
                continue
            }
            if (status !in 200..299) {
                connection.disconnect()
                if (status == 401 || status == 403 || status == 404) {
                    throw IOException("GitHub denied release access (HTTP $status). Private repositories require a read-only Contents token.")
                }
                throw IOException("GitHub returned HTTP $status.")
            }
            return connection
        }
        throw IOException("Too many update download redirects.")
    }
}

internal object Sha256Sums {
    private val VALID_SHA = Regex("^[0-9a-fA-F]{64}$")

    fun lookup(content: String, apkFilename: String): String? {
        if (!apkFilename.matches(Regex("""^[A-Za-z0-9_.-]+\.apk$"""))) return null
        val matches = content.lineSequence().mapNotNull { line ->
            val trimmed = line.trim()
            val match = Regex("""^([a-fA-F0-9]{64})\s+\*?([^\s]+)$""").matchEntire(trimmed)
            if (match != null && match.groupValues[2] == apkFilename) match.groupValues[1] else null
        }.toList()
        return if (matches.size == 1 && VALID_SHA.matches(matches[0])) matches[0].lowercase() else null
    }
}

internal object ApkUpdateInstaller {
    @Suppress("DEPRECATION")
    fun validate(context: Context, apk: File) {
        if (!apk.exists() || apk.length() <= 0L) throw IOException("No verified APK to install.")
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                    else PackageManager.GET_SIGNATURES
        val downloaded = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IOException("Downloaded file is not a valid APK.")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (downloaded.packageName != context.packageName) throw IOException("APK has the wrong package ID.")
        val newCode = if (Build.VERSION.SDK_INT >= 28) downloaded.longVersionCode else downloaded.versionCode.toLong()
        val oldCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
        if (newCode <= oldCode) throw IOException("This build is not newer than the installed version.")
        fun signatureDigests(info: android.content.pm.PackageInfo): Set<String> {
            val signers = if (Build.VERSION.SDK_INT >= 28) {
                val detail = info.signingInfo ?: throw IOException("APK signer is missing.")
                if (detail.hasMultipleSigners()) detail.apkContentsSigners.toList()
                else detail.signingCertificateHistory.toList()
            } else info.signatures?.toList().orEmpty()
            return signers.map { sig ->
                MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }.toSet()
        }
        if (signatureDigests(downloaded).intersect(signatureDigests(installed)).isEmpty()) {
            throw IOException("APK signing key differs from the installed build. Do not uninstall automatically; use an APK signed with the original key.")
        }
    }

    fun requestInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun install(context: Context, apk: File) {
        validate(context, apk)
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            throw IOException("Allow WatcherLauncher to install apps in Android settings, then select Install again.")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updater", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
