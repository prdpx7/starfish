package dev.starfish.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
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
import dev.starfish.core.*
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
    val secondary = StarfishColors.Secondary
    val session = state.session
    Box(Modifier.fillMaxSize()) {
    if (session != null) {
        Artwork(item, session, backdrop = true, imageWidth = 1280, alignment = Alignment.TopEnd,
            modifier = Modifier.fillMaxWidth(.7f).fillMaxHeight(.7f).align(Alignment.TopEnd))
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            .3f to StarfishColors.Canvas, .6f to StarfishColors.Canvas.copy(alpha = .6f), 1f to StarfishColors.Canvas.copy(alpha = .15f))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(.2f to Color.Transparent, .62f to StarfishColors.Canvas)))
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BrowseButton("Back", { model.select(null) }, Modifier.focusRequester(backFocus), navigation = true, icon = R.drawable.ic_player_back)
            BrowseButton(if (item.userData.favorite) "In My List" else "My List", { model.toggleFavorite(item) }, enabled = !state.busy,
                icon = if (item.userData.favorite) R.drawable.ic_check else R.drawable.ic_plus)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.name,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.8).sp,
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
        }
        if (series.seasons.isNotEmpty())
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(6.dp),
            ) {
                items(series.seasons, key = Season::id) { season ->
                    BrowseButton(season.name, { model.selectSeason(season.id) },
                        Modifier.semantics { selected = season.id == series.seasonId },
                        selected = season.id == series.seasonId, navigation = true)
                }
            }
        if (state.error != null) StatusLine(state.error!!, StarfishColors.Error, R.drawable.ic_attention)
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
                    shape = ButtonDefaults.shape(shape = RoundedCornerShape(16.dp)),
                    scale = ButtonDefaults.scale(focusedScale = 1.02f),
                    colors = ButtonDefaults.colors(containerColor = Color(0xCC1C1C1F), contentColor = StarfishColors.Ink,
                        focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText,
                        disabledContainerColor = Color(0x661C1C1F), disabledContentColor = StarfishColors.Ink.copy(alpha = .4f)),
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
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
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
                            color = if (focused) StarfishColors.PrimaryText.copy(alpha = .62f) else secondary,
                            fontSize = 15.sp,
                        )
                        if (episode.resumeTicks > 0)
                            ProgressBar(episode.progress, Modifier.fillMaxWidth(.5f),
                                track = if (focused) Color(0x26000000) else StarfishColors.Glass)
                    }
                }
            }
            if (series.loading)
                item { Text("Loading episodes…", color = secondary, fontSize = 18.sp) }
            if (series.error != null)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatusLine(series.error.orEmpty(), StarfishColors.Error, R.drawable.ic_attention)
                        BrowseButton("Retry episodes", model::retrySeries)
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
                        BrowseButton("Check again", model::retrySeries)
                    }
                }
            if (!series.loading && series.error == null && series.nextIndex < series.total)
                item { BrowseButton("More episodes", model::loadMoreEpisodes) }
        }
    }
}
}
