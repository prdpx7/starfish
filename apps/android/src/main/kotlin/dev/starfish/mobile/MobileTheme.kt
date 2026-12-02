package dev.starfish.mobile

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

internal val Cinema = Color(0xFF0B0B0D)
internal val Raised = Color(0xFF2A2A2E)
internal val Ink = Color(0xFFF5F5F7)
internal val Secondary = Color(0xFFA1A1A6)
internal val Warning = Color(0xFFE6B67C)
internal val Success = Color(0xFF9BE2B5)
internal val Error = Color(0xFFF2A3A3)
internal val Brand = Color(0xFFA78BFA)
internal val TransferProgress = Color(0xFFF5F5F7)

@Composable
fun MobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(12.dp)), colorScheme = darkColorScheme(
        primary = Color(0xFFF5F5F7), onPrimary = Color(0xFF111113),
        secondary = Ink, background = Cinema, onBackground = Ink,
        surface = Color(0xFF1C1C1F), onSurface = Ink, surfaceVariant = Raised,
        onSurfaceVariant = Secondary, error = Error,
    )) {
        CompositionLocalProvider(LocalContentColor provides Ink, content = content)
    }
}
