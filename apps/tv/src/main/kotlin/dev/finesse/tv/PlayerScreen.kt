@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.finesse.tv

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import dev.finesse.core.Playback
import java.io.IOException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl

@Composable
fun PlayerScreen(playback: Playback, model: LibraryModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var error by remember(playback) { mutableStateOf<String?>(null) }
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
                .build()
                .apply {
                    setMediaItem(MediaItem.fromUri(playback.url))
                    seekTo(playback.item.userData.positionTicks / 10_000)
                    prepare()
                    playWhenReady = true
                }
        }
    val close = { model.closePlayer(player.currentPosition.coerceAtLeast(0)) }
    BackHandler(onBack = close)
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
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying && !started) {
                        started = true
                        model.report(
                            playback,
                            player.currentPosition.coerceAtLeast(0),
                            false,
                            "Playing",
                        )
                    } else if (started)
                        model.report(
                            playback,
                            player.currentPosition.coerceAtLeast(0),
                            !isPlaying,
                            "Playing/Progress",
                        )
                }

                override fun onPlayerError(exception: PlaybackException) {
                    error =
                        "Playback stopped (${exception.errorCodeName}). Try again or choose a compatible stream. Your position is preserved."
                }
            }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
                if (started)
                    model.report(
                        playback,
                        player.currentPosition.coerceAtLeast(0),
                        true,
                        "Playing/Progress",
                    )
            }
        }
        player.addListener(listener)
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            player.removeListener(listener)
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
                    keepScreenOn = true
                    useController = true
                    setShowSubtitleButton(true)
                    requestFocus()
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { it.player = player },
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
                        }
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
                            model.play(item, compatible = true)
                        }
                    ) {
                        Text("Try compatible stream")
                    }
                    Button(onClick = close) { Text("Back to title") }
                }
            }
    }
}
