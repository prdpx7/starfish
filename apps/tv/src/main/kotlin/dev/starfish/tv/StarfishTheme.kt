package dev.starfish.tv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.darkColorScheme

internal object StarfishColors {
    val Canvas = Color(0xFF0B0B0D)
    /** Starfish violet, the middle of the logo's coral → violet → cyan gradient. Accents and progress only. */
    val Brand = Color(0xFFA78BFA)
    val WatchProgress = Brand
    val TransferProgress = Color(0xFFF5F5F7)
    val Ink = Color(0xFFF5F5F7)
    /** 7.4:1 on Canvas; supporting prose and metadata. */
    val Secondary = Color(0xFFA1A1A6)
    /** 4.6:1 on SurfaceRaised; nonessential metadata only. */
    val Tertiary = Color(0xFF98989D)
    /** Unfocused controls and panels: translucent so artwork shows through. */
    val Glass = Color(0x29FFFFFF)
    val GlassStrong = Color(0x3DFFFFFF)
    val Surface = Color(0xFF1C1C1F)
    val SurfaceRaised = Color(0xFF2A2A2E)
    val PrimaryFill = Color(0xFFF5F5F7)
    val Focus = Color.White
    val PrimaryText = Color(0xFF111113)
    val Success = Color(0xFF9BE2B5)
    val Warning = Color(0xFFE6B67C)
    val Error = Color(0xFFF2A3A3)
}

@Composable
internal fun StarfishTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme =
            darkColorScheme(
                background = StarfishColors.Canvas,
                surface = StarfishColors.Surface,
                onSurface = StarfishColors.Ink,
                primary = StarfishColors.PrimaryFill,
                onPrimary = StarfishColors.PrimaryText,
            )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            colors =
                SurfaceDefaults.colors(
                    containerColor = StarfishColors.Canvas,
                    contentColor = StarfishColors.Ink,
                ),
        ) {
            content()
        }
    }
}
