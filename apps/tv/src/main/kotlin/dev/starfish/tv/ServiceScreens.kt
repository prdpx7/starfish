package dev.starfish.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.focusable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Border
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.starfish.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

private val Secondary = StarfishColors.Secondary
private val AttentionStages =
    setOf(
        "failed",
        "import_failed",
        "stalled",
        "unknown",
        "not_found",
        "rejected",
        "indexer_error",
        "search_error",
    )

private fun statusColor(stage: String) =
    when {
        stage == "ready" -> StarfishColors.Success
        stage in AttentionStages -> StarfishColors.Warning
        else -> StarfishColors.Ink
    }

@Composable
fun DiscoverScreen(state: LibraryState, model: LibraryModel, onSettings: () -> Unit = {},
    focusTargets: MutableMap<String, FocusRequester> = remember { mutableMapOf() }, onFocused: (String) -> Unit = {}) {
    val libraryScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    val compact = LocalConfiguration.current.screenHeightDp < 400
    LaunchedEffect(state.session?.seerrConnected) {
        if (state.session?.seerrConnected == true) model.discover(state.query)
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Input(state.query, { if (it != state.query) model.discover(it) }, "Search movies and shows",
                Modifier.widthIn(max = 680.dp).fillMaxWidth(), leading = R.drawable.ic_search, hintOnly = true,
                last = true, onSubmit = { focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) })
        }
        if (state.searching) Text("Searching…", color = Secondary, fontSize = 15.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        if (state.session?.seerrConnected != true) {
            StatusLine("Searching your library only. Connect Seerr in Settings to find and request new titles.",
                Secondary, R.drawable.ic_player_info)
            BrowseButton("Connect Seerr in Settings", onSettings)
            state.session?.let { session ->
                BrowseRow("In your library", state.search, session, libraryScroll, "Discover:library", focusTargets, onFocused, model::select, captions = true)
            }
            if (state.librarySearchError != null) {
                StatusLine(state.librarySearchError.orEmpty(), StarfishColors.Error, R.drawable.ic_attention)
                BrowseButton("Retry library search", { model.search(state.query) })
            } else if (!state.searching && state.query.isNotBlank() && state.search.isEmpty()) {
                Text("No matches in your library.", color = Secondary)
            }
        } else {
            if (state.query.isNotBlank()) {
                if (state.search.isNotEmpty() || state.librarySearchError != null) {
                    SectionTitle("In your library")
                    if (state.librarySearchError != null) {
                        StatusLine(state.librarySearchError.orEmpty(), StarfishColors.Error, R.drawable.ic_attention)
                        BrowseButton("Retry library search", { model.search(state.query) })
                    }
                    state.session?.let { session ->
                        if (state.search.isNotEmpty())
                            BrowseRow(null, state.search, session, libraryScroll, "Discover:library", focusTargets, onFocused, model::select, captions = true)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // A match can already be on the server but outside this account's libraries; only promise
                // "not in your library" when none of the matches is.
                val onServer = state.query.isNotBlank() && state.catalog.any { it.status == 5 || it.status == 4 }
                SectionTitle(if (state.query.isBlank()) "Popular to request" else if (onServer) "From the catalog" else "Not in your library yet")
                Text("Choose a title to request it. It joins your library when it’s ready.", color = Secondary, fontSize = 15.sp)
            }
            state.catalogCachedAt?.let { Text("Saved results, checked ${metadataTime(it)}", color = Secondary, fontSize = 14.sp) }
            if (state.catalogError != null) {
                StatusLine(state.catalogError.orEmpty(), StarfishColors.Error, R.drawable.ic_attention)
                BrowseButton("Retry discovery", { model.discover(state.query, force = true) }, enabled = !state.searching)
            }
            val catalogRow = androidx.compose.foundation.lazy.rememberLazyListState()
            val catalogItems = state.catalog.filterNot { title -> state.search.any { local ->
                local.type == (if (title.type == "tv") "Series" else "Movie") &&
                    local.providerIds.any { it.key.equals("Tmdb", true) && it.value == title.id.toString() }
            } }
            // First entry from the search field starts at the first title, later entries restore.
            val firstCatalog = catalogItems.firstOrNull()?.let { focusTargets.target("Discover:catalog:${it.type}:${it.id}") }
            LazyRow(
                Modifier.bleed(RowBleed).then(if (firstCatalog != null) Modifier.focusRestorer(firstCatalog) else Modifier),
                state = catalogRow,
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                contentPadding = PaddingValues(horizontal = RowBleed, vertical = 20.dp),
            ) {
                itemsIndexed(catalogItems, key = { _, it -> "${it.type}:${it.id}" }) { index, item ->
                    val target = "Discover:catalog:${item.type}:${item.id}"
                    CatalogPoster(item, compact, { model.selectCatalog(item) },
                        Modifier.focusRequester(focusTargets.target(target))
                            .onFocusChanged {
                                if (it.hasFocus) {
                                    onFocused(target)
                                    // Keep one whole card to the left of focus, never a sliver.
                                    scope.launch { catalogRow.animateScrollToItem(maxOf(0, index - 1)) }
                                }
                            })
                }
            }
            if (!state.searching && state.catalog.isEmpty() && state.catalogError == null) {
                Text(when {
                    state.query.isBlank() -> "No catalog titles are available right now."
                    state.librarySearchError != null -> "No catalog matches. The library search failed, so try again."
                    state.search.isNotEmpty() -> "No additional catalog matches."
                    else -> "No catalog matches. Try a different title or check again."
                }, color = Secondary)
                BrowseButton("Check catalog again", { model.discover(state.query, force = true) })
            }
        }
    }
}

/** A Seerr (TMDB) title as a poster card with its request status; opens the title's request page. */
@Composable
internal fun CatalogPoster(item: CatalogTitle, compact: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PosterCard(
        onClick = onClick, label = item.name,
        modifier = modifier.width(if (compact) 112.dp else 140.dp),
        image = {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(StarfishColors.SurfaceRaised)) {
                Text(item.name, fontSize = 16.sp, maxLines = 3, color = StarfishColors.Secondary, modifier = Modifier.padding(12.dp))
                if (item.posterPath != null)
                    AsyncImage("https://image.tmdb.org/t/p/w342${item.posterPath}", null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            CatalogBadge(item.status, Modifier.align(Alignment.TopEnd).padding(8.dp))
            RatingPill(item.rating, Modifier.align(Alignment.TopStart).padding(7.dp))
        },
    ) { focused ->
        Text(item.name, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
            color = if (focused) StarfishColors.Ink else StarfishColors.Ink.copy(alpha = .86f),
            maxLines = if (compact) 3 else 2, overflow = TextOverflow.Ellipsis)
        Text(listOf(item.year, if (item.type == "tv") "Series" else "Movie").filter { it.isNotBlank() }.joinToString(" · "),
            color = Secondary, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * Seerr media status on the poster, only where it is news: on your server, or already requested. Requestable is
 * the normal case in the catalog, so it gets no mark (a "+" on every poster said nothing and covered titles);
 * screen readers still hear it.
 */
@Composable
private fun CatalogBadge(status: Int?, modifier: Modifier) {
    val (icon, description, tint) = when (status) {
        5, 4 -> Triple(R.drawable.ic_check, if (status == 5) "On your server" else "Partly on your server", StarfishColors.Success)
        2, 3 -> Triple(R.drawable.ic_clock, "Requested", StarfishColors.Warning)
        else -> { Box(modifier.semantics { contentDescription = "Can be requested" }); return }
    }
    Box(modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xB3141418))
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        androidx.tv.material3.Icon(androidx.compose.ui.res.painterResource(icon), null, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatalogDetail(state: LibraryState, model: LibraryModel) {
    val title = state.catalogTitle!!
    var selectedSeasons by remember(title.id) { mutableStateOf(emptySet<Int>()) }
    var profiles by remember(title.id) { mutableStateOf<List<MovieRequestProfile>?>(null) }
    var selectedProfile by remember(title.id) { mutableStateOf<MovieRequestProfile?>(null) }
    var profilesLoading by remember(title.id) { mutableStateOf(false) }
    var profilesError by remember(title.id) { mutableStateOf<String?>(null) }
    var expanded by remember(title.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val backFocus = remember { FocusRequester() }
    val primaryFocus = remember(title.id) { FocusRequester() }
    val firstProfileFocus = remember(title.id) { FocusRequester() }
    val compact = LocalConfiguration.current.screenHeightDp < 400
    BackHandler { model.closeCatalog() }
    // Land on the main action once availability is known; Back is one press up. The request button is
    // disabled while versions load, so try again when loading ends instead of settling on Back.
    LaunchedEffect(title.id, title.availability, profilesLoading) {
        if (profilesLoading) return@LaunchedEffect
        withFrameNanos {}
        if (runCatching { primaryFocus.requestFocus() }.isFailure) runCatching { backFocus.requestFocus() }
    }
    val requestable = title.availability !in setOf("checking", "unconfirmed", "requested") && title.jellyfinItemId == null
    fun loadProfiles() {
        profilesLoading = true; profilesError = null
        scope.launch {
            try { profiles = model.movieRequestProfiles() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { profilesError = "Couldn’t load versions. Check your Seerr connection, then retry." }
            finally { profilesLoading = false }
        }
    }
    // Versions are part of the decision, so show them up front instead of behind a button.
    LaunchedEffect(title.id, requestable) { if (requestable && title.type == "movie" && profiles == null) loadProfiles() }
    Box(Modifier.fillMaxSize()) {
        if (title.backdropPath != null) AsyncImage("https://image.tmdb.org/t/p/w1280${title.backdropPath}", null,
            contentScale = ContentScale.Crop, alignment = Alignment.TopEnd, modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to StarfishColors.Canvas.copy(alpha = .96f), .45f to StarfishColors.Canvas.copy(alpha = .88f),
            1f to StarfishColors.Canvas.copy(alpha = .55f))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(.5f to Color.Transparent, 1f to StarfishColors.Canvas)))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 56.dp, vertical = if (compact) 16.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
            item { BrowseButton("Back", { model.closeCatalog() }, Modifier.focusRequester(backFocus), navigation = true, icon = R.drawable.ic_player_back) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    if (!compact) Box(Modifier.width(160.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)).background(StarfishColors.SurfaceRaised)) {
                        title.posterPath?.let { AsyncImage("https://image.tmdb.org/t/p/w342$it", null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when {
                            title.jellyfinItemId != null -> StatusLine("In your library", StarfishColors.Success, R.drawable.ic_check, size = 14)
                            title.availability == "requested" -> StatusLine("Already requested", StarfishColors.Warning, R.drawable.ic_clock, size = 14)
                            title.availability == "checking" -> StatusLine("Checking your library…", Secondary, R.drawable.ic_clock, size = 14)
                            title.availability == "unconfirmed" -> StatusLine("Library not checked", StarfishColors.Warning, R.drawable.ic_attention, size = 14)
                            else -> Eyebrow("Not in your library yet")
                        }
                        Text(title.name, fontSize = if (compact) 30.sp else 42.sp, lineHeight = if (compact) 34.sp else 46.sp,
                            fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(title.year, if (title.type == "tv") "Series" else "Movie").filter { it.isNotBlank() }.joinToString("  ·  "),
                            color = Secondary, fontSize = 16.sp)
                        if (title.overview.isNotBlank()) Text(title.overview, color = StarfishColors.Ink.copy(alpha = .84f), fontSize = 16.sp, lineHeight = 23.sp,
                            maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                        // Once opened the synopsis stays open; focus returns to the main action.
                        if (title.overview.length > 200 && !expanded) BrowseButton("Read more", {
                            if (runCatching { primaryFocus.requestFocus() }.isFailure) runCatching { backFocus.requestFocus() }
                            expanded = true
                        }, navigation = true)
                    }
                }
            }
            if (state.error != null) item { StatusLine(state.error!!, StarfishColors.Error, R.drawable.ic_attention) }
            when {
                title.availability == "checking" -> {}
                title.availability == "unconfirmed" -> {
                    item { Text("We couldn’t confirm whether you already have this. Check again before requesting another copy.", color = Secondary, fontSize = 16.sp) }
                    item { BrowseButton("Check library again", { model.refreshCatalog() }, Modifier.focusRequester(primaryFocus), enabled = !state.busy, primary = true) }
                }
                title.jellyfinItemId != null ->
                    item { BrowseButton("Open in your library", { model.openAvailable(title) }, Modifier.focusRequester(primaryFocus), primary = true, icon = R.drawable.ic_player_play) }
                title.availability == "requested" -> {
                    item { Text("It will appear in your library when it’s ready.", color = Secondary, fontSize = 16.sp) }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            title.requestId?.let { id -> BrowseButton("View progress", { model.openCatalogRequest(id) }, Modifier.focusRequester(primaryFocus), enabled = !state.busy, primary = true) }
                            BrowseButton("Check library again", { model.refreshCatalog() })
                        }
                    }
                }
                else -> {
                    if (title.type == "tv") {
                        item { Text("Choose seasons", color = Secondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                        item {
                            LazyRow(Modifier.bleed(RowBleed), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = RowBleed, vertical = 6.dp)) {
                                items(title.seasons, key = { it }) { season ->
                                    BrowseButton("Season $season", {
                                        selectedSeasons = if (season in selectedSeasons) selectedSeasons - season else selectedSeasons + season
                                    }, selected = season in selectedSeasons, icon = if (season in selectedSeasons) R.drawable.ic_check else null)
                                }
                            }
                        }
                    } else if (profiles?.isEmpty() != true) {
                        // An empty list means this viewer has no version choice; the request uses the server default.
                        item { Text("Choose a version", color = Secondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                        item {
                            when {
                                profilesLoading -> Text("Loading versions…", color = Secondary, fontSize = 15.sp)
                                profilesError != null -> Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusLine(profilesError!!, StarfishColors.Error, R.drawable.ic_attention)
                                    BrowseButton("Retry", ::loadProfiles)
                                }
                                else -> LazyRow(Modifier.bleed(RowBleed), horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    contentPadding = PaddingValues(horizontal = RowBleed, vertical = 8.dp)) {
                                    item(key = "default") {
                                        VersionCard("Server default", "Your server’s usual choice", selectedProfile == null,
                                            { selectedProfile = null; runCatching { primaryFocus.requestFocus() } }, Modifier.focusRequester(firstProfileFocus))
                                    }
                                    items(profiles.orEmpty(), key = { "${it.serverId}:${it.profileId}" }) { profile ->
                                        VersionCard(profile.name, profile.serverName.replaceFirstChar { it.uppercase() }, selectedProfile == profile,
                                            { selectedProfile = profile; runCatching { primaryFocus.requestFocus() } })
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            BrowseButton(
                                if (state.busy) "Sending request…" else if (title.type == "tv") "Request selected seasons" else "Request movie",
                                { model.submitRequest(title, selectedSeasons.sorted(), selectedProfile) },
                                Modifier.focusRequester(primaryFocus),
                                enabled = !state.busy && !profilesLoading && profilesError == null && (title.type != "tv" || selectedSeasons.isNotEmpty()),
                                primary = true, icon = R.drawable.ic_download)
                            Text("Seerr’s approval rules apply. Radarr checks the audio again when the file arrives.",
                                color = StarfishColors.Tertiary, fontSize = 14.sp, modifier = Modifier.widthIn(max = 380.dp))
                        }
                    }
                }
            }
            // Each title leads on to more like it; Back walks back through them.
            if (state.catalogRelated.isNotEmpty()) item(key = "more-like-this") {
                RequestableRow(state.catalogRelated, compact, heading = "More like this") { model.openRelatedCatalog(it) }
            }
        }
    }
}

/** One selectable version; the check mark, not colour alone, shows the choice. */
@Composable
private fun VersionCard(name: String, detail: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    androidx.tv.material3.Surface(onClick = onClick, modifier = modifier.width(230.dp).semantics { this.selected = selected },
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
            containerColor = if (selected) StarfishColors.GlassStrong else StarfishColors.Glass, contentColor = StarfishColors.Ink,
            focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(20.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (selected) androidx.tv.material3.LocalContentColor.current else Color.Transparent), contentAlignment = Alignment.Center) {
                    if (selected) androidx.tv.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_check), null,
                        tint = if (androidx.tv.material3.LocalContentColor.current == StarfishColors.Ink) StarfishColors.PrimaryText else Color.White,
                        modifier = Modifier.size(14.dp))
                    else Box(Modifier.fillMaxSize().border(1.5.dp, androidx.tv.material3.LocalContentColor.current.copy(alpha = .45f), androidx.compose.foundation.shape.CircleShape))
                }
            }
            Text(detail, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, color = androidx.tv.material3.LocalContentColor.current.copy(alpha = .62f))
        }
    }
}

@Composable
private fun RequestUpdates(model: LibraryModel, request: RequestStatus? = null) {
    val lifecycle = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(request)
    LaunchedEffect(lifecycle, request?.id) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val selected = latest
                if (selected == null) model.loadRequests(force = true) else model.selectRequest(selected)
                delay(if (selected == null) 30_000 else 10_000)
            }
        }
    }
}

private fun stageIcon(stage: String) = when {
    stage == "ready" || stage == "available_unconfirmed" -> R.drawable.ic_check
    stage in AttentionStages || stage == "denied" -> R.drawable.ic_attention
    stage in setOf("downloading", "importing", "scanning") -> R.drawable.ic_download
    else -> R.drawable.ic_clock
}

@Composable
fun RequestsScreen(state: LibraryState, model: LibraryModel, onSettings: () -> Unit = {},
    focusTargets: MutableMap<String, FocusRequester> = remember { mutableMapOf() }, onFocused: (String) -> Unit = {}) {
    if (state.session?.seerrConnected != true) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Your next watch", fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text("Connect your existing Seerr account to discover titles, request them and follow their progress. Your Jellyfin library works independently.",
                color = Secondary, fontSize = 18.sp, lineHeight = 26.sp)
            BrowseButton("Connect Seerr in Settings", onSettings, primary = true)
        }
        return
    }
    RequestUpdates(model)
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
        modifier = Modifier.widthIn(max = 900.dp),
    ) {
        item { Text("Requests", fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, modifier = Modifier.padding(bottom = 6.dp)) }
        state.requestsCachedAt?.let { item { Text("Saved requests, checked ${metadataTime(it)}", color = Secondary, fontSize = 14.sp) } }
        if (state.requestsError != null) item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusLine(state.requestsError.orEmpty(), StarfishColors.Error, R.drawable.ic_attention)
                BrowseButton("Retry requests", { model.loadRequests(force = true) }, enabled = !state.requestsLoading)
            }
        }
        if (state.requestsLoading && state.requests.isEmpty())
            item { Text("Checking your requests…", color = Secondary) }
        items(state.requests, key = { it.id }) { request ->
            val target = "Requests:${request.id}"
            androidx.tv.material3.Surface(onClick = { model.selectRequest(request) },
                modifier = Modifier.fillMaxWidth().focusRequester(focusTargets.target(target))
                    .onFocusChanged { if (it.isFocused) onFocused(target) },
                shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
                scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = StarfishColors.Surface,
                    contentColor = StarfishColors.Ink, focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText)) {
                val focusedRow = androidx.tv.material3.LocalContentColor.current != StarfishColors.Ink
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(56.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(StarfishColors.SurfaceRaised)) {
                        request.posterPath?.let {
                            AsyncImage("https://image.tmdb.org/t/p/w185$it", null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(request.title, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        StatusLine(requestLabel(request.stage), if (focusedRow) StarfishColors.PrimaryText.copy(alpha = .75f) else statusColor(request.stage),
                            stageIcon(request.stage), size = 14)
                        request.percent?.takeIf { it.isFinite() }?.let { percent ->
                            ProgressBar((percent / 100).toFloat(), Modifier.fillMaxWidth(.6f),
                                track = if (focusedRow) Color(0x1F000000) else StarfishColors.Glass,
                                fill = if (focusedRow) StarfishColors.PrimaryText else StarfishColors.TransferProgress)
                        }
                    }
                    androidx.tv.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_chevron_right), "Open",
                        modifier = Modifier.size(22.dp), tint = androidx.tv.material3.LocalContentColor.current.copy(alpha = .5f))
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (state.requestsStart > 0) BrowseButton("Newer requests", { model.loadRequests(force = true, start = maxOf(0, state.requestsStart - 20)) }, enabled = !state.requestsLoading)
                state.requestsNextStart?.let { next -> BrowseButton("Older requests", { model.loadRequests(force = true, start = next) }, enabled = !state.requestsLoading) }
            }
        }
        if (!state.requestsLoading && state.requests.isEmpty() && state.requestsError == null)
            item { Text("Your requests will appear here. Find something new in Search.", color = Secondary, fontSize = 18.sp) }
    }
}

