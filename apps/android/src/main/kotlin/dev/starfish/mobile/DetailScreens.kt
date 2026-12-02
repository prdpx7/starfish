package dev.starfish.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.starfish.core.*

@Composable
internal fun LibraryDetail(state: LibraryState, model: LibraryModel) {
    val item = state.selected ?: return
    val session = state.session ?: return
    val series = state.series
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { Artwork(item, session, Modifier.fillMaxWidth().height(220.dp), backdrop = true) }
        item {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(item.name, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                Text(metadata(item), color = Secondary)
                if (item.type != "Series") Button(onClick = { model.play(item) }, enabled = !state.busy && item.location !in setOf("Virtual", "Offline"), modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.busy) "Opening…" else if (item.resumeTicks > 0) "Resume" else "Play")
                }
                OutlinedButton(onClick = { model.toggleFavorite(item) }, enabled = !state.busy) { Text(if (item.userData.favorite) "Remove from My List" else "Add to My List") }
                Notice(state.error)
                Text(item.overview.ifBlank { "No synopsis is available." }, color = Secondary)
            }
        }
        if (series != null) {
            item { Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Episodes", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                series.seasons.forEach { season ->
                    FilterChip(selected = series.seasonId == season.id, onClick = { model.selectSeason(season.id) }, label = { Text(season.name) })
                }
                if (series.loading) Loading("Loading episodes…")
                Notice(series.error, model::retrySeries)
                if (!series.loading && series.error == null && series.episodes.isEmpty()) Text("No available episodes in this season.", color = Secondary)
            } }
            items(series.episodes, key = { it.id }) { episode ->
                OutlinedCard(onClick = { model.play(episode) }, enabled = !state.busy && episode.location !in setOf("Virtual", "Offline"), modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${episode.episodeLabel()} · ${episode.name}", fontWeight = FontWeight.SemiBold)
                        Text(if (episode.resumeTicks > 0) "Resume episode" else "Play episode", color = Secondary)
                    }
                }
            }
            if (series.nextIndex < series.total && !series.loading) item {
                OutlinedButton(model::loadMoreEpisodes, Modifier.padding(horizontal = 20.dp)) { Text("More episodes") }
            }
        }
    }
}

@Composable
internal fun CatalogDetail(state: LibraryState, model: LibraryModel) {
    val title = state.catalogTitle ?: return
    var seasons by remember(title.id, title.type) { mutableStateOf(setOf<Int>()) }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Text(title.name, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text(listOf(title.year, if (title.type == "tv") "Series" else "Movie").filter(String::isNotBlank).joinToString(" · "), color = Secondary)
        }
        item {
            when (title.availability) {
                "checking" -> Loading("Checking your library…")
                "available" -> Button(onClick = { model.openAvailable(title) }, enabled = !state.busy) { Text("Open library copy") }
                "requested" -> {
                    Text("This title is already requested.", color = Secondary)
                    title.requestId?.let { id -> OutlinedButton(onClick = { model.openCatalogRequest(id) }, enabled = !state.busy) { Text("View journey") } }
                }
                "requestable" -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (title.type == "tv") {
                        Text("Choose the seasons to request. Your Seerr policy still applies.", color = Secondary)
                        title.seasons.forEach { season ->
                            FilterChip(season in seasons, onClick = { seasons = if (season in seasons) seasons - season else seasons + season }, label = { Text(if (season == 0) "Specials" else "Season $season") })
                        }
                        if (title.seasons.isEmpty()) Text("No requestable season scope was returned.", color = Warning)
                    } else Text("Submit once to Seerr. Approval and acquisition follow your existing policy.", color = Secondary)
                    Button(onClick = { model.submitRequest(title, seasons.sorted()) }, enabled = !state.busy && (title.type == "movie" || seasons.isNotEmpty())) { Text(if (state.busy) "Requesting…" else if (title.type == "tv") "Request selected seasons" else "Request movie") }
                }
                else -> {
                    Text("Availability could not be confirmed. No request has been sent.", color = Warning)
                    OutlinedButton(onClick = { model.selectCatalog(title) }) { Text("Check again") }
                }
            }
            Notice(state.error)
        }
        item { Text(title.overview.ifBlank { "No synopsis is available." }, color = Secondary) }
    }
}

