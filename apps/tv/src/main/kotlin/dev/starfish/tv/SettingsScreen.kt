package dev.starfish.tv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import java.text.DateFormat
import java.util.Date

internal fun metadataTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
internal fun SettingsScreen(state: LibraryState, model: LibraryModel) {
    val session = state.session ?: return
    var confirmSignOut by remember { mutableStateOf(false) }
    var editSeerr by rememberSaveable(session.seerrConnected) { mutableStateOf(false) }
    val confirmFocus = remember { FocusRequester() }
    LaunchedEffect(confirmSignOut) { if (confirmSignOut) { withFrameNanos {}; runCatching { confirmFocus.requestFocus() } } }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 400
    Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        if (!compact) Column(Modifier.width(260.dp).padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(150.dp).clip(RoundedCornerShape(38.dp)).background(Brush.verticalGradient(listOf(Color(0xFF3A3A42), StarfishColors.Surface))),
                contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(painterResource(R.drawable.ic_starfish), null, modifier = Modifier.size(84.dp))
            }
            Text("Settings", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("Your media stays on your own server. Starfish only connects to it.", color = StarfishColors.Secondary,
                fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
        }
        LazyColumn(Modifier.weight(1f).widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 8.dp)) {
            item { GroupTitle("Account") }
            item {
                Group {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(StarfishColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                            Text(session.userName.take(1).uppercase(), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Signed in as ${session.userName}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(session.server, color = StarfishColors.Secondary, fontSize = 14.sp)
                        }
                    }
                    if (session.proxyOrigin == null) SettingsRow(if (session.seerrConnected) "Change Seerr connection" else "Connect Seerr",
                        if (session.seerrConnected) "Connected" else "Not connected", { editSeerr = !editSeerr },
                        valueColor = if (session.seerrConnected) StarfishColors.Success else StarfishColors.Secondary, chevron = true)
                }
            }
            if (session.proxyOrigin != null || editSeerr || !session.seerrConnected || state.seerrError != null)
                item { SeerrConnection(state, model, editing = session.proxyOrigin == null && (editSeerr || !session.seerrConnected)) }
            item { GroupTitle("Playback") }
            item {
                Group {
                    SettingsRow("Autoplay next episode", if (state.autoplay) "On" else "Off", { model.setAutoplay(!state.autoplay) }, toggle = state.autoplay)
                }
            }
            item { Note("Autoplay waits until the episode ends. New seasons require confirmation.") }
            item { GroupTitle("Library") }
            item {
                Group {
                    SettingsRow("Refresh library", if (state.loading) "Refreshing…" else null, { model.refresh(force = true) }, enabled = !state.loading)
                    SettingsRow("Clear saved browsing data", null, model::clearMetadataCache, enabled = !state.busy)
                }
            }
            item { Note("Clearing affects only data saved on this TV. Your media, My List and watch history stay as they are.") }
            if (session.proxyOrigin == null) {
                item { GroupTitle("Owner tools") }
                item { TrackingSettings(state, model) }
            }
            item { Spacer(Modifier.height(8.dp)) }
            item {
                if (!confirmSignOut) Group { SettingsRow("Sign out", null, { confirmSignOut = true }, enabled = !state.busy, destructive = true) }
                else Column(Modifier.clip(RoundedCornerShape(16.dp)).background(StarfishColors.Surface).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Sign out of ${session.userName} on this TV? Saved connections on this TV are removed; your servers and media are not changed.",
                        fontSize = 16.sp, lineHeight = 23.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        BrowseButton("Sign out", { confirmSignOut = false; model.signOut() }, Modifier.focusRequester(confirmFocus),
                            enabled = !state.busy, tint = StarfishColors.Error)
                        BrowseButton("Cancel", { confirmSignOut = false })
                    }
                }
            }
        }
    }
}

@Composable
internal fun GroupTitle(title: String) {
    Text(title.uppercase(), fontSize = 13.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold,
        color = StarfishColors.Tertiary, modifier = Modifier.padding(start = 18.dp, top = 12.dp))
}