@Composable
private fun TransferProgress(request: RequestStatus) {
    val percent = request.percent?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
    val transfer = request.transfer
    if (percent == null && transfer == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (percent != null) Text(
            if (request.progressStale) "Last confirmed: ${percent.toInt()}% downloaded"
            else "${percent.toInt()}% downloaded",
            fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        )
        if (percent != null) ProgressBar((percent / 100).toFloat(), Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            fill = if (request.progressStale) StarfishColors.Secondary else StarfishColors.TransferProgress, height = 6.dp)
        transfer?.let {
            val remaining = it.remainingBytes?.let(::transferBytes)
            val total = it.totalBytes?.let(::transferBytes)
            if (remaining != null) Text("$remaining remaining${total?.let { size -> " of $size" }.orEmpty()}", color = Secondary, fontSize = 15.sp)
            if (!request.progressStale) {
                val speed = it.bytesPerSecond?.let { value -> "${transferBytes(value)}/s" }
                val eta = it.etaSeconds?.let { value -> if (value < 60) "$value s" else if (value < 3600) "${value / 60} min" else "${value / 3600} h ${(value % 3600) / 60} min" }
                val detail = listOfNotNull(speed, eta?.let { value -> "about $value left, by qBittorrent’s estimate" }).joinToString(" · ")
                    .replaceFirstChar { c -> c.uppercase() }
                if (detail.isNotBlank()) Text(detail, color = Secondary, fontSize = 15.sp)
            }
            Text("${if (request.progressStale) "Last checked" else "Checked"} ${metadataTime(it.checkedAt)}", color = StarfishColors.Tertiary, fontSize = 13.sp)
        }
        if (request.progressStale && request.progressUpdatedAt != null)
            Text("Last update ${request.progressUpdatedAt}", color = Secondary, fontSize = 14.sp)
    }
}

