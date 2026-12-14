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
    /** The file's container was refused by the parser: ask the server to repackage it, from this position. */
    private val onContainerRefused: (positionMs: Long) -> Unit = {},
    /** Only the audio failed to decode: ask for the picture copied and the audio converted, from this position. */
    private val onAudioRefused: (positionMs: Long) -> Unit = {},
) {
    /** The last failure was the picture's decoder, so only a full conversion can help. */
    var videoFailed = false
        private set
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
            // Some MKVs carry a zlib-compressed track (often subtitles) that Media3's parser refuses, though
            // every stream we play is fine. The server can copy the streams into a new container at almost no
            // cost, so do that once, silently, instead of showing an error or re-encoding the picture.
            if (playback.playMethod == dev.starfish.core.PlayMethod.DIRECT_PLAY && !playback.remux && error.errorCode in setOf(
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)) {
                onContainerRefused(player.currentPosition.coerceAtLeast(playback.item.resumeTicks / 10_000))
                return
            }
            val failed = (error as? androidx.media3.exoplayer.ExoPlaybackException)
                ?.takeIf { it.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER }
                ?.let { player.getRendererType(it.rendererIndex) }
            videoFailed = failed == androidx.media3.common.C.TRACK_TYPE_VIDEO
            // The picture decodes but the sound does not: the server converts the audio alone, a small job even
            // for a Pi, and the picture stays as it is. Once, silently, as the official client steps down.
            if (!playback.compatible && (failed == androidx.media3.common.C.TRACK_TYPE_AUDIO ||
                    error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)) {
                onAudioRefused(player.currentPosition.coerceAtLeast(playback.item.resumeTicks / 10_000))
                return
            }
            if (started && !stopped) progress(true)
            onError("Playback stopped. Try again, or try a compatible stream. Starfish keeps your place.")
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
