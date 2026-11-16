package dev.elanor.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import dev.elanor.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

private val Secondary = Color(0xFFB8B8B8)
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
        stage == "ready" -> Color(0xFF91C7AA)
        stage in AttentionStages -> Color(0xFFE6B67C)
        else -> Color(0xFFF5F5F1)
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
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Input(state.query, { model.discover(it) }, "Find your next watch", Modifier.fillMaxWidth())
        if (state.searching) Text("Searching…", color = Secondary)
        if (state.session?.seerrConnected != true) {
            Text(
                "Search your Jellyfin library here. Connect Seerr in Settings to discover and request missing titles.",
                color = Secondary,
                fontSize = 16.sp,
            )
            Button(onClick = onSettings) { Text("Connect Seerr in Settings") }
            state.session?.let { session ->
                BrowseRow("In your library", state.search, session, libraryScroll, "Discover:library", focusTargets, onFocused, model::select)
            }
            if (state.librarySearchError != null) {
                Text(state.librarySearchError.orEmpty(), color = Color(0xFFF2A3A3))
                Button(onClick = { model.search(state.query) }) { Text("Retry library search") }
            } else if (!state.searching && state.query.isNotBlank() && state.search.isEmpty()) {
                Text("No matches in your library.", color = Secondary)
            }
        } else {
            if (state.query.isNotBlank()) {
                if (state.search.isNotEmpty() || state.librarySearchError != null) {
                    Text("In your library", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    if (state.librarySearchError != null) {
                        Text(state.librarySearchError.orEmpty(), color = Color(0xFFF2A3A3), fontSize = 18.sp)
                        Button(onClick = { model.search(state.query) }) { Text("Retry library search") }
                    }
                    state.session?.let { session ->
                        if (state.search.isNotEmpty())
                            BrowseRow(null, state.search, session, libraryScroll, "Discover:library", focusTargets, onFocused, model::select)
                    }
                }
                Text("From Seerr", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            state.catalogCachedAt?.let { Text("Saved results · checked ${metadataTime(it)}", color = Secondary, fontSize = 16.sp) }
            if (state.catalogError != null) {
                Text(state.catalogError.orEmpty(), color = Color(0xFFF2A3A3), fontSize = 18.sp)
                Button(onClick = { model.discover(state.query, force = true) }, enabled = !state.searching) { Text("Retry discovery") }
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(8.dp),
            ) {
                items(state.catalog.filterNot { title -> state.search.any { local ->
                    local.type == (if (title.type == "tv") "Series" else "Movie") &&
                        local.providerIds.any { it.key.equals("Tmdb", true) && it.value == title.id.toString() }
                } }, key = { "${it.type}:${it.id}" }) { item ->
                    var focused by remember { mutableStateOf(false) }
                    val visibility = remember { BringIntoViewRequester() }
                    val outline = Border(BorderStroke(2.dp, Color(0xFFF5F5F1)), inset = 4.dp)
                    Card(
                        onClick = { model.selectCatalog(item) },
                        modifier = Modifier.width(if (compact) 112.dp else 140.dp)
                            .bringIntoViewRequester(visibility)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) scope.launch { visibility.bringIntoView() }
                            },
                        scale = CardDefaults.scale(focusedScale = 1f),
                        colors = CardDefaults.colors(containerColor = Color(0xFF161616), focusedContainerColor = Color(0xFF161616)),
                        border = CardDefaults.border(border = if (focused) outline else Border.None, focusedBorder = outline),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Color(0xFF292B30))) {
                            Text(item.name, fontSize = 17.sp, maxLines = 3,
                                modifier = Modifier.padding(12.dp))
                            if (item.posterPath != null)
                                AsyncImage(
                                    "https://image.tmdb.org/t/p/w342${item.posterPath}",
                                    null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                        }
                        Text(item.name, fontSize = if (compact) 16.sp else 18.sp,
                            maxLines = if (compact) 4 else 3, lineHeight = if (compact) 20.sp else 22.sp,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = if (compact) 6.dp else 10.dp, start = 4.dp, end = 4.dp))
                        Text(
                            listOf(item.year, if (item.type == "tv") "Series" else "Movie").filter { it.isNotBlank() }.joinToString(" · "),
                            color = Secondary, fontSize = 14.sp, maxLines = 1,
                            modifier = Modifier.padding(start = 4.dp, end = 4.dp,
                                top = if (compact) 2.dp else 4.dp, bottom = if (compact) 4.dp else 8.dp),
                        )
                    }
                }
            }
            if (!state.searching && state.catalog.isEmpty() && state.catalogError == null) {
                Text(when {
                    state.query.isBlank() -> "No catalog titles are available right now."
                    state.librarySearchError != null -> "No catalog matches. Your library search needs another try."
                    state.search.isNotEmpty() -> "No additional catalog matches."
                    else -> "No catalog matches. Try a different title or check again."
                }, color = Secondary)
                Button(onClick = { model.discover(state.query, force = true) }) { Text("Check catalog again") }
            }
        }
    }
}

