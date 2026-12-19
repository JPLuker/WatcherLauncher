package io.github.jpluker.watcherlauncher

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

data class PlexConfig(val serverUrl: String, val token: String)
data class PlexSection(val id: String, val title: String, val type: String)
data class PlexMedia(
    val ratingKey: String,
    val title: String,
    val type: String,
    val year: String,
    val summary: String,
    val partKey: String?,
    val thumb: String? = null,
    val art: String? = null,
    val tagline: String = "",
    val contentRating: String = "",
    val durationMs: Long = 0L,
    val viewOffsetMs: Long = 0L,
    val watched: Boolean = false
)

/**
 * Plex read-only catalogue prototype. Does not yet implement transcoding,
 * playback progress reporting, native sign-in, or server discovery.
 */
class PlexClient(private val config: PlexConfig, private val clientId: String) {
    init {
        PlexAddress.normalize(config.serverUrl)
        require(config.token.isNotBlank()) { "A Plex token is required." }
    }

    suspend fun sections(): List<PlexSection> = withContext(Dispatchers.IO) {
        val parser = fetchXml("/library/sections")
        val result = mutableListOf<PlexSection>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "Directory") {
                val id = parser.getAttributeValue(null, "key") ?: continue
                if (!id.matches(Regex("[0-9]+"))) continue
                result += PlexSection(
                    id = id,
                    title = parser.getAttributeValue(null, "title").orEmpty(),
                    type = parser.getAttributeValue(null, "type").orEmpty()
                )
            }
        }
        result
    }

    suspend fun media(path: String): List<PlexMedia> = withContext(Dispatchers.IO) {
        val parser = fetchXml(path)
        val result = mutableListOf<PlexMedia>()
        var active: MutableMedia? = null
        var entryDepth = -1
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    if (active == null && (parser.name == "Video" || parser.name == "Directory")) {
                        active = MutableMedia(
                            ratingKey = parser.getAttributeValue(null, "ratingKey").orEmpty(),
                            title = parser.getAttributeValue(null, "title").orEmpty(),
                            type = parser.getAttributeValue(null, "type").orEmpty(),
                            year = parser.getAttributeValue(null, "year").orEmpty(),
                            summary = parser.getAttributeValue(null, "summary").orEmpty(),
                            thumb = parser.getAttributeValue(null, "thumb"),
                            art = parser.getAttributeValue(null, "art"),
                            tagline = parser.getAttributeValue(null, "tagline").orEmpty(),
                            contentRating = parser.getAttributeValue(null, "contentRating").orEmpty(),
                            durationMs = parser.getAttributeValue(null, "duration")?.toLongOrNull() ?: 0L,
                            viewOffsetMs = parser.getAttributeValue(null, "viewOffset")?.toLongOrNull() ?: 0L,
                            watched = (parser.getAttributeValue(null, "viewCount")?.toIntOrNull() ?: 0) > 0
                        )
                        entryDepth = parser.depth
                    } else if (active != null && parser.name == "Part" && active.partKey == null) {
                        active.partKey = parser.getAttributeValue(null, "key")
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (active != null && parser.depth == entryDepth) {
                        val item = active
                        if (item.title.isNotBlank() && item.ratingKey.matches(Regex("[0-9]+"))) {
                            result += PlexMedia(
                                ratingKey = item.ratingKey,
                                title = item.title,
                                type = item.type,
                                year = item.year,
                                summary = item.summary,
                                partKey = item.partKey,
                                thumb = item.thumb,
                                art = item.art,
                                tagline = item.tagline,
                                contentRating = item.contentRating,
                                durationMs = item.durationMs,
                                viewOffsetMs = item.viewOffsetMs,
                                watched = item.watched
                            )
                        }
                        active = null
                        entryDepth = -1
                    }
                }
            }
        }
        result
    }

    suspend fun detail(ratingKey: String): PlexMedia? {
        require(ratingKey.matches(Regex("[0-9]+"))) { "Invalid Plex media ID." }
        return media("/library/metadata/" + ratingKey).firstOrNull()
    }

    suspend fun continueWatching(): List<PlexMedia> =
        media("/hubs/continueWatching/items")

    /**
     * Returns only artwork from the configured Plex server. No external image
     * hosts, redirects, or token-in-URL authentication.
     */
    suspend fun artwork(path: String): ByteArray = withContext(Dispatchers.IO) {
        require(PlexPaths.safeArtwork(path)) { "Invalid Plex artwork path." }
        loadBytes(path, "image/*", 5_000_000)
    }

    private fun fetchXml(path: String): XmlPullParser {
        require(PlexPaths.safeMetadata(path)) { "Unsupported Plex path." }
        val bytes = loadBytes(path, "application/xml", 4_000_000)
        return Xml.newPullParser().apply {
            setInput(ByteArrayInputStream(bytes), "UTF-8")
        }
    }

    private fun loadBytes(path: String, accept: String, maxBytes: Int): ByteArray {
        val target = URI(PlexAddress.normalize(config.serverUrl) + path)
        val connection = target.toURL().openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("X-Plex-Token", config.token)
            connection.setRequestProperty("X-Plex-Product", "WatcherLauncher")
            connection.setRequestProperty("X-Plex-Platform", "Android")
            connection.setRequestProperty("X-Plex-Client-Identifier", clientId)
            if (connection.responseCode !in 200..299) {
                throw IOException("Plex returned HTTP " + connection.responseCode + ".")
            }
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > maxBytes) {
                        throw IOException("Plex response exceeds the permitted size.")
                    }
                    bytes.write(buffer, 0, count)
                }
            }
            bytes.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private data class MutableMedia(
        val ratingKey: String,
        val title: String,
        val type: String,
        val year: String,
        val summary: String,
        val thumb: String?,
        val art: String?,
        val tagline: String,
        val contentRating: String,
        val durationMs: Long,
        val viewOffsetMs: Long,
        val watched: Boolean,
        var partKey: String? = null
    )

    companion object {
        fun partUri(config: PlexConfig, key: String): String {
            require(PlexPaths.safePart(key)) { "Unsupported media part path." }
            return PlexAddress.normalize(config.serverUrl) + key
        }
    }
}

