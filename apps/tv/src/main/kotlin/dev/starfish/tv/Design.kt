package dev.starfish.tv

import androidx.compose.foundation.background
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
private val FocusShadow = Glow(elevationColor = Color.Black.copy(alpha = .55f), elevation = 14.dp)

/** Pill button. Navigation tabs are transparent until selected; other secondary actions are glass. */
@Composable
internal fun BrowseButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false, selected: Boolean = false, navigation: Boolean = false,
    icon: Int? = null, detail: String? = null, progress: Float? = null, tint: Color? = null, wide: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val rest = when {
        primary -> StarfishColors.PrimaryFill
        selected -> StarfishColors.GlassStrong
        navigation -> Color.Transparent
        else -> StarfishColors.Glass
    }
    val restText = when {
        primary -> StarfishColors.PrimaryText
        navigation && !selected -> StarfishColors.Secondary
        else -> tint ?: StarfishColors.Ink
    }
    Button(onClick, modifier = modifier.onFocusChanged { focused = it.isFocused }, enabled = enabled,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(50)),
        scale = ButtonDefaults.scale(focusedScale = if (navigation) 1.04f else 1.06f),
        glow = ButtonDefaults.glow(focusedGlow = FocusShadow),
        contentPadding = PaddingValues(start = if (icon != null) 18.dp else if (navigation) 16.dp else 22.dp,
            end = if (navigation) 16.dp else 22.dp, top = 10.dp, bottom = 10.dp),
        colors = ButtonDefaults.colors(containerColor = rest, contentColor = restText,
            focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText,
            pressedContainerColor = StarfishColors.Focus, pressedContentColor = StarfishColors.PrimaryText,
            disabledContainerColor = Color(0x14FFFFFF), disabledContentColor = StarfishColors.Ink.copy(alpha = .4f))) {
        val dark = focused || primary
        if (icon != null) Icon(painterResource(icon), null, modifier = Modifier.size(20.dp).padding(end = 0.dp))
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

/** Round icon-only action. [label] is the accessible name and the visible hint while focused. */
@Composable
internal fun RoundButton(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean = false) {
    IconButton(onClick, modifier = modifier.size(52.dp).semantics { contentDescription = label }, enabled = enabled,
        scale = IconButtonDefaults.scale(focusedScale = 1.1f),
        glow = IconButtonDefaults.glow(focusedGlow = FocusShadow),
        colors = IconButtonDefaults.colors(containerColor = if (selected) StarfishColors.GlassStrong else StarfishColors.Glass, contentColor = StarfishColors.Ink,
            focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText,
            disabledContainerColor = Color(0x14FFFFFF), disabledContentColor = StarfishColors.Ink.copy(alpha = .4f))) {
        Icon(painterResource(icon), null, modifier = Modifier.size(24.dp))
    }
}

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
    val drop by androidx.compose.animation.core.animateDpAsState(if (focused) 14.dp else 0.dp, label = "caption")
    Column(modifier.bringIntoViewRequester(whole), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The caption sits outside the lifting card, so the card itself carries the title for accessibility.
        Card(onClick = onClick, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }.onFocusChanged {
                focused = it.isFocused
                // Focus scrolling only reveals the artwork; keep its caption on screen too.
                if (it.isFocused && caption != null) scope.launch { whole.bringIntoView() }
            },
            shape = CardDefaults.shape(RoundedCornerShape(12.dp)),
            // Large enough to read across a room on a TV remote; rows leave space for it (see BrowseRow).
            scale = CardDefaults.scale(focusedScale = FocusedScale),
            glow = CardDefaults.glow(focusedGlow = FocusShadow),
            border = CardDefaults.border(focusedBorder = Border.None),
            colors = CardDefaults.colors(containerColor = StarfishColors.Surface, focusedContainerColor = StarfishColors.Surface)) {
            Box(Modifier.fillMaxWidth(), content = image)
        }
        if (caption != null) Column(Modifier.padding(horizontal = 2.dp).graphicsLayer { translationY = drop.toPx() }) { caption(focused) }
    }
}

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
