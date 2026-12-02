package dev.starfish.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.starfish.core.LibraryModel
import dev.starfish.core.LibraryState

@Composable
internal fun SettingsScreen(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    var connection by remember { mutableStateOf<String?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(session.userName, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(session.server, color = Secondary)
        Text("Connected directly to your existing services. Credentials are encrypted on this device; SQLite holds only bounded metadata.", color = Secondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) { Text("Autoplay next episode"); Text("Off by default. This preference is local.", color = Secondary, fontSize = 13.sp) }
            Switch(state.autoplay, model::setAutoplay)
        }
        Notice(state.error)
        Text("Connections", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        listOf("seerr" to "Seerr", "radarr" to "Radarr", "prowlarr" to "Prowlarr", "qbit" to "qBittorrent").forEach { (id, label) ->
            val address = when (id) { "seerr" -> session.seerrUrl; "radarr" -> session.radarr?.url; "prowlarr" -> session.prowlarr?.url; else -> session.downloader?.url }
            OutlinedCard(onClick = { connection = if (connection == id) null else id }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, fontWeight = FontWeight.SemiBold)
                    Text(address ?: "Not configured · optional", color = Secondary, fontSize = 13.sp)
                }
            }
            if (connection == id) key(id) { ServiceForm(id, state, model, onCancel = { connection = null }) }
        }
        Notice(state.seerrError)
        Notice(state.connectionError)
        state.connectionMessage?.let { Text(it, color = Secondary) }
        Text("Storage & devices", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text("Each device has its own cache. Jellyfin supplies acknowledged progress and library favorites. Phone-to-TV QR setup is not available yet.", color = Secondary)
        OutlinedButton(onClick = model::clearMetadataCache, enabled = !state.busy) { Text("Clear metadata cache") }
        OutlinedButton(onClick = { confirmSignOut = true }, enabled = !state.busy) { Text("Sign out") }
        Spacer(Modifier.height(16.dp))
    }
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false }, title = { Text("Sign out of this device?") },
        text = { Text("Your service library and other devices are not deleted or reset.") },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; model.signOut() }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } })
}

@Composable
private fun ServiceForm(service: String, state: LibraryState, model: LibraryModel, onCancel: () -> Unit) {
    val session = state.session ?: return
    var server by remember { mutableStateOf(when (service) { "seerr" -> session.seerrUrl; "radarr" -> session.radarr?.url; "prowlarr" -> session.prowlarr?.url; else -> session.downloader?.url }.orEmpty()) }
    var user by remember { mutableStateOf(if (service == "qbit") session.downloader?.username.orEmpty() else session.userName) }
    var secret by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ConnectionField(server, { server = it }, "Server address")
        if (service in setOf("seerr", "qbit")) ConnectionField(user, { user = it }, if (service == "seerr") "Jellyfin username" else "Downloader username")
        ConnectionField(secret, { secret = it }, if (service in setOf("seerr", "qbit")) "Password" else "API key", secret = true)
        Text(if (service == "seerr") "Uses Seerr's Jellyfin sign-in and verifies your identity."
            else "Owner connection only. This does not change Seerr request permissions.", color = Secondary, fontSize = 13.sp)
        Button(onClick = {
            if (service == "seerr") model.connectSeerr(server, user, secret)
            else model.configureTracking(service, server, secret, user)
            secret = ""
        }, enabled = !state.busy && server.isNotBlank() && secret.isNotBlank()) { Text(if (state.busy) "Checking…" else "Verify and save") }
        if (service != "seerr") OutlinedButton(onClick = { model.configureTracking(service, "", ""); secret = "" }, enabled = !state.busy) { Text("Remove this connection") }
        TextButton(onClick = { secret = ""; onCancel() }) { Text("Close") }
    }
}
