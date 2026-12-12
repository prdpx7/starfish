package dev.starfish.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.SuccessResult
import dev.starfish.core.MediaItem
import dev.starfish.core.Session
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = StarfishApplication::class, qualifiers = "w640dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class ArtworkPresentationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var loader: ImageLoader
    private val session = Session("https://fixture.invalid", "fixture", "viewer", "Sample viewer", "device")

    @After fun cleanup() { if (::loader.isInitialized) loader.shutdown(); Coil.reset() }

    private fun render(width: Int, height: Int, taggedBackdrop: Boolean): Bitmap {
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(image).apply {
            drawColor(Color.WHITE)
            drawRect(20f, 20f, width - 20f, height - 20f, Paint().apply { color = Color.GREEN })
        }
        val delivered = AtomicBoolean(false)
        loader = ImageLoader.Builder(compose.activity).components {
            add(Interceptor { chain ->
                check(chain.request.data.toString().startsWith("https://fixture.invalid/"))
                check(tokenOf(chain.request.headers["Authorization"]) == session.token)
                delivered.set(true)
                SuccessResult(BitmapDrawable(compose.activity.resources, image), chain.request, DataSource.MEMORY)
            })
        }.build().also(Coil::setImageLoader)
        val item = MediaItem("artwork", "Framed artwork", imageTags = mapOf("Primary" to "poster"),
            backdropTags = if (taggedBackdrop) listOf("backdrop") else emptyList())
        compose.setContent {
            StarfishTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Artwork(item, session, backdrop = true, imageWidth = 600, modifier = Modifier.size(600.dp, 240.dp))
                }
            }
        }
        compose.waitUntil(5_000) { delivered.get() }
        compose.waitForIdle()
        lateinit var result: Bitmap
        compose.runOnIdle {
            val view = compose.activity.findViewById<View>(android.R.id.content)
            result = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(result))
        }
        return result
    }

    @Test fun portraitFallbackPreservesThePosterEdgesRatherThanCroppingItsCentre() {
        val result = render(400, 600, taggedBackdrop = false)
        try {
            assertEquals(Color.GREEN, result.getPixel(320, 180))
            assertEquals("The full poster border must survive a wide header", Color.WHITE, result.getPixel(244, 180))
            assertNotEquals("Poster must not expand to fill the panorama", Color.GREEN, result.getPixel(100, 180))
        } finally { result.recycle() }
    }

    @Test fun aPortraitMislabeledAsABackdropStillUsesItsRealAspectRatio() {
        val result = render(400, 600, taggedBackdrop = true)
        try { assertEquals(Color.WHITE, result.getPixel(244, 180)) }
        finally { result.recycle() }
    }

    @Test fun genuineLandscapeArtStillFillsTheHeaderWithoutLetterboxing() {
        val result = render(600, 400, taggedBackdrop = true)
        try { assertEquals("Landscape crop must fill the top edge", Color.GREEN, result.getPixel(320, 64)) }
        finally { result.recycle() }
    }
}
