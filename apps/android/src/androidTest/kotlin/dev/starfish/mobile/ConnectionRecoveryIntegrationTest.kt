package dev.starfish.mobile

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.LibraryModel
import dev.starfish.platform.AndroidClientApplication
import dev.starfish.platform.SessionStore
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Real Compose dialogs and persistent malformed-envelope recovery in isolated preferences.
 * No saved viewer credentials or Android Keystore keys are read, changed or copied. */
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
            if (condition()) { compose.waitForIdle(); return }
            SystemClock.sleep(50)
        }
        capture("failed")
        fail(message)
    }
    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
        val image = instrumentation.uiAutomation.takeScreenshot()
        val folder = File(context.getExternalFilesDir(null), "connection-recovery").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
    @After fun cleanup() {
        if (::model.isInitialized) instrumentation.runOnMainSync { model.viewModelScope.cancel() }
        instrumentation.targetContext.deleteSharedPreferences(prefix + "session")
    }
    @Test fun backAndKeepPreserveTheEnvelopeUntilExplicitRemovalIsConfirmed() {
        val preferences = context.getSharedPreferences("session", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().putString("encrypted", "malformed-fixture-envelope").commit())
        instrumentation.runOnMainSync {
            val app = instrumentation.targetContext.applicationContext as AndroidClientApplication
            model = LibraryModel(app.runtime, SessionStore(context))
        }
        compose.setContent { MobileTheme { MobileApp(model) } }
        await("Protected startup did not fail closed") { model.snapshot().startupFailed }
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        capture("blocked")
        compose.onNodeWithText("Remove saved connection").performClick()
        compose.onNodeWithText("Remove saved connection?").assertIsDisplayed()
        capture("confirm")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await("Back did not cancel confirmation") { !model.snapshot().confirmConnectionReset }
        assertEquals("malformed-fixture-envelope", preferences.getString("encrypted", null))
        compose.onNodeWithText("Remove saved connection").performClick()
        compose.onNodeWithText("Keep connection").performClick()
        assertEquals("malformed-fixture-envelope", preferences.getString("encrypted", null))
        compose.onNodeWithText("Remove saved connection").performClick()
        compose.onNodeWithText("Remove connection").performClick()
        await("Confirmed removal did not unlock fresh sign-in") { !model.snapshot().startupFailed && !model.snapshot().busy }
        assertFalse(preferences.contains("encrypted"))
        compose.onNodeWithText("Saved connection removed from this device. Sign in again.").assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(4)
        capture("removed")
    }
}
