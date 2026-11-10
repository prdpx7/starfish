@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.finesse.tv

import android.app.Dialog
import android.view.KeyEvent as AndroidKey
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Border
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import java.util.Locale

internal const val SEEK_STEP_MS = 10_000L

/** Video is a non-focusable native surface; Compose owns all remote focus and transport input. */
@Composable
internal fun PlayerTransport(
    player: Player,
    title: String,
    method: String,
    notice: String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val gutter = (configuration.screenWidthDp * 0.05f).dp
    val compact = configuration.screenHeightDp < 400
    var visible by remember(player) { mutableStateOf(true) }
    var interaction by remember(player) { mutableIntStateOf(0) }
    var revealingKey by remember(player) { mutableStateOf<Int?>(null) }
    var timelineFocused by remember(player) { mutableStateOf(false) }
    var dialog by remember(player) { mutableStateOf<Dialog?>(null) }
    var snapshot by remember(player) { mutableStateOf(player.transportSnapshot()) }
    val rootFocus = remember(player) { FocusRequester() }
    val playFocus = remember(player) { FocusRequester() }
    val seekFocus = remember(player) { FocusRequester() }
    val audioFocus = remember(player) { FocusRequester() }
    val textFocus = remember(player) { FocusRequester() }

    fun toggle() {
        if (player.playWhenReady) player.pause() else player.play()
    }
    fun seek(position: Long) {
        if (snapshot.canSeek) {
            player.seekTo(position.coerceIn(0, snapshot.duration))
            snapshot = player.transportSnapshot()
        }
    }
    fun tracks(type: Int, focus: FocusRequester) {
        val picker = TrackSelectionDialogBuilder(context, if (type == C.TRACK_TYPE_TEXT) "Subtitles" else "Audio", player, type)
            .setTheme(R.style.Theme_Finesse_TrackDialog)
            .setIsDisabled(player.trackSelectionParameters.disabledTrackTypes.contains(type))
            .setShowDisableOption(type == C.TRACK_TYPE_TEXT)
            .build()
        dialog = picker
        picker.setOnDismissListener {
            dialog = null
            interaction++
            runCatching { focus.requestFocus() }
        }
        picker.setOnShowListener {
            val selection = picker.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_track_selection_view) ?: return@setOnShowListener
            val choices = (0 until selection.childCount).map { selection.getChildAt(it) }
                .filterIsInstance<android.widget.CheckedTextView>().filter { it.visibility == android.view.View.VISIBLE && it.isEnabled }
            val textColors = context.getColorStateList(R.color.player_track_text)
            for (choice in choices) {
                choice.background = context.getDrawable(R.drawable.player_track_focus)
                choice.setTextColor(textColors)
                choice.checkMarkTintList = textColors
            }
            (choices.firstOrNull { it.isChecked } ?: choices.firstOrNull())?.requestFocus()
        }
        picker.show()
    }

    BackHandler {
        if (visible) visible = false else onClose()
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                snapshot = player.transportSnapshot()
                if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                    events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) visible = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); dialog?.dismiss() }
    }
    LaunchedEffect(player, visible) {
        withFrameNanos {}
        if (visible) playFocus.requestFocus() else rootFocus.requestFocus()
    }
    LaunchedEffect(visible, interaction, snapshot.isPlaying, timelineFocused, dialog) {
        if (visible && snapshot.isPlaying && !timelineFocused && dialog == null) {
            delay(5_000)
            visible = false
        }
    }
    LaunchedEffect(player, visible) {
        while (visible) {
            snapshot = player.transportSnapshot()
            delay(250)
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                if (code == AndroidKey.KEYCODE_BACK) {
                    if (event.type == KeyEventType.KeyUp) {
                        if (visible) visible = false else onClose()
                    }
                    return@onPreviewKeyEvent true
                }
                if (revealingKey == code) {
                    if (event.type == KeyEventType.KeyUp) revealingKey = null
                    return@onPreviewKeyEvent true
                }
                if (event.type == KeyEventType.KeyDown) interaction++
                val mediaKey = code in setOf(AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKey.KEYCODE_MEDIA_PLAY,
                    AndroidKey.KEYCODE_MEDIA_PAUSE, AndroidKey.KEYCODE_MEDIA_FAST_FORWARD, AndroidKey.KEYCODE_MEDIA_REWIND)
                if (mediaKey) {
                    if (event.type == KeyEventType.KeyDown) {
                        visible = true
                        when (code) {
                            AndroidKey.KEYCODE_MEDIA_FAST_FORWARD -> seek(player.currentPosition + SEEK_STEP_MS)
                            AndroidKey.KEYCODE_MEDIA_REWIND -> seek(player.currentPosition - SEEK_STEP_MS)
                            AndroidKey.KEYCODE_MEDIA_PLAY -> player.play()
                            AndroidKey.KEYCODE_MEDIA_PAUSE -> player.pause()
                            else -> if (event.nativeKeyEvent.repeatCount == 0) toggle()
                        }
                    }
                    true
                } else if (!visible && code in setOf(AndroidKey.KEYCODE_DPAD_CENTER, AndroidKey.KEYCODE_ENTER,
                        AndroidKey.KEYCODE_NUMPAD_ENTER, AndroidKey.KEYCODE_DPAD_UP, AndroidKey.KEYCODE_DPAD_DOWN,
                        AndroidKey.KEYCODE_DPAD_LEFT, AndroidKey.KEYCODE_DPAD_RIGHT)) {
                    // Consume BOTH halves of the reveal press; its key-up must not activate Pause.
                    if (event.type == KeyEventType.KeyDown) { revealingKey = code; visible = true }
                    true
                } else false
            }
            .focusRequester(rootFocus).focusable(),
    ) {
        AndroidView(
            factory = { PlayerView(it).apply {
                useController = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                this.player = player
            } },
            update = { it.player = player; it.keepScreenOn = snapshot.isPlaying },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (visible) {
            Column(
                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color(0xED141414), Color(0xD9141414))))
                    .padding(horizontal = gutter, vertical = if (compact) 16.dp else 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, fontSize = 24.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("$method · ${snapshot.status}", fontSize = 16.sp, color = Color(0xFFB8B8B8))
                notice?.let { Text(it, fontSize = 14.sp, color = Color(0xFFE6B67C), maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
            Column(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color(0xE6141414), Color(0xFA141414), Color(0xFF141414))))
                    .padding(horizontal = gutter, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(playbackTime(snapshot.position), fontSize = 16.sp)
                    Text(if (snapshot.duration > 0) playbackTime(snapshot.duration) else "Duration unavailable", fontSize = 16.sp)
                }
                SeekTimeline(snapshot.position, snapshot.duration, snapshot.canSeek,
                    onSeek = ::seek, onToggle = ::toggle, onFocus = { timelineFocused = it },
                    modifier = Modifier.focusRequester(seekFocus).focusProperties { down = playFocus })
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TransportButton("−10 sec", { seek(player.currentPosition - SEEK_STEP_MS) }, enabled = snapshot.canSeek)
                    TransportButton(if (snapshot.playWhenReady) "Pause" else "Resume", ::toggle, primary = true,
                        modifier = Modifier.focusRequester(playFocus).focusProperties { if (snapshot.canSeek) up = seekFocus })
                    TransportButton("+10 sec", { seek(player.currentPosition + SEEK_STEP_MS) }, enabled = snapshot.canSeek)
                    TransportButton("Audio", { tracks(C.TRACK_TYPE_AUDIO, audioFocus) }, enabled = snapshot.hasAudio,
                        modifier = Modifier.focusRequester(audioFocus))
                    TransportButton("Subtitles", { tracks(C.TRACK_TYPE_TEXT, textFocus) }, enabled = snapshot.hasText,
                        modifier = Modifier.focusRequester(textFocus))
                    TransportButton("Exit", onClose)
                }
                Text(if (!snapshot.canSeek) "This stream does not currently support seeking."
                    else if (timelineFocused) "Left / Right: seek 10 sec · OK: pause or resume"
                    else "Up: seek bar · OK: select · Back: hide controls, then exit",
                    color = Color(0xFFB8B8B8), fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun TransportButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false) {
    Button(onClick, modifier = modifier, enabled = enabled,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(6.dp)),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (primary) Color(0xFFF1F1EF) else Color(0xFF242424),
            contentColor = if (primary) Color(0xFF151515) else Color(0xFFF5F5F1),
            focusedContainerColor = Color(0xFFF1F1EF), focusedContentColor = Color(0xFF151515),
            disabledContainerColor = Color(0xFF242424), disabledContentColor = Color(0xFF999999)),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFFF5F5F1)), inset = 4.dp)),
    ) { Text(label, fontSize = 16.sp) }
}

