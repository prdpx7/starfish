package dev.elanor.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import dev.elanor.core.*
import kotlinx.coroutines.flow.filterNotNull

@Composable
fun SeriesScreen(state: LibraryState, model: LibraryModel) {
    val item = state.selected ?: return
    val series = state.series ?: return
    val list = rememberLazyListState()
    val latest by rememberUpdatedState(series)
    val backFocus = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    var focusedEpisode by
        rememberSaveable(item.id, series.seasonId) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.id) {
        withFrameNanos {}
        runCatching {
            if (focusedEpisode == null) backFocus.requestFocus() else episodeFocus.requestFocus()
        }
    }
    var previousSeason by rememberSaveable(item.id) { mutableStateOf(series.seasonId) }
    LaunchedEffect(series.seasonId) {
        if (previousSeason != series.seasonId) {
            list.scrollToItem(0)
            previousSeason = series.seasonId
        }
    }
    LaunchedEffect(list, item.id, series.seasonId) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .filterNotNull()
            .collect { last ->
                if (
                    last >= latest.episodes.size - 4 &&
                        !latest.loading &&
                        latest.error == null &&
                        latest.nextIndex < latest.total
                )
                    model.loadMoreEpisodes()
            }
    }
    val secondary = Color(0xFFB8B8B8)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = { model.select(null) },
                modifier = Modifier.focusRequester(backFocus),
            ) {
                Text("← Back")
            }
            Button(onClick = { model.toggleFavorite(item) }, enabled = !state.busy) {
                Text(if (item.userData.favorite) "✓ In My List" else "+ My List")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.name,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.overview.isNotBlank())
                    Text(
                        item.overview,
                        color = secondary,
                        fontSize = 17.sp,
                        lineHeight = 24.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
            }
            state.session?.let { session ->
                Artwork(
                    item,
                    session,
                    backdrop = true,
                    imageWidth = 360,
                    modifier = Modifier.width(180.dp).height(104.dp).clip(RoundedCornerShape(8.dp)),
                )
            }
        }
        if (series.seasons.isNotEmpty())
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(6.dp),
            ) {
                items(series.seasons, key = Season::id) { season ->
                    Button(
                        onClick = { model.selectSeason(season.id) },
                        modifier = Modifier.semantics { selected = season.id == series.seasonId },
                        colors =
                            ButtonDefaults.colors(
                                containerColor =
                                    if (season.id == series.seasonId) Color(0xFF484848)
                                    else Color(0xFF262626)
                            ),
                    ) {
                        Text(season.name)
                    }
                }
            }
        if (state.error != null) Text(state.error!!, color = Color(0xFFF2A3A3), fontSize = 17.sp)
        if (series.total > 0)
            Text(
                "${series.episodes.size} of ${series.total} available episodes",
                color = secondary,
                fontSize = 16.sp,
            )
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(series.episodes, key = MediaItem::id) { episode ->
                var focused by remember(episode.id) { mutableStateOf(false) }
                Button(
                    onClick = { model.play(episode) },
                    enabled = !state.busy && episode.location !in setOf("Virtual", "Offline"),
                    shape = ButtonDefaults.shape(shape = RoundedCornerShape(8.dp)),
                    scale = ButtonDefaults.scale(focusedScale = 1.02f),
                    modifier =
                        Modifier.fillMaxWidth()
                            .then(
                                if (episode.id == focusedEpisode)
                                    Modifier.focusRequester(episodeFocus)
                                else Modifier
                            )
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) focusedEpisode = episode.id
                            },
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            "${episode.episodeLabel()}    ${episode.name}",
                            fontSize = 19.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val action =
                            if (episode.resumeTicks > 0) "Resume"
                            else if (episode.userData.played) "Watched · Play again" else "Play"
                        Text(
                            listOfNotNull(
                                    action,
                                    episode.runtimeTicks?.let { "${it / 600_000_000} min" },
                                )
                                .joinToString(" · "),
                            color = if (focused) Color(0xFF424242) else secondary,
                            fontSize = 15.sp,
                        )
                        if (episode.resumeTicks > 0)
                            Box(
                                Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF444444))
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(episode.progress)
                                        .height(3.dp)
                                        .background(ElanorColors.WatchProgress)
                                )
                            }
                    }
                }
            }
            if (series.loading)
                item { Text("Loading episodes…", color = secondary, fontSize = 18.sp) }
            if (series.error != null)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(series.error.orEmpty(), color = Color(0xFFF2A3A3), fontSize = 18.sp)
                        Button(onClick = model::retrySeries) { Text("Retry episodes") }
                    }
                }
            if (!series.loading && series.error == null && series.episodes.isEmpty())
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            if (series.seasonId == null) "No available seasons in your library."
                            else "No available episodes in this season.",
                            color = secondary,
                            fontSize = 18.sp,
                        )
                        Button(onClick = model::retrySeries) { Text("Check again") }
                    }
                }
            if (!series.loading && series.error == null && series.nextIndex < series.total)
                item { Button(onClick = model::loadMoreEpisodes) { Text("More episodes") } }
        }
    }
}
