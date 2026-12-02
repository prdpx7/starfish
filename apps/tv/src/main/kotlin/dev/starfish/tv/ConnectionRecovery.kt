package dev.starfish.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text

@Composable
internal fun ConnectionRecovery(state: LibraryState, model: LibraryModel) {
    val retry = remember { FocusRequester() }
    val remove = remember { FocusRequester() }
    var dialogWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.confirmConnectionReset, state.busy) {
        if (state.confirmConnectionReset) dialogWasOpen = true
        else if (!state.busy) {
            withFrameNanos {}
            (if (dialogWasOpen && !state.connectionRemovalPending) remove else retry).requestFocus()
            dialogWasOpen = false
        }
    }
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (state.connectionRemovalPending) "Finish removing this connection" else "Your saved connection needs attention",
                fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            state.error?.let { Text(it, color = StarfishColors.Error, fontSize = 17.sp, lineHeight = 24.sp) }
            Text(if (state.connectionRemovalPending)
                "Sign-in stays closed until removal is verified. Retrying will not reopen the previous viewer."
                else "Retry protected storage first. If the connection cannot be recovered, remove its saved credentials and sign in again.",
                color = StarfishColors.Secondary, fontSize = 17.sp, lineHeight = 24.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                RecoveryButton(if (state.busy) "Removing saved connection…" else if (state.connectionRemovalPending) "Retry removal" else "Retry saved connection",
                    model::retrySavedConnection, Modifier.focusRequester(retry), enabled = !state.busy, primary = true)
                if (!state.connectionRemovalPending) RecoveryButton("Remove saved connection", model::requestConnectionReset, Modifier.focusRequester(remove))
            }
        }
    }
    if (state.confirmConnectionReset) {
        val keep = remember { FocusRequester() }
        val maxHeight = (LocalConfiguration.current.screenHeightDp - 48).dp
        Dialog(onDismissRequest = model::cancelConnectionReset, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight)
                .background(StarfishColors.Surface, RoundedCornerShape(12.dp)).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text("Remove saved connection?", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("Remove the saved sign-in and service credentials from this device. You will need to enter them again. Your media, requests and server accounts are not changed. This does not revoke credentials on your servers.",
                    color = StarfishColors.Secondary, fontSize = 17.sp, lineHeight = 24.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    RecoveryButton("Keep connection", model::cancelConnectionReset, Modifier.focusRequester(keep), primary = true)
                    RecoveryButton("Remove connection", model::confirmConnectionReset)
                }
            }
            LaunchedEffect(Unit) { withFrameNanos {}; keep.requestFocus() }
        }
    }
}

/** Keep focus on a real action after removal. Focusing the empty TV text field can
 * request the platform IME even when the value-based field disables show-on-focus. */
@Composable
internal fun ConnectionRemoved(state: LibraryState, onContinue: () -> Unit) {
    val next = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("Connection removed", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            Text(state.connectionMessage.orEmpty(), color = StarfishColors.Success, fontSize = 18.sp, lineHeight = 26.sp)
            state.error?.let { Text(it, color = StarfishColors.Error, fontSize = 17.sp, lineHeight = 24.sp) }
            RecoveryButton("Sign in again", onContinue, Modifier.focusRequester(next), primary = true)
        }
    }
    LaunchedEffect(Unit) { withFrameNanos {}; next.requestFocus() }
}

@Composable
private fun RecoveryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false) = BrowseButton(label, onClick, modifier, enabled = enabled, primary = primary)
