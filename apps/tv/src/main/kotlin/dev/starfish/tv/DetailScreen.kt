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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.itemsIndexed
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
    var truncated by remember(item.id) { mutableStateOf(false) }
    val available = item.location !in setOf("Offline", "Virtual")
    LaunchedEffect(item.id) { withFrameNanos {}; runCatching { if (available) playFocus.requestFocus() else backFocus.requestFocus() } }
    val margin = with(LocalDensity.current) { 6.dp.toPx() }
    val focusScroll = remember(margin) { TvSafeBringIntoViewSpec(margin) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The details and credits between the actions and the related rows can't take focus, and the actions may
    // already be scrolled out of the list, so Up from the first row would find nothing. Return to the top.
    val upToActions = Modifier.onPreviewKeyEvent { event ->
        if (event.key != androidx.compose.ui.input.key.Key.DirectionUp) return@onPreviewKeyEvent false
        if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) scope.launch {
            list.animateScrollToItem(0)
            withFrameNanos {}
            runCatching { if (available) playFocus.requestFocus() else backFocus.requestFocus() }
        }
        true
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
        Box(Modifier.fillMaxSize().testTag("title-detail")) {
            StageArt(item, session, imageWidth, Modifier.matchParentSize())
            // The text side stays calm on any artwork, even a busy pattern.
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to StarfishColors.Canvas, .4f to StarfishColors.Canvas.copy(alpha = .94f),
                .66f to StarfishColors.Canvas.copy(alpha = .55f), 1f to StarfishColors.Canvas.copy(alpha = .08f))))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                .45f to Color.Transparent, 1f to StarfishColors.Canvas)))
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = gutter,
                vertical = if (compact) 16.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp)) {
                // The remote has a Back key. An on-screen one is only kept when nothing else here can take focus.
                if (!available) item {
                    BrowseButton("Back", { model.select(null) }, Modifier.focusRequester(backFocus),
                        navigation = true, icon = R.drawable.ic_player_back)
                }
                item {
                    Column(Modifier.fillMaxWidth(if (compact) .9f else .64f),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
                        if (!available) StatusLine("Not available to play right now", StarfishColors.Warning, R.drawable.ic_attention, size = 14)
                        TitleIdentity(item, session, compact)
                        if (item.type == "Episode") Text(listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · "),
                            fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(listOfNotNull(item.year?.toString(), item.runtimeLabel(),
                                item.officialRating?.takeIf(String::isNotBlank),
                                item.communityRating?.takeIf { it > 0 }?.let { "★ " + String.format(java.util.Locale.ROOT, "%.1f", it) },
                                item.genres.take(3).takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString("  ·  "),
                                color = StarfishColors.Secondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (item.overview.isNotBlank()) {
                            Text(item.overview, color = StarfishColors.Ink.copy(alpha = .84f), fontSize = 17.sp, lineHeight = 25.sp,
                                maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                                onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow })
                        }
                        // Who made it, in one quiet block, like the line under a film's title in a guide.
                        for ((label, value) in credits(item)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(label, fontSize = 15.sp, lineHeight = 21.sp, color = StarfishColors.Tertiary)
                            Text(value, fontSize = 15.sp, lineHeight = 21.sp, color = StarfishColors.Ink.copy(alpha = .78f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        fileSummary(item)?.let { Text(it, fontSize = 14.sp, lineHeight = 20.sp, color = StarfishColors.Tertiary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(top = 4.dp)) {
                            val resuming = item.resumeTicks > 0 && available && !state.busy
                            BrowseButton(if (state.busy) "Preparing…" else if (!available) "Unavailable"
                                else if (item.resumeTicks > 0) "Resume" else if (item.userData.played) "Play again" else "Play",
                                { model.play(item) }, Modifier.focusRequester(playFocus),
                                enabled = !state.busy && available, primary = true,
                                icon = if (available) R.drawable.ic_player_play else null,
                                progress = if (resuming) item.progress else null, detail = if (resuming) item.timeLeft() else null)
                            if (item.resumeTicks > 0 && available)
                                BrowseButton("Play from beginning", { model.play(item.copy(userData = item.userData.copy(positionTicks = 0))) },
                                    enabled = !state.busy, icon = R.drawable.ic_restart)
                            if (item.type == "Episode" && item.seriesId != null)
                                BrowseButton("Browse series", { model.browseSeries(item) }, enabled = !state.busy)
                            // Only offered when the synopsis is actually cut short. Once opened it stays open, and the
                            // button gives way: focus goes back to the main action instead of a "Less" nobody needs.
                            if (truncated && !expanded) BrowseButton("Read more", {
                                runCatching { if (available) playFocus.requestFocus() else backFocus.requestFocus() }
                                expanded = true
                            }, navigation = true)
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
                val related = state.related?.takeIf { it.itemId == item.id }
                if (!related?.library.isNullOrEmpty()) item(key = "similar") {
                    val targets = remember(item.id) { mutableMapOf<String, FocusRequester>() }
                    Box(upToActions) { BrowseRow("More like this", related!!.library, session, androidx.compose.foundation.lazy.rememberLazyListState(),
                        "Detail:similar", targets, {}, model::select) }
                }
                if (!related?.requestable.isNullOrEmpty()) item(key = "requestable") {
                    // Up from here reaches "More like this" by itself; only a lone request row needs the jump.
                    Box(if (related!!.library.isEmpty()) upToActions else Modifier) {
                        RequestableRow(related.requestable, compact) { model.selectCatalog(it) }
                    }
                }
            }
        }
    }
}

/** Who made it, from Jellyfin's metadata. Empty until the full title details arrive. */
internal fun credits(item: MediaItem): List<Pair<String, String>> = listOfNotNull(
    item.credited("Actor").takeIf { it.isNotEmpty() }?.let { "Starring" to it.take(4).joinToString(", ") },
    item.credited("Director").takeIf { it.isNotEmpty() }?.let { (if (it.size > 1) "Directors" else "Director") to it.take(2).joinToString(", ") },
)

/** What is in the file, in one line: "HD 1080p · Audio English, Hindi · Subtitles English". */
internal fun fileSummary(item: MediaItem): String? = fileFacts(item).filter { it.first != "Chapters" }
    .joinToString("  ·  ") { (label, value) -> if (label == "Picture") value else "$label $value" }.ifBlank { null }

/** Related titles from Seerr; choosing one opens its request page. */
@Composable
internal fun RequestableRow(titles: List<CatalogTitle>, compact: Boolean, heading: String = "More to request",
    onOpen: (CatalogTitle) -> Unit) {
    val row = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(heading)
        androidx.compose.foundation.lazy.LazyRow(Modifier.bleed(RowBleed), state = row,
            horizontalArrangement = Arrangement.spacedBy(22.dp), contentPadding = PaddingValues(horizontal = RowBleed, vertical = 20.dp)) {
            itemsIndexed(titles, key = { _, it -> "${it.type}:${it.id}" }) { index, title ->
                CatalogPoster(title, compact, { onOpen(title) }, Modifier.onFocusChanged {
                    // Keep one whole card to the left of focus, never a sliver.
                    if (it.hasFocus && index > 0) scope.launch { row.animateScrollToItem(index - 1) }
                })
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
        pictureLabel(item)?.let { "Picture" to it },
        item.audioLanguages.takeIf { it.isNotEmpty() }?.let { "Audio" to it.joinToString(", ") { code -> languageName(code) } },
        "Subtitles" to when { subtitles.isNotEmpty() -> subtitles.take(3).joinToString(", ") + if (subtitles.size > 3) " +${subtitles.size - 3}" else ""
            hasSubtitles -> "Available"; else -> "None in this file" },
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
internal fun TitleIdentity(item: MediaItem, session: Session, compact: Boolean,
    height: androidx.compose.ui.unit.Dp = if (compact) 62.dp else 90.dp, maxWidth: androidx.compose.ui.unit.Dp = 360.dp,
    textSize: androidx.compose.ui.unit.TextUnit = if (compact) 32.sp else 46.sp) {
    val context = LocalContext.current
    val request = remember(item, session) { artworkRequest(context, item, session, false, 800, ArtworkRole.LOGO) }
    var loaded by remember(request) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = if (request == null) 0.dp else height)
        .semantics(mergeDescendants = true) { contentDescription = item.playbackTitle }, contentAlignment = Alignment.CenterStart) {
        if (!loaded) Text(item.title, fontSize = textSize, lineHeight = textSize * 1.1f, fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.8).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (request != null) AsyncImage(request, contentDescription = null, contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart, onSuccess = { loaded = true }, onError = { loaded = false },
            modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth().height(height))
    }
}

/** ISO 639 code from Jellyfin to a viewer-facing language name; unknown codes stay as given. */
internal fun languageName(code: String): String =
    java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH).takeIf { it.isNotBlank() && !it.equals(code, true) } ?: code
