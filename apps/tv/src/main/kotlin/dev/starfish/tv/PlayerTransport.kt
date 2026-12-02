@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import android.view.KeyEvent as AndroidKey
import android.view.ViewGroup
import android.view.accessibility.CaptioningManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Format
import dev.starfish.core.AudioChoice
import dev.starfish.core.Chapter
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.common.TrackSelectionOverride
import androidx.tv.material3.Text
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.delay
import java.util.Locale

internal const val SEEK_STEP_MS = 10_000L

private enum class Panel { Audio, Subtitles, More, Chapters, Details, Measurements }

private class PanelOption(val label: String, val detail: String?, val selected: Boolean, val apply: () -> Unit)

/**
 * Video is a non-focusable native surface; Compose owns all remote focus and transport input.
 * Nothing here may cover or dim the picture: controls are a thin strip at the bottom, and track,
 * chapter and info choices open in a small corner panel while playback continues.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun PlayerTransport(
    player: Player,
    title: String,
    method: String,
    notice: String?,
    onClose: () -> Unit,
    chapters: List<Chapter> = emptyList(),
    diagnosticText: (() -> String)? = null,
    audioChoices: List<AudioChoice> = emptyList(),
    audioIndex: Int? = null,
    onAudio: (Int) -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val gutter = (configuration.screenWidthDp * 0.05f).dp
    val compact = configuration.screenHeightDp < 400
    var visible by remember(player) { mutableStateOf(true) }
    var interaction by remember(player) { mutableIntStateOf(0) }
    var revealingKey by remember(player) { mutableStateOf<Int?>(null) }
    var timelineFocused by remember(player) { mutableStateOf(false) }
    var panel by remember(player) { mutableStateOf<Panel?>(null) }
    var opener by remember(player) { mutableStateOf<FocusRequester?>(null) }
    var snapshot by remember(player) { mutableStateOf(player.transportSnapshot()) }
    val rootFocus = remember(player) { FocusRequester() }
    val playFocus = remember(player) { FocusRequester() }
    val seekFocus = remember(player) { FocusRequester() }
    val audioFocus = remember(player) { FocusRequester() }
    val textFocus = remember(player) { FocusRequester() }
    val moreFocus = remember(player) { FocusRequester() }

    val serverAudio = audioChoices.takeIf { it.size > 1 }
    val audioName = audioChoices.firstOrNull { it.index == audioIndex }?.shortName()
        ?: snapshot.audio?.languageName() ?: snapshot.audio?.viewerTrackName() ?: "Audio"
    val textName = if (snapshot.textDisabled) "Off" else snapshot.text?.languageName() ?: snapshot.text?.viewerTrackName()
        ?: if (snapshot.hasText) "Auto" else "None"
    val scenes = remember(chapters, snapshot.duration, snapshot.canSeek) {
        if (!snapshot.canSeek) emptyList() else chapters.take(200).filter { it.startTicks >= 0 && it.startTicks / 10_000 < snapshot.duration }
            .distinctBy { it.startTicks }.sortedBy { it.startTicks }
    }

    fun toggle() {
        if (player.playWhenReady) player.pause() else player.play()
    }
    fun seek(position: Long) {
        if (snapshot.canSeek) {
            player.seekTo(position.coerceIn(0, snapshot.duration))
            snapshot = player.transportSnapshot()
        }
    }
    fun open(next: Panel, from: FocusRequester) { opener = from; panel = next; interaction++ }
    var returnFocus by remember(player) { mutableIntStateOf(0) }
    fun close() {
        panel = null
        interaction++
        returnFocus++
    }
    fun localTracks(type: Int): List<PanelOption> = buildList {
        val textOff = snapshot.textDisabled
        for (group in player.currentTracks.groups) {
            if (group.type != type) continue
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val format = group.getTrackFormat(index)
                add(PanelOption(format.languageName() ?: format.viewerTrackName(), format.trackDetail(),
                    group.isTrackSelected(index) && !(type == C.TRACK_TYPE_TEXT && textOff)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
                })
            }
        }
    }
    val options: List<PanelOption> = when (panel) {
        // The stream holds only the track the server chose; list the source's tracks and renegotiate.
        Panel.Audio -> serverAudio?.map { choice ->
            // Two tracks with the same language and layout fall back to the full title to stay distinguishable.
            val twin = serverAudio.count { it.shortName() == choice.shortName() && it.channels == choice.channels } > 1
            PanelOption(if (twin) choice.label else choice.shortName(), channelLayout(choice.channels),
                choice.index == audioIndex) { if (choice.index != audioIndex) onAudio(choice.index) }
        } ?: localTracks(C.TRACK_TYPE_AUDIO)
        Panel.Subtitles -> listOf(PanelOption("Off", null, snapshot.textDisabled || snapshot.text == null) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }) + localTracks(C.TRACK_TYPE_TEXT)
        Panel.More -> listOfNotNull(
            if (scenes.isNotEmpty()) PanelOption("Chapters", "${scenes.size}", false) { } else null,
            PanelOption("Playback info", null, false) { },
        )
        Panel.Chapters -> {
            val current = scenes.indexOfLast { it.startTicks / 10_000 <= snapshot.position }
            scenes.mapIndexed { index, chapter ->
                PanelOption(chapter.name.ifBlank { "Chapter ${index + 1}" }, playbackTime(chapter.startTicks / 10_000),
                    index == current) { seek(chapter.startTicks / 10_000) }
            }
        }
        Panel.Details -> if (diagnosticText != null) listOf(PanelOption("Measurements", null, false) { }) else emptyList()
        else -> emptyList()
    }
    fun choose(option: PanelOption) {
        when {
            panel == Panel.More && option.label == "Chapters" -> { panel = Panel.Chapters; interaction++ }
            panel == Panel.More -> { panel = Panel.Details; interaction++ }
            panel == Panel.Details -> { panel = Panel.Measurements; interaction++ }
            else -> { option.apply(); close() }
        }
    }

    BackHandler {
        if (panel != null) close() else if (visible) visible = false else onClose()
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
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player, visible) {
        withFrameNanos {}
        if (!visible) { panel = null; rootFocus.requestFocus() }
        // Like tvOS, the scrubber takes focus: Left/Right seek, OK pauses.
        else if (runCatching { (if (snapshot.canSeek) seekFocus else playFocus).requestFocus() }.isFailure) playFocus.requestFocus()
    }
    // Return to the control that opened the panel once the panel's own focus targets have left.
    LaunchedEffect(returnFocus) {
        if (returnFocus == 0) return@LaunchedEffect
        withFrameNanos {}
        opener?.let { target -> runCatching { target.requestFocus() } }
    }
    LaunchedEffect(visible, interaction, snapshot.isPlaying, timelineFocused, panel) {
        if (visible && snapshot.isPlaying && !timelineFocused && panel == null) {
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
                        if (panel != null) close() else if (visible) visible = false else onClose()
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
                if (it.getSystemService(CaptioningManager::class.java)?.isEnabled != true) {
                    subtitleView?.setStyle(CaptionStyleCompat(android.graphics.Color.WHITE,
                        android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT,
                        CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
                }
                this.player = player
            } },
            update = {
                it.player = player
                it.keepScreenOn = snapshot.isPlaying
                // Keep caption geometry stable. The control strip temporarily covers this region;
                // hide the view rather than moving dialogue into the middle or disabling its track.
                it.subtitleView?.setBottomPaddingFraction(.08f)
                it.subtitleView?.visibility = if (visible) android.view.View.INVISIBLE else android.view.View.VISIBLE
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (visible) {
            Column(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xB3000000)))
                    .padding(horizontal = gutter)
                    .padding(top = 56.dp, bottom = if (compact) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (snapshot.status != "Playing") Text(snapshot.status, fontSize = 15.sp, color = Color(0xFFD1D1D6))
                }
                SeekTimeline(snapshot.position, snapshot.duration, snapshot.canSeek,
                    onSeek = ::seek, onToggle = ::toggle, onFocus = { timelineFocused = it },
                    modifier = Modifier.focusRequester(seekFocus).focusProperties { down = playFocus })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlayerChip(if (snapshot.playWhenReady) R.drawable.ic_player_pause else R.drawable.ic_player_play, null, ::toggle,
                        Modifier.focusRequester(playFocus).focusProperties { up = if (snapshot.canSeek) seekFocus else FocusRequester.Default }
                            .semantics { contentDescription = if (snapshot.playWhenReady) "Pause" else "Resume" })
                    Text(when {
                        timelineFocused && snapshot.canSeek -> "${playbackTime(snapshot.position)}   ·   ◀ ▶ 10 sec   ·   OK to ${if (snapshot.playWhenReady) "pause" else "play"}"
                        snapshot.duration > 0 -> "${playbackTime(snapshot.position)}   ·   −${playbackTime((snapshot.duration - snapshot.position).coerceAtLeast(0))}"
                        else -> playbackTime(snapshot.position)
                    }, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color(0xFFE5E5EA), modifier = Modifier.padding(start = 6.dp))
                    Spacer(Modifier.weight(1f))
                    PlayerChip(R.drawable.ic_player_audio, audioName, { open(Panel.Audio, audioFocus) },
                        Modifier.focusRequester(audioFocus).semantics { contentDescription = "Audio: $audioName" },
                        enabled = snapshot.hasAudio, active = panel == Panel.Audio)
                    PlayerChip(R.drawable.ic_player_subtitles, textName, { open(Panel.Subtitles, textFocus) },
                        Modifier.focusRequester(textFocus).semantics { contentDescription = "Subtitles: $textName" },
                        enabled = snapshot.hasText, active = panel == Panel.Subtitles)
                    PlayerChip(R.drawable.ic_player_more, null, { open(Panel.More, moreFocus) },
                        Modifier.focusRequester(moreFocus).semantics { contentDescription = "More playback options" },
                        active = panel in setOf(Panel.More, Panel.Chapters, Panel.Details, Panel.Measurements))
                }
                if (!snapshot.canSeek) Text("This stream does not currently support seeking.", color = Color(0xFFD1D1D6), fontSize = 13.sp)
            }
            panel?.let { shown ->
                PlayerPanel(
                    title = when (shown) { Panel.Audio -> "Audio"; Panel.Subtitles -> "Subtitles"; Panel.More -> "Options"
                        Panel.Chapters -> "Chapters"; Panel.Details -> "Playback info"; Panel.Measurements -> "Measurements" },
                    options = options, onChoose = ::choose,
                    body = when (shown) {
                        Panel.Details -> listOfNotNull("$method · ${snapshot.status}", "Audio: $audioName", "Subtitles: $textName", notice).joinToString("\n")
                        Panel.Measurements -> diagnosticText?.invoke().orEmpty()
                        else -> null
                    },
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(end = gutter, bottom = if (compact) 92.dp else 108.dp)
                        .heightIn(max = (configuration.screenHeightDp * .62f).dp),
                    key = shown,
                )
            }
        }
    }
}

/** Small translucent capsule; turns white on focus like every other control. */
@Composable
private fun PlayerChip(icon: Int, label: String?, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, active: Boolean = false) {
    Surface(onClick = onClick, enabled = enabled, modifier = modifier.height(40.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (active) Color(0x52FFFFFF) else Color(0x2EFFFFFF),
            contentColor = StarfishColors.Ink, focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText,
            disabledContainerColor = Color(0x14FFFFFF), disabledContentColor = StarfishColors.Ink.copy(alpha = .4f))) {
        Row(Modifier.fillMaxHeight().padding(horizontal = if (label == null) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, modifier = Modifier.size(20.dp))
            if (label != null) Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
        }
    }
}

