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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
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

/**
 * Home works like a streaming service's: at the top, a hero with the navigation bar. Moving into the rows hides
 * both; a spotlight panel then names the focused title, its artwork fills the background, and the focused row
 * always sits at the same height just below the panel, so the eye never has to hunt for focus.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun BrowseScreen(state: LibraryState, model: LibraryModel, page: String,
    focusTargets: MutableMap<String, FocusRequester>, onFocused: (String) -> Unit, onDiscover: () -> Unit, onHome: () -> Unit = {},
    onRowsMode: (Boolean) -> Unit = {}, onSpotlight: (MediaItem?) -> Unit = {}) {
    val session = state.session ?: return
    val home = page == "Home"
    val titles = if (home) state.items else state.favorites
    val column = rememberLazyListState()
    val library = rememberLazyListState()
    val resume = rememberLazyListState()
    val featured = if (home) homeFeatured(titles, state.resume) else null
    val shelves = remember(titles, state.resume, featured?.id) { homeShelves(titles, state.resume, featured) }
    // Each row keeps its own scroll position across recomposition and return from a title.
    val shelfScroll = remember { mutableMapOf<String, LazyListState>() }
    val density = LocalDensity.current
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val compact = screenHeight < 400
    val margin = with(density) { 6.dp.toPx() }
    val focusScroll = remember(margin) { TvSafeBringIntoViewSpec(margin) }

    // Which row holds focus; null while focus is on the hero. Saved so returning from a title keeps the layout.
    var focusedRow by rememberSaveable { mutableStateOf<String?>(null) }
    // Read only by SpotlightPanel, so moving along a row recomposes the panel, not all of Home.
    val focusedId = rememberSaveable { mutableStateOf<String?>(null) }
    val rowOrder = remember(state.resume.isNotEmpty(), shelves) {
        listOfNotNull("resume".takeIf { state.resume.isNotEmpty() }) + shelves.map { it.key } }
    val rows = home && focusedRow != null
    // Resume entries win over shelf copies of the same title, as they carry the latest position.
    val byId = remember(state.resume, shelves) { (shelves.flatMap { it.items } + state.resume).associateBy { it.id } }
    LaunchedEffect(rows) { onRowsMode(rows) }

    val panel = (screenHeight * if (compact) .34f else .38f).dp
    // The focused card's top sits below the panel by the row's title and focus room (see BrowseRow).
    val pivot = with(density) { (panel + 50.dp).toPx() }
    val pinned = remember { PivotBringIntoViewSpec(focusScroll) }
    pinned.pivot = if (rows) pivot else null
    fun rowFocused(row: String, item: MediaItem) { pinned.pivot = pivot; focusedRow = row; focusedId.value = item.id }

    // Back from the rows returns to the top of Home, as on other TV apps; Back there leaves as usual.
    val backScope = rememberCoroutineScope()
    androidx.activity.compose.BackHandler(enabled = rows) {
        backScope.launch {
            column.animateScrollToItem(0)
            withFrameNanos {}
            val target = focusTargets["Home:hero:${featured?.id}"]
            if (target == null || runCatching { target.requestFocus() }.isFailure) { focusedRow = null; focusedId.value = null }
        }
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides if (home) pinned else focusScroll) {
        LazyColumn(Modifier.testTag("browse:$page"), state = column,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(bottom = if (home) (screenHeight * .5f).dp else 32.dp)) {
            if (!home) item(key = "heading") { Text("My List", fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp) }
            if (state.error != null && titles.isNotEmpty()) item(key = "error") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusLine(state.error!!, StarfishColors.Error, R.drawable.ic_attention, size = 16)
                    BrowseButton("Retry", { model.refresh(force = true) })
                }
            }
            // Only worth saying when the server could not be reached; a normal start refreshes it in a moment.
            if (state.cached && state.error != null) item(key = "saved") {
                Text("Saved library${state.cachedAt?.let { ", checked ${metadataTime(it)}" }.orEmpty()}", color = Secondary, fontSize = 14.sp)
            }
            if (home) {
                if (featured != null) item(key = "hero") {
                    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
                    val key = "Home:hero:${featured.id}"
                    val heroScope = rememberCoroutineScope()
                    val heroView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                    // Focus bring-into-view only reveals the button; also request the whole hero (title and
                    // synopsis). A separate scroll call would be cancelled by the focus scroll; this request is
                    // satisfied together with it.
                    fun showHero() { pinned.pivot = null; focusedRow = null; focusedId.value = null; heroScope.launch { heroView.bringIntoView() } }
                    // Coming up from the rows lands on the main action, not whichever button is nearest the card.
                    val primary = focusTargets.target(key)
                    val info = focusTargets.target("$key:info")
                    val infoOnly = state.busy || (featured.type != "Series" && featured.location in setOf("Virtual", "Offline"))
                    val shown by androidx.compose.animation.core.animateFloatAsState(if (rows) 0f else 1f, label = "hero")
                    Box(Modifier.bringIntoViewRequester(heroView).graphicsLayer { alpha = shown }
                        .focusProperties { enter = { if (infoOnly) info else primary } }.focusGroup()) {
                    FeaturedTitle(featured, session, state.busy,
                        Modifier.focusRequester(primary)
                            .onFocusChanged { if (it.isFocused) { onFocused(key); showHero() } },
                        secondaryModifier = Modifier.focusRequester(info)
                            .onFocusChanged { if (it.isFocused) { onFocused("$key:info"); showHero() } },
                        onPlay = { if (featured.type == "Series") model.select(featured) else model.play(featured) },
                        onOpen = { model.select(featured) })
                    }
                    }
                }
                if (state.resume.isNotEmpty()) item(key = "resume") {
                    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
                        RowShade(rows && rowOrder.indexOf(focusedRow) > rowOrder.indexOf("resume")) {
                            BrowseRow("Continue watching", state.resume, session, resume, "Home:resume", focusTargets, onFocused, model::select,
                                onFocusItem = { rowFocused("resume", it) })
                        }
                    }
                }
            }
            if (home) for (shelf in shelves) item(key = shelf.key) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
                    RowShade(rows && rowOrder.indexOf(focusedRow) > rowOrder.indexOf(shelf.key)) {
                        BrowseRow(shelf.title, shelf.items, session, shelfScroll.getOrPut(shelf.key) { LazyListState() },
                            "Home:${shelf.key}", focusTargets, onFocused, model::select, onFocusItem = { rowFocused(shelf.key, it) })
                    }
                }
            }
            if (!home && titles.isNotEmpty()) item(key = "library") {
                BrowseRow(null, titles, session, library, "$page:library", focusTargets, onFocused, model::select, captions = true)
            }
            // Home's first load shows the splash (see StarfishContent); a later reload keeps what is on screen.
            if (!home && state.loading && titles.isEmpty()) item(key = "loading") {
                Text("Loading your list…", color = Secondary, fontSize = 18.sp, modifier = Modifier.padding(vertical = 24.dp))
            }
            if (!state.loading && titles.isEmpty() && (!home || state.resume.isEmpty())) item(key = "empty") {
                Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val unavailable = state.error != null
                    Text(if (home) { if (unavailable) "Your library is unavailable" else "Your library is empty" }
                        else { if (unavailable) "Your list is unavailable" else "Your list is waiting" }, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(state.error ?: if (home) "Find something to request in Search, or refresh after you add films to Jellyfin."
                        else "Save a title from its details. It will be waiting here when you’re ready.", color = Secondary, fontSize = 17.sp, lineHeight = 24.sp)
                    // My List saves library titles, so its empty state leads back to the library.
                    BrowseButton(if (unavailable) "Refresh library" else if (home) "Go to Search" else "Browse your library",
                        if (unavailable) ({ model.refresh(force = true) }) else if (home) onDiscover else onHome, primary = true)
                }
            }
            if (home && titles.size < minOf(state.total, 200)) item(key = "more") {
                CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
                    BrowseButton(if (state.loading) "Loading…" else "More titles", model::loadMore, enabled = !state.loading)
                }
            }
            if (home && titles.size >= 200 && state.total > 200) item(key = "search") {
                CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
                    BrowseButton("Search the rest of your library", onDiscover)
                }
            }
        }
        }
        if (home) SpotlightPanel({ if (rows) byId[focusedId.value] else null }, featured, rows, session, compact,
            Modifier.height(panel), onSpotlight)
    }
}

/**
 * The panel naming the focused card, and the backdrop choice. Its own scope: moving along a row recomposes
 * only this.
 */
