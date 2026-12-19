package io.github.jpluker.watcherlauncher

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Pure functions for playback progress and user-controlled resume. */
internal object PlexPlayback {
    private val ratingKeyPattern = Regex("^[0-9]+$")

    /** Don't show Resume for a nearly-new or effectively completed video. */
    fun resumePosition(offsetMs: Long, durationMs: Long): Long {
        if (offsetMs < 60_000L || durationMs <= 0L) return 0L
        if (offsetMs >= durationMs - 30_000L) return 0L
        return offsetMs
    }

    fun timelinePath(
        ratingKey: String,
        state: String,
        positionMs: Long,
        durationMs: Long
    ): String {
        require(ratingKeyPattern.matches(ratingKey)) { "Invalid Plex rating key." }
        require(state in setOf("playing", "paused", "stopped", "buffering")) {
            "Unsupported Plex playback state."
        }
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        return "/:/timeline" +
            "?ratingKey=" + ratingKey +
            "&key=" + encode("/library/metadata/" + ratingKey) +
            "&identifier=com.plexapp.plugins.library" +
            "&state=" + state +
            "&time=" + positionMs.coerceAtLeast(0L) +
            "&duration=" + durationMs.coerceAtLeast(0L) +
            "&type=video"
    }
}

/**
 * Best-effort reporter for an actual Direct Play session, NOT a synthetic
 * watched-status setter. Timeline calls never block playback or the UI.
 *
 * The reporter intentionally never requests /:/scrobble. Plex decides viewed
 * status from actual player activity; do not rewrite viewing history manually.
 */
internal class PlexTimelineReporter(
    private val config: PlexConfig,
    private val clientId: String,
    private val ratingKey: String
) {
    val sessionId: String = UUID.randomUUID().toString()
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { command ->
        Thread(command, "watcher-plex-timeline").apply { isDaemon = true }
    }

    init {
        require(ratingKey.matches(Regex("^[0-9]+$"))) { "Invalid Plex rating key." }
    }

    fun report(state: String, positionMs: Long, durationMs: Long) {
        if (closed.get()) return
        val path = PlexPlayback.timelinePath(ratingKey, state, positionMs, durationMs)
        try {
            executor.execute {
                val endpoint = URI(PlexAddress.normalize(config.serverUrl) + path)
                val conn = endpoint.toURL().openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 4_000
                    conn.readTimeout = 4_000
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("X-Plex-Token", config.token)
                    conn.setRequestProperty("X-Plex-Product", "WatcherLauncher")
                    conn.setRequestProperty("X-Plex-Client-Identifier", clientId)
                    conn.setRequestProperty("X-Plex-Session-Identifier", sessionId)
                    conn.setRequestProperty("X-Plex-Playback-Session-Id", sessionId)
                    conn.setRequestProperty("X-Plex-Platform", "Android")
                    // Best effort. An unsupported server must never prevent playback.
                    val status = conn.responseCode
                    if (status in 200..299) conn.inputStream?.close()
                    else conn.errorStream?.close()
                } catch (_: Exception) {
                    // Network failures have no effect on local playback.
                } finally {
                    conn.disconnect()
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Activity was closed before this status could be sent.
        }
    }

    /** Finish any already-enqueued status writes; no further reports accepted. */
    fun close() {
        if (closed.compareAndSet(false, true)) executor.shutdown()
    }
}
