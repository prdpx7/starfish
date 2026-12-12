package dev.starfish.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StarfishTheme { StarfishApp() } }
        // The theme's background only covers the launch. Compose paints the whole window after that, so a
        // window background would be one more full-screen fill on every frame.
        window.setBackgroundDrawable(null)
    }
}
