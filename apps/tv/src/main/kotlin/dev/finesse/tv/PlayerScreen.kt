@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.finesse.tv

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import java.io.IOException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl

@Composable
fun PlayerScreen(state: LibraryState, model: LibraryModel) {
    val playback = state.playback ?: return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var error by remember(playback) { mutableStateOf<String?>(null) }
    var playing by remember(playback) { mutableStateOf(false) }
    var playerView by remember(playback) { mutableStateOf<PlayerView?>(null) }
    var autoplayCancelled by remember(playback) { mutableStateOf(false) }
    var autoplayAttempted by remember(playback) { mutableStateOf(false) }
    var countdown by remember(playback) { mutableStateOf<Int?>(null) }
    val player =
        remember(playback) {
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(
                        OkHttpDataSource.Factory(
                                (context.applicationContext as FinesseApplication)
                                    .transport
                                    .newBuilder()
                                    .addNetworkInterceptor { chain ->
                                        val source = playback.url.toHttpUrl()
                                        val target = chain.request().url
                                        if (
                                            target.scheme != source.scheme ||
                                                target.host != source.host ||
                                                target.port != source.port
                                        )
                                            throw IOException(
                                                "Media requested an unexpected origin"
                                            )
                                        chain.proceed(chain.request())
                                    }
                                    .build()
                            )
                            .setDefaultRequestProperties(playback.headers)
                    )
                )
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    setMediaItem(
                        MediaItem.Builder()
                            .setUri(playback.url)
                            .setMediaId(playback.item.id)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(playback.item.name)
                                    .setDisplayTitle(playback.item.title)
                                    .build()
                            )
                            .build()
                    )
                    seekTo(playback.item.resumeTicks / 10_000)
                    prepare()
                    playWhenReady = true
                }
        }
    val retryFocus = remember(playback) { FocusRequester() }
    val close = { model.closePlayer(player.currentPosition.coerceAtLeast(0)) }
    BackHandler {
        if (error == null && !state.playbackEnded && playerView?.isControllerFullyVisible == true)
            playerView?.hideController()
        else close()
    }
    LaunchedEffect(
        playback,
        state.playbackEnded,
        state.autoplay,
        state.nextEpisode?.continuation,
        autoplayCancelled,
        autoplayAttempted,
        lifecycle,
    ) {
        if (
            !state.playbackEnded ||
                !state.autoplay ||
                state.nextEpisode?.continuation?.canAutoplay != true ||
                autoplayCancelled ||
                autoplayAttempted
        )
            return@LaunchedEffect
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                for (second in 5 downTo 1) {
                    countdown = second
                    delay(1_000)
                }
                autoplayAttempted = true
                countdown = null
                model.playNextEpisode()
            } finally {
                countdown = null
            }
        }
    }
    LaunchedEffect(error, state.playbackEnded) {
        if (error != null || state.playbackEnded) playerView?.hideController()
        if (error != null) {
            withFrameNanos {}
            runCatching { retryFocus.requestFocus() }
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            if (player.isPlaying)
                model.report(
                    playback,
                    player.currentPosition.coerceAtLeast(0),
                    false,
                    "Playing/Progress",
                )
        }
    }
    DisposableEffect(player, lifecycle) {
        var started = false
        var stopped = false
        val mediaSession = MediaSession.Builder(context, player).build()
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    if (isPlaying && !started && !stopped) {
                        started = true
                        model.report(
                            playback,
                            player.currentPosition.coerceAtLeast(0),
                            false,
                            "Playing",
                        )
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (started && !stopped)
                        model.report(
                            playback,
                            player.currentPosition.coerceAtLeast(0),
                            !playWhenReady,
                            "Playing/Progress",
                            urgent = true,
                        )
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && !stopped) {
                        stopped = true
                        model.finishPlayback(playback, player.currentPosition.coerceAtLeast(0))
                    }
                }

                override fun onPlayerError(exception: PlaybackException) {
                    if (started && !stopped)
                        model.report(
                            playback,
                            player.currentPosition.coerceAtLeast(0),
                            true,
                            "Playing/Progress",
                            urgent = true,
                        )
                    error =
                        "Playback stopped (${exception.errorCodeName}). Try again or choose a compatible stream. Your position is preserved."
                }
            }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(listener)
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            mediaSession.release()
            player.release()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    this.player = player
                    keepScreenOn = playing
                    useController = true
                    setShowSubtitleButton(true)
                    playerView = this
                    requestFocus()
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = {
                it.player = player
                it.keepScreenOn = playing
            },
        )
        if (state.playbackEnded)
            PlaybackEndPanel(
                title = playback.item.title,
                isEpisode = playback.item.type == "Episode",
                next = state.nextEpisode,
                countdown = countdown,
                busy = state.busy,
                error = state.error,
                onPlay = {
                    autoplayAttempted = true
                    countdown = null
                    model.playNextEpisode()
                },
                onCancel = {
                    autoplayCancelled = true
                    countdown = null
                },
                onRetry = model::refreshNextEpisode,
                onBack = close,
                onSeries =
                    playback.item.seriesId?.let {
                        {
                            model.browseSeries(
                                playback.item,
                                player.currentPosition.coerceAtLeast(0),
                            )
                        }
                    },
                modifier = Modifier.fillMaxSize().background(Color(0xF5141414)),
            )
        if (error != null)
            Column(
                Modifier.fillMaxWidth().background(Color(0xEF141414)).padding(40.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(error!!)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Button(
                        onClick = {
                            error = null
                            player.prepare()
                            player.play()
                        },
                        modifier = Modifier.focusRequester(retryFocus),
                    ) {
                        Text("Retry")
                    }
                    Button(
                        onClick = {
                            val item =
                                playback.item.copy(
                                    userData =
                                        playback.item.userData.copy(
                                            positionTicks =
                                                player.currentPosition.coerceAtLeast(0) * 10_000
                                        )
                                )
                            model.closePlayer(player.currentPosition.coerceAtLeast(0))
                            model.play(item, compatible = true, sourceId = playback.sourceId)
                        }
                    ) {
                        Text("Try compatible stream")
                    }
                    Button(onClick = close) { Text("Back to title") }
                }
            }
    }
}