private fun transferBytes(value: Long): String = when {
    value >= (1L shl 30) -> "%.1f GiB".format(java.util.Locale.ROOT, value.toDouble() / (1L shl 30))
    value >= (1L shl 20) -> "%.1f MiB".format(java.util.Locale.ROOT, value.toDouble() / (1L shl 20))
    value >= (1L shl 10) -> "%.1f KiB".format(java.util.Locale.ROOT, value.toDouble() / (1L shl 10))
    else -> "$value B"
}

@Composable
fun RequestJourney(state: LibraryState, model: LibraryModel, onSettings: () -> Unit = {}) {
    val request = state.request!!
    val backFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    val checkFocus = remember { FocusRequester() }
    var chosen by remember(request.id) { mutableStateOf<ReleaseCandidate?>(null) }
    var details by remember(request.id) { mutableStateOf(false) }
    val choosing = model.canChooseRelease(state.session, request)
    // Once a transfer is linked the candidate list disappears; keep focus on the journey.
    LaunchedEffect(choosing) {
        if (!choosing && chosen != null) { chosen = null; withFrameNanos {}; runCatching { checkFocus.requestFocus() } }
    }
    RequestUpdates(model, request)
    BackHandler { model.selectRequest(null) }
    val current =
        when (request.stage) {
            "approval",
            "requested",
            "denied" -> 0
            "search_queued",
            "searching",
            "selecting",
            "search_error",
            "not_found",
            "rejected",
            "indexer_error" -> 2
            "downloading",
            "stalled",
            "paused" -> 3
            "importing",
            "import_failed" -> 4
            "scanning",
            "ready" -> 5
            else -> -1
        }
    val manager = if (request.mediaType == "tv") "Sonarr" else "Radarr"
    val steps = listOf(
        "Requested" to "Seerr",
        "Sent to $manager" to manager,
        "Found a release" to "Prowlarr / $manager",
        "Downloading" to "qBittorrent",
        "Added to your library" to manager,
        "Ready in Jellyfin" to "Jellyfin",
    )
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 56.dp),
        contentPadding = PaddingValues(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            BrowseButton("Requests", { model.selectRequest(null) }, Modifier.focusRequester(backFocus), navigation = true, icon = R.drawable.ic_player_back)
            // Also runs when returning from the player: a ready title resumes on Play.
            LaunchedEffect(request.id, request.stage == "ready") {
                withFrameNanos {}
                if (request.stage != "ready" || runCatching { playFocus.requestFocus() }.isFailure) runCatching { backFocus.requestFocus() }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                request.posterPath?.let {
                    Box(Modifier.width(132.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(StarfishColors.SurfaceRaised)) {
                        AsyncImage("https://image.tmdb.org/t/p/w342$it", null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(request.title, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    StatusLine(requestLabel(request.stage), statusColor(request.stage), stageIcon(request.stage), size = 20)
                    Text(requestSummary(request.stage), color = Secondary, fontSize = 16.sp, lineHeight = 23.sp)
                    if (request.stage in AttentionStages && !request.progressStale)
                        request.evidence.firstOrNull()?.let { cause -> Text(cause, color = Secondary, fontSize = 16.sp, lineHeight = 23.sp) }
                    if (request.percent != null || request.transfer != null) TransferProgress(request)
                    if (request.is4k) Badge("4K request")
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 6.dp)) {
                        if (request.stage == "ready" && request.jellyfinItemId != null)
                            BrowseButton(if (state.busy) "Preparing playback…" else "Play", { model.playRequest(request) },
                                Modifier.focusRequester(playFocus), enabled = !state.busy, primary = true, icon = R.drawable.ic_player_play)
                        BrowseButton("Check again", { model.selectRequest(request) }, Modifier.focusRequester(checkFocus), enabled = !state.busy,
                            icon = R.drawable.ic_restart)
                        if (request.stage != "ready" && request.steps.any { it.status == "not_configured" })
                            BrowseButton("Setup and connection help", onSettings)
                    }
                }
            }
        }
        if (state.error != null)
            item { StatusLine(state.error!!, StarfishColors.Error, R.drawable.ic_attention) }
        if (choosing) releaseChoices(state, model, request, chosen, { chosen = it }, confirmFocus)
        item { SectionTitle("Progress", Modifier.padding(top = 8.dp)) }
        items(steps.size) { index ->
            val observation = request.steps.getOrNull(index)
            val ready = request.stage == "ready"
            val label = observation?.let {
                when (it.status) {
                    "done" -> "Confirmed"; "active" -> "Current"; "unavailable" -> "Could not check"; "not_configured" -> "Not connected"
                    // Once the title plays, an unobserved middle step is untracked, not pending.
                    else -> if (ready) "Not tracked" else "Waiting"
                }
            } ?: if (index == 0) "Request saved" else if (ready && index == 5) "Library confirmed" else if (current == index) "Current" else "Not observed"
            val done = label in setOf("Confirmed", "Request saved", "Library confirmed")
            val active = observation?.status == "active" || (observation == null && current == index)
            val problem = observation?.status in setOf("unavailable", "not_configured")
            JourneyStep(steps[index].first, "${steps[index].second} · $label", observation?.detail,
                observation?.checkedAt?.let { "Checked ${metadataTime(it)}" }, done, active, problem, last = index == steps.lastIndex)
        }
        item {
            BrowseButton(if (details) "Hide service details" else "Service details", { details = !details }, navigation = true)
        }
        if (details) {
            if (request.evidence.isNotEmpty()) item { SectionTitle("What happened") }
            items(request.evidence) { line -> FocusableNote(line) }
            if (request.updatedAt.isNotBlank()) item { Text("Seerr updated ${request.updatedAt}", color = StarfishColors.Tertiary, fontSize = 14.sp) }
            if (request.history.isNotEmpty()) item { SectionTitle("Request history") }
            items(request.history) { event -> FocusableNote("${requestLabel(event.stage)} · ${event.observedAt}") }
        }
    }
}