@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(StarfishColors.Surface), content = content)
}

@Composable
internal fun Note(text: String) {
    Text(text, color = StarfishColors.Tertiary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 18.dp))
}

/** A tvOS-style list row: title, current value, and a chevron or switch. Focus fills it white. */
@Composable
internal fun SettingsRow(title: String, value: String?, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, valueColor: Color = StarfishColors.Secondary, chevron: Boolean = false,
    toggle: Boolean? = null, destructive: Boolean = false) {
    Surface(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent,
            contentColor = if (destructive) StarfishColors.Error else StarfishColors.Ink,
            focusedContainerColor = StarfishColors.Focus, focusedContentColor = StarfishColors.PrimaryText,
            disabledContainerColor = Color.Transparent, disabledContentColor = StarfishColors.Ink.copy(alpha = .4f))) {
        val focused = LocalContentColor.current == StarfishColors.PrimaryText
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = if (destructive) FontWeight.SemiBold else FontWeight.Medium, modifier = Modifier.weight(1f))
            if (value != null) Text(value, fontSize = 15.sp, color = if (focused) StarfishColors.PrimaryText.copy(alpha = .6f) else valueColor)
            if (toggle != null) Box(Modifier.width(46.dp).height(28.dp).clip(CircleShape)
                .background(if (toggle) StarfishColors.Success else if (focused) Color(0x33000000) else StarfishColors.GlassStrong)) {
                Box(Modifier.padding(3.dp).size(22.dp).align(if (toggle) Alignment.CenterEnd else Alignment.CenterStart)
                    .clip(CircleShape).background(Color.White))
            }
            if (chevron) Icon(painterResource(R.drawable.ic_chevron_right), null, modifier = Modifier.size(20.dp),
                tint = LocalContentColor.current.copy(alpha = .45f))
        }
    }
}

@Composable
internal fun SeerrConnection(state: LibraryState, model: LibraryModel, editing: Boolean = true) {
    val session = state.session ?: return
    if (session.proxyOrigin != null) {
        Column(Modifier.clip(RoundedCornerShape(16.dp)).background(StarfishColors.Surface).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Legacy proxy connection", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("This saved session still uses the earlier proxy. To connect directly to Jellyfin and Seerr, sign out and enter their addresses. Existing server data is not changed.", color = StarfishColors.Secondary, fontSize = 15.sp, lineHeight = 21.sp)
            state.seerrError?.let { StatusLine("This legacy connection needs attention. Sign out to set up direct connections.", StarfishColors.Error, R.drawable.ic_attention) }
        }
        return
    }
    var server by rememberSaveable(session.seerrUrl) { mutableStateOf(session.seerrUrl.orEmpty()) }
    var username by rememberSaveable(session.userId) { mutableStateOf(session.userName) }
    var password by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(StarfishColors.Surface).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.seerrError?.let { StatusLine(it, StarfishColors.Error, R.drawable.ic_attention) }
        Text("Use your existing Seerr address and Jellyfin account for discovery and requests. Library playback works independently.",
            color = StarfishColors.Secondary, fontSize = 15.sp, lineHeight = 21.sp)
        if (!editing) return@Column
        Input(server, { server = it }, "Seerr URL", Modifier.fillMaxWidth())
        Input(username, { username = it }, "Jellyfin username", Modifier.fillMaxWidth())
        Input(password, { password = it }, "Jellyfin password", Modifier.fillMaxWidth(), password = true)
        Text("Use HTTPS outside your trusted home network. HTTP credentials are sent unencrypted.", color = StarfishColors.Tertiary, fontSize = 13.sp)
        BrowseButton(if (state.busy) "Connecting…" else "Connect using Jellyfin", { model.connectSeerr(server, username, password); password = "" },
            enabled = !state.busy && server.isNotBlank() && username.isNotBlank() && password.isNotEmpty(), primary = true)
    }
}
