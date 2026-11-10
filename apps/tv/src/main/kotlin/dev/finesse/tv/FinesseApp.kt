package dev.finesse.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.*
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.finesse.core.*

private val Ink = Color(0xFFF5F5F1)
private val Muted = Color(0xFFB8B8B8)
private val Red = Color(0xFFF13643)

@Composable
fun FinesseApp(model: LibraryModel = viewModel(factory = LibraryModel.Factory(LocalContext.current.applicationContext as FinesseApplication))) {
    val state by model.state.collectAsStateWithLifecycle()
    FinesseContent(state, model)
}

@Composable
internal fun FinesseContent(state: LibraryState, model: LibraryModel) {
    var page by rememberSaveable { mutableStateOf("Home") }
    val detailStates = rememberSaveableStateHolder()
    val columnState = rememberLazyListState()
    val resumeState = rememberLazyListState()
    val libraryState = rememberLazyListState()
    val focusTargets = remember { mutableMapOf<String, FocusRequester>() }
    var lastFocused by remember { mutableStateOf<String?>(null) }
    val firstNavigation = remember { FocusRequester() }
    LaunchedEffect(state.booting, state.session, state.selected, state.playback) {
        if (
            !state.booting &&
                state.session != null &&
                state.selected == null &&
                state.playback == null
        ) {
            runCatching { (lastFocused?.let(focusTargets::get) ?: firstNavigation).requestFocus() }
        }
    }
    if (state.playback != null) {
        PlayerScreen(state, model)
        return
    }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, state.session?.server, state.session?.userId) {
        if (state.session != null) lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.refresh()
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF141414))) {
        when {
            state.booting ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "finesse",
                        color = Red,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            state.session == null -> ConnectScreen(state, model)
            state.catalogTitle != null -> CatalogDetail(state, model)
            state.request != null -> RequestJourney(state, model) { model.selectRequest(null); page = "Settings" }
            state.selected != null -> {
                BackHandler { model.select(null) }
                detailStates.SaveableStateProvider("detail:${state.selected!!.id}") {
                    if (state.selected!!.type == "Series") SeriesScreen(state, model)
                    else DetailScreen(state, model)
                }
            }
            else -> {
                BackHandler(enabled = page != "Home") { page = "Home" }
                Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 24.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "finesse",
                            color = Red,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(end = 24.dp),
                        )
                        for (destination in
                            listOf("Home", "Discover", "My List", "Requests", "Settings")) {
                            Button(
                                onClick = { page = destination },
                                modifier =
                                    if (destination == "Home")
                                        Modifier.focusRequester(firstNavigation)
                                    else Modifier,
                                colors =
                                    ButtonDefaults.colors(
                                        containerColor =
                                            if (page == destination) Color(0xFF373737)
                                            else Color.Transparent
                                    ),
                            ) {
                                Text(destination, fontSize = 16.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    if (state.error != null)
                        ErrorBanner(
                            state.error!!,
                            onRetry = { model.refresh(force = true) },
                            onDismiss = model::clearError,
                        )
                    when (page) {
                        "Home",
                        "My List" ->
                            LazyColumn(
                                state = columnState,
                                verticalArrangement = Arrangement.spacedBy(24.dp),
                                contentPadding = PaddingValues(bottom = 40.dp),
                            ) {
                                if (page == "Home" && state.items.isNotEmpty())
                                    item(key = "hero") {
                                        val featured =
                                            state.resume.firstOrNull() ?: state.items.first()
                                        Hero(
                                            featured,
                                            state.session!!,
                                            onOpen = { model.select(featured) },
                                        )
                                    }
                                if (state.cached)
                                    item {
                                        Text(
                                            "Saved library${state.cachedAt?.let { " · checked ${metadataTime(it)}" }.orEmpty()}",
                                            color = Muted,
                                            fontSize = 14.sp,
                                        )
                                    }
                                if (page == "Home" && state.resume.isNotEmpty())
                                    item(key = "resume") {
                                        Text(
                                            "Continue watching",
                                            fontSize = 23.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Spacer(Modifier.height(14.dp))
                                        LazyRow(
                                            state = resumeState,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                            contentPadding = PaddingValues(8.dp),
                                        ) {
                                            items(state.resume, key = { "resume-" + it.id }) { item
                                                ->
                                                val key = "resume-" + item.id
                                                MediaCard(
                                                    item,
                                                    state.session!!,
                                                    focusTargets.getOrPut(key) { FocusRequester() },
                                                    { lastFocused = key },
                                                    { model.select(item) },
                                                )
                                            }
                                        }
                                    }
                                item(key = "library") {
                                    Text(
                                        if (page == "Home") "Recently added" else "Your library",
                                        fontSize = 23.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    LazyRow(
                                        state = libraryState,
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        contentPadding = PaddingValues(8.dp),
                                    ) {
                                        items(
                                            if (page == "My List") state.favorites else state.items,
                                            key = { it.id },
                                        ) { item ->
                                            MediaCard(
                                                item,
                                                state.session!!,
                                                focusTargets.getOrPut(item.id) { FocusRequester() },
                                                { lastFocused = item.id },
                                                { model.select(item) },
                                            )
                                        }
                                        if (page == "Home" && state.items.size < minOf(state.total, 200))
                                            item {
                                                Button(
                                                    onClick = model::loadMore,
                                                    enabled = !state.loading,
                                                    modifier = Modifier.height(148.dp),
                                                ) {
                                                    Text(
                                                        if (state.loading) "Loading…"
                                                        else "Load more"
                                                    )
                                                }
                                            }
                                        if (page == "Home" && state.items.size >= 200 && state.total > 200)
                                            item {
                                                Button(onClick = { page = "Discover" }) { Text("Search the rest of your library") }
                                            }
                                    }
                                }
                                if (state.loading && state.items.isEmpty())
                                    item { Text("Loading your library…", color = Muted) }
                                if (page == "My List" && state.favorites.isEmpty())
                                    item {
                                        EmptyState(
                                            if (state.error == null) "Your list is waiting" else "Your list is unavailable",
                                            if (state.error == null) "Save a library title from its details. Catalog bookmarks will follow."
                                            else "The server could not refresh your list. Try again when the connection is restored.",
                                        ) {
                                            model.refresh(force = true)
                                        }
                                    }
                                if (page == "Home" && !state.loading && state.items.isEmpty())
                                    item {
                                        EmptyState(
                                            if (state.error == null) "Your library is empty" else "Your library is unavailable",
                                            if (state.error == null) "Add media to Jellyfin, then refresh. Only your real library appears here."
                                            else "The server could not load your library. Try again when the connection is restored.",
                                        ) {
                                            model.refresh(force = true)
                                        }
                                    }
                            }
                        "Discover" -> DiscoverScreen(state, model, onSettings = { page = "Settings" })
                        "Requests" -> RequestsScreen(state, model, onSettings = { page = "Settings" })
                        "Settings" -> SettingsScreen(state, model)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectScreen(state: LibraryState, model: LibraryModel) {
    var readyToSignIn by remember(state.connectionMessage) { mutableStateOf(false) }
    if (state.startupFailed) { ConnectionRecovery(state, model); return }
    if (state.connectionMessage != null && !readyToSignIn) {
        ConnectionRemoved(state) { readyToSignIn = true }
        return
    }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 800
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var seerr by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val scroll = androidx.compose.foundation.rememberScrollState()
    LaunchedEffect(Unit) { withFrameNanos {}; focus.requestFocus() }
    Row(Modifier.fillMaxSize().padding(if (compact) 32.dp else 56.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 32.dp else 64.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
            Text("finesse", color = Red, fontSize = if (compact) 36.sp else 46.sp, fontWeight = FontWeight.ExtraBold)
            Text("Your own\nlittle cinema.", fontSize = if (compact) 32.sp else 42.sp, lineHeight = if (compact) 38.sp else 48.sp, fontWeight = FontWeight.Bold)
            Text("Your stories. Your screen.", color = Muted, fontSize = 20.sp)
            Text("Connect directly to your existing media servers. No Finesse backend needed.", color = Muted, fontSize = if (compact) 14.sp else 16.sp)
        }
        Column(Modifier.width(if (compact) 320.dp else 360.dp).fillMaxHeight().verticalScroll(scroll).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.connectionMessage == null) {
                Text("Make yourself at home", fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
                Text("Sign in with your Jellyfin account. Seerr is optional; other connections can be added in Settings.", color = Muted, fontSize = 16.sp)
            } else Text(state.connectionMessage!!, color = Color(0xFF91C7AA), fontSize = 16.sp, lineHeight = 24.sp)
            Input(server, { server = it }, "Server · https://jellyfin.example", Modifier.fillMaxWidth().focusRequester(focus))
            Input(user, { user = it }, "Username", Modifier.fillMaxWidth())
            Input(password, { password = it }, "Password", Modifier.fillMaxWidth(), password = true)
            Input(seerr, { seerr = it }, "Seerr URL (optional)", Modifier.fillMaxWidth())
            Button(onClick = { model.login(server, user, password, seerr); password = "" },
                enabled = !state.busy && !state.startupFailed && server.isNotBlank() && user.isNotBlank()) {
                Text(if (state.busy) "Connecting…" else "Connect library")
            }
            state.error?.let { Text(it, color = Color(0xFFF2A3A3), fontSize = 15.sp) }
            Text("Use HTTPS outside your trusted home network.", color = Muted, fontSize = 14.sp)
        }
    }
}

@Composable
internal fun Input(
    value: String,
    change: (String) -> Unit,
    label: String,
    modifier: Modifier,
    password: Boolean = false,
) {
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var keyboardPress by remember { mutableStateOf<Key?>(null) }
    androidx.compose.material3.MaterialTheme(
        colorScheme = androidx.compose.material3.darkColorScheme()
    ) {
        OutlinedTextField(
            value,
            change,
            label = { androidx.compose.material3.Text(label) },
            singleLine = true,
            modifier = modifier.onFocusChanged { if (!it.hasFocus) keyboardPress = null }.onPreviewKeyEvent { event ->
                if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                    if (event.type == KeyEventType.KeyDown) keyboardPress = event.key
                    if (event.type == KeyEventType.KeyUp) {
                        // Only a whole press on this field may open the IME. A dialog's
                        // closing key-up can arrive after this field has gained focus.
                        if (keyboardPress == event.key) keyboard?.show()
                        keyboardPress = null
                    }
                    true
                } else if (event.key == Key.DirectionDown || event.key == Key.DirectionUp) {
                    if (event.type == KeyEventType.KeyDown) {
                        keyboard?.hide()
                        focus.moveFocus(if (event.key == Key.DirectionDown) androidx.compose.ui.focus.FocusDirection.Down else androidx.compose.ui.focus.FocusDirection.Up)
                    }
                    true
                } else false
            },
            keyboardOptions = KeyboardOptions(
                showKeyboardOnFocus = false,
                autoCorrectEnabled = false,
                keyboardType = if (password) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text,
            ),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Ink,
                focusedLabelColor = Ink,
                cursorColor = Ink,
            ),
            visualTransformation =
                if (password) PasswordVisualTransformation() else VisualTransformation.None,
        )
    }
}

@Composable
private fun Hero(item: MediaItem, session: Session, onOpen: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(265.dp).clip(RoundedCornerShape(8.dp))) {
        Artwork(item, session, backdrop = true, modifier = Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xF0141414), Color(0x80141414), Color.Transparent)
                    )
                )
        )
        Column(
            Modifier.padding(28.dp).widthIn(max = 540.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (item.progress > 0f) "PICK UP WHERE YOU LEFT OFF" else "TONIGHT’S WATCH",
                color = Muted,
                fontSize = 12.sp,
                letterSpacing = 2.sp,
            )
            Text(
                item.title,
                fontSize = 36.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.overview,
                color = Muted,
                fontSize = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Button(onClick = onOpen) {
                Text(if (item.progress > 0f) "Continue watching" else "More info")
            }
        }
    }
}

@Composable
private fun MediaCard(
    item: MediaItem,
    session: Session,
    requester: FocusRequester,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    Column(Modifier.width(235.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = onClick,
            modifier =
                Modifier.width(235.dp).height(132.dp).focusRequester(requester).onFocusChanged {
                    if (it.isFocused) onFocus()
                },
        ) {
            Box(Modifier.fillMaxSize()) {
                Artwork(item, session, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxSize()
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color(0xC0000000)))
                        )
                )
                Text(
                    item.title,
                    color = Ink,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
                )
                if (item.progress > 0f)
                    Box(
                        Modifier.fillMaxWidth(item.progress)
                            .height(3.dp)
                            .align(Alignment.BottomStart)
                            .background(Red)
                    )
            }
        }
        Text(
            if (item.type == "Episode")
                "S${item.season ?: 1} · E${item.episode ?: 1} · ${item.name}"
            else listOfNotNull(item.year?.toString(), item.type).joinToString(" · "),
            color = Muted,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Artwork(
    item: MediaItem,
    session: Session,
    backdrop: Boolean = false,
    imageWidth: Int = if (backdrop) 1280 else 480,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val ownBackdrop = backdrop && item.backdropTags.isNotEmpty()
    val parentBackdrop =
        backdrop &&
            !ownBackdrop &&
            item.parentBackdropId != null &&
            item.parentBackdropTags.isNotEmpty()
    val seriesPoster =
        !ownBackdrop &&
            !parentBackdrop &&
            item.type == "Episode" &&
            item.seriesId != null &&
            item.seriesImageTag != null
    val id =
        when {
            parentBackdrop -> item.parentBackdropId
            seriesPoster -> item.seriesId
            else -> item.id
        }
    val type = if (ownBackdrop || parentBackdrop) "Backdrop/0" else "Primary"
    val tag =
        when {
            ownBackdrop -> item.backdropTags.first()
            parentBackdrop -> item.parentBackdropTags.first()
            seriesPoster -> item.seriesImageTag
            else -> item.imageTags["Primary"]
        }
    val request =
        remember(id, type, tag, session.server, session.userId, session.token, imageWidth) {
            tag?.let {
                val cacheKey = "${session.server}:${session.userId}:$id:$type:$tag:$imageWidth"
                ImageRequest.Builder(context)
                    .data(
                        "${session.server}/Items/$id/Images/$type?maxWidth=$imageWidth&quality=85&tag=$tag"
                    )
                    .addHeader("X-Emby-Token", session.token)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .build()
            }
        }
    Box(modifier.background(Color(0xFF292B30)), contentAlignment = Alignment.Center) {
        Text(item.title.take(1), color = Color(0xFF666872), fontSize = 50.sp)
        if (request != null)
            AsyncImage(
                request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
    }
}

@Composable
private fun DetailScreen(state: LibraryState, model: LibraryModel) {
    val item = state.selected!!
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(item.id) { runCatching { playFocus.requestFocus() } }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 48.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        contentPadding = PaddingValues(top = 36.dp, bottom = 40.dp),
    ) {
        item { Button(onClick = { model.select(null) }) { Text("← Back") } }
        item {
            Artwork(
                item,
                state.session!!,
                backdrop = true,
                modifier = Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(8.dp)),
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(item.name, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(
                            item.year?.toString(),
                            item.runtimeTicks?.let { "${it / 600_000_000} min" },
                            item.type,
                        )
                        .joinToString(" · "),
                    color = Muted,
                    fontSize = 18.sp,
                )
                if (state.error != null) ErrorBanner(state.error!!, onDismiss = model::clearError)
                if (item.type != "Series")
                    Button(
                        onClick = { model.play(item) },
                        enabled = !state.busy,
                        modifier = Modifier.focusRequester(playFocus),
                    ) {
                        Text(
                            if (state.busy) "Preparing playback…"
                            else if (item.resumeTicks > 0) "▶ Resume"
                            else if (item.userData.played) "▶ Play again" else "▶ Play"
                        )
                    }
                if (item.type == "Episode" && item.seriesId != null)
                    Button(onClick = { model.browseSeries(item) }, enabled = !state.busy) {
                        Text("Browse series")
                    }
                Button(onClick = { model.toggleFavorite(item) }, enabled = !state.busy) {
                    Text(if (item.userData.favorite) "✓ In My List" else "+ My List")
                }
                Text(
                    item.overview,
                    color = Muted,
                    fontSize = 19.sp,
                    lineHeight = 28.sp,
                    modifier = Modifier.widthIn(max = 900.dp),
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onRetry: (() -> Unit)? = null, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Color(0xFF352A27), RoundedCornerShape(6.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(message, color = Color(0xFFF2C8B9), fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (onRetry != null) Button(onClick = onRetry) { Text("Retry") }
        Button(onClick = onDismiss) { Text("Dismiss") }
    }
}

@Composable
private fun EmptyState(title: String, explanation: String, retry: () -> Unit) {
    Column(Modifier.padding(vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(title, fontSize = 28.sp)
        Text(explanation, color = Muted, fontSize = 18.sp)
        Button(onClick = retry) { Text("Refresh library") }
    }
}
