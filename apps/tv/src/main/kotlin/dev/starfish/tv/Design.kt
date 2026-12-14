package dev.starfish.tv

import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.starfish.core.MediaItem

/*
 * Focus language: nothing is outlined. A focused control turns solid white with dark text,
 * lifts slightly and casts a soft shadow; everything else stays translucent so artwork shows.
 */

/** Pill button. Navigation tabs are transparent until selected; other secondary actions are glass. */
@Composable
internal fun BrowseButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false, selected: Boolean = false, navigation: Boolean = false,
    icon: Int? = null, detail: String? = null, progress: Float? = null, tint: Color? = null, wide: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val press = remember { Press() }
    val lift = rememberLift(focused)
    val fill = when {
        !enabled -> Color(0x14FFFFFF)
        focused -> StarfishColors.Focus
        primary -> StarfishColors.PrimaryFill
        selected -> StarfishColors.GlassStrong
        navigation -> Color.Transparent
        else -> StarfishColors.Glass
    }
    val ink = when {
        !enabled -> StarfishColors.Ink.copy(alpha = .4f)
        focused || primary -> StarfishColors.PrimaryText
        navigation && !selected -> StarfishColors.Secondary
        else -> tint ?: StarfishColors.Ink
    }
    CompositionLocalProvider(LocalContentColor provides ink, LocalTextStyle provides MaterialTheme.typography.labelLarge) {
        Row(modifier.onFocusChanged { focused = it.isFocused }
            .pressable(press, enabled, onClick)
            .lifted(lift, if (navigation) 1.04f else 1.06f, PillShape)
            .background(fill)
            .defaultMinSize(minWidth = 58.dp, minHeight = 40.dp)
            .padding(start = if (icon != null) 18.dp else if (navigation) 16.dp else 22.dp,
                end = if (navigation) 16.dp else 22.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            val dark = focused || primary
            if (icon != null) Icon(painterResource(icon), null, modifier = Modifier.size(20.dp))
            if (icon != null) Spacer(Modifier.width(8.dp))
            Column(if (wide) Modifier.weight(1f) else Modifier, verticalArrangement = Arrangement.spacedBy(5.dp),
                horizontalAlignment = if (wide) Alignment.CenterHorizontally else Alignment.Start) {
                Text(label, fontSize = 16.sp, lineHeight = 22.sp, maxLines = 1,
                    fontWeight = if (primary || selected || focused) FontWeight.SemiBold else FontWeight.Medium)
                if (progress != null) ProgressBar(progress, Modifier.width(96.dp),
                    track = if (dark) Color(0x26000000) else StarfishColors.Glass, fill = if (dark) StarfishColors.PrimaryText else StarfishColors.Ink)
            }
            if (detail != null) Text(detail, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1,
                color = if (dark) StarfishColors.PrimaryText.copy(alpha = .62f) else StarfishColors.Secondary,
                modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/** Round icon-only action. [label] is the accessible name and the visible hint while focused. */
@Composable
internal fun RoundButton(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val press = remember { Press() }
    val lift = rememberLift(focused)
    Box(modifier.size(52.dp).onFocusChanged { focused = it.isFocused }
        .pressable(press, enabled, onClick)
        .semantics { contentDescription = label }
        .lifted(lift, 1.1f, CircleShape)
        .background(when {
            !enabled -> Color(0x14FFFFFF)
            focused -> StarfishColors.Focus
            selected -> StarfishColors.GlassStrong
            else -> StarfishColors.Glass
        }), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, modifier = Modifier.size(24.dp), tint = when {
            !enabled -> StarfishColors.Ink.copy(alpha = .4f)
            focused -> StarfishColors.PrimaryText
            else -> StarfishColors.Ink
        })
    }
}

/*
 * Focus motion for every control: one value per control, read only in its draw layer. A focus move redraws the
 * two controls involved and recomposes nothing frame by frame (the TV library's surfaces re-ran their whole body
 * on each frame of the animation).
 */
private val PillShape = RoundedCornerShape(50)
private val LiftMotion = androidx.compose.animation.core.tween<Float>(150, easing = androidx.compose.animation.core.FastOutSlowInEasing)

@Composable
internal fun rememberLift(focused: Boolean): Animatable<Float, AnimationVector1D> {
    val lift = remember { Animatable(0f) }
    LaunchedEffect(focused) { lift.animateTo(if (focused) 1f else 0f, LiftMotion) }
    return lift
}

/**
 * Grows by [scale] and casts a soft shadow as [lift] goes to 1. Clips to [shape]. Place it after [pressable]:
 * focus scrolling then aims at the control's resting bounds and does not chase the growth frame by frame.
 */
internal fun Modifier.lifted(lift: Animatable<Float, AnimationVector1D>, scale: Float, shape: Shape, elevation: Dp = 14.dp) =
    graphicsLayer {
        val t = lift.value
        val s = 1f + (scale - 1f) * t
        scaleX = s; scaleY = s
        shadowElevation = elevation.toPx() * t
        this.shape = shape; clip = true
    }

/** Remembers a select key going down here, so a press that began on another screen never selects this one. */
internal class Press { var down = false }

/**
 * Focusable and selected with the remote's centre or Enter key, on key up, as TV controls are. It stays focusable
 * while disabled, so focus does not jump away when an action starts and its button shows progress.
 */
internal fun Modifier.pressable(press: Press, enabled: Boolean, onClick: () -> Unit) = this
    // One node for assistive tech and tests: the label and the action read as a single button.
    .semantics(mergeDescendants = true) {
        role = Role.Button
        if (!enabled) disabled()
        onClick { if (enabled) onClick(); enabled }
    }
    .onKeyEvent { event ->
        if (event.key != Key.DirectionCenter && event.key != Key.Enter && event.key != Key.NumPadEnter) return@onKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> press.down = true
            KeyEventType.KeyUp -> { if (press.down && enabled) onClick(); press.down = false }
        }
        true
    }
    .focusable()

/**
 * Artwork card that lifts on focus. On Home the artwork stands alone and the spotlight above names it; where a
 * caption is given, it brightens with the card and steps down as the card grows, so the zoom never covers it.
 */
/** How much a focused card grows. Artwork is requested at this size so it stays sharp when lifted. */
internal const val FocusedScale = 1.15f

@Composable
internal fun PosterCard(onClick: () -> Unit, label: String, modifier: Modifier = Modifier,
    image: @Composable BoxScope.() -> Unit, caption: (@Composable ColumnScope.(focused: Boolean) -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    val whole = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    // One value drives the lift, shadow and caption step (see rememberLift).
    val press = remember { Press() }
    val lift = rememberLift(focused)
    Column(modifier.bringIntoViewRequester(whole), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The caption sits outside the lifting card, so the card itself carries the title for accessibility.
        Box(Modifier.fillMaxWidth()
            .onFocusChanged {
                focused = it.isFocused
                // Focus scrolling only reveals the artwork; keep its caption on screen too.
                if (it.isFocused && caption != null) scope.launch { whole.bringIntoView() }
            }
            .pressable(press, true, onClick)
            .semantics { contentDescription = label }
            // Large enough to read across a room on a TV remote; rows leave space for it (see BrowseRow).
            .lifted(lift, FocusedScale, CardShape)
            .background(StarfishColors.Surface), content = image)
        if (caption != null) Column(Modifier.padding(horizontal = 2.dp).graphicsLayer { translationY = 14.dp.toPx() * lift.value }) {
            caption(focused)
        }
    }
}

private val CardShape = RoundedCornerShape(12.dp)

@Composable
internal fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, track: Color = StarfishColors.Glass,
    fill: Color = StarfishColors.WatchProgress, height: Dp = 4.dp) {
    Box(modifier.height(height).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(fill))
    }
}

/** Status with a shape as well as a colour, so it never relies on colour alone. */
@Composable
internal fun StatusLine(text: String, color: Color, icon: Int?, modifier: Modifier = Modifier, size: Int = 15) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (icon != null) Icon(painterResource(icon), null, tint = color, modifier = Modifier.size((size + 2).dp))
        Text(text, color = color, fontSize = size.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Outlined metadata badge such as "4K" or "Hindi · English". */
@Composable
internal fun Badge(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = StarfishColors.Ink,
        modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(StarfishColors.Glass).padding(horizontal = 7.dp, vertical = 2.dp))
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, modifier = modifier)
}

