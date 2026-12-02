package dev.starfish.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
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
import dev.starfish.core.*
import kotlinx.coroutines.launch

private val Secondary = StarfishColors.Secondary
private val Canvas = StarfishColors.Canvas

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun BrowseScreen(state: LibraryState, model: LibraryModel, page: String,
    focusTargets: MutableMap<String, FocusRequester>, onFocused: (String) -> Unit, onDiscover: () -> Unit, onHome: () -> Unit = {},
    onHeroVisible: (Boolean) -> Unit = {}) {
    val session = state.session ?: return
    val home = page == "Home"
    val titles = if (home) state.items else state.favorites
    val column = rememberLazyListState()
    val library = rememberLazyListState()
    val resume = rememberLazyListState()
    val margin = with(LocalDensity.current) { 6.dp.toPx() }
    val focusScroll = remember(margin) { TvSafeBringIntoViewSpec(margin) }
    val heroShown by remember { derivedStateOf { column.layoutInfo.visibleItemsInfo.any { it.key == "hero" } } }
    LaunchedEffect(heroShown) { onHeroVisible(heroShown) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
        LazyColumn(Modifier.testTag("browse:$page"), state = column,
            verticalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
            if (!home) item(key = "heading") { Text("My List", fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp) }
            if (state.error != null && titles.isNotEmpty()) item(key = "error") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusLine(state.error!!, StarfishColors.Error, R.drawable.ic_attention, size = 16)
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
                    val heroScope = rememberCoroutineScope()
                    val heroView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                    // Focus bring-into-view only reveals the button; also request the whole hero (title and
                    // synopsis). A separate scroll call would be cancelled by the focus scroll; this request is
                    // satisfied together with it.
                    fun showHero() { heroScope.launch { heroView.bringIntoView() } }
                    Box(Modifier.bringIntoViewRequester(heroView)) {
                    FeaturedTitle(featured, state.busy,
                        Modifier.focusRequester(focusTargets.getOrPut(key) { FocusRequester() })
                            .onFocusChanged { if (it.isFocused) { onFocused(key); showHero() } },
                        secondaryModifier = Modifier.focusRequester(focusTargets.getOrPut("$key:info") { FocusRequester() })
                            .onFocusChanged { if (it.isFocused) { onFocused("$key:info"); showHero() } },
                        listModifier = Modifier.onFocusChanged { if (it.isFocused) showHero() },
                        onPlay = { if (featured.type == "Series") model.select(featured) else model.play(featured) },
                        onOpen = { model.select(featured) }, onList = { model.toggleFavorite(featured) })
                    }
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
                        else { if (unavailable) "Your list is unavailable" else "Your list is waiting" }, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(state.error ?: if (home) "Find something to watch in Discover, or refresh after adding media to Jellyfin."
                        else "Save a title from its details. It will be waiting here when you’re ready.", color = Secondary, fontSize = 17.sp, lineHeight = 24.sp)
                    // My List saves library titles, so its empty state leads back to the library.
                    BrowseButton(if (unavailable) "Refresh library" else if (home) "Explore Discover" else "Browse your library",
                        if (unavailable) ({ model.refresh(force = true) }) else if (home) onDiscover else onHome, primary = true)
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
private fun FeaturedTitle(item: MediaItem, busy: Boolean, primaryModifier: Modifier,
    secondaryModifier: Modifier, listModifier: Modifier, onPlay: () -> Unit, onOpen: () -> Unit, onList: () -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 400
    // The artwork is drawn full-bleed behind the whole page by the shell; this is only the copy.
    Column(Modifier.fillMaxWidth(if (compact) .9f else .56f).heightIn(min = if (compact) 180.dp else 240.dp)
        .padding(top = if (compact) 8.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp, Alignment.Bottom)) {
        Eyebrow(if (item.resumeTicks > 0) "Continue watching" else "In your library")
        Text(item.title, fontSize = if (compact) 32.sp else 46.sp, lineHeight = if (compact) 36.sp else 50.sp,
            fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val metadata = if (item.type == "Episode") listOf(item.episodeLabel(), item.name).filter(String::isNotBlank)
                else listOfNotNull(item.year?.toString(), item.runtimeLabel(), if (item.type == "Series") "Series" else null)
            if (metadata.isNotEmpty()) Text(metadata.joinToString(" · "), color = StarfishColors.Secondary, fontSize = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (item.audioLanguages.size > 1) Badge(item.audioLanguages.joinToString(" · ") { languageName(it) })
        }
        if (!compact && item.overview.isNotBlank()) Text(item.overview, color = StarfishColors.Ink.copy(alpha = .82f),
            fontSize = 17.sp, lineHeight = 25.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp)) {
            val available = item.type == "Series" || item.location !in setOf("Virtual", "Offline")
            val resuming = available && !busy && item.type != "Series" && item.resumeTicks > 0
            BrowseButton(if (busy) "Preparing…" else if (!available) "Unavailable" else if (item.type == "Series") "Episodes" else if (item.resumeTicks > 0) "Resume" else "Play",
                onPlay, primaryModifier, enabled = !busy && available, primary = true,
                icon = if (available && item.type != "Series") R.drawable.ic_player_play else null,
                progress = if (resuming) item.progress else null, detail = if (resuming) item.timeLeft() else null)
            if (item.type != "Episode") RoundButton(if (item.userData.favorite) R.drawable.ic_check else R.drawable.ic_plus,
                if (item.userData.favorite) "In My List" else "Add to My List", onList, listModifier, enabled = !busy)
            RoundButton(R.drawable.ic_player_info, "More info", onOpen, secondaryModifier)
        }
    }
}

/** Full-bleed artwork behind Home. It recedes once the featured title scrolls away. */
@Composable
internal fun HomeBackdrop(item: MediaItem, session: Session, prominent: Boolean) {
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (prominent) 1f else .22f, label = "backdrop")
    val imageWidth = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceAtMost(1920)
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        Artwork(item, session, backdrop = true, imageWidth = imageWidth, alignment = Alignment.TopEnd,
            modifier = Modifier.fillMaxWidth(.78f).fillMaxHeight(.9f).align(Alignment.TopEnd))
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            .2f to Canvas, .42f to Canvas.copy(alpha = .78f), .72f to Canvas.copy(alpha = .1f), 1f to Color.Transparent)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Canvas.copy(alpha = .55f), .16f to Color.Transparent, .5f to Color.Transparent, .86f to Canvas)))
    }
}

