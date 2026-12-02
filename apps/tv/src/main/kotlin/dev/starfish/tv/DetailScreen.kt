package dev.starfish.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.starfish.core.*
import dev.starfish.platform.artworkRequest

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DetailScreen(state: LibraryState, model: LibraryModel) {
    val item = state.selected ?: return
    val session = state.session ?: return
    val compact = LocalConfiguration.current.screenHeightDp < 400
    val gutter = if (compact) 32.dp else 48.dp
    val imageWidth = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceAtMost(1920)
    val playFocus = remember(item.id) { FocusRequester() }
    val backFocus = remember(item.id) { FocusRequester() }
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val available = item.location !in setOf("Offline", "Virtual")
    LaunchedEffect(item.id) { withFrameNanos {}; if (available && !state.busy) playFocus.requestFocus() else backFocus.requestFocus() }
    val margin = with(LocalDensity.current) { 6.dp.toPx() }
    val focusScroll = remember(margin) { TvSafeBringIntoViewSpec(margin) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
        Box(Modifier.fillMaxSize().testTag("title-detail")) {
            Artwork(item, session, backdrop = true, imageWidth = imageWidth,
                modifier = Modifier.matchParentSize(), alignment = Alignment.TopEnd)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to StarfishColors.Canvas.copy(alpha = .97f), .34f to StarfishColors.Canvas.copy(alpha = .9f),
                .62f to StarfishColors.Canvas.copy(alpha = .45f), 1f to StarfishColors.Canvas.copy(alpha = .05f))))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                .45f to Color.Transparent, 1f to StarfishColors.Canvas)))
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = gutter,
                vertical = if (compact) 16.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp)) {
                item {
                    BrowseButton("Back", { model.select(null) }, Modifier.focusRequester(backFocus)
                        .focusProperties { down = playFocus }, navigation = true, icon = R.drawable.ic_player_back)
                }
                item {
                    Column(Modifier.fillMaxWidth(if (compact) .9f else .64f),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
                        if (available) StatusLine("In your library", StarfishColors.Success, R.drawable.ic_check, size = 14)
                        else StatusLine("Not available to play right now", StarfishColors.Warning, R.drawable.ic_attention, size = 14)
                        TitleIdentity(item, session, compact)
                        if (item.type == "Episode") Text(listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · "),
                            fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(listOfNotNull(item.year?.toString(), item.runtimeLabel(),
                                if (item.type != "Episode") item.type else null).joinToString("  ·  "),
                                color = StarfishColors.Secondary, fontSize = 16.sp)
                        }
                        if (item.overview.isNotBlank()) {
                            Text(item.overview, color = StarfishColors.Ink.copy(alpha = .84f), fontSize = 17.sp, lineHeight = 25.sp,
                                maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(top = 4.dp)) {
                            val resuming = item.resumeTicks > 0 && available && !state.busy
                            BrowseButton(if (state.busy) "Preparing…" else if (!available) "Unavailable"
                                else if (item.resumeTicks > 0) "Resume" else if (item.userData.played) "Play again" else "Play",
                                { model.play(item) }, Modifier.focusRequester(playFocus).focusProperties { up = backFocus },
                                enabled = !state.busy && available, primary = true,
                                icon = if (available) R.drawable.ic_player_play else null,
                                progress = if (resuming) item.progress else null, detail = if (resuming) item.timeLeft() else null)
                            if (item.resumeTicks > 0 && available)
                                BrowseButton("Play from beginning", { model.play(item.copy(userData = item.userData.copy(positionTicks = 0))) },
                                    enabled = !state.busy, icon = R.drawable.ic_restart)
                            BrowseButton(if (item.userData.favorite) "In My List" else "My List",
                                { model.toggleFavorite(item) }, enabled = !state.busy,
                                icon = if (item.userData.favorite) R.drawable.ic_check else R.drawable.ic_plus)
                            if (item.type == "Episode" && item.seriesId != null)
                                BrowseButton("Browse series", { model.browseSeries(item) }, enabled = !state.busy)
                            if (item.overview.length > 180) BrowseButton(if (expanded) "Less" else "Read more", { expanded = !expanded }, navigation = true)
                        }
                    }
                }
                if (state.error != null) item { StatusLine(state.error!!, StarfishColors.Error, R.drawable.ic_attention, size = 16) }
                if (state.detailError != null) item {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusLine(state.detailError!!, StarfishColors.Warning, R.drawable.ic_attention, size = 16)
                        BrowseButton("Retry details", { model.select(item); playFocus.requestFocus() })
                    }
                }
                val facts = fileFacts(item)
                if (facts.isNotEmpty()) item {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        for ((label, value) in facts) FactTile(label, value, Modifier.weight(1f))
                    }
                }
                if (state.detailLoading) item { Text("Refreshing title details…", fontSize = 14.sp, color = StarfishColors.Secondary) }
            }
        }
    }
}

