@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import android.view.KeyEvent as AndroidKey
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
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.media3.common.Tracks
import dev.starfish.core.AudioChoice
import dev.starfish.core.Chapter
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

private const val TextSizeOption = "Text size"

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
    /** The film's frame rate from the server, used when the file itself declares none. */
    frameRate: Float = 0f,
) {
    val configuration = LocalConfiguration.current
    val gutter = (configuration.screenWidthDp * 0.05f).dp
    val compact = configuration.screenHeightDp < 400
    var visible by remember(player) { mutableStateOf(true) }
    var interaction by remember(player) { mutableIntStateOf(0) }
    var revealingKey by remember(player) { mutableStateOf<Int?>(null) }
    var panel by remember(player) { mutableStateOf<Panel?>(null) }
    var opener by remember(player) { mutableStateOf<FocusRequester?>(null) }
    var snapshot by remember(player) { mutableStateOf(player.transportSnapshot()) }
    val context = LocalContext.current
    var subtitleSize by remember { mutableStateOf(SubtitleSize.read(context)) }
    val rootFocus = remember(player) { FocusRequester() }
    val playFocus = remember(player) { FocusRequester() }
    val seekFocus = remember(player) { FocusRequester() }
    val audioFocus = remember(player) { FocusRequester() }
    val textFocus = remember(player) { FocusRequester() }
    val moreFocus = remember(player) { FocusRequester() }

    val serverAudio = audioChoices.takeIf { it.size > 1 }
    val audioName = audioChoices.firstOrNull { it.index == audioIndex }?.shortName()
        ?: snapshot.audio?.languageName() ?: snapshot.audio?.viewerTrackName("Audio") ?: "Audio"
    val textName = if (snapshot.textDisabled) "Off" else snapshot.text?.languageName() ?: snapshot.text?.viewerTrackName("On")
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
        // Jellyfin also delivers a file's own text subtitles as separate, properly labelled tracks, so the
        // player would list each one twice. Keep Jellyfin's copy; keep picture subtitles, which it does not send.
        val delivered = type == C.TRACK_TYPE_TEXT && player.currentTracks.groups.any { group ->
            group.type == type && (0 until group.length).any { group.getTrackFormat(it).isJellyfinSubtitle() }
        }
        val rows = mutableListOf<Triple<Tracks.Group, Int, Format>>()
        for (group in player.currentTracks.groups) {
            if (group.type != type) continue
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val format = group.getTrackFormat(index)
                if (delivered && !format.isJellyfinSubtitle() && !format.isPictureSubtitle()) continue
                rows += Triple(group, index, format)
            }
        }
        // Many files carry tracks with no language or title; number them so each row is distinct.
        val names = rows.mapIndexed { number, (_, _, format) -> format.languageName() ?: format.viewerTrackName(
            "${if (type == C.TRACK_TYPE_TEXT) "Subtitle" else "Audio"} track ${number + 1}") }
        val details = rows.map { (_, _, format) -> format.trackDetail() }
        for ((row, track) in rows.withIndex()) {
            val (group, index, format) = track
            // Same name and detail twice (an external file and the built-in track): add what tells them apart.
            val twin = rows.indices.any { it != row && names[it] == names[row] && details[it] == details[row] }
            val detail = if (twin) listOfNotNull(details[row], format.sourceHint()).joinToString(" · ").ifBlank { null } else details[row]
            run {
                add(PanelOption(names[row], detail,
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
        }) + localTracks(C.TRACK_TYPE_TEXT) +
            // Steps through the sizes in place, so the viewer sees each one on the picture behind the panel.
            PanelOption(TextSizeOption, subtitleSize.label, false) { subtitleSize = subtitleSize.next.also { SubtitleSize.save(context, it) } }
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
            panel == Panel.Subtitles && option.label == TextSizeOption -> { option.apply(); interaction++ }
            else -> { option.apply(); close() }
        }
    }

    BackHandler {
        if (panel != null) close() else if (visible) visible = false else onClose()
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                // The player reports an event each time it starts or stops loading, about every second. With the
                // controls hidden nothing shows the position, so keep the old one: an unchanged snapshot draws
                // nothing over the film. The timer below refreshes it the moment the controls appear.
                val next = player.transportSnapshot()
                snapshot = if (visible) next else next.copy(position = snapshot.position)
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
    // Every key press bumps `interaction`, which restarts this timer, so scrubbing keeps the controls up
    // and they leave the picture five seconds after the last press, wherever focus is.
    LaunchedEffect(visible, interaction, snapshot.isPlaying, panel) {
        if (visible && snapshot.isPlaying && panel == null) {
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
            factory = { PictureView(it).apply {
                // Streaming-service captions: white medium-weight sans text with a soft shadow and no box,
                // whatever the TV's caption setting (many TVs default to white on black boxes that cover the
                // picture). Colours, boxes and sizes from the file are dropped for the same reason.
                subtitles.setStyle(CaptionStyleCompat(android.graphics.Color.WHITE,
                    android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, android.graphics.Color.argb(0xCC, 0, 0, 0),
                    android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)))
                subtitles.setApplyEmbeddedStyles(false)
                subtitles.setApplyEmbeddedFontSizes(false)
                this.player = player
            } },
            update = {
                it.declaredFrameRate = frameRate
                it.player = player
                it.keepScreenOn = snapshot.isPlaying
                // Captions stay on while the controls are open, so a newly chosen track shows straight away;
                // they move up above the control strip and return when it hides.
                it.subtitles.setBottomPaddingFraction(if (visible) .30f else .08f)
                it.subtitles.setFractionalTextSize(subtitleSize.fraction)
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (snapshot.buffering) BufferingRing(Modifier.align(Alignment.Center))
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
                    // The spinner already shows loading and the play/pause chip shows paused; only say what
                    // the controls can't.
                    if (snapshot.status in setOf("Finished", "Playback interrupted"))
                        Text(snapshot.status, fontSize = 15.sp, color = Color(0xFFD1D1D6))
                }
                SeekTimeline(snapshot.position, snapshot.duration, snapshot.canSeek,
                    onSeek = ::seek, onToggle = ::toggle,
                    modifier = Modifier.focusRequester(seekFocus).focusProperties { down = playFocus })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlayerChip(if (snapshot.playWhenReady) R.drawable.ic_player_pause else R.drawable.ic_player_play, null, ::toggle,
                        Modifier.focusRequester(playFocus).focusProperties { up = if (snapshot.canSeek) seekFocus else FocusRequester.Default }
                            .semantics { contentDescription = if (snapshot.playWhenReady) "Pause" else "Resume" })
                    Text(when {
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
                // While the movie loads its length is unknown and seeking simply waits; that needs no words.
                // A loaded stream that still can't seek is a real limit, so say it.
                if (!snapshot.canSeek && snapshot.duration > 0)
                    Text("This stream does not support seeking.", color = Color(0xFFD1D1D6), fontSize = 13.sp)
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
    onToggle: () -> Unit, modifier: Modifier = Modifier) {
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
        .onFocusChanged { focused = it.isFocused }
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
    val audio: Format?, val text: Format?, val textDisabled: Boolean) {
    /** Waiting for data while meant to be playing: the only time the picture shows a spinner. */
    val buffering get() = status == "Buffering…" && playWhenReady
}

/** A turning ring, drawn once; each frame only rotates its layer. */
@Composable
private fun BufferingRing(modifier: Modifier) {
    val turn = androidx.compose.animation.core.rememberInfiniteTransition(label = "buffering").animateFloat(0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900,
            easing = androidx.compose.animation.core.LinearEasing)), label = "turn")
    androidx.compose.foundation.Canvas(modifier.size(44.dp).graphicsLayer { rotationZ = turn.value }) {
        drawArc(Color.White.copy(alpha = .9f), 0f, 270f, false,
            style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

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
    // Picture-based subtitles (Blu-ray PGS, DVD) can't be restyled; say so, as they look different from text.
    if (isPictureSubtitle()) "Image" else null,
    if (selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null,
    if (roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0) "SDH" else null,
).joinToString(" · ").ifBlank { null }

/** Subtitles Jellyfin delivers next to the video (see PlaybackMediaItem), as opposed to tracks inside the file. */
private fun Format.isJellyfinSubtitle() = id?.contains("jellyfin-subtitle:") == true

/** Media3 1.8 parses subtitles while extracting, so the original format is kept in [Format.codecs]. */
private fun Format.isPictureSubtitle() = listOfNotNull(sampleMimeType, codecs).any {
    it in setOf(androidx.media3.common.MimeTypes.APPLICATION_PGS, androidx.media3.common.MimeTypes.APPLICATION_VOBSUB,
        androidx.media3.common.MimeTypes.APPLICATION_DVBSUBS)
}

/** Tells otherwise identical subtitle rows apart: a separate subtitle file versus the video's own track. */
private fun Format.sourceHint(): String? = when {
    !isJellyfinSubtitle() -> null
    label?.contains("External", ignoreCase = true) == true -> "Separate file"
    else -> "Built in"
}

private fun Format.viewerTrackName(unnamed: String): String {
    val languageName = language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()) }
    val channels = when (channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null }
    return listOfNotNull(languageName, channels).joinToString(" · ").ifBlank { label?.takeIf(String::isNotBlank) ?: unnamed }
}

internal fun playbackTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
