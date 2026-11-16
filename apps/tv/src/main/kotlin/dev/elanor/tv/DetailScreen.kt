package dev.elanor.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import dev.elanor.core.*
import dev.elanor.platform.artworkRequest

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DetailScreen(state: LibraryState, model: LibraryModel) {
    val item = state.selected ?: return
    val session = state.session ?: return
    val compact = LocalConfiguration.current.screenHeightDp < 400
    val gutter = if (compact) 32.dp else 48.dp
    val imageWidth = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceAtMost(1920)
    val playFocus = remember(item.id) { FocusRequester() }
    val backFocus = remember(item.id) { FocusRequester() }
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val available = item.location !in setOf("Offline", "Virtual")
    LaunchedEffect(item.id) { withFrameNanos {}; if (available && !state.busy) playFocus.requestFocus() else backFocus.requestFocus() }
    val margin = with(LocalDensity.current) { 6.dp.toPx() }
    val focusScroll = remember(margin) { TvSafeBringIntoViewSpec(margin) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides focusScroll) {
        Box(Modifier.fillMaxSize().testTag("title-detail")) {
            Artwork(item, session, backdrop = true, imageWidth = imageWidth,
                modifier = Modifier.matchParentSize(), alignment = Alignment.CenterEnd)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0f to ElanorColors.Canvas, .38f to ElanorColors.Canvas.copy(alpha = .96f),
                .76f to ElanorColors.Canvas.copy(alpha = .7f), 1f to ElanorColors.Canvas.copy(alpha = .15f))))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to Color.Transparent, .65f to ElanorColors.Canvas.copy(alpha = .3f), 1f to ElanorColors.Canvas)))
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = gutter,
                vertical = if (compact) 18.dp else 28.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
                item {
                    BrowseButton("Back", { model.select(null) }, Modifier.focusRequester(backFocus)
                        .focusProperties { down = playFocus })
                }
                item {
                    Column(Modifier.fillMaxWidth(if (compact) .88f else .72f),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp)) {
                        Text("IN YOUR LIBRARY",
                            fontSize = 12.sp, letterSpacing = 1.5.sp, color = Color(0xFFB8B8B8))
                        TitleIdentity(item, session, compact)
                        if (item.type == "Episode") Text(listOf(item.episodeLabel(), item.name).filter(String::isNotBlank).joinToString(" · "),
                            fontSize = 18.sp, lineHeight = 24.sp, color = Color(0xFFDDDDDD), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(item.year?.toString(), item.runtimeTicks?.let { "${it / 600_000_000} min" },
                            if (item.type != "Episode") item.type else null).joinToString(" · "),
                            color = Color(0xFFDDDDDD), fontSize = 16.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            BrowseButton(if (state.busy) "Preparing…" else if (!available) "Unavailable"
                                else if (item.resumeTicks > 0) "Resume" else if (item.userData.played) "Play again" else "Play",
                                { model.play(item) }, Modifier.focusRequester(playFocus).focusProperties { up = backFocus },
                                enabled = !state.busy && available, primary = true)
                            BrowseButton(if (item.userData.favorite) "In My List" else "My List",
                                { model.toggleFavorite(item) }, enabled = !state.busy)
                            if (item.type == "Episode" && item.seriesId != null)
                                BrowseButton("Browse series", { model.browseSeries(item) }, enabled = !state.busy)
                        }
                        if (item.resumeTicks > 0 && item.runtimeTicks != null) {
                            Box(Modifier.width(220.dp).height(3.dp).background(Color(0xFF555555))) {
                                Box(Modifier.fillMaxWidth(item.progress).fillMaxHeight().background(ElanorColors.WatchProgress))
                            }
                        }
                    }
                }
                if (state.error != null) item { Text(state.error!!, color = Color(0xFFF2A3A3), fontSize = 16.sp) }
                if (state.detailError != null) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.detailError!!, color = Color(0xFFE6B67C), fontSize = 16.sp)
                        BrowseButton("Retry details", { model.select(item); playFocus.requestFocus() })
                    }
                }
                if (item.overview.isNotBlank()) item {
                    Column(Modifier.fillMaxWidth(if (compact) .88f else .68f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(item.overview, color = Color(0xFFDDDDDD), fontSize = 17.sp, lineHeight = 25.sp,
                            maxLines = if (expanded) Int.MAX_VALUE else if (compact) 3 else 4, overflow = TextOverflow.Ellipsis)
                        if (item.overview.length > 240) BrowseButton(if (expanded) "Less" else "Read more", { expanded = !expanded })
                    }
                }
                if (state.detailLoading) item { Text("Refreshing title details…", fontSize = 14.sp, color = Color(0xFFB8B8B8)) }
            }
        }
    }
}

@Composable
internal fun TitleIdentity(item: MediaItem, session: Session, compact: Boolean) {
    val context = LocalContext.current
    val request = remember(item, session) { artworkRequest(context, item, session, false, 800, ArtworkRole.LOGO) }
    var loaded by remember(request) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = if (request == null) 0.dp else if (compact) 62.dp else 90.dp)
        .semantics(mergeDescendants = true) { contentDescription = item.playbackTitle }, contentAlignment = Alignment.CenterStart) {
        if (!loaded) Text(item.title, fontSize = if (compact) 30.sp else 40.sp,
            lineHeight = if (compact) 34.sp else 46.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (request != null) AsyncImage(request, contentDescription = null, contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart, onSuccess = { loaded = true }, onError = { loaded = false },
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().height(if (compact) 62.dp else 90.dp))
    }
}
