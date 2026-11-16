@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.elanor.tv

import android.text.TextUtils
import android.app.Dialog
import android.app.AlertDialog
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
import dev.elanor.core.Chapter
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.TrackSelectionDialogBuilder
import androidx.tv.material3.Text
import androidx.tv.material3.Icon
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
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
    chapters: List<Chapter> = emptyList(),
    diagnosticText: (() -> String)? = null,
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val configuration = LocalConfiguration.current
    val gutter = (configuration.screenWidthDp * 0.05f).dp
    val compact = configuration.screenHeightDp < 400
    var visible by remember(player) { mutableStateOf(true) }
    var interaction by remember(player) { mutableIntStateOf(0) }
    var revealingKey by remember(player) { mutableStateOf<Int?>(null) }
    var timelineFocused by remember(player) { mutableStateOf(false) }
    var dialog by remember(player) { mutableStateOf<Dialog?>(null) }
    var restoreFocus by remember(player) { mutableStateOf<FocusRequester?>(null) }
    var snapshot by remember(player) { mutableStateOf(player.transportSnapshot()) }
    val rootFocus = remember(player) { FocusRequester() }
    val playFocus = remember(player) { FocusRequester() }
    val seekFocus = remember(player) { FocusRequester() }
    val audioFocus = remember(player) { FocusRequester() }
    val textFocus = remember(player) { FocusRequester() }
    val backFocus = remember(player) { FocusRequester() }
    val detailsFocus = remember(player) { FocusRequester() }

    // Click handlers may outlive a recomposition; never retain the initial empty track/chapter data.
    val audioName by rememberUpdatedState(remember(snapshot.audio) { snapshot.audio?.viewerTrackName() ?: "Unavailable" })
    val textName by rememberUpdatedState(remember(snapshot.text, snapshot.hasText, snapshot.textDisabled) {
        if (snapshot.textDisabled) "Off" else snapshot.text?.viewerTrackName() ?: if (snapshot.hasText) "Auto" else "Unavailable"
    })
    val scenes = remember(chapters, snapshot.duration, snapshot.canSeek) {
        if (!snapshot.canSeek) emptyList() else chapters.take(200).filter { it.startTicks >= 0 && it.startTicks / 10_000 < snapshot.duration }
            .distinctBy { it.startTicks }.sortedBy { it.startTicks }
    }
    val sceneList by rememberUpdatedState(scenes)
    val readDiagnostics by rememberUpdatedState(diagnosticText)
    fun show(picker: Dialog, opener: FocusRequester = detailsFocus) {
        val previous = dialog
        dialog = picker
        previous?.dismiss()
        picker.setOnDismissListener {
            if (dialog === picker) {
                dialog = null
                interaction++
                restoreFocus = opener
            }
        }
        picker.show()
        if (picker is AlertDialog) picker.listView?.apply {
            selector = context.getDrawable(R.drawable.player_track_focus)
            requestFocus()
            setSelection(0)
        }
    }
    fun measurements() {
        val density = context.resources.displayMetrics.density
        val text = android.widget.TextView(context).apply {
            this.text = readDiagnostics?.invoke().orEmpty()
            textSize = 16f
            setTextColor(android.graphics.Color.rgb(245, 245, 241))
            setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), (16 * density).toInt())
        }
        val scroll = android.widget.ScrollView(context).apply { addView(text); isFocusable = true }
        // Own the three regions instead of nesting a scroll view in AlertDialog's weighted panels.
        // Header and close action must remain stationary and fully visible while metrics scroll.
        val picker = Dialog(context, R.style.Theme_Elanor_TrackDialog).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        }
        val body = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(0, (12 * density).toInt(), 0, (12 * density).toInt())
            setBackgroundColor(android.graphics.Color.rgb(36, 36, 36))
            addView(android.widget.TextView(context).apply {
                this.text = "Playback measurements"
                textSize = 22f
                setTextColor(android.graphics.Color.rgb(245, 245, 241))
                setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), (16 * density).toInt())
            })
            addView(scroll, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                (configuration.screenHeightDp * .42f * density).toInt()))
            addView(android.widget.Button(picker.context).apply {
                setText(android.R.string.ok)
                isAllCaps = false
                setPadding(0, 0, 0, 0)
                background = android.graphics.drawable.StateListDrawable().apply {
                    fun pill(color: Int) = android.graphics.drawable.GradientDrawable().apply {
                        setColor(color); cornerRadius = 26 * density
                    }
                    addState(intArrayOf(android.R.attr.state_focused), pill(android.graphics.Color.rgb(232, 233, 235)))
                    addState(intArrayOf(), pill(android.graphics.Color.rgb(57, 57, 57)))
                }
                setTextColor(android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(android.graphics.Color.rgb(22, 22, 22), android.graphics.Color.rgb(245, 245, 241))))
                setOnClickListener { picker.dismiss() }
            }, android.widget.LinearLayout.LayoutParams((96 * density).toInt(), (52 * density).toInt()).apply {
                leftMargin = (24 * density).toInt()
                topMargin = (8 * density).toInt()
            })
        }
        picker.setContentView(body)
        show(picker)
        picker.window?.setLayout((configuration.screenWidthDp * .72f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        scroll.requestFocus()
    }
    fun details() {
        val builder = AlertDialog.Builder(context, R.style.Theme_Elanor_TrackDialog)
            .setTitle("Playback details")
            .setMessage(listOfNotNull("$method · ${snapshot.status}", "Audio: $audioName\nSubtitles: $textName", notice).joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null)
        if (readDiagnostics != null) builder.setNeutralButton("Measurements") { _, _ -> measurements() }
        val picker = builder.create()
        show(picker)
        picker.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus()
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
    fun options(title: String, labels: List<String>, select: (Int) -> Unit): AlertDialog {
        val adapter = object : android.widget.ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: android.view.View?, parent: ViewGroup): android.view.View =
                (super.getView(position, convertView, parent) as android.widget.TextView).apply {
                    setTextColor(context.getColorStateList(R.color.player_list_text))
                    val gutter = (24 * resources.displayMetrics.density).toInt()
                    setPadding(gutter, paddingTop, gutter, paddingBottom)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
        }
        return AlertDialog.Builder(context, R.style.Theme_Elanor_TrackDialog).setTitle(title)
            .setAdapter(adapter) { _, index -> select(index) }.create()
    }
    fun more() {
        val choices = sceneList
        if (choices.isEmpty()) { details(); return }
        show(options("Playback options", listOf("Chapters", "Playback details")) { option ->
            if (option == 1) details()
            else show(options("Chapters", choices.mapIndexed { index, chapter ->
                "${playbackTime(chapter.startTicks / 10_000)} · ${chapter.name.ifBlank { "Chapter ${index + 1}" }}"
            }) { index -> seek(choices[index].startTicks / 10_000) })
        })
    }
    fun tracks(type: Int, focus: FocusRequester) {
        val picker = TrackSelectionDialogBuilder(context, if (type == C.TRACK_TYPE_TEXT) "Subtitles" else "Audio", player, type)
            .setTheme(R.style.Theme_Elanor_TrackDialog)
            .setIsDisabled(player.trackSelectionParameters.disabledTrackTypes.contains(type))
            .setShowDisableOption(type == C.TRACK_TYPE_TEXT)
            .build()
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
        show(picker, focus)
    }

    LaunchedEffect(restoreFocus, dialog) {
        val target = restoreFocus ?: return@LaunchedEffect
        if (dialog != null) return@LaunchedEffect
        // Native dialogs dismiss before the underlying window necessarily regains input focus.
        hostView.awaitInputFocus()
        target.requestFocus()
        restoreFocus = null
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
        onDispose { player.removeListener(listener); val current = dialog; dialog = null; current?.dismiss() }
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
                // Keep caption geometry stable. Transport overlays temporarily cover this region;
                // hide the view rather than moving dialogue into the middle or disabling its track.
                it.subtitleView?.setBottomPaddingFraction(.08f)
                it.subtitleView?.visibility = if (visible) android.view.View.INVISIBLE else android.view.View.VISIBLE
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (visible) {
            Row(
                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(0f to Color(0xD9000000), .72f to Color(0x99000000), 1f to Color.Transparent))
                    .padding(horizontal = gutter, vertical = if (compact) 20.dp else 28.dp)
                    .padding(bottom = 20.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                        lineHeight = 28.sp, overflow = TextOverflow.Ellipsis)
                    Text(snapshot.status, fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xFFDDDDDD))
                    Text("Audio: $audioName · Subtitles: $textName", fontSize = 13.sp, lineHeight = 18.sp,
                        color = Color(0xFFDDDDDD), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TransportButton("Back to title", R.drawable.ic_player_back, onClose,
                    modifier = Modifier.focusRequester(backFocus).focusProperties { down = playFocus }, horizontal = true)
            }
            Column(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(0f to Color.Transparent, .35f to Color(0x99000000), 1f to Color(0xF2000000)))
                    .padding(horizontal = gutter)
                    .padding(top = 24.dp, bottom = if (compact) 20.dp else 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (snapshot.duration > 0) "${playbackTime(snapshot.position)} / ${playbackTime(snapshot.duration)}"
                        else playbackTime(snapshot.position), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(if (snapshot.duration > 0) "${playbackTime((snapshot.duration - snapshot.position).coerceAtLeast(0))} remaining"
                        else "Duration unavailable", fontSize = 14.sp, color = Color(0xFFDDDDDD))
                }
                SeekTimeline(snapshot.position, snapshot.duration, snapshot.canSeek,
                    onSeek = ::seek, onToggle = ::toggle, onFocus = { timelineFocused = it },
                    modifier = Modifier.focusRequester(seekFocus).focusProperties { down = playFocus })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
                    TransportButton("Rewind", R.drawable.ic_player_rewind,
                        { seek(player.currentPosition - SEEK_STEP_MS) }, enabled = snapshot.canSeek,
                        modifier = Modifier.width(80.dp).semantics { contentDescription = "Rewind 10 seconds" })
                    TransportButton(if (snapshot.playWhenReady) "Pause" else "Resume",
                        if (snapshot.playWhenReady) R.drawable.ic_player_pause else R.drawable.ic_player_play,
                        ::toggle, primary = true,
                        modifier = Modifier.width(80.dp).focusRequester(playFocus)
                            .focusProperties { up = if (snapshot.canSeek) seekFocus else backFocus })
                    TransportButton("Forward", R.drawable.ic_player_forward,
                        { seek(player.currentPosition + SEEK_STEP_MS) }, enabled = snapshot.canSeek,
                        modifier = Modifier.width(80.dp).semantics { contentDescription = "Forward 10 seconds" })
                    Spacer(Modifier.weight(1f))
                    TransportButton("Audio", R.drawable.ic_player_audio, { tracks(C.TRACK_TYPE_AUDIO, audioFocus) },
                        enabled = snapshot.hasAudio, modifier = Modifier.width(80.dp).focusRequester(audioFocus))
                    TransportButton("Subtitles", R.drawable.ic_player_subtitles, { tracks(C.TRACK_TYPE_TEXT, textFocus) },
                        enabled = snapshot.hasText, modifier = Modifier.width(80.dp).focusRequester(textFocus))
                    TransportButton(if (sceneList.isEmpty()) "Details" else "More",
                        if (sceneList.isEmpty()) R.drawable.ic_player_info else R.drawable.ic_player_more, ::more,
                        modifier = Modifier.width(80.dp).focusRequester(detailsFocus)
                            .semantics { contentDescription = if (sceneList.isEmpty()) "Playback details" else "Playback options" })
                }
                if (!snapshot.canSeek) Text("This stream does not currently support seeking.",
                    color = Color(0xFFDDDDDD), fontSize = 14.sp)
                else if (timelineFocused) Text("Left / Right: seek 10 sec · OK: pause or resume",
                    color = Color(0xFFDDDDDD), fontSize = 14.sp)
                else if (!snapshot.hasText && notice != null) Text("Subtitles aren’t available for this video.",
                    color = Color(0xFFDDDDDD), fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun TransportButton(label: String, icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false, horizontal: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val ink = if (enabled) ElanorColors.Ink else Color(0xFF888888)
    val target = modifier.onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = interaction, indication = null, enabled = enabled,
            role = Role.Button, onClick = onClick)
    if (horizontal) {
        Row(target.clip(CircleShape).background(if (focused) ElanorColors.PrimaryFill else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val color = if (focused) ElanorColors.PrimaryText else ink
            Icon(painterResource(icon), null, tint = color, modifier = Modifier.size(20.dp))
            Text(label, color = color, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 1)
        }
    } else {
        // Identical icon wells and text metrics keep every label on one baseline.
        Column(target.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(48.dp)
                .border(if (focused) 2.dp else 0.dp, if (focused) ElanorColors.Ink else Color.Transparent, CircleShape)
                .padding(4.dp)
                .background(if (primary || focused) ElanorColors.PrimaryFill else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null,
                    tint = if (primary || focused) ElanorColors.PrimaryText else ink,
                    modifier = Modifier.size(24.dp))
            }
            Text(label, color = ink, fontSize = 14.sp, lineHeight = 20.sp,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, textAlign = TextAlign.Center)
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
            val thickness = if (focused) 5.dp.toPx() else 2.dp.toPx()
            drawLine(if (focused) Color(0xFFBBBBBB) else Color(0xFF666666), Offset(0f, y), Offset(size.width, y), thickness, StrokeCap.Round)
            drawLine(ElanorColors.WatchProgress, Offset(0f, y), Offset(size.width * fraction, y), thickness, StrokeCap.Round)
            if (focused) drawCircle(Color.White.copy(alpha = .22f), 11.dp.toPx(), Offset(size.width * fraction, y))
            drawCircle(ElanorColors.Ink, if (focused) 7.dp.toPx() else 4.dp.toPx(), Offset(size.width * fraction, y))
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

private suspend fun android.view.View.awaitInputFocus() {
    if (hasWindowFocus()) return
    suspendCancellableCoroutine<Unit> { continuation ->
        val observer = viewTreeObserver
        val listener = object : android.view.ViewTreeObserver.OnWindowFocusChangeListener {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) return
                if (observer.isAlive) observer.removeOnWindowFocusChangeListener(this)
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
        observer.addOnWindowFocusChangeListener(listener)
        continuation.invokeOnCancellation { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
        if (hasWindowFocus()) listener.onWindowFocusChanged(true)
    }
}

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
