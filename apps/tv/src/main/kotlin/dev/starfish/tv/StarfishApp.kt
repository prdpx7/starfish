package dev.starfish.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import dev.starfish.core.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private val Ink = StarfishColors.Ink
private val Muted = StarfishColors.Secondary


@Composable
fun StarfishApp(model: LibraryModel = viewModel(factory = LibraryModel.Factory(LocalContext.current.applicationContext as StarfishApplication))) {
    val state by model.state.collectAsStateWithLifecycle()
    StarfishContent(state, model)
}

/** The picture behind Home. With nothing to show, the splash has nothing to wait for. */
@Composable
private fun HomeStage(stage: () -> MediaItem?, session: dev.starfish.core.Session, covered: MutableState<Boolean>,
    onReady: () -> Unit) {
    val item = stage()
    LaunchedEffect(item == null) { if (item == null) onReady() }
    // While the backdrop paints every pixel (its layer starts with the canvas colour), the page needs no fill.
    DisposableEffect(item != null) { covered.value = item != null; onDispose { covered.value = false } }
    item?.let { HomeBackdrop(it, session, onReady = onReady) }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun StarfishContent(state: LibraryState, model: LibraryModel, sample: Boolean = false) {
    val viewer = state.session?.let { "${it.server}:${it.userId}" }
    var page by rememberSaveable(viewer) { mutableStateOf("Home") }
    val screenStates = key(viewer) { rememberSaveableStateHolder() }
    val focusTargets = remember(viewer) { mutableMapOf<String, FocusRequester>() }
    var lastFocused by remember(viewer) { mutableStateOf("nav:Home") }
    val firstNavigation = remember(viewer) { FocusRequester() }
    val overlay = state.selected != null || state.catalogTitle != null || state.request != null || state.playback != null
    // Until the first library answer arrives there is nothing true to show, so the splash stays up: never an empty
    // library or a loading line. A failed load ends the splash, and the error shows instead.
    val starting = state.booting || (state.session != null && state.loading && state.error == null &&
        state.items.isEmpty() && state.resume.isEmpty() && !overlay)
    // Home appears whole: the splash stays until the hero's picture is drawn, at most 1.5 s after the library
    // arrives, then fades. Never a flat screen with text waiting for its art.
    var revealed by remember(viewer) { mutableStateOf(false) }
    LaunchedEffect(starting, viewer) { if (!starting && viewer != null) { kotlinx.coroutines.delay(1_500); revealed = true } }
    LaunchedEffect(overlay, page) { if (overlay || page != "Home") revealed = true }
    val splash = starting || (viewer != null && !revealed)
    // Startup ends when the splash lifts on a whole screen; Android records it as the time to full display.
    val activity = androidx.activity.compose.LocalActivity.current
    LaunchedEffect(splash) { if (!splash) activity?.reportFullyDrawn() }
    LaunchedEffect(starting, viewer, overlay) {
        if (!starting && viewer != null && !overlay) {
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
    // One full-screen fill, and none under Home's backdrop, which covers it: a TV GPU runs out of pixels per
    // frame at 1080p, and every pass hidden under another one is one it can't spend on the frame.
    val backdropCovers = remember(viewer) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().drawBehind { if (!backdropCovers.value) drawRect(StarfishColors.Canvas) }) {
        when {
            starting -> Box(Modifier.fillMaxSize())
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
                val navScope = rememberCoroutineScope()
                val featured = if (page == "Home") homeFeatured(state.items, state.resume) else null
                // In the rows, the bar steps aside and the spotlighted title takes the background.
                var rowsMode by remember(viewer) { mutableStateOf(false) }
                // Read only by the backdrop's own scope: a new spotlight redraws the picture, not this whole shell.
                val spotlight = remember(viewer) { mutableStateOf<MediaItem?>(null) }
                val barShown by androidx.compose.animation.core.animateFloatAsState(
                    if (page == "Home" && rowsMode) 0f else 1f, label = "bar")
                // Where the bar ends up; the page is measured once for that, then both only slide.
                val barTarget = if (page == "Home" && rowsMode) 0f else 1f
                val home = page == "Home"
                HomeStage({ spotlight.value?.takeIf { home } ?: featured }, state.session!!, backdropCovers, onReady = { revealed = true })
                androidx.compose.ui.layout.Layout(modifier = Modifier.fillMaxSize()
                    .padding(horizontal = if (compact) 32.dp else 56.dp, vertical = if (compact) 16.dp else 24.dp), content = {
                    Column(Modifier.graphicsLayer { alpha = barShown }) {
                    // Entering the bar from content lands on the current destination, not the nearest tab.
                    Row(Modifier.fillMaxWidth().focusProperties {
                        enter = { (if (page == "Home") firstNavigation else focusTargets["nav:$page"]) ?: FocusRequester.Default }
                    }.focusGroup().onPreviewKeyEvent { event ->
                        // Prefer the viewing action over a geometrically nearer More info button.
                        // A scrolled-off hero has no attached target; normal row navigation then applies.
                        if (page == "Home" && event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown) {
                            val info = state.busy || (featured?.type != "Series" && featured?.location in setOf("Virtual", "Offline"))
                            val target = focusTargets["Home:hero:${featured?.id}${if (info) ":info" else ""}"]
                            runCatching { target?.requestFocus() ?: false }.getOrDefault(false)
                        } else false
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Wordmark(if (compact) 22.dp else 26.dp) }
                        // Tabs sit together in one translucent capsule, centred like a tvOS tab bar.
                        Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0x1FFFFFFF)).padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            for ((destination, label) in listOf("Home" to "Home", "Discover" to "Search", "Requests" to "Requests")) {
                                val requester = if (destination == "Home") firstNavigation
                                    else focusTargets.target("nav:$destination")
                                val visibility = remember(destination) { BringIntoViewRequester() }
                                BrowseButton(label, onClick = { page = destination },
                                    modifier = Modifier.focusRequester(requester).bringIntoViewRequester(visibility).onFocusChanged {
                                        if (it.isFocused) {
                                            lastFocused = "nav:$destination"
                                            navScope.launch { visibility.bringIntoView() }
                                        }
                                    }.semantics { selected = page == destination },
                                    selected = page == destination, navigation = true,
                                    icon = if (destination == "Discover") R.drawable.ic_search else null)
                            }
                        }
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                            RoundButton(R.drawable.ic_settings, "Settings", { page = "Settings" },
                                Modifier.focusRequester(focusTargets.target("nav:Settings"))
                                    .onFocusChanged { if (it.isFocused) lastFocused = "nav:Settings" }
                                    .semantics { selected = page == "Settings" }, selected = page == "Settings")
                        }
                    }
                    if (sample) Text("Sample library", color = Color(0xFFE6B67C), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
                    }
                    Box { screenStates.SaveableStateProvider(page) {
                        when (page) {
                            "Home" -> BrowseScreen(state, model, page,
                                focusTargets = focusTargets, onFocused = { lastFocused = it },
                                onRowsMode = { rowsMode = it }, onSpotlight = { spotlight.value = it },
                                onDiscover = { page = "Discover" },
                                onHome = { page = "Home"; lastFocused = "nav:Home"; runCatching { firstNavigation.requestFocus() } })
                            else -> {
                                if (state.error != null) ErrorBanner(state.error!!, onRetry = { model.refresh(force = true) }, onDismiss = model::clearError)
                                when (page) {
                                    "Discover" -> DiscoverScreen(state, model, onSettings = { page = "Settings" },
                                        focusTargets = focusTargets, onFocused = { lastFocused = it })
                                    "Requests" -> RequestsScreen(state, model, onSettings = { page = "Settings" },
                                        focusTargets = focusTargets, onFocused = { lastFocused = it })
                                    "Settings" -> SettingsScreen(state, model)
                                }
                            }
                        }
                    } }
                }) { measurables, constraints ->
                    // Folding the bar used to resize the page every frame, re-measuring every row: the stutter
                    // between Play and the first row. Now the page is measured for the bar's final state and the
                    // fold only moves things, which costs a placement per frame, not a layout.
                    val loose = constraints.copy(minHeight = 0)
                    val bar = measurables[0].measure(loose)
                    val reserved = (bar.height * barTarget).roundToInt()
                    val content = measurables[1].measure(loose.copy(maxHeight = (constraints.maxHeight - reserved).coerceAtLeast(0)))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val top = (bar.height * barShown).roundToInt()
                        bar.place(0, top - bar.height)
                        content.place(0, top)
                    }
                }
            }
        }
        // One splash from launch until Home can be shown whole; it fades as Home appears beneath it.
        androidx.compose.animation.AnimatedVisibility(splash, enter = androidx.compose.animation.EnterTransition.None,
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(280))) {
            Box(Modifier.fillMaxSize().background(StarfishColors.Canvas), contentAlignment = Alignment.Center) { Wordmark(44.dp) }
        }
    }
}