@Composable
private fun SpotlightPanel(focus: () -> MediaItem?, featured: MediaItem?, rows: Boolean, session: Session, compact: Boolean,
    modifier: Modifier, onSpotlight: (MediaItem?) -> Unit) {
    // The key press's own frame recomposes the two cards and starts their lift; the panel's new title, facts and
    // synopsis (text layout, a logo request) follow a frame later. Together they overrun a TV's 16.7 ms frame;
    // apart, each fits, and the 16 ms the panel waits is not visible.
    val latest by rememberUpdatedState(focus)
    var focused by remember { mutableStateOf(focus()) }
    LaunchedEffect(Unit) {
        snapshotFlow { latest() }.collect { next ->
            if (next?.id != focused?.id) { withFrameNanos {}; withFrameNanos {} }
            focused = next
        }
    }
    // The picture follows focus after a short pause, so a quick run along a row does not load every backdrop.
    val spotlight = focused ?: featured
    LaunchedEffect(spotlight?.id) { if (rows) kotlinx.coroutines.delay(380); onSpotlight(spotlight) }
    val shown by androidx.compose.animation.core.animateFloatAsState(if (focused != null) 1f else 0f, label = "spotlight")
    // Only whether it shows is read here; the fade itself is read in the layer, not on each frame here.
    val present by remember { derivedStateOf { shown > 0f } }
    // Keep the last title on screen while the panel fades out.
    val last = remember { arrayOfNulls<MediaItem>(1) }
    if (focused != null) last[0] = focused
    last[0]?.takeIf { present }?.let { item ->
        Spotlight(item, session, compact, modifier.graphicsLayer { alpha = shown })
    }
}

