package dev.finesse.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text

@Composable
internal fun TrackingSettings(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(session.radarr, session.prowlarr, session.downloader) { editing = null }
    BackHandler(editing != null) { editing = null }
    Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Request tracking", fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
        Text("Optional owner-level connections for detailed progress. Requests still go through Seerr and its approval rules. Credentials are encrypted for this profile, outside the metadata cache.", color = Color(0xFFB8B8B8), fontSize = 17.sp)
        state.connectionError?.let { Text(it, color = Color(0xFFF2A3A3), fontSize = 18.sp) }
        state.connectionMessage?.let { Text(it, color = Color(0xFF91C7AA), fontSize = 17.sp) }
        if (editing == null) {
            for ((id, name, configured) in listOf(
                Triple("radarr", "Radarr", session.radarr != null),
                Triple("prowlarr", "Prowlarr", session.prowlarr != null),
                Triple("qbit", "qBittorrent", session.downloader != null),
            )) {
                Button(onClick = { editing = id }, enabled = !state.busy) { Text(if (configured) "$name configured · edit" else "Connect $name") }
            }
        } else {
            val service = editing!!
            val api = when (service) { "radarr" -> session.radarr; "prowlarr" -> session.prowlarr; else -> null }
            val download = session.downloader.takeIf { service == "qbit" }
            val name = when (service) { "radarr" -> "Radarr"; "prowlarr" -> "Prowlarr"; else -> "qBittorrent" }
            var server by rememberSaveable(service) { mutableStateOf(download?.url ?: api?.url.orEmpty()) }
            var username by rememberSaveable(service) { mutableStateOf(download?.username.orEmpty()) }
            // Secrets are intentionally not saveable in Activity state.
            var credential by remember(service) { mutableStateOf(download?.password ?: api?.apiKey.orEmpty()) }
            Text("Connect $name", fontSize = 22.sp)
            Input(server, { server = it }, "$name URL", Modifier.fillMaxWidth())
            if (service == "qbit") Input(username, { username = it }, "qBittorrent username", Modifier.fillMaxWidth())
            Input(credential, { credential = it }, if (service == "qbit") "qBittorrent password" else "$name API key", Modifier.fillMaxWidth(), password = true)
            Text("Use HTTPS outside your trusted home network. HTTP sends credentials unencrypted.", color = Color(0xFFB8B8B8), fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = { model.configureTracking(service, server, credential, username) },
                    enabled = !state.busy && server.isNotBlank() && credential.isNotEmpty() && (service != "qbit" || username.isNotBlank())) {
                    Text(if (state.busy) "Checking connection…" else "Verify and save $name")
                }
                Button(onClick = { editing = null }, enabled = !state.busy) { Text("Cancel") }
            }
            if (api != null || download != null) Button(onClick = { model.configureTracking(service, "", "") }, enabled = !state.busy) { Text("Remove $name connection") }
        }
        SetupHelp(state)
    }
}

@Composable
private fun SetupHelp(state: LibraryState) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var fallback by remember { mutableStateOf<String?>(null) }
    val uri = LocalUriHandler.current
    Button(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide setup guidance" else "Missing a service? Setup guidance") }
    if (!expanded) return
    val connected = state.session?.seerrConnected == true
    Text(if (connected)
        "Jellyfin and Seerr are configured. Seerr can request media through its own backend connections. A missing tracking connection in Finesse does not mean that service is not installed."
        else "Jellyfin browsing and playback work without Seerr. Add Seerr for discovery and requests, then configure its library manager and downloader.",
        color = Color(0xFFB8B8B8), fontSize = 17.sp)
    Text("Movies need Radarr; shows need Sonarr; both need a downloader. Prowlarr supplies indexers. Subtitle tracks are selected in playback. Detailed TV tracking and subtitle acquisition are still being added to this alpha.", color = Color(0xFFB8B8B8), fontSize = 17.sp)
    Text("Not configured, unreachable and permission denied are different states. Check an existing service before installing another copy. Finesse does not require its own backend.", color = Color(0xFFB8B8B8), fontSize = 17.sp)
    for ((name, link) in listOf(
        "Seerr" to "https://github.com/seerr-team/seerr",
        "Radarr" to "https://github.com/Radarr/Radarr",
        "Sonarr" to "https://github.com/Sonarr/Sonarr",
        "Prowlarr" to "https://github.com/Prowlarr/Prowlarr",
        "qBittorrent" to "https://github.com/qbittorrent/qBittorrent",
        "Subtitle providers" to "https://jellyfin.org/docs/general/server/plugins/",
    )) Button(onClick = { runCatching { uri.openUri(link) }.onFailure { fallback = link } }) { Text("$name setup") }
    fallback?.let { Text("Open on your phone or computer: $it", fontSize = 17.sp) }
}
