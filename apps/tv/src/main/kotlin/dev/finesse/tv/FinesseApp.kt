package dev.finesse.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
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
internal fun FinesseContent(state: LibraryState, model: LibraryModel, sample: Boolean = false) {
    val viewer = state.session?.let { "${it.server}:${it.userId}" }
    var page by rememberSaveable(viewer) { mutableStateOf("Home") }
    val screenStates = key(viewer) { rememberSaveableStateHolder() }
    val focusTargets = remember(viewer) { mutableMapOf<String, FocusRequester>() }
    var lastFocused by remember(viewer) { mutableStateOf("nav:Home") }
    val firstNavigation = remember(viewer) { FocusRequester() }
    val overlay = state.selected != null || state.catalogTitle != null || state.request != null || state.playback != null
    LaunchedEffect(state.booting, viewer, overlay) {
        if (!state.booting && viewer != null && !overlay) {
            withFrameNanos {}
            val target = focusTargets[lastFocused] ?: firstNavigation
            if (runCatching { target.requestFocus() }.isFailure)
                runCatching { firstNavigation.requestFocus() }
        }
    }
    if (state.playback != null) {
        PlayerScreen(state, model)
        return
    }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, viewer) {
        if (state.session != null) lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.refresh()
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF141414))) {
        when {
            state.booting -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("finesse", color = Red, fontSize = 42.sp, fontWeight = FontWeight.ExtraBold)
            }
            state.session == null -> ConnectScreen(state, model)
            state.catalogTitle != null -> screenStates.SaveableStateProvider("catalog:${state.catalogTitle!!.id}") { CatalogDetail(state, model) }
            state.request != null -> RequestJourney(state, model) { model.selectRequest(null); page = "Settings" }
            state.selected != null -> {
                BackHandler { model.select(null) }
                screenStates.SaveableStateProvider("detail:${state.selected!!.id}") {
                    if (state.selected!!.type == "Series") SeriesScreen(state, model)
                    else DetailScreen(state, model)
                }
            }
            else -> {
                BackHandler(enabled = page != "Home") {
                    page = "Home"
                    lastFocused = "nav:Home"
                    firstNavigation.requestFocus()
                }
                val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 400
                Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 32.dp else 48.dp, vertical = if (compact) 18.dp else 28.dp)) {
                    Row(Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                        // Prefer the viewing action over a geometrically nearer More info button.
                        // A scrolled-off hero has no attached target; normal row navigation then applies.
                        if (page == "Home" && event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown) {
                            val featured = state.resume.firstOrNull() ?: state.items.firstOrNull()
                            val info = state.busy || (featured?.type != "Series" && featured?.location in setOf("Virtual", "Offline"))
                            val target = focusTargets["Home:hero:${featured?.id}${if (info) ":info" else ""}"]
                            runCatching { target?.requestFocus() ?: false }.getOrDefault(false)
                        } else false
                    }, verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
                        Text("finesse", color = Red, fontSize = if (compact) 25.sp else 30.sp,
                            fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(end = if (compact) 10.dp else 24.dp))
                        for (destination in listOf("Home", "Discover", "My List", "Requests", "Settings")) {
                            val requester = if (destination == "Home") firstNavigation
                                else focusTargets.getOrPut("nav:$destination") { FocusRequester() }
                            BrowseButton(destination, onClick = { page = destination },
                                modifier = Modifier.focusRequester(requester).onFocusChanged {
                                    if (it.isFocused) lastFocused = "nav:$destination"
                                }.semantics { selected = page == destination },
                                selected = page == destination, navigation = true)
                        }
                    }
                    if (sample) Text("Sample library", color = Color(0xFFE6B67C), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    Spacer(Modifier.height(if (compact) 14.dp else 24.dp))
                    screenStates.SaveableStateProvider(page) {
                        when (page) {
                            "Home", "My List" -> BrowseScreen(state, model, page,
                                focusTargets = focusTargets, onFocused = { lastFocused = it },
                                onDiscover = { page = "Discover" })
                            else -> {
                                if (state.error != null) ErrorBanner(state.error!!, onRetry = { model.refresh(force = true) }, onDismiss = model::clearError)
                                when (page) {
                                    "Discover" -> DiscoverScreen(state, model, onSettings = { page = "Settings" })
                                    "Requests" -> RequestsScreen(state, model, onSettings = { page = "Settings" })
                                    "Settings" -> SettingsScreen(state, model)
                                }
                            }
                        }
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
internal fun Artwork(
    item: MediaItem,
    session: Session,
    backdrop: Boolean = false,
    imageWidth: Int = if (backdrop) 1280 else 480,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val request = remember(item, session.server, session.userId, session.token, backdrop, imageWidth) {
        dev.finesse.platform.artworkRequest(context, item, session, backdrop, imageWidth)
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
