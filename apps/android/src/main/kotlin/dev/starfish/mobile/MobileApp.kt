package dev.starfish.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.starfish.core.*
import kotlinx.coroutines.delay

@Composable
fun MobileApp(model: LibraryModel) {
    val state by model.state.collectAsStateWithLifecycle()
    MobileContent(state, model)
}

@Composable
internal fun MobileContent(state: LibraryState, model: LibraryModel, sample: Boolean = false) {
    // A different viewer gets a new navigation/saveable-state lifetime, not another saved tab.
    key(state.session?.server, state.session?.userId) { MobileSessionContent(state, model, sample) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MobileSessionContent(state: LibraryState, model: LibraryModel, sample: Boolean) {
    val session = state.session
    var page by rememberSaveable { mutableStateOf("Home") }
    var settings by rememberSaveable { mutableStateOf(false) }
    val screenStates = rememberSaveableStateHolder()
    val detail = state.selected != null || state.catalogTitle != null || state.request != null
    val route = when {
        state.booting -> "opening"
        session == null -> "connect"
        settings -> "settings"
        state.request != null -> "request:${state.request!!.id}"
        state.catalogTitle != null -> "catalog:${state.catalogTitle!!.type}:${state.catalogTitle!!.id}"
        state.selected != null -> "detail:${state.selected!!.id}"
        else -> page
    }
    val owner = LocalLifecycleOwner.current
    fun back() {
        when {
            state.request != null -> model.selectRequest(null)
            state.catalogTitle != null -> model.selectCatalog(null)
            state.selected != null -> model.select(null)
            settings -> settings = false
            else -> page = "Home"
        }
    }
    BackHandler(enabled = detail || settings || page != "Home") { back() }
    LaunchedEffect(owner, session?.userId, page, settings, detail, state.playback != null, state.request?.id) {
        if (session == null || settings || state.playback != null) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!detail && page == "Discover") model.discover(model.state.value.query)
            if (!detail && page == "Home") model.refresh()
            while (state.request != null || (!detail && page == "Requests")) {
                val request = model.state.value.request
                if (request != null) model.selectRequest(request) else model.loadRequests()
                delay(if (request != null) 10_000 else 30_000)
            }
        }
    }
    if (state.playback != null) { MobilePlayer(state, model); return }
    Scaffold(
        topBar = {
            TopAppBar(title = {
                Text(if (detail) "" else if (settings) "Settings" else "starfish",
                    color = if (settings) Ink else Brand, fontWeight = FontWeight.Bold)
            }, navigationIcon = {
                if (detail || settings) IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }, actions = {
                if (session != null && !settings && !detail)
                    IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, "Settings") }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Cinema))
        },
        bottomBar = {
            if (session != null && !settings && !detail) Surface(color = Cinema) {
                Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                    val icons = listOf(Icons.Default.Home, Icons.Default.Search, Icons.Default.FavoriteBorder, Icons.AutoMirrored.Filled.List)
                    listOf("Home", "Discover", "My List", "Requests").forEachIndexed { index, title ->
                        val selected = page == title
                        Column(Modifier.weight(1f).selectable(selected = selected, role = Role.Tab, onClick = { page = title })
                            .heightIn(min = 64.dp).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.background(if (selected) Raised else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(6.dp))
                                .padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Icon(icons[index], null, tint = if (selected) Ink else Secondary)
                            }
                            // Use the whole tab width: Material's label gutters split words at large text sizes.
                            Text(title, color = if (selected) Ink else Secondary, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp,
                                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp))
                        }
                    }
                }
            }
        }, containerColor = Cinema,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (sample) Text("Sample library", color = Warning, modifier = Modifier.padding(horizontal = 20.dp))
            screenStates.SaveableStateProvider(route) {
                when {
                    state.booting -> Loading("Opening your library…")
                    session == null -> Connect(state, model)
                    settings -> SettingsScreen(state, model)
                    state.request != null -> Journey(state, model)
                    state.catalogTitle != null -> CatalogDetail(state, model)
                    state.selected != null -> LibraryDetail(state, model)
                    page == "Discover" -> Discover(state, model)
                    page == "My List" -> SavedLibrary(state, model, onDiscover = { page = "Discover" })
                    page == "Requests" -> Requests(state, model, onSettings = { settings = true })
                    else -> Home(state, model, onDiscover = { page = "Discover" })
                }
            }
        }
    }
}

@Composable
private fun Connect(state: LibraryState, model: LibraryModel) {
    if (state.startupFailed) { ConnectionRecovery(state, model); return }
    var server by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var seerr by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Your own\nlittle cinema.", fontSize = 38.sp, lineHeight = 43.sp, fontWeight = FontWeight.Bold)
        Text("Sign in to your Jellyfin library. Your existing servers do the rest.", color = Secondary)
        state.connectionMessage?.let { Text(it, color = Success) }
        ConnectionField(server, { server = it }, "Jellyfin address", hint = "https://jellyfin.example")
        ConnectionField(username, { username = it }, "Username")
        ConnectionField(password, { password = it }, "Password", secret = true)
        ConnectionField(seerr, { seerr = it }, "Seerr address (optional)")
        Button(onClick = { model.login(server, username, password, seerr); password = "" },
            enabled = !state.busy && !state.startupFailed && server.isNotBlank() && username.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(if (state.busy) "Connecting…" else "Connect library")
        }
        Notice(state.error)
        Text("No Starfish backend or account is required. Use HTTPS outside your trusted home network.", color = Secondary, fontSize = 13.sp)
    }
}

@Composable
private fun ConnectionRecovery(state: LibraryState, model: LibraryModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(if (state.connectionRemovalPending) "Finish removing this connection" else "Your saved connection needs attention",
            fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
        Notice(state.error)
        Text(if (state.connectionRemovalPending)
            "Sign-in stays closed until removal is verified. Retrying will not reopen the previous viewer."
            else "Retry protected storage first. If the connection cannot be recovered, you can remove its saved credentials and sign in again.", color = Secondary)
        Button(onClick = model::retrySavedConnection, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.busy) "Removing saved connection…" else if (state.connectionRemovalPending) "Retry removal" else "Retry saved connection")
        }
        if (!state.connectionRemovalPending) OutlinedButton(onClick = model::requestConnectionReset, modifier = Modifier.fillMaxWidth()) {
            Text("Remove saved connection")
        }
    }
    if (state.confirmConnectionReset) AlertDialog(
        onDismissRequest = model::cancelConnectionReset,
        title = { Text("Remove saved connection?") },
        text = { Text("Remove the saved sign-in and service credentials from this device. You will need to enter them again. Your media, requests and server accounts are not changed. This does not revoke credentials on your servers.") },
        confirmButton = { TextButton(onClick = model::confirmConnectionReset) { Text("Remove connection") } },
        dismissButton = { TextButton(onClick = model::cancelConnectionReset) { Text("Keep connection") } },
        containerColor = Raised, titleContentColor = Ink, textContentColor = Secondary,
    )
}

@Composable
internal fun ConnectionField(value: String, change: (String) -> Unit, label: String, secret: Boolean = false, hint: String = "") {
    OutlinedTextField(value, change, label = { Text(label) }, placeholder = if (hint.isEmpty()) null else { { Text(hint) } },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else KeyboardOptions.Default,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
}

@Composable
internal fun Notice(message: String?, retry: (() -> Unit)? = null) {
    message?.let {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(it, color = Error)
            if (retry != null) OutlinedButton(onClick = retry) { Text("Try again") }
        }
    }
}

@Composable
internal fun Loading(label: String) {
    Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(label, color = Secondary)
    }
}