@Composable
fun CatalogDetail(state: LibraryState, model: LibraryModel) {
    val title = state.catalogTitle!!
    var selectedSeasons by remember(title.id) { mutableStateOf(emptySet<Int>()) }
    var profiles by remember(title.id) { mutableStateOf<List<MovieRequestProfile>?>(null) }
    var selectedProfile by remember(title.id) { mutableStateOf<MovieRequestProfile?>(null) }
    var profilesLoading by remember(title.id) { mutableStateOf(false) }
    var profilesError by remember(title.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val backFocus = remember { FocusRequester() }
    val firstProfileFocus = remember(title.id) { FocusRequester() }
    BackHandler { model.selectCatalog(null) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 48.dp),
        contentPadding = PaddingValues(vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Button(onClick = { model.selectCatalog(null) }, modifier = Modifier.focusRequester(backFocus)) { Text("← Back") }
            LaunchedEffect(title.id) { backFocus.requestFocus() }
        }
        // Actions must remain in the first TV viewport, including loading/retry and large text.
        item { Text(title.name, fontSize = 38.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold) }
        item {
            Text(
                listOf(title.year, if (title.type == "tv") "Series" else "Movie").filter { it.isNotBlank() }.joinToString(" · "),
                color = Secondary,
                fontSize = 18.sp,
            )
        }
        if (state.error != null)
            item { Text(state.error!!, color = Color(0xFFF2A3A3), fontSize = 18.sp) }
        if (title.availability == "checking" || title.availability == "unconfirmed") {
            item {
                Text(
                    if (title.availability == "checking") "Checking your library…"
                    else
                        "Library availability could not be confirmed. Check again before requesting another copy.",
                    color = Secondary,
                    fontSize = 18.sp,
                )
            }
            if (title.availability == "unconfirmed")
                item {
                    Button(onClick = { model.selectCatalog(title) }, enabled = !state.busy) {
                        Text("Check library again")
                    }
                }
        } else if (title.jellyfinItemId != null)
            item {
                Button(onClick = { model.openAvailable(title) }) { Text("Open in your library") }
            }
        else if (title.availability == "requested") {
            item { Text("An existing request is being handled. A playable copy has not been confirmed in your library.", color = Secondary, fontSize = 20.sp) }
            title.requestId?.let { id ->
                item { Button(onClick = { model.openCatalogRequest(id) }, enabled = !state.busy) { Text("View journey") } }
            }
            item { Button(onClick = { model.selectCatalog(title) }) { Text("Check library again") } }
        } else {
            if (title.type == "tv") {
                item {
                    Text(
                        "Choose the seasons you want. Existing requests and approval rules are checked by Seerr.",
                        color = Secondary,
                        fontSize = 18.sp,
                    )
                }
                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(8.dp),
                    ) {
                        items(title.seasons, key = { it }) { season ->
                            Button(
                                onClick = {
                                    selectedSeasons =
                                        if (season in selectedSeasons) selectedSeasons - season
                                        else selectedSeasons + season
                                }
                            ) {
                                Text("${if (season in selectedSeasons) "✓ " else ""}Season $season")
                            }
                        }
                    }
                }
            }
            if (title.type == "movie") item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Acquisition profile: ${selectedProfile?.name ?: "Server default"}", fontSize = 18.sp)
                    Text("Audio requirements are defined by these server profiles. Actual tracks are verified after import.", color = Secondary, fontSize = 16.sp)
                    Button(onClick = {
                        profilesLoading = true; profilesError = null
                        scope.launch {
                            try { profiles = model.movieRequestProfiles() }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { profilesError = "Couldn’t load profiles. Check your Seerr connection or permissions, then retry." }
                            finally { profilesLoading = false }
                        }
                    }, modifier = Modifier.focusProperties { if (profiles != null) down = firstProfileFocus },
                        enabled = !profilesLoading && !state.busy) {
                        Text(if (profilesLoading) "Loading profiles…" else if (profilesError != null) "Retry profiles" else "Choose audio / quality profile")
                    }
                    profilesError?.let { Text(it, color = Color(0xFFF2A3A3), fontSize = 16.sp) }
                    profiles?.let { choices ->
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(8.dp)) {
                            item { BrowseButton("Server default", { selectedProfile = null },
                                modifier = Modifier.focusRequester(firstProfileFocus), selected = selectedProfile == null) }
                            items(choices, key = { "${it.serverId}:${it.profileId}" }) { profile ->
                                BrowseButton(profile.name, { selectedProfile = profile }, selected = selectedProfile == profile)
                            }
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = { model.submitRequest(title, selectedSeasons.sorted(), selectedProfile) },
                    enabled = !state.busy && !profilesLoading && profilesError == null && (title.type != "tv" || selectedSeasons.isNotEmpty()),
                ) {
                    Text(
                        if (state.busy) "Sending request…"
                        else if (title.type == "tv") "Request selected seasons" else "Request movie"
                    )
                }
            }
            item {
                Text(
                    "Requests follow your existing quality and approval policy. Availability and wait times can vary.",
                    color = Secondary,
                    fontSize = 16.sp,
                )
            }
        }
        if (title.backdropPath != null)
            item {
                AsyncImage(
                    "https://image.tmdb.org/t/p/w1280${title.backdropPath}",
                    null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                )
            }
        if (title.overview.isNotBlank()) item { Text(title.overview, color = Secondary, fontSize = 20.sp, lineHeight = 29.sp) }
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

