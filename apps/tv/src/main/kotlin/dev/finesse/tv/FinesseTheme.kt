package dev.finesse.tv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.darkColorScheme

@Composable
internal fun FinesseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme =
            darkColorScheme(
                background = Color(0xFF141414),
                surface = Color(0xFF1D1D1D),
                onSurface = Color(0xFFF5F5F1),
                primary = Color(0xFFF1F1EF),
                onPrimary = Color(0xFF151515),
            )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            colors =
                SurfaceDefaults.colors(
                    containerColor = Color(0xFF141414),
                    contentColor = Color(0xFFF5F5F1),
                ),
        ) {
            content()
        }
    }
}
