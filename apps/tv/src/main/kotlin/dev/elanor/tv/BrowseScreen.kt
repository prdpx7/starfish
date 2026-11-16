package dev.elanor.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.elanor.core.*

private val Ink = Color(0xFFF5F5F1)
private val Secondary = Color(0xFFB8B8B8)
private val Canvas = ElanorColors.Canvas

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun BrowseScreen(state: LibraryState, model: LibraryModel, page: String,
    focusTargets: MutableMap<String, FocusRequester>, onFocused: (String) -> Unit, onDiscover: () -> Unit) {
    val session = state.session ?: return
    val home = page == "Home"
    val titles = if (home) state.items else state.favorites
    val column = rememberLazyListState()
    val library = rememberLazyListState()
    val resume = rememberLazyListState()
    val margin = with(LocalDensity.current) { 6.dp.toPx() }
    val focusScroll = remember(margin) { TvSafeBringIntoViewSpec(margin) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
        LazyColumn(Modifier.testTag("browse:$page"), state = column,
            verticalArrangement = Arrangement.spacedBy(24.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
            if (!home) item(key = "heading") { Text("My List", fontSize = 28.sp, fontWeight = FontWeight.Bold) }
            if (state.error != null && titles.isNotEmpty()) item(key = "error") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(state.error!!, color = Color(0xFFF2A3A3), fontSize = 16.sp)
                    BrowseButton("Retry", { model.refresh(force = true) })
                }
            }
            if (state.cached) item(key = "saved") {
                Text("Saved library${state.cachedAt?.let { " · checked ${metadataTime(it)}" }.orEmpty()}", color = Secondary, fontSize = 14.sp)
            }
            if (home) {
                val featured = state.resume.firstOrNull() ?: titles.firstOrNull()
                if (featured != null) item(key = "hero") {
                    val key = "Home:hero:${featured.id}"
                    FeaturedTitle(featured, session, state.busy,
                        Modifier.focusRequester(focusTargets.getOrPut(key) { FocusRequester() })
                            .onFocusChanged { if (it.isFocused) onFocused(key) },
                        secondaryModifier = Modifier.focusRequester(focusTargets.getOrPut("$key:info") { FocusRequester() })
                            .onFocusChanged { if (it.isFocused) onFocused("$key:info") },
                        onPlay = { if (featured.type == "Series") model.select(featured) else model.play(featured) },
                        onOpen = { model.select(featured) })
                }
                if (state.resume.isNotEmpty()) item(key = "resume") {
                    BrowseRow("Continue watching", state.resume, session, resume, "Home:resume", focusTargets, onFocused, model::select)
                }
            }
            if (titles.isNotEmpty()) item(key = "library") {
                BrowseRow(if (home) "Recently added" else null, titles, session, library, "$page:library", focusTargets, onFocused, model::select)
            }
            if (state.loading && titles.isEmpty()) item(key = "loading") {
                Text(if (home) "Loading your library…" else "Loading your list…", color = Secondary, fontSize = 18.sp, modifier = Modifier.padding(vertical = 24.dp))
            }
            if (!state.loading && titles.isEmpty() && (!home || state.resume.isEmpty())) item(key = "empty") {
                Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val unavailable = state.error != null
                    Text(if (home) { if (unavailable) "Your library is unavailable" else "Your library is empty" }
                        else { if (unavailable) "Your list is unavailable" else "Your list is waiting" }, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text(state.error ?: if (home) "Find something to watch in Discover, or refresh after adding media to Jellyfin."
                        else "Save a title from its details. It will be waiting here when you’re ready.", color = Secondary, fontSize = 17.sp, lineHeight = 24.sp)
                    BrowseButton(if (unavailable) "Refresh library" else "Explore Discover",
                        if (unavailable) ({ model.refresh(force = true) }) else onDiscover, primary = true)
                }
            }
            if (home && titles.size < minOf(state.total, 200)) item(key = "more") {
                BrowseButton(if (state.loading) "Loading…" else "More titles", model::loadMore, enabled = !state.loading)
            }
            if (home && titles.size >= 200 && state.total > 200) item(key = "search") {
                BrowseButton("Search the rest of your library", onDiscover)
            }
        }
    }
}