/** One step of the request timeline: a dot with a shape for its state, the step, and its service evidence. */
@Composable
private fun JourneyStep(title: String, status: String, detail: String?, checked: String?,
    done: Boolean, active: Boolean, problem: Boolean, last: Boolean) {
    var focused by remember { mutableStateOf(false) }
    // Focusable so the remote can scroll the whole journey, not only its buttons.
    Row(Modifier.fillMaxWidth().widthIn(max = 820.dp).onFocusChanged { focused = it.isFocused }.focusable()
        .clip(RoundedCornerShape(14.dp)).background(if (focused) StarfishColors.Surface else Color.Transparent)
        .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(26.dp).clip(androidx.compose.foundation.shape.CircleShape).background(when {
            done -> StarfishColors.Success; active -> StarfishColors.Brand.copy(alpha = .22f); else -> Color.Transparent })
            .border(2.dp, when { done -> StarfishColors.Success; active -> StarfishColors.Brand; problem -> StarfishColors.Warning
                else -> StarfishColors.Tertiary }, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center) {
            when {
                done -> androidx.tv.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_check), null, tint = StarfishColors.Canvas, modifier = Modifier.size(16.dp))
                active -> Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(StarfishColors.Brand))
                problem -> androidx.tv.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_attention), null, tint = StarfishColors.Warning, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                color = if (done || active || focused) StarfishColors.Ink else StarfishColors.Secondary)
            Text(status, color = Secondary, fontSize = 14.sp)
            detail?.let { Text(it, color = Secondary, fontSize = 15.sp, lineHeight = 21.sp) }
            checked?.let { Text(it, color = StarfishColors.Tertiary, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun FocusableNote(text: String) {
    var focused by remember { mutableStateOf(false) }
    Text(text, color = Secondary, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth().widthIn(max = 820.dp)
        .onFocusChanged { focused = it.isFocused }.focusable()
        .clip(RoundedCornerShape(12.dp)).background(if (focused) StarfishColors.Surface else Color.Transparent).padding(10.dp))
}

private fun LazyListScope.releaseChoices(
    state: LibraryState, model: LibraryModel, request: RequestStatus,
    chosen: ReleaseCandidate?, choose: (ReleaseCandidate?) -> Unit, confirmFocus: FocusRequester,
) {
    val search = state.releaseSearch?.takeIf { it.requestId == request.id }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BrowseButton(if (state.busy && search == null) "Searching…" else if (search == null) "Find other releases" else "Search again",
                { choose(null); model.findReleases() }, enabled = !state.busy, icon = R.drawable.ic_search)
            Text("Radarr searches your indexers and shows its verdict on each release. You can download one it rejected; " +
                "Radarr still checks the file’s audio before adding it to your library." +
                if (model.canSearchWidely(state.session)) " Prowlarr results Radarr could not match are listed after Radarr’s."
                else " To also search beyond what Radarr matches, connect Prowlarr and qBittorrent in Settings.",
                color = Secondary, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.widthIn(max = 820.dp))
        }
    }
    state.releaseSearchError?.let { message -> item { StatusLine(message, StarfishColors.Error, R.drawable.ic_attention) } }
    if (search == null) return
    item {
        Text(if (search.candidates.isEmpty()) "This search found no releases for “${request.title}”. Others may still exist. Checked ${metadataTime(search.checkedAt)}"
            else "${search.candidates.size} releases for “${request.title}” · Checked ${metadataTime(search.checkedAt)}",
            color = Secondary, fontSize = 15.sp, lineHeight = 22.sp)
    }
    items(search.candidates, key = { "${it.fromRadarr}:${it.indexerId}:${it.guid}" }) { candidate ->
        val claims = titleLanguageClaims(candidate.title)
        val facts = listOfNotNull(
            releaseQualityLabel(candidate),
            candidate.size?.takeIf { it > 0 }?.let(::transferBytes),
            candidate.seeders?.let { "$it seed${if (it == 1) "" else "s"}" },
            candidate.indexer.takeIf { it.isNotBlank() },
            if (claims.isEmpty()) "Title lists no audio languages" else "Title lists ${claims.joinToString(" + ")} · unverified",
        ).joinToString(" · ")
        val verdict = when {
            !candidate.fromRadarr -> "Found by Prowlarr · Radarr could not match it"
            candidate.approved -> "Radarr: meets your profile"
            else -> "Radarr: ${candidate.rejection ?: "does not meet your profile"}"
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.tv.material3.Surface(onClick = { choose(candidate) }, modifier = Modifier.fillMaxWidth().widthIn(max = 900.dp),
                shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(containerColor = if (chosen == candidate) StarfishColors.GlassStrong else StarfishColors.Surface,
                    contentColor = StarfishColors.Ink, focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(candidate.title, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(facts, fontSize = 14.sp, lineHeight = 20.sp, color = androidx.tv.material3.LocalContentColor.current.copy(alpha = .65f))
                    Text(verdict, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                        color = androidx.tv.material3.LocalContentColor.current.copy(alpha = if (candidate.approved) .9f else .7f))
                }
            }
            if (chosen == candidate) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BrowseButton(if (state.busy) "Sending…" else if (candidate.fromRadarr && !candidate.approved) "Download anyway"
                        else "Download this release", { model.chooseRelease(candidate) },
                        Modifier.focusRequester(confirmFocus), enabled = !state.busy, primary = true, icon = R.drawable.ic_download)
                    BrowseButton("Cancel", { choose(null) })
                }
                LaunchedEffect(candidate.guid) { confirmFocus.requestFocus() }
            }
        }
    }
}