@Composable
fun RequestsScreen(state: LibraryState, model: LibraryModel, onSettings: () -> Unit = {}) {
    if (state.session?.seerrConnected != true) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("Your next watch", fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(
                "Connect your existing Seerr account to discover titles, request them and check their status. Your Jellyfin library works independently.",
                color = Secondary,
                fontSize = 20.sp,
            )
            Button(onClick = onSettings) { Text("Connect Seerr in Settings") }
        }
        return
    }
    RequestUpdates(model)
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(8.dp),
    ) {
        item { Text("Good things are coming.", fontSize = 32.sp, fontWeight = FontWeight.Bold) }
        state.requestsCachedAt?.let { item { Text("Saved requests · checked ${metadataTime(it)}", color = Secondary, fontSize = 16.sp) } }
        if (state.requestsError != null) item {
            Text(state.requestsError.orEmpty(), color = Color(0xFFF2A3A3), fontSize = 18.sp)
            Button(onClick = { model.loadRequests(force = true) }, enabled = !state.requestsLoading) { Text("Retry requests") }
        }
        if (state.requestsLoading && state.requests.isEmpty())
            item { Text("Checking your requests…", color = Secondary) }
        items(state.requests, key = { it.id }) { request ->
            Card(onClick = { model.selectRequest(request) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(request.title, fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
                    Text(
                        requestLabel(request.stage),
                        color = statusColor(request.stage),
                        fontSize = 19.sp,
                    )
                    TransferProgress(request)
                    Text("View journey →", fontSize = 16.sp)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state.requestsStart > 0) Button(onClick = { model.loadRequests(force = true, start = maxOf(0, state.requestsStart - 20)) }, enabled = !state.requestsLoading) { Text("Newer requests") }
                state.requestsNextStart?.let { next -> Button(onClick = { model.loadRequests(force = true, start = next) }, enabled = !state.requestsLoading) { Text("Older requests") } }
            }
        }
        if (!state.requestsLoading && state.requests.isEmpty() && state.requestsError == null)
            item {
                Text(
                    "Your requests will appear here. Find something new in Discover.",
                    color = Secondary,
                    fontSize = 20.sp,
                )
            }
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
            color = Secondary,
            fontSize = 16.sp,
        )
        if (percent != null) Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0xFF3D3D3D))) {
            Box(
                Modifier.fillMaxWidth((percent / 100).toFloat())
                    .height(4.dp)
                    .background(ElanorColors.TransferProgress)
            )
        }
        transfer?.let {
            val remaining = it.remainingBytes?.let(::transferBytes)
            val total = it.totalBytes?.let(::transferBytes)
            if (remaining != null) Text("$remaining remaining${total?.let { size -> " of $size" }.orEmpty()}", color = Secondary, fontSize = 18.sp)
            if (!request.progressStale) {
                val speed = it.bytesPerSecond?.let { value -> "${transferBytes(value)}/s" }
                val eta = it.etaSeconds?.let { value -> if (value < 60) "$value s" else if (value < 3600) "${value / 60} min" else "${value / 3600} h ${(value % 3600) / 60} min" }
                val detail = listOfNotNull(speed, eta?.let { value -> "ETA $value · qBittorrent estimate" }).joinToString(" · ")
                if (detail.isNotBlank()) Text(detail, color = Secondary, fontSize = 16.sp)
            }
            Text("${if (request.progressStale) "Last checked" else "Checked"} ${metadataTime(it.checkedAt)}", color = Secondary, fontSize = 14.sp)
        }
        if (request.progressStale && request.progressUpdatedAt != null)
            Text("Observed ${request.progressUpdatedAt}", color = Secondary, fontSize = 15.sp)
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
    val steps =
        listOf(
            "Request received · Seerr",
            "Library manager · ${if (request.mediaType == "tv") "Sonarr" else "Radarr"}",
            "Search and select a release · Prowlarr / library manager",
            "Download to your Pi · qBittorrent",
            "Import the file · library manager",
            "Library availability · Jellyfin",
        )
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 48.dp),
        contentPadding = PaddingValues(vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Button(onClick = { model.selectRequest(null) }, modifier = Modifier.focusRequester(backFocus)) { Text("← Back to requests") }
            LaunchedEffect(request.id) { backFocus.requestFocus() }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(request.title, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold)
                Text(requestLabel(request.stage), fontSize = 25.sp, color = statusColor(request.stage))
                if (request.percent != null || request.transfer != null) TransferProgress(request)
            }
        }
        item {
            Text(
                requestSummary(request.stage),
                color = Secondary,
                fontSize = 19.sp,
                lineHeight = 28.sp,
            )
        }
        if (request.stage in AttentionStages && !request.progressStale)
            request.evidence.firstOrNull()?.let { cause ->
                item { Text(cause, color = Secondary, fontSize = 19.sp, lineHeight = 28.sp) }
            }
        if (state.error != null)
            item { Text(state.error!!, color = Color(0xFFF2A3A3), fontSize = 18.sp) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (request.stage == "ready" && request.jellyfinItemId != null)
                    Button(onClick = { model.playRequest(request) }, enabled = !state.busy) {
                        Text(if (state.busy) "Preparing playback…" else "▶ Play now")
                    }
                Button(
                    onClick = { model.selectRequest(request) },
                    enabled = !state.busy,
                ) {
                    Text("Check again")
                }
            }
        }
        if (state.session?.radarr != null && request.mediaType == "movie" && !request.is4k &&
            request.stage in setOf("requested", "acquiring") && request.transfer == null) {
            item {
                Button(onClick = model::inspectReleaseOptions, enabled = !state.busy) {
                    Text(if (state.busy) "Checking releases…" else "Inspect release matches")
                }
            }
            state.releaseAssessment?.takeIf { it.requestId == request.id }?.let { assessment ->
                item {
                    val detail = when {
                        assessment.incomplete -> "Radarr returned more than 200 results. This check is incomplete."
                        assessment.matching == 0 -> "No release mapped to this movie in this check. Source completeness is unknown."
                        assessment.approved == 0 -> "Radarr mapped ${assessment.matching} releases to this movie; none met its current acquisition profile. No eligible transfer was confirmed."
                        else -> "Radarr mapped ${assessment.matching} releases to this movie; ${assessment.approved} met its profile. No linked transfer was confirmed."
                    }
                    Text("$detail · Checked ${metadataTime(assessment.checkedAt)}", color = Secondary,
                        fontSize = 17.sp, lineHeight = 25.sp)
                }
            }
            state.releaseAssessmentError?.let { message ->
                item { Text(message, color = Color(0xFFF2A3A3), fontSize = 17.sp) }
            }
        }
        if (request.is4k) item { Text("4K request", color = Secondary, fontSize = 18.sp) }
        if (request.steps.any { it.status == "not_configured" }) item {
            Button(onClick = onSettings) { Text("Setup and connection help") }
        }
        items(steps.size) { index ->
            val observation = request.steps.getOrNull(index)
            val label = observation?.let {
                when (it.status) { "done" -> "Confirmed"; "active" -> "Current"; "unavailable" -> "Could not check"; "not_configured" -> "Not connected"; else -> "Waiting" }
            } ?: if (index == 0) "Request saved" else if (request.stage == "ready" && index == 5) "Library confirmed" else if (current == index) "Current" else "Not observed"
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${index + 1}   ${steps[index]} · $label",
                    color = if (observation?.status == "active" || current == index) Color.White else Secondary,
                    fontSize = 20.sp, lineHeight = 30.sp)
                observation?.let { Text(it.detail, color = Secondary, fontSize = 17.sp, lineHeight = 25.sp) }
                observation?.checkedAt?.let { Text("Checked ${metadataTime(it)}", color = Secondary, fontSize = 14.sp) }
            }
        }
        item { Text("What happened", fontSize = 24.sp, fontWeight = FontWeight.SemiBold) }
        items(request.evidence) {
            Text(it, color = Secondary, fontSize = 19.sp, lineHeight = 28.sp)
        }
        if (request.updatedAt.isNotBlank()) item { Text("Seerr updated ${request.updatedAt}", color = Secondary, fontSize = 15.sp) }
        if (request.history.isNotEmpty())
            item { Text("Request history", fontSize = 24.sp, fontWeight = FontWeight.SemiBold) }
        items(request.history) {
            Text(
                "${requestLabel(it.stage)} · ${it.observedAt}",
                color = Secondary,
                fontSize = 17.sp,
            )
        }
    }
}