/** What is in the file, from Jellyfin's own stream list. Nothing is shown until that list arrives. */
private fun fileFacts(item: MediaItem): List<Pair<String, String>> {
    if (item.streams.isEmpty()) return emptyList()
    val subtitles = item.streams.filter { it.type == "Subtitle" }
        .mapNotNull { it.language?.takeIf { code -> code.isNotBlank() && code != "und" }?.let(::languageName) }.distinct()
    val hasSubtitles = item.streams.any { it.type == "Subtitle" }
    return listOfNotNull(
        item.audioLanguages.takeIf { it.isNotEmpty() }?.let { "Audio" to it.joinToString(", ") { code -> languageName(code) } },
        "Subtitles" to when { subtitles.isNotEmpty() -> subtitles.take(3).joinToString(", ") + if (subtitles.size > 3) " +${subtitles.size - 3}" else ""
            hasSubtitles -> "Available"; else -> "None in this file" },
        pictureLabel(item)?.let { "Picture" to it },
        item.chapters.size.takeIf { it > 1 }?.let { "Chapters" to "$it chapters" },
    )
}

internal fun pictureLabel(item: MediaItem): String? {
    val video = item.streams.firstOrNull { it.type == "Video" } ?: return null
    // Width, not height: a 2.39:1 4K film is 3840×1606, so its height alone reads as 1080p.
    val width = video.width ?: video.height?.let { it * 16 / 9 }
    val size = width?.let { when { it >= 3200 -> "4K"; it >= 1800 -> "HD 1080p"; it >= 1200 -> "HD 720p"; it > 0 -> "SD"; else -> null } }
    val range = video.videoRangeType?.let { when {
        it.startsWith("DOVI") -> "Dolby Vision"; it == "HDR10Plus" -> "HDR10+"; it.startsWith("HDR") || it == "HLG" -> it; else -> null } }
    return listOfNotNull(size, range).joinToString(" · ").ifBlank { null }
}

@Composable
private fun FactTile(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x991C1C20)).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Eyebrow(label, StarfishColors.Tertiary)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (value == "None in this file") StarfishColors.Secondary else StarfishColors.Ink)
    }
}

@Composable
internal fun TitleIdentity(item: MediaItem, session: Session, compact: Boolean) {
    val context = LocalContext.current
    val request = remember(item, session) { artworkRequest(context, item, session, false, 800, ArtworkRole.LOGO) }
    var loaded by remember(request) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = if (request == null) 0.dp else if (compact) 62.dp else 90.dp)
        .semantics(mergeDescendants = true) { contentDescription = item.playbackTitle }, contentAlignment = Alignment.CenterStart) {
        if (!loaded) Text(item.title, fontSize = if (compact) 32.sp else 46.sp,
            lineHeight = if (compact) 36.sp else 50.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (request != null) AsyncImage(request, contentDescription = null, contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart, onSuccess = { loaded = true }, onError = { loaded = false },
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().height(if (compact) 62.dp else 90.dp))
    }
}

/** ISO 639 code from Jellyfin to a viewer-facing language name; unknown codes stay as given. */
internal fun languageName(code: String): String =
    java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH).takeIf { it.isNotBlank() && !it.equals(code, true) } ?: code