/** A row above the focused one fades away under the spotlight panel; it stays in place so Up still reaches it. */
@Composable
private fun RowShade(hidden: Boolean, content: @Composable () -> Unit) {
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (hidden) 0f else 1f, label = "row")
    Box(Modifier.graphicsLayer { this.alpha = alpha; compositingStrategy = CompositingStrategy.ModulateAlpha }) { content() }
}

/** What the focused card is: its logo, the facts that decide a pick, and a synopsis that ends on a sentence. */
@Composable
private fun Spotlight(item: MediaItem, session: Session, compact: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxWidth(if (compact) .8f else .52f).padding(top = if (compact) 4.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        TitleIdentity(item, session, compact, height = if (compact) 44.dp else 72.dp, maxWidth = 320.dp,
            textSize = if (compact) 24.sp else 36.sp)
        val facts = spotlightFacts(item)
        if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = StarfishColors.Secondary, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (item.overview.isNotBlank()) Text(briefOverview(item.overview, if (compact) 110 else 160),
            color = StarfishColors.Ink.copy(alpha = .84f), fontSize = 16.sp, lineHeight = 23.sp,
            maxLines = if (compact) 2 else 3, overflow = TextOverflow.Ellipsis)
    }
}

/** Year, length or time left, age rating, score and the first genres, in the order people scan them. */
internal fun spotlightFacts(item: MediaItem): List<String> = buildList {
    if (item.type == "Episode") listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · ").takeIf(String::isNotBlank)?.let(::add)
    item.year?.let { add(it.toString()) }
    (item.timeLeft()?.takeIf { item.progress > 0 } ?: item.runtimeLabel())?.let(::add)
    if (item.type == "Series") add("Series")
    item.officialRating?.takeIf(String::isNotBlank)?.let(::add)
    item.communityRating?.takeIf { it > 0 }?.let { add("★ " + String.format(java.util.Locale.ROOT, "%.1f", it)) }
    item.genres.take(2).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ") { g -> if (g == "Science Fiction") "Sci-fi" else g }) }
}

/**
 * Pins a focused card at [pivot] pixels from the top of Home's list. With no pivot (focus on the hero),
 * it falls back to [fallback], which only scrolls far enough to show what gained focus.
 */
internal class PivotBringIntoViewSpec(private val fallback: androidx.compose.foundation.gestures.BringIntoViewSpec) :
    androidx.compose.foundation.gestures.BringIntoViewSpec {
    var pivot: Float? = null
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        pivot?.let { offset - it } ?: fallback.calculateScrollDistance(offset, size, containerSize)
}

