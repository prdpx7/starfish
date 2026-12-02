@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.platform

import android.content.Context
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import dev.starfish.core.LibraryModel
import dev.starfish.core.Playback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Media3 events become common model facts here, identically on phone and TV. */
class AndroidPlaybackSession(
    private val context: Context,
    private val playback: Playback,
    private val model: LibraryModel,
    transport: OkHttpClient,
    scope: CoroutineScope,
    onError: (String) -> Unit,
    onSubtitleFallback: () -> Unit,
) {
    val player = playback.createPlayer(context, transport)
    val diagnostics = PlaybackDiagnostics()
    private var started = false
    private var stopped = false
    private val recovery = SubtitleRecovery(playback, player, onSubtitleFallback)
    private var mediaSession: MediaSession? = null
    private var closed = false
    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && !started && !stopped) {
                started = true
                model.report(playback, player.currentPosition.coerceAtLeast(0), false, "Playing")
            }
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (started && !stopped) progress(!playWhenReady)
        }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK && started && !stopped)
                model.report(playback, newPosition.positionMs.coerceAtLeast(0), !player.playWhenReady, "Playing/Progress")
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && !stopped) {
                stopped = true
                model.finishPlayback(playback, player.currentPosition.coerceAtLeast(0))
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            if (recovery.recover(error)) return
            if (started && !stopped) progress(true)
            onError("Playback stopped (${error.errorCodeName}). Try again or choose a compatible stream. Your position is preserved.")
        }
    }
    private val heartbeat = scope.launch {
        while (true) {
            delay(10_000)
            if (player.isPlaying && started && !stopped) progress(false)
        }
    }
    init {
        player.addListener(listener)
        player.addAnalyticsListener(recovery)
        player.addAnalyticsListener(diagnostics)
    }
    private fun progress(paused: Boolean) = model.report(playback, player.currentPosition.coerceAtLeast(0), paused, "Playing/Progress")

    fun prepare(playWhenReady: Boolean) {
        check(!closed)
        // Compose constructs a remembered replacement before disposing the old effect.
        // Register only on activation, after the preceding binding released its session ID.
        if (mediaSession == null) mediaSession = MediaSession.Builder(context, player).build()
        diagnostics.preparing()
        player.prepare()
        player.playWhenReady = playWhenReady
    }

    fun close() {
        if (closed) return
        closed = true
        heartbeat.cancel()
        player.removeListener(listener)
        player.removeAnalyticsListener(recovery)
        diagnostics.close()
        player.removeAnalyticsListener(diagnostics)
        mediaSession?.release()
        mediaSession = null
        player.release()
    }
}