@Composable
private fun FeaturedTitle(item: MediaItem, session: Session, busy: Boolean, primaryModifier: Modifier,
    secondaryModifier: Modifier, onPlay: () -> Unit, onOpen: () -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 400
    Box(Modifier.fillMaxWidth().heightIn(min = if (compact) 192.dp else 260.dp).clip(RoundedCornerShape(8.dp))) {
        val imageWidth = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceAtMost(1920)
        Artwork(item, session, backdrop = true, imageWidth = imageWidth,
            alignment = Alignment.CenterEnd, modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Canvas, .34f to Canvas.copy(alpha = .94f), .64f to Canvas.copy(alpha = .55f), 1f to Color.Transparent)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            .5f to Color.Transparent, 1f to Canvas.copy(alpha = .8f))))
        Column(Modifier.padding(if (compact) 20.dp else 28.dp).fillMaxWidth(if (compact) .94f else .7f),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
            Text(if (item.resumeTicks > 0) "PICK UP WHERE YOU LEFT OFF" else "IN YOUR LIBRARY", color = Secondary, fontSize = 12.sp, letterSpacing = 1.5.sp)
            Text(item.title, fontSize = if (compact) 30.sp else 38.sp, lineHeight = if (compact) 34.sp else 42.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val metadata = if (item.type == "Episode") listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · ") else listOfNotNull(item.year?.toString(),
                item.runtimeTicks?.let { "${it / 600_000_000} min" }, if (item.type == "Series") "Series" else null).joinToString(" · ")
            if (metadata.isNotBlank()) Text(metadata, color = Secondary, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!compact && item.overview.isNotBlank()) Text(item.overview, color = Secondary, fontSize = 17.sp, lineHeight = 24.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 4.dp)) {
                val available = item.type == "Series" || item.location !in setOf("Virtual", "Offline")
                BrowseButton(if (busy) "Preparing…" else if (!available) "Unavailable" else if (item.type == "Series") "Episodes" else if (item.resumeTicks > 0) "Resume" else "Play",
                    onPlay, primaryModifier, enabled = !busy && available, primary = true)
                BrowseButton("More info", onOpen, secondaryModifier)
            }
        }
    }
}

@Composable
internal fun BrowseRow(title: String?, items: List<MediaItem>, session: Session, scroll: androidx.compose.foundation.lazy.LazyListState,
    prefix: String, targets: MutableMap<String, FocusRequester>, onFocused: (String) -> Unit, onOpen: (MediaItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title != null) Text(title, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(Modifier.testTag(prefix).focusRestorer(), state = scroll, contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(items, key = { it.id }) { item ->
                val key = "$prefix:${item.id}"
                val compact = LocalConfiguration.current.screenHeightDp < 400
                var focused by remember { mutableStateOf(false) }
                val outline = Border(BorderStroke(2.dp, Ink), inset = 4.dp)
                val episodeRow = prefix == "Home:resume"
                Card(onClick = { onOpen(item) }, modifier = Modifier.width(
                    if (episodeRow) { if (compact) 208.dp else 235.dp } else if (compact) 112.dp else 140.dp)
                    .focusRequester(targets.getOrPut(key) { FocusRequester() })
                    .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused(key) },
                    scale = CardDefaults.scale(focusedScale = 1f),
                    colors = CardDefaults.colors(containerColor = Canvas, focusedContainerColor = Canvas),
                    border = CardDefaults.border(border = if (focused) outline else Border.None, focusedBorder = outline)) {
                    Artwork(item, session, role = if (episodeRow) ArtworkRole.THUMBNAIL else ArtworkRole.POSTER,
                        imageWidth = if (episodeRow) 640 else 420,
                        modifier = Modifier.fillMaxWidth().aspectRatio(if (episodeRow) 16f / 9 else 2f / 3).clip(RoundedCornerShape(6.dp)))
                    if (item.progress > 0) Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF242424))) {
                        Box(Modifier.fillMaxWidth(item.progress).fillMaxHeight().background(ElanorColors.WatchProgress))
                    }
                    Text(item.title, color = Ink, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp))
                    Text(if (item.type == "Episode") listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · ") else listOfNotNull(item.year?.toString(), item.type).joinToString(" · "),
                        color = Secondary, fontSize = 14.sp, lineHeight = 18.sp, maxLines = if (episodeRow) 2 else 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 8.dp))
                }
            }
        }
    }
}

@Composable
internal fun BrowseButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false, selected: Boolean = false, navigation: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val outline = Border(BorderStroke(2.dp, Ink), inset = 4.dp)
    Button(onClick, modifier = modifier.onFocusChanged { focused = it.isFocused }, enabled = enabled,
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(50)), scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = if (navigation) 12.dp else 20.dp, vertical = 10.dp),
        colors = ButtonDefaults.colors(containerColor = when { primary -> Color(0xFFF1F1EF); selected -> Color(0xFF242424); else -> Color.Transparent },
            contentColor = if (primary) Color(0xFF151515) else if (selected || !navigation) Ink else Secondary,
            focusedContainerColor = if (primary) Color(0xFFF1F1EF) else Color(0xFF242424),
            focusedContentColor = if (primary) Color(0xFF151515) else Ink),
        border = ButtonDefaults.border(border = if (focused) outline else Border.None, focusedBorder = outline, pressedBorder = outline)) {
        Text(label, fontSize = 16.sp, lineHeight = 22.sp, maxLines = 1)
    }
}