@Composable
private fun FeaturedTitle(item: MediaItem, session: Session, busy: Boolean, primaryModifier: Modifier,
    secondaryModifier: Modifier, onPlay: () -> Unit, onOpen: () -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 400
    // The artwork is drawn full-bleed behind the whole page by the shell; this is only the copy.
    Column(Modifier.fillMaxWidth(if (compact) .9f else .56f).heightIn(min = if (compact) 180.dp else 240.dp)
        .padding(top = if (compact) 8.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp, Alignment.Bottom)) {
        Eyebrow(if (item.resumeTicks > 0) "Continue watching" else if (item.userData.played) "In your library"
            else addedLabel(item.dateCreated, System.currentTimeMillis()) ?: "New in your library")
        TitleIdentity(item, session, compact)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val metadata = spotlightFacts(item)
            if (metadata.isNotEmpty()) Text(metadata.joinToString("  ·  "), color = StarfishColors.Secondary, fontSize = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (item.audioLanguages.size > 1) Badge(item.audioLanguages.joinToString(" · ") { languageName(it) })
        }
        if (!compact && item.overview.isNotBlank()) Text(briefOverview(item.overview, 170), color = StarfishColors.Ink.copy(alpha = .82f),
            fontSize = 17.sp, lineHeight = 25.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp)) {
            val available = item.type == "Series" || item.location !in setOf("Virtual", "Offline")
            val resuming = available && !busy && item.type != "Series" && item.resumeTicks > 0
            BrowseButton(if (busy) "Preparing…" else if (!available) "Unavailable" else if (item.type == "Series") "Episodes" else if (item.resumeTicks > 0) "Resume" else "Play",
                onPlay, primaryModifier, enabled = !busy && available, primary = true,
                icon = if (available && item.type != "Series") R.drawable.ic_player_play else null,
                progress = if (resuming) item.progress else null, detail = if (resuming) item.timeLeft() else null)
            BrowseButton("More info", onOpen, secondaryModifier, icon = R.drawable.ic_player_info)
        }
    }
}

/**
 * Full-bleed artwork behind Home: the hero's, then whichever title the rows spotlight. A new picture fades in
 * over the old one. The left and bottom are darkened so text and rows stay readable on any artwork.
 */
@Composable
internal fun HomeBackdrop(item: MediaItem, session: Session, onReady: () -> Unit = {}) {
    // The picture fills the whole screen, edge to edge, and is requested at the screen's width.
    val imageWidth = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceAtMost(1920)
    // One cached layer: while focus moves and rows scroll, each frame draws one texture instead of the picture
    // plus two full-screen gradients. It is redrawn only when the picture changes.
    Box(Modifier.fillMaxSize()
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            // Dark only where text sits: a wash from the left behind the title, a fade at the top behind the
            // bar and one at the bottom behind the rows. The rest of the picture stays at full strength.
            // Light: the picture should read edge to edge. Just enough behind the title and synopsis to keep them
            // legible over a bright frame; gone by the middle of the screen.
            val across = Brush.horizontalGradient(0f to Canvas.copy(alpha = .62f), .3f to Canvas.copy(alpha = .38f),
                .5f to Canvas.copy(alpha = .1f), .62f to Color.Transparent)
            val down = Brush.verticalGradient(0f to Canvas.copy(alpha = .5f), .16f to Color.Transparent,
                .5f to Color.Transparent, .92f to Canvas)
            // The canvas first, inside the layer: the page draws no fill under Home (see StarfishContent), and
            // this one is painted only when the picture changes, not on every frame.
            onDrawWithContent { drawRect(Canvas); drawContent(); drawRect(across); drawRect(down) }
        }) {
        androidx.compose.animation.Crossfade(item, label = "backdrop",
            animationSpec = androidx.compose.animation.core.tween(450)) { shown ->
            StageArt(shown, session, imageWidth, Modifier.fillMaxSize(), onSettled = onReady)
        }
    }
}

