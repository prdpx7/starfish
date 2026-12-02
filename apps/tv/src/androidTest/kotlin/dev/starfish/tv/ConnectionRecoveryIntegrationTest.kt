package dev.starfish.tv

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Actual remote/window behavior and malformed-envelope persistence, in a unique test-owned
 * preferences namespace. Never reads or clears the viewer's saved session or Keystore key. */
@RunWith(AndroidJUnit4::class)
class ConnectionRecoveryIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val prefix = "connection-recovery-${UUID.randomUUID()}-"
    private val context by lazy { object : ContextWrapper(instrumentation.targetContext) {
        override fun getSharedPreferences(name: String, mode: Int) = baseContext.getSharedPreferences(prefix + name, mode)
    } }
    private lateinit var model: LibraryModel
    private fun await(message: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < end) {
            compose.mainClock.advanceTimeBy(50)
            if (condition()) { compose.mainClock.advanceTimeBy(200); compose.waitForIdle(); return }
            SystemClock.sleep(50)
        }
        capture("failed")
        fail(message)
    }
    private fun key(code: Int) {
        instrumentation.sendKeyDownUpSync(code)
        compose.mainClock.advanceTimeBy(200)
        instrumentation.waitForIdleSync()
    }
    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        // Resolution/activity/dialog transitions outlive Compose's virtual frames.
        // Wait for the actual app window, not a launcher surface left mid-animation.
        val end = SystemClock.elapsedRealtime() + 5_000
        while (instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() != context.packageName &&
            SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
        assertEquals(context.packageName, instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString())
        instrumentation.uiAutomation.waitForIdle(1_500, 5_000)
        SystemClock.sleep(500)
        val wasAutoAdvance = compose.mainClock.autoAdvance
        try {
            // Accepted captures have no editor/cursor. Let focus/ripple animations
            // finish normally, then restore manual driving before entering the form.
            compose.mainClock.autoAdvance = name != "failed"
            compose.mainClock.advanceTimeBy(700)
            compose.waitForIdle()
            SystemClock.sleep(100)
            val image = instrumentation.uiAutomation.takeScreenshot()
            if (name == "removed") {
                val bounds = compose.onNodeWithText("Sign in again").fetchSemanticsNode().boundsInRoot
                val density = context.resources.displayMetrics.density
                val row = bounds.center.y.toInt().coerceIn(0, image.height - 1)
                val left = (bounds.left - 7 * density).toInt().coerceAtLeast(0)
                val right = (bounds.left - density).toInt().coerceAtMost(image.width)
                val outlinePixels = (left until right).count { android.graphics.Color.luminance(image.getPixel(it, row)) > .8f }
                assertTrue("Semantic focus must also paint a visible outline outside the outcome button", outlinePixels >= 2)
            }
            val folder = File(context.getExternalFilesDir(null), "connection-recovery").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        } finally { compose.mainClock.autoAdvance = wasAutoAdvance }
    }
    @After fun cleanup() {
        if (::model.isInitialized) instrumentation.runOnMainSync { model.viewModelScope.cancel() }
        instrumentation.targetContext.deleteSharedPreferences(prefix + "session")
    }
    @Test fun remoteBackKeepsTheEnvelopeAndExplicitConfirmationRemovesOnlyTheFixture() {
        val preferences = context.getSharedPreferences("session", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().putString("encrypted", "malformed-fixture-envelope").commit())
        instrumentation.runOnMainSync {
            model = LibraryModel(instrumentation.targetContext.applicationContext as StarfishApplication, SessionStore(context))
        }
        // The normal sign-in form focuses a blinking text cursor after recovery.
        // Drive frames explicitly, as in the TV player fixtures, rather than auto-advancing it forever.
        compose.mainClock.autoAdvance = false
        val explicitKeyboardShows = AtomicInteger()
        compose.setContent {
            val keyboard = LocalSoftwareKeyboardController.current
            val observed = remember(keyboard) { object : SoftwareKeyboardController {
                override fun show() { explicitKeyboardShows.incrementAndGet(); keyboard?.show() }
                override fun hide() { keyboard?.hide() }
            } }
            CompositionLocalProvider(LocalSoftwareKeyboardController provides observed) { StarfishTheme { StarfishApp(model) } }
        }
        await("Protected startup did not fail closed") { model.snapshot().startupFailed }
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("Retry saved connection").assertIsFocused()
        capture("blocked")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Remove saved connection").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Confirmation did not open") { model.snapshot().confirmConnectionReset }
        compose.onNodeWithText("Keep connection").assertIsFocused()
        capture("confirm")
        key(KeyEvent.KEYCODE_BACK)
        await("Back did not cancel confirmation") { !model.snapshot().confirmConnectionReset }
        compose.onNodeWithText("Remove saved connection").assertIsFocused()
        assertEquals("malformed-fixture-envelope", preferences.getString("encrypted", null))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Confirmation did not reopen") { model.snapshot().confirmConnectionReset }
        compose.onNodeWithText("Keep connection").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Remove connection").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Confirmed removal did not unlock fresh sign-in") { !model.snapshot().startupFailed && !model.snapshot().busy }
        assertFalse(preferences.contains("encrypted"))
        compose.onNodeWithText("Saved connection removed from this device. Sign in again.").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("Sign in again").assertIsFocused()
        var imeVisible = false
        instrumentation.runOnMainSync {
            imeVisible = ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        capture("removed")
        assertEquals("A closing control must not request a keyboard on the next screen", 0, explicitKeyboardShows.get())
        assertFalse("The confirmation's closing key must not open the sign-in keyboard", imeVisible)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(4)
    }
}
