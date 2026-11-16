@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.elanor.tv

import dev.elanor.core.LibraryModel as CoreLibraryModel
import dev.elanor.platform.AndroidPlaybackSession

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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(state: LibraryState, model: CoreLibraryModel) {
    val playback = state.playback ?: return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var error by remember(playback) { mutableStateOf<String?>(null) }
    var subtitlesFailed by remember(playback) { mutableStateOf(false) }
    var autoplayCancelled by remember(playback) { mutableStateOf(false) }
    var autoplayAttempted by remember(playback) { mutableStateOf(false) }
    var countdown by remember(playback) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val binding = remember(playback) {
        AndroidPlaybackSession(context, playback, model,
            (context.applicationContext as ElanorApplication).transport, scope,
            onError = { error = it }, onSubtitleFallback = { subtitlesFailed = true })
    }
    val player = binding.player
    var chapters by remember(playback) { mutableStateOf(playback.item.chapters) }
    LaunchedEffect(playback) { chapters = model.playbackChapters(playback) }
    val retryFocus = remember(playback) { FocusRequester() }
    val close = { model.closePlayer(player.currentPosition.coerceAtLeast(0)) }
    BackHandler(enabled = error != null || state.playbackEnded) { close() }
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
        if (error != null) {
            withFrameNanos {}
            runCatching { retryFocus.requestFocus() }
        }
    }
    DisposableEffect(binding, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.lifecycle.addObserver(observer)
        binding.prepare(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            binding.close()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (error == null && !state.playbackEnded) {
            PlayerTransport(
                player = player,
                title = playback.item.playbackTitle,
                method = playback.method,
                notice = if (subtitlesFailed) "Subtitles could not be loaded. Video continues without them. Reopen playback to retry subtitles."
                    else playback.subtitleNotice,
                onClose = close,
                chapters = chapters,
                diagnosticText = { binding.diagnostics.snapshot().displayText() },
            )
        }
        if (state.playbackEnded)
            PlaybackEndPanel(
                title = playback.item.playbackTitle,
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
                modifier = Modifier.fillMaxSize().background(Color(0xF5161616)),
            )
        if (error != null)
            Column(
                Modifier.fillMaxWidth().background(Color(0xEF161616)).padding(40.dp),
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
                            model.retryPlayback(player.currentPosition.coerceAtLeast(0), compatible = true)
                        }
                    ) {
                        Text("Try compatible stream")
                    }
                    Button(onClick = close) { Text("Back to title") }
                }
            }
    }
}