@Composable
internal fun BrowseRow(title: String?, items: List<MediaItem>, session: Session, scroll: androidx.compose.foundation.lazy.LazyListState,
    prefix: String, targets: MutableMap<String, FocusRequester>, onFocused: (String) -> Unit, onOpen: (MediaItem) -> Unit,
    onFocusItem: (MediaItem) -> Unit = {}, captions: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (title != null) SectionTitle(title)
        // Room around each card for its focus lift and shadow; the bleed keeps the first card aligned with titles.
        // The row remembers its last card. No fallback: a fallback would also override a direct request for a
        // particular card, such as returning to the title just closed.
        LazyRow(Modifier.testTag(prefix).bleed(RowBleed).focusRestorer(),
            state = scroll, contentPadding = PaddingValues(horizontal = RowBleed, vertical = 20.dp),
            // A gap as wide as the bleed puts the card left of the first whole one fully out of view, never a sliver.
            horizontalArrangement = Arrangement.spacedBy(RowBleed)) {
            itemsIndexed(items, key = { _, it -> it.id }) { index, item ->
                val key = "$prefix:${item.id}"
                val rowScope = rememberCoroutineScope()
                val compact = LocalConfiguration.current.screenHeightDp < 400
                val wide = prefix == "Home:resume"
                val width = if (wide) { if (compact) 200.dp else 260.dp } else if (compact) 112.dp else 140.dp
                // Artwork is requested at the card's focused size: sharp when lifted, no bigger than drawn.
                val pixels = with(LocalDensity.current) { (width * FocusedScale).roundToPx() }
                PosterCard(onClick = { onOpen(item) }, label = item.playbackTitle, modifier = Modifier.width(width)
                    .focusRequester(targets.target(key))
                    .onFocusChanged {
                        if (it.hasFocus) {
                            onFocused(key)
                            onFocusItem(item)
                            // Keep one whole card to the left of focus, never a sliver.
                            if (index > 0) rowScope.launch { scroll.animateScrollToItem(index - 1) }
                        }
                    },
                    image = { if (wide) ResumeArt(item, session, pixels) else {
                        Artwork(item, session, role = ArtworkRole.POSTER,
                            imageWidth = pixels, fill = true, modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3))
                        // Episodes carry their own score; a series poster shows the series', like any title.
                        if (item.type != "Episode") RatingPill(item.communityRating, Modifier.align(Alignment.TopStart).padding(7.dp))
                    } },
                    caption = if (!captions) null else { focused ->
                        Text(item.title, color = if (focused) StarfishColors.Ink else StarfishColors.Ink.copy(alpha = .86f),
                            fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (item.type == "Episode") listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · ")
                            else listOfNotNull(item.year?.toString(), if (item.type == "Series") "Series" else item.timeLeft()?.takeIf { item.progress > 0 }).joinToString(" · "),
                            color = StarfishColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    })
            }
        }
    }
}

/**
 * Large artwork behind copy. Wide artwork fills [modifier]'s frame. A title with only a portrait poster keeps
 * the poster's own shape and resolution at the frame's right edge, fading into the page on its left and bottom,
 * instead of being enlarged and cropped into a blurry slice.
 */
@Composable
internal fun StageArt(item: MediaItem, session: Session, imageWidth: Int, modifier: Modifier, fade: Color = Canvas,
    onSettled: () -> Unit = {}) {
    val role = if (item.type == "Episode") ArtworkRole.THUMBNAIL else ArtworkRole.BACKDROP
    if (item.artwork(role)?.portrait != true) {
        Artwork(item, session, role = role, imageWidth = imageWidth, fill = true, alignment = Alignment.TopEnd, modifier = modifier,
            onSettled = onSettled)
        return
    }
    Box(modifier) {
        Box(Modifier.fillMaxHeight().aspectRatio(2f / 3).align(Alignment.TopEnd).drawWithCache {
            val left = Brush.horizontalGradient(0f to fade, .45f to fade.copy(alpha = 0f))
            val bottom = Brush.verticalGradient(.7f to fade.copy(alpha = 0f), 1f to fade)
            onDrawWithContent { drawContent(); drawRect(left); drawRect(bottom) }
        }) {
            // Requested at the size it is drawn, so it is never scaled past the source.
            Artwork(item, session, role = role, imageWidth = (imageWidth * .45f).toInt(), fill = true, modifier = Modifier.fillMaxSize(),
                onSettled = onSettled)
        }
    }
}

/**
 * A "Continue watching" card: the film's wide artwork (an episode's own still), its title logo, and how far
 * you got. A film with only a portrait poster shows it whole at the card's right edge.
 */
@Composable
private fun BoxScope.ResumeArt(item: MediaItem, session: Session, imageWidth: Int) {
    // The card already fills with Surface; no second fill under the picture.
    StageArt(item, session, imageWidth, Modifier.fillMaxWidth().aspectRatio(16f / 9), fade = StarfishColors.Surface)
    Box(Modifier.matchParentSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color(0xD9000000))))
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardLogo(item, session)
        if (item.progress > 0) ProgressBar(item.progress, Modifier.fillMaxWidth(), track = Color(0x59FFFFFF))
    }
}

/** The title's logo, small, for a card; its name in type when there is none. */
@Composable
private fun CardLogo(item: MediaItem, session: Session) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val request = remember(item, session) { dev.starfish.platform.artworkRequest(context, item, session, false, 360, ArtworkRole.LOGO) }
    var loaded by remember(request) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(.72f).height(34.dp), contentAlignment = Alignment.BottomStart) {
        if (!loaded) Text(if (item.type == "Episode") item.seriesName ?: item.title else item.title, fontSize = 16.sp, lineHeight = 20.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (request != null) coil.compose.AsyncImage(request, contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit, alignment = Alignment.BottomStart,
            onSuccess = { loaded = true }, onError = { loaded = false }, modifier = Modifier.fillMaxSize())
    }
}

internal val RowBleed = 24.dp
