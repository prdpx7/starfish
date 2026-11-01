package dev.finesse.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.finesse.core.*
import kotlinx.coroutines.delay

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
fun DiscoverScreen(state: LibraryState, model: LibraryModel) {
    LaunchedEffect(state.session?.serviceUrl) {
        if (state.session?.serviceUrl != null) model.discover(state.query)
    }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Input(state.query, model::discover, "Find your next watch", Modifier.fillMaxWidth())
        if (state.searching) Text("Searching…", color = Secondary)
        if (state.session?.serviceUrl == null) {
            Text(
                "Searching your Jellyfin library. Connect the Finesse service at sign-in to discover and request missing titles.",
                color = Secondary,
                fontSize = 16.sp,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(8.dp),
            ) {
                items(state.search, key = { it.id }) { item ->
                    Button(onClick = { model.select(item) }) { Text(item.name) }
                }
            }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(8.dp),
            ) {
                items(state.catalog, key = { "${it.type}:${it.id}" }) { item ->
                    Column(
                        Modifier.width(190.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Card(
                            onClick = { model.selectCatalog(item) },
                            modifier = Modifier.width(190.dp).height(270.dp),
                        ) {
                            Box(Modifier.fillMaxSize().background(Color(0xFF292B30))) {
                                Text(
                                    item.name,
                                    fontSize = 24.sp,
                                    modifier = Modifier.padding(20.dp),
                                )
                                if (item.posterPath != null)
                                    AsyncImage(
                                        "https://image.tmdb.org/t/p/w342${item.posterPath}",
                                        null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                            }
                        }
                        Text(
                            item.name,
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${item.year} · ${if (item.type == "tv") "Series" else "Movie"}",
                            color = Secondary,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
            if (!state.searching && state.catalog.isEmpty())
                Text("No matches. Try a different title.", color = Secondary)
        }
    }
}

@Composable
fun CatalogDetail(state: LibraryState, model: LibraryModel) {
    val title = state.catalogTitle!!
    var selectedSeasons by remember(title.id) { mutableStateOf(emptySet<Int>()) }
    BackHandler { model.selectCatalog(null) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 48.dp),
        contentPadding = PaddingValues(vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item { Button(onClick = { model.selectCatalog(null) }) { Text("← Back") } }
        if (title.backdropPath != null)
            item {
                AsyncImage(
                    "https://image.tmdb.org/t/p/w1280${title.backdropPath}",
                    null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                )
            }
        item { Text(title.name, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
        item {
            Text(
                "${title.year} · ${if (title.type == "tv") "Series" else "Movie"}",
                color = Secondary,
                fontSize = 18.sp,
            )
        }
        item { Text(title.overview, color = Secondary, fontSize = 20.sp, lineHeight = 29.sp) }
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
        else {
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
            item {
                Button(
                    onClick = { model.submitRequest(title, selectedSeasons.sorted()) },
                    enabled = !state.busy && (title.type != "tv" || selectedSeasons.isNotEmpty()),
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
    }
}

@Composable
private fun RequestUpdates(model: LibraryModel) {
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                model.loadRequests(force = true)
                delay(10_000)
            }
        }
    }
}

@Composable
fun RequestsScreen(state: LibraryState, model: LibraryModel) {
    if (state.session?.serviceUrl == null) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("Your next watch", fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(
                "Add your Finesse service address when connecting your library to discover titles, request them through Seerr and follow their journey.",
                color = Secondary,
                fontSize = 20.sp,
            )
        }
        return
    }
    RequestUpdates(model)
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(8.dp),
    ) {
        item { Text("Good things are coming.", fontSize = 32.sp, fontWeight = FontWeight.Bold) }
        if (state.requestsLoading && state.requests.isEmpty())
            item { Text("Checking your requests…", color = Secondary) }
        items(state.requests, key = { it.id }) { request ->
            Card(onClick = { model.selectRequest(request) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(request.title, fontSize = 25.sp, fontWeight = FontWeight.Bold)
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
        if (!state.requestsLoading && state.requests.isEmpty())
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
    val percent = request.percent?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (request.progressStale) "Last confirmed: ${percent.toInt()}% downloaded"
            else "${percent.toInt()}% downloaded",
            color = Secondary,
            fontSize = 16.sp,
        )
        Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0xFF3D3D3D))) {
            Box(
                Modifier.fillMaxWidth((percent / 100).toFloat())
                    .height(4.dp)
                    .background(Color(0xFFE33342))
            )
        }
        if (request.progressStale && request.progressUpdatedAt != null)
            Text("Observed ${request.progressUpdatedAt}", color = Secondary, fontSize = 15.sp)
    }
}

@Composable
fun RequestJourney(state: LibraryState, model: LibraryModel) {
    val request = state.request!!
    RequestUpdates(model)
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
        item { Button(onClick = { model.selectRequest(null) }) { Text("← Back to requests") } }
        item { Text(request.title, fontSize = 36.sp, fontWeight = FontWeight.Bold) }
        item {
            Text(requestLabel(request.stage), fontSize = 25.sp, color = statusColor(request.stage))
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
                if ("search" in request.allowedActions)
                    Button(onClick = { model.searchRequest(request) }, enabled = !state.busy) {
                        Text(if (state.busy) "Starting search…" else "Search again")
                    }
                if ("retry" in request.allowedActions)
                    Button(onClick = { model.retryRequest(request) }, enabled = !state.busy) {
                        Text(if (state.busy) "Retrying…" else "Retry request")
                    }
                Button(
                    onClick = { model.loadRequests(force = true) },
                    enabled = !state.requestsLoading,
                ) {
                    Text(if (state.requestsLoading) "Checking…" else "Check again")
                }
            }
        }
        if (request.is4k) item { Text("4K request", color = Secondary, fontSize = 18.sp) }
        if (request.percent != null) item { TransferProgress(request) }
        items(steps.size) { index ->
            val label =
                if (index == 0) "Request saved"
                else if (request.stage == "ready" && index == 5) "Library confirmed"
                else if (current == index) "Current" else "Not observed"
            Text(
                "${index + 1}   ${steps[index]}\n     $label",
                color = if (current == index) Color.White else Secondary,
                fontSize = 20.sp,
                lineHeight = 30.sp,
            )
        }
        item { Text("What happened", fontSize = 24.sp, fontWeight = FontWeight.SemiBold) }
        items(request.evidence) {
            Text(it, color = Secondary, fontSize = 19.sp, lineHeight = 28.sp)
        }
        item { Text("Observed ${request.updatedAt}", color = Secondary, fontSize = 15.sp) }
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
