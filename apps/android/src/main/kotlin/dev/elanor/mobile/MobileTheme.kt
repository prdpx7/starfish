package dev.elanor.mobile

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

internal val Cinema = Color(0xFF161616)
internal val Raised = Color(0xFF242424)
internal val Ink = Color(0xFFF5F5F1)
internal val Secondary = Color(0xFFB8B8B8)
internal val Warning = Color(0xFFE6B67C)
internal val Success = Color(0xFF91C7AA)
internal val Error = Color(0xFFF2A3A3)
internal val Brand = Color(0xFFF5C518)
internal val TransferProgress = Color(0xFFDDDDDD)

@Composable
fun MobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(12.dp)), colorScheme = darkColorScheme(
        primary = Color(0xFFF1F1EF), onPrimary = Color(0xFF151515),
        secondary = Ink, background = Cinema, onBackground = Ink,
        surface = Color(0xFF1D1D1D), onSurface = Ink, surfaceVariant = Raised,
        onSurfaceVariant = Secondary, error = Error,
    )) {
        CompositionLocalProvider(LocalContentColor provides Ink, content = content)
    }
}