/** Corner panel over live video: no scrim, no confirm step. A choice applies at once; Back closes. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PlayerPanel(title: String, options: List<PanelOption>, onChoose: (PanelOption) -> Unit,
    body: String?, modifier: Modifier, key: Any) {
    val first = remember(key) { FocusRequester() }
    val bodyFocus = remember(key) { FocusRequester() }
    val start = options.indexOfFirst { it.selected }.coerceAtLeast(0)
    val list = androidx.compose.foundation.lazy.rememberLazyListState(start)
    LaunchedEffect(key) {
        withFrameNanos {}
        runCatching { if (options.isNotEmpty()) first.requestFocus() else bodyFocus.requestFocus() }
    }
    Column(modifier.width(300.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xB31C1C20))
        .focusProperties { exit = { FocusRequester.Cancel } }.focusGroup().padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title.uppercase(), fontSize = 12.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold,
            color = Color(0xFFAEAEB2), modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp))
        if (body != null) Text(body, fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xFFE5E5EA),
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                .focusRequester(bodyFocus).focusable().padding(horizontal = 12.dp, vertical = 4.dp))
        if (options.isEmpty() && body == null) Text("Nothing to choose here.", fontSize = 14.sp,
            color = Color(0xFFAEAEB2), modifier = Modifier.padding(12.dp).focusRequester(bodyFocus).focusable())
        androidx.compose.foundation.lazy.LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(options.size) { index ->
                val option = options[index]
                Surface(onClick = { onChoose(option) },
                    modifier = Modifier.fillMaxWidth().then(if (index == start) Modifier.focusRequester(first) else Modifier)
                        .semantics { selected = option.selected },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, contentColor = StarfishColors.Ink,
                        focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(16.dp)) {
                            if (option.selected) Icon(painterResource(R.drawable.ic_check), null, modifier = Modifier.fillMaxSize())
                        }
                        Text(option.label, fontSize = 16.sp, fontWeight = if (option.selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        option.detail?.let { Text(it, fontSize = 13.sp, maxLines = 1, color = LocalContentColor.current.copy(alpha = .6f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeekTimeline(position: Long, duration: Long, enabled: Boolean, onSeek: (Long) -> Unit,
    onToggle: () -> Unit, onFocus: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(modifier.fillMaxWidth().height(32.dp)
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
        Canvas(Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 8.dp)) {
            val y = size.height / 2
            val thickness = if (focused) 8.dp.toPx() else 5.dp.toPx()
            drawLine(Color.White.copy(alpha = if (focused) .36f else .28f), Offset(0f, y), Offset(size.width, y), thickness, StrokeCap.Round)
            drawLine(StarfishColors.WatchProgress, Offset(0f, y), Offset(size.width * fraction, y), thickness, StrokeCap.Round)
            if (focused) drawCircle(Color.White, 9.dp.toPx(), Offset(size.width * fraction, y))
        }
    }
}

private data class TransportSnapshot(val position: Long, val duration: Long, val isPlaying: Boolean,
    val playWhenReady: Boolean, val status: String, val canSeek: Boolean, val hasAudio: Boolean, val hasText: Boolean,
    val audio: Format?, val text: Format?, val textDisabled: Boolean)

private fun Player.transportSnapshot(): TransportSnapshot {
    val length = duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0
    fun selected(type: Int): Format? {
        for (group in currentTracks.groups) if (group.type == type)
            for (index in 0 until group.length) if (group.isTrackSelected(index)) return group.getTrackFormat(index)
        return null
    }
    return TransportSnapshot(currentPosition.coerceAtLeast(0), length, isPlaying, playWhenReady,
        when (playbackState) {
            Player.STATE_BUFFERING -> "Buffering…"
            Player.STATE_IDLE -> "Loading…"
            Player.STATE_ENDED -> "Finished"
            else -> if (!playWhenReady) "Paused" else if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) "Playback interrupted" else "Playing"
        }, length > 0 && isCurrentMediaItemSeekable && isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
        currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSupported },
        currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSupported },
        selected(C.TRACK_TYPE_AUDIO), selected(C.TRACK_TYPE_TEXT), trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
}

private fun Format.languageName(): String? = language?.takeIf { it.isNotBlank() && it != "und" }
    ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()) }?.takeIf { it.isNotBlank() }

private fun channelLayout(count: Int?) = when (count) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null }

private fun AudioChoice.shortName(): String = language?.let(::languageName) ?: label

private fun Format.trackDetail(): String? = listOfNotNull(
    channelLayout(channelCount),
    if (selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null,
    if (roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0) "SDH" else null,
).joinToString(" · ").ifBlank { null }

private fun Format.viewerTrackName(): String {
    val languageName = language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()) }
    val channels = when (channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null }
    return listOfNotNull(languageName, channels).joinToString(" · ").ifBlank { label?.takeIf(String::isNotBlank) ?: "Selected" }
}

internal fun playbackTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