@Composable
internal fun Eyebrow(text: String, color: Color = StarfishColors.Secondary) {
    Text(text.uppercase(), fontSize = 13.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.SemiBold, color = color)
}

/**
 * Let a horizontal row draw past its parent's gutter so a lifted first or last card is not clipped,
 * while its first card still lines up with the page's text.
 */
internal fun Modifier.bleed(horizontal: Dp) = layout { measurable, constraints ->
    val extra = horizontal.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(
        minWidth = constraints.minWidth + extra,
        maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth))
    layout(placeable.width - extra, placeable.height) { placeable.place(-extra / 2, 0) }
}

/** The starfish mark with the lowercase wordmark. The mark carries the colour; the word stays quiet. */
@Composable
internal fun Wordmark(size: Dp = 28.dp, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = "Starfish" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(size * .25f)) {
        androidx.compose.foundation.Image(painterResource(R.drawable.ic_starfish), null, modifier = Modifier.size(size * 1.5f))
        Text("starfish", fontSize = (size.value * .92f).sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp, color = StarfishColors.Ink)
    }
}

/** "1h 54m left" from Jellyfin ticks; null when the runtime is unknown. */
internal fun MediaItem.timeLeft(): String? {
    val total = runtimeTicks ?: return null
    val minutes = ((total - resumeTicks).coerceAtLeast(0) / 600_000_000).toInt()
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m left" else "${minutes.coerceAtLeast(1)}m left"
}

internal fun MediaItem.runtimeLabel(): String? = runtimeTicks?.let {
    val minutes = (it / 600_000_000).toInt()
    if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

/** "7.8" for a 0 to 10 score, or null when there is none. One decimal, the same everywhere. */
internal fun ratingLabel(score: Double?): String? =
    score?.takeIf { it > 0 && it <= 10 }?.let { String.format(java.util.Locale.ROOT, "%.1f", it) }

/**
 * A title's score in the poster's corner, small enough to leave the artwork alone. The score comes from the
 * catalog (TMDB through Jellyfin or Seerr), so it is a plain star, not a claim about any one site.
 */
@Composable
internal fun RatingPill(score: Double?, modifier: Modifier = Modifier) {
    val label = ratingLabel(score) ?: return
    // Top left: most posters print their title along the bottom, and a badge there would cover it.
    Text("★ $label", modifier = modifier.clip(RoundedCornerShape(7.dp)).background(Color(0xB3141418))
        .padding(horizontal = 6.dp, vertical = 2.dp).semantics { contentDescription = "Rated $label out of 10" },
        color = StarfishColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

/** A named focus target, kept in the screen's map: created once, the first time it is asked for, not per composition. */
internal fun MutableMap<String, androidx.compose.ui.focus.FocusRequester>.target(key: String) =
    getOrPut(key) { androidx.compose.ui.focus.FocusRequester() }