/** Restrict all server-supplied paths to this authenticated server. */
object PlexPaths {
    private fun safePath(path: String): Boolean {
        if (!path.startsWith("/") || path.contains("..") || path.contains("://") ||
            path.contains("?") || path.contains("#") || path.contains("\\") ||
            path.contains("//") || path.contains("%") || path.any { it.isISOControl() }) return false
        return true
    }

    fun safeMetadata(path: String): Boolean =
        safePath(path) && (
            path == "/library/sections" ||
            path.matches(Regex("^/library/sections/[0-9]+/all$")) ||
            path.matches(Regex("^/library/metadata/[0-9]+(?:/children)?$")) ||
            path == "/hubs/continueWatching/items"
        )

    fun safeArtwork(path: String): Boolean =
        safePath(path) && (
            path.matches(Regex("^/library/metadata/[0-9]+/(?:thumb|art)/[A-Za-z0-9_-]+$")) ||
            path.matches(Regex("^/:/resources/[A-Za-z0-9_./-]+$"))
        )

    fun safePart(path: String): Boolean =
        safePath(path) && path.matches(Regex("^/library/parts/[0-9]+/[0-9]+/file(?:[.]\\w+)?$"))
}

object PlexAddress {
    /** HTTP is allowed only for literal private IPv4 / localhost Plex LAN addresses. */
    fun normalize(input: String): String {
        val uri = try { URI(input.trim()) } catch (_: Exception) {
            throw IllegalArgumentException("Enter a valid Plex server URL.")
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        require((scheme == "https" || scheme == "http") &&
                !host.isNullOrEmpty() &&
                uri.userInfo == null && uri.query == null && uri.fragment == null &&
                (uri.path.isNullOrEmpty() || uri.path == "/") &&
                (uri.port == -1 || uri.port in 1..65535)) {
            "Enter the base URL, e.g. http://192.168.1.10:32400"
        }
        if (scheme == "http") {
            require(isPrivateHost(host)) {
                "HTTP is limited to local IPv4 addresses. Use HTTPS for remote Plex servers."
            }
        }
        return "$scheme://$host" + if (uri.port == -1) "" else ":${uri.port}"
    }

    private fun isPrivateHost(host: String): Boolean {
        if (host == "localhost") return true
        val parts = host.split(".")
        if (parts.size != 4 || parts.any { !it.matches(Regex("[0-9]{1,3}")) }) return false
        val a = parts.map { it.toInt() }
        if (a.any { it !in 0..255 }) return false
        return a[0] == 10 ||
                (a[0] == 172 && a[1] in 16..31) ||
                (a[0] == 192 && a[1] == 168) ||
                a[0] == 127
    }
}
