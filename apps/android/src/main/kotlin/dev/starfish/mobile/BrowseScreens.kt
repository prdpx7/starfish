package dev.starfish.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.starfish.platform.artworkRequest
import dev.starfish.core.*
import java.text.DateFormat
import java.util.Date

@Composable
internal fun Home(state: LibraryState, model: LibraryModel, onDiscover: () -> Unit) {
    val session = state.session ?: return
    LazyColumn(verticalArrangement = Arrangement.spacedBy(24.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (state.error != null || state.cached || (state.loading && state.items.isEmpty() && state.resume.isEmpty())) item(key = "status") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Notice(state.error) { model.refresh(force = true) }
                if (state.cached) Text("Saved library · ${state.cachedAt?.let(::checkedTime) ?: "last known data"}", color = Warning)
                if (state.loading && state.items.isEmpty()) Loading("Finding your stories…")
            }
        }
        val hero = state.resume.firstOrNull() ?: state.items.firstOrNull()
        if (hero != null) item(key = "hero") {
            Box(Modifier.fillMaxWidth().heightIn(min = 340.dp)) {
                Artwork(hero, session, Modifier.matchParentSize(), backdrop = true)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Cinema.copy(alpha = .15f), Cinema.copy(alpha = .88f), Cinema))))
                Column(Modifier.align(Alignment.BottomStart).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(if (hero.resumeTicks > 0) "PICK UP WHERE YOU LEFT OFF" else "IN YOUR LIBRARY", fontSize = 12.sp, color = Secondary, letterSpacing = 1.5.sp)
                    Text(hero.title, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val description = if (hero.type == "Episode") listOf(hero.episodeLabel(), hero.name).filter(String::isNotBlank).joinToString(" · ") else metadata(hero)
                    if (description.isNotBlank()) Text(description, color = Secondary, fontSize = 14.sp)
                    if (hero.overview.isNotBlank()) Text(hero.overview, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { if (hero.type == "Series") model.select(hero) else model.play(hero) }, enabled = !state.busy && (hero.type == "Series" || hero.location !in setOf("Virtual", "Offline")),
                            shape = MaterialTheme.shapes.small, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (hero.type == "Series") "Episodes" else if (hero.location in setOf("Virtual", "Offline")) "Unavailable" else if (hero.resumeTicks > 0) "Resume" else "Play")
                        }
                        OutlinedButton(onClick = { model.select(hero) }, shape = MaterialTheme.shapes.small,
                            modifier = Modifier.heightIn(min = 48.dp)) { Text("More info") }
                    }
                }
            }
        }
        if (state.resume.isNotEmpty()) item(key = "resume") { MediaRow("Continue watching", state.resume, session, model, true) }
        if (state.requests.isNotEmpty()) item {
            Text("${state.requests.size} requests · Open Requests for the latest status", color = Secondary, modifier = Modifier.padding(horizontal = 20.dp))
        }
        if (state.items.isNotEmpty()) item(key = "recent") { MediaRow("Recently added", state.items, session, model) }
        if (state.favorites.isNotEmpty()) item(key = "saved") { MediaRow("My List", state.favorites, session, model) }
        if (state.items.isEmpty() && state.resume.isEmpty() && !state.loading) item(key = "empty") {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (state.error == null) "Your library is quiet." else "Your library is unavailable.", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(if (state.error == null) "Find something you'd love to watch in Discover." else "Reconnect to refresh your titles. No sample titles are substituted.", color = Secondary)
                Button(onClick = onDiscover) { Text("Explore Discover") }
            }
        }
        if (state.items.size < minOf(state.total, 200)) item {
            OutlinedButton(onClick = model::loadMore, enabled = !state.loading, modifier = Modifier.padding(horizontal = 20.dp)) { Text("More titles") }
        }
    }
}

@Composable
private fun MediaRow(title: String, items: List<MediaItem>, session: Session, model: LibraryModel, progress: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.id }) { item -> MediaCard(item, session, { model.select(item) }, progress) }
        }
    }
}

