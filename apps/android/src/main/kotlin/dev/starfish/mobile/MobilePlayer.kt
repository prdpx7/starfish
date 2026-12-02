@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import dev.starfish.core.LibraryModel
import dev.starfish.core.LibraryState
import dev.starfish.platform.AndroidClientApplication
import dev.starfish.platform.AndroidPlaybackSession
import kotlinx.coroutines.delay

@Composable
internal fun MobilePlayer(state: LibraryState, model: LibraryModel) {
    val playback = state.playback ?: return
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var error by remember(playback) { mutableStateOf<String?>(null) }
    var subtitleFailed by remember(playback) { mutableStateOf(false) }
    var playing by remember(playback) { mutableStateOf(false) }
    var controlsVisible by remember(playback) { mutableStateOf(true) }
    var cancelled by remember(playback) { mutableStateOf(false) }
    var attempted by remember(playback) { mutableStateOf(false) }
    var countdown by remember(playback) { mutableStateOf<Int?>(null) }
    val binding = remember(playback) {
        AndroidPlaybackSession(context, playback, model,
            (context.applicationContext as AndroidClientApplication).transport, scope,
            onError = { error = it }, onSubtitleFallback = { subtitleFailed = true })
    }
    val player = binding.player
    val close = { model.closePlayer(player.currentPosition.coerceAtLeast(0)) }
    BackHandler { close() }
    DisposableEffect(binding, owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        val listener = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        owner.lifecycle.addObserver(observer)
        player.addListener(listener)
        binding.prepare(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose { owner.lifecycle.removeObserver(observer); player.removeListener(listener); binding.close() }
    }
    LaunchedEffect(playback, state.playbackEnded, state.autoplay, state.nextEpisode?.continuation, cancelled, attempted, owner) {
        if (!state.playbackEnded || !state.autoplay || state.nextEpisode?.continuation?.canAutoplay != true || cancelled || attempted) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                for (second in 5 downTo 1) { countdown = second; delay(1_000) }
                attempted = true
                model.playNextEpisode()
            } finally { countdown = null }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        if (error == null && !state.playbackEnded) {
            AndroidView(factory = { PlayerView(it).apply {
                this.player = player
                useController = true
                findViewById<androidx.media3.ui.DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.apply {
                    setPlayedColor(Brand.toArgb())
                    setBufferedColor(Color(0xFF4A4A4E).toArgb())
                    setUnplayedColor(Raised.toArgb())
                    setScrubberColor(Ink.toArgb())
                }
                setKeepContentOnPlayerReset(true)
                setShowSubtitleButton(true)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controlsVisible = it == android.view.View.VISIBLE })
            } }, update = {
                if (it.player !== player) {
                    it.setKeepContentOnPlayerReset(false)
                    it.player = player
                    it.setKeepContentOnPlayerReset(true)
                }
                it.keepScreenOn = playing
            }, onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
            if (controlsVisible || !playing) Column(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0xDD161616)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = close) { Text("Back to title") }
                Text(playback.item.playbackTitle, fontSize = 18.sp)
                Text(playback.method, fontSize = 12.sp, color = Secondary)
                val notice = if (subtitleFailed) "Subtitles could not be loaded. Video continues without them. Reopen playback to retry." else playback.subtitleNotice
                notice?.let { Text(it, color = Warning, fontSize = 13.sp) }
            }
        } else Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (error != null) {
                Text("Playback needs attention", fontSize = 24.sp)
                Text(error.orEmpty(), color = Error)
                Button(onClick = { error = null; player.prepare(); player.play() }) { Text("Retry") }
                OutlinedButton(onClick = {
                    model.retryPlayback(player.currentPosition.coerceAtLeast(0), compatible = true)
                }) { Text("Try compatible stream") }
            } else {
                Text("Finished · ${playback.item.playbackTitle}", fontSize = 24.sp)
                val next = state.nextEpisode
                when {
                    next?.loading == true -> Loading("Checking the next episode…")
                    next?.error != null -> Notice(next.error, model::refreshNextEpisode)
                    next?.continuation != null -> {
                        Text("Up next · ${next.continuation?.item?.name}")
                        countdown?.let { Text("Starting in $it seconds", color = Secondary) }
                        Button(onClick = { attempted = true; model.playNextEpisode() }, enabled = !state.busy) { Text("Play next episode") }
                        if (countdown != null) OutlinedButton(onClick = { cancelled = true }) { Text("Cancel autoplay") }
                    }
                    playback.item.type == "Episode" -> Text("No next episode is available in your library.", color = Secondary)
                }
                Notice(state.error)
            }
            OutlinedButton(onClick = close) { Text("Back to title") }
        }
    }
}
