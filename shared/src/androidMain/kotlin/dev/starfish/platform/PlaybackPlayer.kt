@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.platform

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import dev.starfish.core.Playback
import dev.starfish.core.jellyfinStreamUrl
import java.io.IOException
import okhttp3.OkHttpClient

const val SEEK_STEP_MS = 10_000L

fun Playback.dataSourceFactory(transport: OkHttpClient): DataSource.Factory =
    ResolvingDataSource.Factory(
        OkHttpDataSource.Factory(transport.newBuilder().followRedirects(false).followSslRedirects(false).build())
            .setDefaultRequestProperties(headers)
    ) { spec ->
        val address = try {
            jellyfinStreamUrl(server, spec.uri.toString())
        } catch (_: Exception) {
            // Do not include an untrusted, possibly token-bearing URI in the exception or its cause.
            throw IOException("Media requested outside the configured Jellyfin address")
        }
        spec.withUri(Uri.parse(address))
    }

/** The caller attaches session/error listeners before preparing or starting playback. */
fun Playback.createPlayer(context: Context, transport: OkHttpClient): ExoPlayer =
    ExoPlayer.Builder(context)
        // As the official Jellyfin TV client does: if the preferred decoder fails to start, try the next one
        // instead of stopping playback.
        // The TV's own decoders come first; the bundled FFmpeg audio decoder takes what they cannot play (DTS,
        // TrueHD), so those films play as they are instead of being converted on the server.
        .setRenderersFactory(androidx.media3.exoplayer.DefaultRenderersFactory(context).setEnableDecoderFallback(true)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
        // MP3, AAC (ADTS) and AMR files without a seek index still seek, by estimating from the bitrate.
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory(transport),
            androidx.media3.extractor.DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(SEEK_STEP_MS)
        .setSeekForwardIncrementMs(SEEK_STEP_MS)
        .build()
        .apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, defaultSubtitleIndex == -1).build()
            setMediaItem(mediaItem())
            seekTo(item.resumeTicks / 10_000)
            addListener(PausedTextSelection(this))
        }

private class PausedTextSelection(private val player: Player) : Player.Listener {
    private var previous = player.trackSelectionParameters

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
        val changed = previous.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) !=
            parameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) ||
            previous.overrides.filterKeys { it.type == C.TRACK_TYPE_TEXT } !=
            parameters.overrides.filterKeys { it.type == C.TRACK_TYPE_TEXT }
        previous = parameters
        if (!changed || player.playWhenReady || player.playbackState != Player.STATE_READY ||
            parameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return
        val item = player.currentMediaItem ?: return
        val position = player.currentPosition
        // Explicit paused text changes need a renderer refresh with the video surface attached.
        // Reprepare once at the exact position, without playing. This reload costs buffer work;
        // Media3 1.8 also retains the cue spanning this nonzero position during extraction.
        player.setMediaItem(item, position)
        player.prepare()
    }
}

class SubtitleRecovery(
    private val playback: Playback,
    private val player: Player,
    private val onFallback: () -> Unit = {},
) : AnalyticsListener {
    private var loadError: IOException? = null
    var used = false
        private set

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        if (playback.subtitles.any { it.url == loadEventInfo.uri.toString() } &&
            !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            loadError = error
            // Media3 can silently disable an errored text stream without onPlayerError.
            if (!used) withoutSubtitles()
        }
    }

    fun recover(error: PlaybackException): Boolean {
        if (!(playback.subtitleFailure(error) ||
                generateSequence<Throwable>(error) { it.cause }.any { it === loadError })) return false
        if (!used) withoutSubtitles()
        return true
    }

    private fun withoutSubtitles() {
        used = true
        val position = player.currentPosition.coerceAtLeast(0)
        val resume = player.playWhenReady
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.setMediaItem(playback.mediaItem(withSubtitles = false), position)
        player.prepare()
        player.playWhenReady = resume
        onFallback()
    }
}
