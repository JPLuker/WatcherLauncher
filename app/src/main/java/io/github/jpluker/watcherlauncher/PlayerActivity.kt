package io.github.jpluker.watcherlauncher

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Experimental Direct Play client with user-selected resume and best-effort
 * Plex timeline reports. Server transcoding and client capability selection
 * still require a separate integration milestone and real-device testing.
 */
class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private var timeline: PlexTimelineReporter? = null
    private val handler = Handler(Looper.getMainLooper())
    private var hasPlayed = false
    private var fallbackDurationMs = 0L

    private val reportTick = object : Runnable {
        override fun run() {
            if (player?.isPlaying == true && hasPlayed) {
                report("playing")
            }
            handler.postDelayed(this, 12_000L)
        }
    }

    private fun currentPositionMs(): Long =
        (player?.currentPosition ?: 0L).coerceAtLeast(0L)

    private fun durationMs(): Long {
        val fromPlayer = player?.duration ?: C.TIME_UNSET
        return if (fromPlayer != C.TIME_UNSET && fromPlayer > 0L) fromPlayer
        else fallbackDurationMs
    }

    private fun report(state: String) {
        timeline?.report(state, currentPositionMs(), durationMs())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val partKey = intent.getStringExtra(EXTRA_PART_KEY)
        val config = try { SecureConfigStore(this).load() } catch (_: Exception) { null }
        if (config == null || partKey == null) {
            Toast.makeText(this, "Plex is not configured.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val url = try { PlexClient.partUri(config, partKey) } catch (_: Exception) {
            Toast.makeText(this, "Unsupported Plex media path.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        fallbackDurationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L).coerceAtLeast(0L)
        val resume = intent.getLongExtra(EXTRA_RESUME_MS, 0L)
            .coerceIn(0L, fallbackDurationMs.takeIf { it > 0 } ?: 0L)
        val clientId = SecureConfigStore(this).clientId()
        val ratingKey = intent.getStringExtra(EXTRA_RATING_KEY)
        if (ratingKey != null && ratingKey.matches(Regex("^[0-9]+$"))) {
            timeline = PlexTimelineReporter(config, clientId, ratingKey)
        }

        val headers = mutableMapOf(
            "X-Plex-Token" to config.token,
            "X-Plex-Product" to "WatcherLauncher",
            "X-Plex-Client-Identifier" to clientId
        )
        timeline?.let {
            headers["X-Plex-Session-Identifier"] = it.sessionId
            headers["X-Plex-Playback-Session-Id"] = it.sessionId
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(false)
        val sourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpFactory))
        player = ExoPlayer.Builder(this).setMediaSourceFactory(sourceFactory).build().also { p ->
            p.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) {
                        hasPlayed = true
                        report("playing")
                    } else if (hasPlayed && p.playbackState != Player.STATE_ENDED) {
                        report("paused")
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && hasPlayed) {
                        report("stopped")
                        hasPlayed = false
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(
                        this@PlayerActivity,
                        "Direct Play failed (${error.errorCodeName}). Transcoding is not yet supported.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            })
            p.setMediaItem(MediaItem.fromUri(Uri.parse(url)))
            if (resume > 0L) p.seekTo(resume)
            p.prepare()
            p.playWhenReady = true
        }

        setContentView(PlayerView(this).apply {
            player = this@PlayerActivity.player
            useController = true
            keepScreenOn = true
            requestFocus()
        })
    }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(reportTick)
        handler.postDelayed(reportTick, 12_000L)
    }

    override fun onStop() {
        handler.removeCallbacks(reportTick)
        player?.pause()
        if (hasPlayed) report("stopped")
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(reportTick)
        timeline?.close()
        timeline = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PART_KEY = "part_key"
        const val EXTRA_RATING_KEY = "rating_key"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val EXTRA_RESUME_MS = "resume_ms"
    }
}