@Composable
private fun ConnectScreen(state: LibraryState, model: LibraryModel) {
    var readyToSignIn by remember(state.connectionMessage) { mutableStateOf(false) }
    if (state.startupFailed) { ConnectionRecovery(state, model); return }
    // A deliberate sign-out goes straight back to the form; only recovery removals explain themselves first.
    if (state.connectionMessage != null && state.signInHint == null && !readyToSignIn) {
        ConnectionRemoved(state) { readyToSignIn = true }
        return
    }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 400
    val hint = state.signInHint
    // A returning viewer only needs their password; the full form stays one press away.
    var fullForm by rememberSaveable(hint) { mutableStateOf(hint == null) }
    var server by rememberSaveable(hint) { mutableStateOf(hint?.server.orEmpty()) }
    var user by rememberSaveable(hint) { mutableStateOf(hint?.userName.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var seerr by rememberSaveable(hint) { mutableStateOf(hint?.seerrUrl.orEmpty()) }
    val first = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val scroll = androidx.compose.foundation.rememberScrollState()
    val canSubmit = !state.busy && !state.startupFailed && server.isNotBlank() && user.isNotBlank()
    fun submit() { if (canSubmit) { model.login(server, user, password, seerr); password = "" } }
    // Known addresses start on the password; focusing nudges the scroll column, which already fits.
    LaunchedEffect(fullForm) {
        withFrameNanos {}
        runCatching { (if (hint != null && !fullForm) passwordFocus else first).requestFocus() }
        withFrameNanos {}; scroll.scrollTo(0)
    }
    LaunchedEffect(state.error) {
        if (state.error != null) { runCatching { passwordFocus.requestFocus() }; scroll.animateScrollTo(scroll.maxValue) }
    }
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.radialGradient(
        listOf(Color(0xFF26262C), StarfishColors.Canvas), radius = 1400f)), contentAlignment = Alignment.Center) {
        val returning = !fullForm && hint != null
        Column(Modifier.width(if (returning) 460.dp else 600.dp).padding(vertical = 16.dp).clip(RoundedCornerShape(28.dp))
            .background(Color(0xE61C1C20)).verticalScroll(scroll)
            .padding(horizontal = 32.dp, vertical = if (compact || !returning) 22.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact || !returning) 10.dp else 14.dp)) {
            Wordmark(26.dp)
            if (returning) {
                Box(Modifier.size(if (compact) 56.dp else 72.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(StarfishColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                    Text(hint.userName.take(1).uppercase(), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
                Text("Welcome back, ${hint.userName}", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text("Jellyfin at ${hint.server.substringAfter("://").substringBefore('/').substringBefore(':')}",
                    color = Muted, fontSize = 15.sp)
                state.connectionMessage?.let { Text(it, color = StarfishColors.Success, fontSize = 15.sp) }
            } else {
                Text(state.connectionMessage ?: "Sign in with Jellyfin",
                    fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            if (!returning) {
                Input(server, { server = it }, "Jellyfin address, e.g. http://192.168.1.20:8096", Modifier.fillMaxWidth().focusRequester(first))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Input(user, { user = it }, "Username", Modifier.weight(1f))
                    Input(password, { password = it }, "Password", Modifier.weight(1f).focusRequester(passwordFocus), password = true)
                }
            } else Input(password, { password = it }, "Password", Modifier.fillMaxWidth().focusRequester(passwordFocus), password = true,
                last = true, onSubmit = ::submit)
            if (!returning)
                Input(seerr, { seerr = it }, "Seerr address for requests, optional", Modifier.fillMaxWidth(), last = true, onSubmit = ::submit)
            state.error?.let { StatusLine(it, StarfishColors.Error, R.drawable.ic_attention) }
            BrowseButton(if (state.busy) "Connecting…" else if (returning) "Sign in" else "Connect library",
                ::submit, Modifier.fillMaxWidth(), enabled = canSubmit, primary = true, wide = true)
            if (returning) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BrowseButton("Not ${hint.userName}?", { user = ""; fullForm = true }, navigation = true)
                BrowseButton("Use another server", { fullForm = true }, navigation = true)
            } else Text("Press OK on a field to type. Use HTTPS outside your home network.", color = StarfishColors.Tertiary,
                fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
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
    last: Boolean = false,
    onSubmit: () -> Unit = {},
    leading: Int? = null,
    /** A lone field such as search: the hint sits inside the empty field and never floats up as a label. */
    hintOnly: Boolean = false,
) {
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var keyboardPress by remember { mutableStateOf<Key?>(null) }
    // TV fields stay read-only until Center: a read-only field opens no input session, so D-pad
    // focus can never summon the IME (a delayed hide() loses the race on some TVs).
    var editing by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    fun finish(next: Boolean) {
        editing = false
        keyboard?.hide()
        if (next) { if (last) onSubmit() else focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Next) }
    }
    androidx.compose.material3.MaterialTheme(
        colorScheme = androidx.compose.material3.darkColorScheme()
    ) {
        androidx.compose.material3.TextField(
            value,
            change,
            label = if (hintOnly) null else { { androidx.compose.material3.Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            placeholder = if (!hintOnly) null else { { androidx.compose.material3.Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            shape = RoundedCornerShape(14.dp),
            leadingIcon = leading?.let { icon -> { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(icon), null) } },
            singleLine = true,
            readOnly = !editing,
            modifier = modifier.focusRequester(field).onFocusChanged {
                if (!it.hasFocus) { keyboardPress = null; editing = false }
            }.onPreviewKeyEvent { event ->
                if (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter) {
                    if (event.type == KeyEventType.KeyDown) keyboardPress = event.key
                    if (event.type == KeyEventType.KeyUp) {
                        // Only a whole press on this field may open the IME. A dialog's
                        // closing key-up can arrive after this field has gained focus.
                        if (keyboardPress == event.key) {
                            editing = true
                            keyboard?.show()
                        }
                        keyboardPress = null
                    }
                    true
                } else if (event.key == Key.Back && editing) {
                    if (event.type == KeyEventType.KeyUp) finish(false)
                    true
                } else if (!editing && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                    // A read-only field would otherwise swallow sideways moves into its text cursor.
                    if (event.type == KeyEventType.KeyDown) focus.moveFocus(
                        if (event.key == Key.DirectionLeft) androidx.compose.ui.focus.FocusDirection.Left else androidx.compose.ui.focus.FocusDirection.Right)
                    true
                } else if (event.key == Key.DirectionDown || event.key == Key.DirectionUp) {
                    if (event.type == KeyEventType.KeyDown) {
                        finish(false)
                        focus.moveFocus(if (event.key == Key.DirectionDown) androidx.compose.ui.focus.FocusDirection.Down else androidx.compose.ui.focus.FocusDirection.Up)
                    }
                    true
                } else false
            },
            keyboardOptions = KeyboardOptions(
                showKeyboardOnFocus = false,
                autoCorrectEnabled = false,
                keyboardType = if (password) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text,
                imeAction = if (last) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Next,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onNext = { finish(true) }, onDone = { finish(true) }, onSearch = { finish(true) },
            ),
            // Unfocused fields are glass; the focused field turns white like every other focused control.
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = StarfishColors.Focus,
                unfocusedContainerColor = StarfishColors.Glass,
                disabledContainerColor = StarfishColors.Glass,
                focusedTextColor = StarfishColors.PrimaryText,
                unfocusedTextColor = Ink,
                focusedLabelColor = StarfishColors.PrimaryText.copy(alpha = .62f),
                unfocusedLabelColor = Muted,
                focusedLeadingIconColor = StarfishColors.PrimaryText,
                unfocusedLeadingIconColor = Muted,
                cursorColor = StarfishColors.PrimaryText,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
            visualTransformation =
                if (password) PasswordVisualTransformation() else VisualTransformation.None,
        )
    }
    LaunchedEffect(editing) { if (editing) runCatching { field.requestFocus() } }
    // The IME consumes the Back that closes it, so this field never sees that key. Leave editing
    // once the keyboard has been shown and is gone again, or Left/Right stay trapped in the text.
    // Read the root insets on layout: the activity fits system windows, so Compose IME insets stay zero.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(editing, view) {
        if (!editing) return@DisposableEffect onDispose {}
        var shown = false
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val visible = androidx.core.view.ViewCompat.getRootWindowInsets(view)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            if (visible) shown = true else if (shown) { shown = false; editing = false }
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
}

@Composable
internal fun Artwork(
    item: MediaItem,
    session: Session,
    backdrop: Boolean = false,
    imageWidth: Int = if (backdrop) 1280 else 480,
    modifier: Modifier,
    alignment: Alignment = Alignment.Center,
    role: ArtworkRole = if (backdrop) ArtworkRole.BACKDROP else ArtworkRole.POSTER,
    /** Fill the frame even with artwork of the other orientation, instead of letterboxing it. */
    fill: Boolean = false,
    /** Called once the picture is drawn, or has failed and will not be. */
    onSettled: () -> Unit = {},
) {
    val context = LocalContext.current
    val source = item.artwork(role)
    val landscape = role == ArtworkRole.BACKDROP || role == ArtworkRole.THUMBNAIL
    val request = remember(item, session.server, session.userId, session.token, role, imageWidth) {
        dev.starfish.platform.artworkRequest(context, item, session, backdrop, imageWidth, role)
    }
    var fitPoster by remember(request, role) { mutableStateOf(!fill && landscape && source?.portrait == true) }
    var loaded by remember(request) { mutableStateOf(false) }
    // A backdrop sits on the page canvas; a placeholder fill under it would be one more full-screen pass.
    // Other artwork fills until its picture arrives and covers the frame (a letterboxed picture keeps the fill).
    Box(if (role == ArtworkRole.BACKDROP) modifier else modifier.drawBehind { if (!loaded || fitPoster) drawRect(StarfishColors.Surface) },
        contentAlignment = Alignment.Center) {
        // Cards carry no caption on Home, so a missing picture still names the title.
        if (!loaded && role != ArtworkRole.BACKDROP) Text(item.title, color = StarfishColors.Secondary, fontSize = 17.sp,
            lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 4, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(14.dp).clearAndSetSemantics {})
        if (request == null) LaunchedEffect(Unit) { onSettled() }
        else
            AsyncImage(
                request,
                contentDescription = null,
                contentScale = if (fitPoster) ContentScale.Fit else ContentScale.Crop,
                alignment = alignment,
                onSuccess = {
                    loaded = true
                    onSettled()
                    val drawable = it.result.drawable
                    if (!fill && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0)
                        fitPoster = if (landscape) drawable.intrinsicWidth < drawable.intrinsicHeight * 1.35f
                            else drawable.intrinsicWidth > drawable.intrinsicHeight
                },
                onError = { loaded = false; onSettled() },
                modifier = Modifier.fillMaxSize(),
            )
    }
}

@Composable
private fun ErrorBanner(message: String, onRetry: (() -> Unit)? = null, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(StarfishColors.Surface, RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusLine(message, StarfishColors.Error, R.drawable.ic_attention, Modifier.weight(1f), size = 16)
        if (onRetry != null) BrowseButton("Retry", onRetry)
        BrowseButton("Dismiss", onDismiss)
    }
}