@Composable
internal fun Requests(state: LibraryState, model: LibraryModel, onSettings: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Text("Good things are coming.", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text("Your requests, from first search to ready to watch.", color = Secondary)
            Notice(state.requestsError) { model.loadRequests(force = true) }
            state.requestsCachedAt?.let { Text("Saved requests · ${checkedTime(it)}", color = Warning) }
            if (state.requestsLoading) Loading("Checking requests…")
            if (state.session?.seerrConnected != true) {
                Text("Connect Seerr to submit and follow requests. Jellyfin viewing remains available.", color = Secondary)
                Button(onClick = onSettings) { Text("Connect Seerr in Settings") }
            } else if (!state.requestsLoading && state.requests.isEmpty() && state.requestsError == null) Text("No requests yet. Find something in Discover.", color = Secondary)
        }
        items(state.requests, key = { it.id }) { request ->
            Card(onClick = { model.selectRequest(request) }, colors = CardDefaults.cardColors(containerColor = Raised)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(request.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(requestLabel(request.stage), color = if (request.stage == "ready") androidx.compose.ui.graphics.Color(0xFF91C7AA) else Warning)
                    RequestProgress(request)
                    Text("View journey", color = Ink)
                }
            }
        }
        item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.requestsStart > 0) OutlinedButton(onClick = { model.loadRequests(force = true, start = (state.requestsStart - 20).coerceAtLeast(0)) }, enabled = !state.requestsLoading) { Text("Previous") }
            state.requestsNextStart?.let { next -> OutlinedButton(onClick = { model.loadRequests(force = true, start = next) }, enabled = !state.requestsLoading) { Text("More requests") } }
        } }
    }
}

@Composable
internal fun Journey(state: LibraryState, model: LibraryModel) {
    val request = state.request ?: return
    var evidence by remember(request.id) { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Text(request.title, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            if (request.seasons.isNotEmpty()) Text("Seasons ${request.seasons.joinToString()}", color = Secondary)
            Spacer(Modifier.height(20.dp))
            Text(requestLabel(request.stage), fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Text(requestSummary(request.stage), color = Secondary)
            Spacer(Modifier.height(16.dp))
            RequestProgress(request)
            Notice(state.error)
            if (request.stage == "ready" && request.jellyfinItemId != null && !request.progressStale)
                Button(onClick = { model.playRequest(request) }, enabled = !state.busy) { Text(if (state.busy) "Opening…" else "Play now") }
            OutlinedButton(onClick = { model.selectRequest(request) }, enabled = !state.busy) { Text("Check again") }
        }
        items(request.steps, key = { it.id }) { step ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${step.id.replaceFirstChar { it.uppercase() }} · ${step.status}", fontWeight = FontWeight.SemiBold)
                Text(step.detail, color = Secondary)
                step.checkedAt?.let { Text("Checked ${checkedTime(it)}", fontSize = 12.sp, color = Secondary) }
            }
        }
        item {
            TextButton(onClick = { evidence = !evidence }) { Text(if (evidence) "Hide what happened" else "What happened") }
            if (evidence) {
                if (request.evidence.isEmpty()) Text("No additional observations are available.", color = Secondary)
                request.evidence.forEach { Text(it, color = Secondary, modifier = Modifier.padding(vertical = 8.dp)) }
                request.history.forEach { Text("${requestLabel(it.stage)} · ${it.observedAt}", color = Secondary, modifier = Modifier.padding(vertical = 8.dp)) }
            }
        }
    }
}

@Composable
private fun RequestProgress(request: RequestStatus) {
    request.percent?.takeIf { it.isFinite() }?.let { percent ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${if (request.progressStale) "Last confirmed · " else ""}${percent.toInt().coerceIn(0, 100)}% transferred", color = Secondary)
            LinearProgressIndicator(progress = { (percent / 100).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = TransferProgress, trackColor = Cinema)
            if (percent >= 100 && request.stage != "ready") Text("Transfer complete is not playback readiness.", color = Warning, fontSize = 13.sp)
        }
    }
}
