package dev.finesse.tv

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import dev.finesse.core.episodeLabel

@Composable
fun PlaybackEndPanel(
    title: String,
    isEpisode: Boolean,
    next: NextEpisodeState?,
    countdown: Int?,
    busy: Boolean,
    error: String?,
    onPlay: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onSeries: (() -> Unit)? = null,
) {
    val compact = LocalConfiguration.current.screenHeightDp < 400
    val focus = remember { FocusRequester() }
    LaunchedEffect(next?.loading, busy) {
        withFrameNanos {}
        runCatching { focus.requestFocus() }
    }
    Column(
        modifier.padding(horizontal = 48.dp, vertical = if (compact) 24.dp else 48.dp),
        verticalArrangement =
            Arrangement.spacedBy(if (compact) 12.dp else 20.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        val secondary = Color(0xFFB8B8B8)
        Text(
            "Finished · $title",
            color = secondary,
            fontSize = 19.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val failure = error ?: next?.error
        val continuation = next?.continuation
        if (continuation != null) {
            Text("Up next", fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(
                "${continuation.item.episodeLabel()}    ${continuation.item.name}",
                fontSize = 24.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (continuation.item.overview.isNotBlank() && failure == null)
                Text(
                    continuation.item.overview,
                    color = secondary,
                    fontSize = 18.sp,
                    lineHeight = 26.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            if (countdown != null) Text("Playing in $countdown seconds", fontSize = 20.sp)
            else if (!continuation.canAutoplay)
                Text("Next season · select Play to continue.", color = secondary, fontSize = 18.sp)
        } else if (isEpisode) {
            Text(
                if (next?.loading == true) "Checking the next episode…"
                else "No following episode confirmed",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
            )
            if (next?.loading != true && next?.error == null)
                Text(
                    "Your library may have missing or unnumbered episodes. Browse the series to choose what to watch.",
                    color = secondary,
                    fontSize = 18.sp,
                    lineHeight = 26.sp,
                )
        } else Text("Finished watching", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        if (failure != null)
            Text(failure, color = Color(0xFFF2A3A3), fontSize = 18.sp, lineHeight = 26.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (continuation != null)
                Button(
                    onClick = onPlay,
                    enabled = !busy,
                    modifier = Modifier.focusRequester(focus),
                ) {
                    Text(if (busy) "Preparing playback…" else "Play next episode")
                }
            if (countdown != null)
                Button(
                    onClick = {
                        onCancel()
                        runCatching { focus.requestFocus() }
                    },
                    enabled = !busy,
                ) {
                    Text("Cancel autoplay")
                }
            if (next?.error != null)
                Button(onClick = onRetry, enabled = !busy) { Text("Retry next episode") }
            if (onSeries != null)
                Button(onClick = onSeries, enabled = !busy) { Text("Browse series") }
            Button(
                onClick = onBack,
                modifier = if (continuation == null) Modifier.focusRequester(focus) else Modifier,
            ) {
                Text("Back to title")
            }
        }
    }
}
