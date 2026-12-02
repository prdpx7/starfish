package dev.starfish.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.tv.material3.Text

@Composable
internal fun TrackingSettings(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var lastEdited by rememberSaveable { mutableStateOf<String?>(null) }
    val serviceFocus = remember { mapOf("radarr" to FocusRequester(), "prowlarr" to FocusRequester(), "qbit" to FocusRequester()) }
    val fieldFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    LaunchedEffect(session.radarr, session.prowlarr, session.downloader) { editing = null }
    // The pressed control leaves the composition when the form opens or closes; move focus with it.
    // The surrounding list can re-lay out after a save or removal and leave a refocused row off screen.
    val rows = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    suspend fun returnTo(id: String) {
        withFrameNanos {}
        if (runCatching { serviceFocus.getValue(id).requestFocus() }.isSuccess) { kotlinx.coroutines.delay(120); rows.bringIntoView() }
    }
    LaunchedEffect(editing) {
        if (editing != null) { withFrameNanos {}; runCatching { fieldFocus.requestFocus() } }
        else lastEdited?.let { returnTo(it) }
    }
    // The pressed "Use Radarr from Seerr" row disappears on success; land on the Radarr row it became.
    var adopting by remember { mutableStateOf(false) }
    LaunchedEffect(session.radarr != null) {
        if (adopting && session.radarr != null) returnTo("radarr")
        if (session.radarr != null) adopting = false
    }
    BackHandler(editing != null) { editing = null }
    Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        state.connectionError?.let { StatusLine(it, StarfishColors.Error, R.drawable.ic_attention) }
        state.connectionMessage?.let { StatusLine(it, StarfishColors.Success, R.drawable.ic_check) }
        if (editing == null) Column(Modifier.bringIntoViewRequester(rows), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            @Composable fun row(id: String, name: String, configured: Boolean) =
                SettingsRow(if (configured) name else "Connect $name", if (configured) "Connected" else "Not connected",
                    { lastEdited = id; editing = id }, Modifier.focusRequester(serviceFocus.getValue(id)), enabled = !state.busy,
                    valueColor = if (configured) StarfishColors.Success else StarfishColors.Secondary, chevron = true)
            Group {
                // Seerr already knows Radarr; an admin should not have to type its address and key.
                if (session.radarr == null && session.seerrConnected)
                    SettingsRow("Use Radarr from Seerr", "No typing", { adopting = true; model.useSeerrRadarr() }, enabled = !state.busy, chevron = true)
                row("radarr", "Radarr", session.radarr != null)
            }
            Note("Radarr shows download progress and stuck reasons, and lets you choose a release yourself. Requests still follow Seerr’s approval rules. Keys stay encrypted on this TV.")
            GroupTitle("Wider search · optional")
            Group {
                row("prowlarr", "Prowlarr", session.prowlarr != null)
                row("qbit", "qBittorrent", session.downloader != null)
            }
            Note("Only needed for releases Radarr can’t match, such as a dual-audio copy listed under a different title. Adds live speed and seeds.")
        } else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(StarfishColors.Surface).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val service = editing!!
            val api = when (service) { "radarr" -> session.radarr; "prowlarr" -> session.prowlarr; else -> null }
            val download = session.downloader.takeIf { service == "qbit" }
            val name = when (service) { "radarr" -> "Radarr"; "prowlarr" -> "Prowlarr"; else -> "qBittorrent" }
            var server by rememberSaveable(service) { mutableStateOf(download?.url ?: api?.url.orEmpty()) }
            var username by rememberSaveable(service) { mutableStateOf(download?.username.orEmpty()) }
            // Secrets are intentionally not saveable in Activity state.
            var credential by remember(service) { mutableStateOf(download?.password ?: api?.apiKey.orEmpty()) }
            Text("Connect $name", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Input(server, { server = it }, "$name URL", Modifier.fillMaxWidth().focusRequester(fieldFocus))
            if (service == "qbit") Input(username, { username = it }, "qBittorrent username", Modifier.fillMaxWidth())
            // Down from the last field must reach Save; geometrically the narrower Cancel is often closer.
            Input(credential, { credential = it }, if (service == "qbit") "qBittorrent password" else "$name API key",
                Modifier.fillMaxWidth().focusProperties { down = saveFocus }, password = true)
            Text("Use HTTPS outside your trusted home network. HTTP sends credentials unencrypted.", color = StarfishColors.Tertiary, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                BrowseButton(if (state.busy) "Checking connection…" else "Verify and save $name",
                    { model.configureTracking(service, server, credential, username) }, Modifier.focusRequester(saveFocus),
                    enabled = !state.busy && server.isNotBlank() && credential.isNotEmpty() && (service != "qbit" || username.isNotBlank()), primary = true)
                BrowseButton("Cancel", { editing = null }, enabled = !state.busy)
            }
            if (api != null || download != null) BrowseButton("Remove $name connection", { model.configureTracking(service, "", "") },
                enabled = !state.busy, tint = StarfishColors.Error)
        }
        SetupHelp(state)
    }
}

@Composable
private fun SetupHelp(state: LibraryState) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var fallback by remember { mutableStateOf<String?>(null) }
    val uri = LocalUriHandler.current
    BrowseButton(if (expanded) "Hide setup guidance" else "Missing a service? Setup guidance", { expanded = !expanded }, navigation = true)
    if (!expanded) return
    val connected = state.session?.seerrConnected == true
    Text(if (connected)
        "Jellyfin and Seerr are configured. Seerr can request media through its own backend connections. A missing tracking connection in Starfish does not mean that service is not installed."
        else "Jellyfin browsing and playback work without Seerr. Add Seerr for discovery and requests, then configure its library manager and downloader.",
        color = StarfishColors.Secondary, fontSize = 15.sp, lineHeight = 21.sp)
    Text("Movies need Radarr; shows need Sonarr; both need a downloader. Prowlarr supplies indexers. Subtitle tracks are selected in playback. Detailed TV tracking and subtitle acquisition are still being added to this alpha.", color = StarfishColors.Secondary, fontSize = 15.sp, lineHeight = 21.sp)
    Text("Not configured, unreachable and permission denied are different states. Check an existing service before installing another copy. Starfish does not require its own backend.", color = StarfishColors.Secondary, fontSize = 15.sp, lineHeight = 21.sp)
    for ((name, link) in listOf(
        "Seerr" to "https://github.com/seerr-team/seerr",
        "Radarr" to "https://github.com/Radarr/Radarr",
        "Sonarr" to "https://github.com/Sonarr/Sonarr",
        "Prowlarr" to "https://github.com/Prowlarr/Prowlarr",
        "qBittorrent" to "https://github.com/qbittorrent/qBittorrent",
        "Subtitle providers" to "https://jellyfin.org/docs/general/server/plugins/",
    )) BrowseButton("$name setup", { runCatching { uri.openUri(link) }.onFailure { fallback = link } })
    fallback?.let { Text("Open on your phone or computer: $it", fontSize = 17.sp) }
}