@Composable
private fun SeekTimeline(position: Long, duration: Long, enabled: Boolean, onSeek: (Long) -> Unit,
    onToggle: () -> Unit, onFocus: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(modifier.fillMaxWidth().height(32.dp)
        .border(if (focused) 2.dp else 0.dp, if (focused) Color(0xFFF5F5F1) else Color.Transparent, RoundedCornerShape(4.dp))
        .semantics {
            contentDescription = "Seek playback"
            stateDescription = "${playbackTime(position)} of ${playbackTime(duration)}"
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            if (enabled) setProgress { onSeek((it.coerceIn(0f, 1f) * duration).toLong()); true }
            else disabled()
        }
        .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
        .onPreviewKeyEvent { event ->
            when (event.nativeKeyEvent.keyCode) {
                AndroidKey.KEYCODE_DPAD_LEFT, AndroidKey.KEYCODE_DPAD_RIGHT -> {
                    if (event.type == KeyEventType.KeyDown && enabled)
                        onSeek(position + if (event.nativeKeyEvent.keyCode == AndroidKey.KEYCODE_DPAD_LEFT) -SEEK_STEP_MS else SEEK_STEP_MS)
                    true
                }
                AndroidKey.KEYCODE_DPAD_CENTER, AndroidKey.KEYCODE_ENTER, AndroidKey.KEYCODE_NUMPAD_ENTER -> {
                    if (event.type == KeyEventType.KeyUp) onToggle()
                    true
                }
                else -> false
            }
        }.focusable(enabled), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().height(16.dp).padding(horizontal = 8.dp)) {
            val y = size.height / 2
            drawLine(Color(0xFF666666), Offset(0f, y), Offset(size.width, y), 3.dp.toPx())
            drawLine(Color(0xFFE33342), Offset(0f, y), Offset(size.width * fraction, y), 3.dp.toPx())
            drawCircle(Color(0xFFF5F5F1), if (focused) 6.dp.toPx() else 4.dp.toPx(), Offset(size.width * fraction, y))
        }
    }
}

private data class TransportSnapshot(val position: Long, val duration: Long, val isPlaying: Boolean,
    val playWhenReady: Boolean, val status: String, val canSeek: Boolean, val hasAudio: Boolean, val hasText: Boolean)

private fun Player.transportSnapshot(): TransportSnapshot {
    val length = duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0
    return TransportSnapshot(currentPosition.coerceAtLeast(0), length, isPlaying, playWhenReady,
        when (playbackState) {
            Player.STATE_BUFFERING -> "Buffering…"
            Player.STATE_IDLE -> "Loading…"
            Player.STATE_ENDED -> "Finished"
            else -> if (!playWhenReady) "Paused" else if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) "Playback interrupted" else "Playing"
        }, length > 0 && isCurrentMediaItemSeekable && isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
        currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSupported },
        currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSupported })
}

internal fun playbackTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
