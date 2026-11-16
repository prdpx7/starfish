package dev.elanor.tv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.darkColorScheme

internal object ElanorColors {
    val Canvas = Color(0xFF161616)
    val Brand = Color(0xFFF5C518)
    val WatchProgress = Brand
    val TransferProgress = Color(0xFFDDDDDD)
    val Ink = Color(0xFFF5F5F1)
    val PrimaryFill = Color(0xFFF1F1EF)
    val PrimaryText = Color(0xFF151515)
}

@Composable
internal fun ElanorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme =
            darkColorScheme(
                background = ElanorColors.Canvas,
                surface = Color(0xFF1D1D1D),
                onSurface = ElanorColors.Ink,
                primary = ElanorColors.PrimaryFill,
                onPrimary = ElanorColors.PrimaryText,
            )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            colors =
                SurfaceDefaults.colors(
                    containerColor = ElanorColors.Canvas,
                    contentColor = Color(0xFFF5F5F1),
                ),
        ) {
            content()
        }
    }
}