@Composable
internal fun BrowseRow(title: String?, items: List<MediaItem>, session: Session, scroll: androidx.compose.foundation.lazy.LazyListState,
    prefix: String, targets: MutableMap<String, FocusRequester>, onFocused: (String) -> Unit, onOpen: (MediaItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (title != null) SectionTitle(title)
        val first = items.firstOrNull()?.let { targets.getOrPut("$prefix:${it.id}") { FocusRequester() } }
        // Room around each card for its focus lift and shadow; the bleed keeps the first card aligned with titles.
        LazyRow(Modifier.testTag(prefix).bleed(RowBleed).then(if (first != null) Modifier.focusRestorer(first) else Modifier.focusRestorer()),
            state = scroll, contentPadding = PaddingValues(horizontal = RowBleed, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            itemsIndexed(items, key = { _, it -> it.id }) { index, item ->
                val key = "$prefix:${item.id}"
                val rowScope = rememberCoroutineScope()
                val compact = LocalConfiguration.current.screenHeightDp < 400
                val episodeRow = prefix == "Home:resume"
                PosterCard(onClick = { onOpen(item) }, label = item.playbackTitle, modifier = Modifier.width(
                    if (episodeRow) { if (compact) 208.dp else 260.dp } else if (compact) 112.dp else 140.dp)
                    .focusRequester(targets.getOrPut(key) { FocusRequester() })
                    .onFocusChanged {
                        if (it.hasFocus) {
                            onFocused(key)
                            // Keep one whole card to the left of focus, never a sliver.
                            if (index > 0) rowScope.launch { scroll.animateScrollToItem(index - 1) }
                        }
                    },
                    image = {
                        Artwork(item, session, role = if (episodeRow) ArtworkRole.THUMBNAIL else ArtworkRole.POSTER,
                            imageWidth = if (episodeRow) 640 else 420,
                            modifier = Modifier.fillMaxWidth().aspectRatio(if (episodeRow) 16f / 9 else 2f / 3))
                        if (item.progress > 0) ProgressBar(item.progress, Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), track = Color(0x66FFFFFF))
                    }) { focused ->
                    Text(item.title, color = if (focused) StarfishColors.Ink else StarfishColors.Ink.copy(alpha = .86f),
                        fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (item.type == "Episode") listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · ")
                        else listOfNotNull(item.year?.toString(), if (item.type == "Series") "Series" else item.timeLeft()?.takeIf { item.progress > 0 }).joinToString(" · "),
                        color = StarfishColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = if (episodeRow) 2 else 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

internal val RowBleed = 24.dp