@Composable
internal fun MediaCard(item: MediaItem, session: Session, onClick: () -> Unit, progress: Boolean = false, modifier: Modifier = Modifier) {
    Card(onClick, modifier.width(if (progress) 236.dp else 142.dp), colors = CardDefaults.cardColors(containerColor = Cinema)) {
        Artwork(item, session, Modifier.fillMaxWidth().aspectRatio(if (progress) 16f / 9 else 2f / 3).clip(RoundedCornerShape(6.dp)), backdrop = progress)
        if (progress && item.runtimeTicks != null) LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Brand, trackColor = Raised)
        Text(item.title, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        if (item.type == "Episode") Text(listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · "), fontSize = 12.sp, color = Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun Artwork(item: MediaItem, session: Session, modifier: Modifier, backdrop: Boolean = false) {
    val context = LocalContext.current
    val request = remember(item, session.server, session.userId, session.token, backdrop) {
        artworkRequest(context, item, session, backdrop, if (backdrop) 900 else 420)
    }
    Box(modifier.background(Raised), contentAlignment = Alignment.Center) {
        Text(item.title.take(1), color = Secondary, fontSize = 40.sp)
        if (request != null) AsyncImage(request, contentDescription = null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
internal fun SavedLibrary(state: LibraryState, model: LibraryModel, onDiscover: () -> Unit) {
    val session = state.session ?: return
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item(key = "heading") { Text("My List", fontSize = 30.sp, fontWeight = FontWeight.Bold) }
        if (state.cached) item(key = "saved") { Text("Saved library · ${state.cachedAt?.let(::checkedTime) ?: "last known data"}", color = Warning) }
        if (state.error != null) item(key = "error") {
            if (state.favorites.isEmpty()) Text("Your list is unavailable", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Notice(state.error) { model.refresh(force = true) }
        }
        if (state.loading && state.favorites.isEmpty()) item(key = "loading") { Loading("Loading your list…") }
        if (!state.loading && state.error == null && state.favorites.isEmpty()) item(key = "empty") {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Your next watch starts here.", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("Save a title from its details. It will be waiting here when you’re ready.", color = Secondary)
                Button(onClick = onDiscover) { Text("Explore Discover") }
            }
        }
        items(state.favorites.chunked(2), key = { row -> row.first().id }) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { MediaCard(it, session, { model.select(it) }, modifier = Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun Discover(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Text("Find your next story.", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(state.query, { model.discover(it) }, singleLine = true, label = { Text("Search movies and series") }, modifier = Modifier.fillMaxWidth())
            Notice(state.librarySearchError) { model.search(state.query) }
            Notice(state.catalogError) { model.discover(state.query, force = true) }
            if (state.catalogCachedAt != null) Text("Saved catalog results", color = Warning)
            if (!session.seerrConnected) Text("Library search is available. Connect Seerr in Settings for catalog discovery and requests.", color = Secondary, modifier = Modifier.padding(top = 12.dp))
        }
        if (state.searching) item { Loading("Searching…") }
        if (state.search.isNotEmpty()) item { Text("In your library", fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
        items(state.search, key = { "library:${it.id}" }) { item ->
            Card(onClick = { model.select(item) }, colors = CardDefaults.cardColors(containerColor = Raised)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) { Text(item.name); Text("In your library · ${metadata(item)}", fontSize = 12.sp, color = Secondary) }
            }
        }
        if (state.visibleCatalog.isNotEmpty()) item { Text("From Seerr", fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
        items(state.visibleCatalog, key = { "catalog:${it.type}:${it.id}" }) { title ->
            Card(onClick = { model.selectCatalog(title) }, colors = CardDefaults.cardColors(containerColor = Raised)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title.name, fontWeight = FontWeight.SemiBold)
                    Text(listOf(title.year, if (title.type == "tv") "Series" else "Movie").filter(String::isNotBlank).joinToString(" · "), color = Secondary, fontSize = 13.sp)
                    Text(title.overview, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Secondary, fontSize = 13.sp)
                }
            }
        }
        if (state.query.isNotBlank() && !state.searching && state.search.isEmpty() && state.catalog.isEmpty() && state.catalogError == null && state.librarySearchError == null)
            item { Text("No matching titles. Try another name.", color = Secondary) }
    }
}

internal fun metadata(item: MediaItem) = listOfNotNull(item.year?.toString(), item.runtimeTicks?.let { "${it / 600_000_000} min" }, if (item.type == "Series") "Series" else null).joinToString(" · ")
internal fun checkedTime(millis: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
