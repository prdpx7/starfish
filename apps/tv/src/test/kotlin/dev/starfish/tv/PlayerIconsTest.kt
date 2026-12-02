package dev.starfish.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerIconsTest {
    @Test fun everyInterfaceIconPaintsAVisibleShapeWithoutAnOpaqueSquare() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icons = listOf(R.drawable.ic_player_play, R.drawable.ic_player_pause, R.drawable.ic_player_audio,
            R.drawable.ic_player_subtitles, R.drawable.ic_player_back, R.drawable.ic_player_info, R.drawable.ic_player_more,
            R.drawable.ic_search, R.drawable.ic_plus, R.drawable.ic_check, R.drawable.ic_chevron_right, R.drawable.ic_restart,
            R.drawable.ic_download, R.drawable.ic_clock, R.drawable.ic_attention, R.drawable.ic_settings)
        for (id in icons) {
            val image = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            try {
                context.getDrawable(id)!!.apply { setBounds(0, 0, 48, 48); draw(Canvas(image)) }
                val pixels = IntArray(48 * 48)
                image.getPixels(pixels, 0, 48, 0, 0, 48, 48)
                val painted = pixels.count { (it ushr 24) > 128 }
                assertTrue("Empty icon: ${context.resources.getResourceEntryName(id)}", painted > 20)
                assertTrue("Opaque icon background: ${context.resources.getResourceEntryName(id)}", painted < 2_000)
            } finally { image.recycle() }
        }
    }
}
