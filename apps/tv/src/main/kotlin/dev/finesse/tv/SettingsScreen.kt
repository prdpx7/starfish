package dev.finesse.tv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import java.text.DateFormat
import java.util.Date

internal fun metadataTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
internal fun SettingsScreen(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    LazyColumn(verticalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(8.dp)) {
        item { Text("Your space", fontSize = 32.sp, fontWeight = FontWeight.Bold) }
        item {
            Text("Signed in as ${session.userName}", fontSize = 20.sp)
            Text(session.server, color = Color(0xFFB8B8B8), fontSize = 18.sp)
        }
        item { SeerrConnection(state, model) }
        item {
            Button(onClick = { model.setAutoplay(!state.autoplay) }) {
                Text("Autoplay next episode: ${if (state.autoplay) "On" else "Off"}")
            }
        }
        item { Text("Autoplay waits until the episode ends. New seasons require confirmation.", color = Color(0xFFB8B8B8), fontSize = 16.sp) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = { model.refresh(force = true) }, enabled = !state.loading) { Text("Refresh library") }
                Button(onClick = model::clearMetadataCache, enabled = !state.busy) { Text("Clear metadata cache") }
            }
        }
        item { Text("Clears saved browsing data, not your media, My List, viewing preferences or watch history. Fresh data is fetched when needed.", color = Color(0xFFB8B8B8), fontSize = 16.sp) }
        if (session.proxyOrigin == null) item { TrackingSettings(state, model) }
        item { Button(onClick = model::signOut, enabled = !state.busy) { Text("Sign out") } }
    }
}

@Composable
internal fun SeerrConnection(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    if (session.proxyOrigin != null) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Legacy proxy connection", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text("This saved session still uses the earlier proxy. To connect directly to Jellyfin and Seerr, sign out and enter their addresses. Existing server data is not changed.", color = Color(0xFFB8B8B8), fontSize = 18.sp)
            state.seerrError?.let { Text("This legacy connection needs attention. Sign out to set up direct connections.", color = Color(0xFFF2A3A3), fontSize = 18.sp) }
        }
        return
    }
    var edit by rememberSaveable(session.seerrConnected) { mutableStateOf(!session.seerrConnected) }
    var server by rememberSaveable(session.seerrUrl) { mutableStateOf(session.seerrUrl.orEmpty()) }
    var username by rememberSaveable(session.userId) { mutableStateOf(session.userName) }
    var password by remember { mutableStateOf("") }
    Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (session.seerrConnected) "Seerr connected" else "Connect Seerr", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        state.seerrError?.let { Text(it, color = Color(0xFFF2A3A3), fontSize = 18.sp) }
        Text("Use your existing Seerr address and Jellyfin account for discovery and requests. Library playback works independently.", color = Color(0xFFB8B8B8), fontSize = 18.sp)
        if (!edit) {
            Text(session.seerrUrl.orEmpty(), color = Color(0xFFB8B8B8), fontSize = 18.sp)
            Button(onClick = { edit = true }) { Text("Change Seerr connection") }
        } else {
            Input(server, { server = it }, "Seerr URL", Modifier.fillMaxWidth())
            Input(username, { username = it }, "Jellyfin username", Modifier.fillMaxWidth())
            Input(password, { password = it }, "Jellyfin password", Modifier.fillMaxWidth(), password = true)
            Text("Use HTTPS outside your trusted home network. HTTP credentials are sent unencrypted.", color = Color(0xFFB8B8B8), fontSize = 15.sp)
            Button(onClick = { model.connectSeerr(server, username, password); password = "" },
                enabled = !state.busy && server.isNotBlank() && username.isNotBlank() && password.isNotEmpty()) {
                Text(if (state.busy) "Connecting…" else "Connect using Jellyfin")
            }
        }
    }
}
