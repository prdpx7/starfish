package dev.starfish.mobile

import androidx.core.view.WindowCompat
import dev.starfish.platform.AndroidClientApplication
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = AndroidClientApplication::class, qualifiers = "notnight")
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class MainActivityTest {
    @Test fun alwaysDarkCinemaKeepsSystemIconsReadableWithALightDeviceTheme() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val insets = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            assertFalse(insets.isAppearanceLightStatusBars)
            assertFalse(insets.isAppearanceLightNavigationBars)
        }
    }
}
