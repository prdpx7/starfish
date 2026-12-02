package dev.starfish.mobile

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.LibraryModel
import dev.starfish.fixtures.BrowseFixture
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowseIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private lateinit var fixture: BrowseFixture
    private lateinit var model: LibraryModel
    @Before fun setup() {
        fixture = BrowseFixture(compose.activity, instrumentation.context.assets)
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
            model = LibraryModel(fixture.runtime)
        }
        compose.setContent {
            val state by model.state.collectAsStateWithLifecycle()
            MobileTheme { MobileContent(state, model, sample = true) }
        }
        compose.waitUntil(10_000) { model.snapshot().items.size == 20 && !model.snapshot().loading }
        Assert.assertNull("Unexpected metadata fixture failure", model.snapshot().error)
        Assert.assertEquals(fixture.episode.id, model.snapshot().resume.single().id)
        compose.waitUntil(10_000) { fixture.imageRoutes.contains("/Items/orbit0/Images/Backdrop/0") }
        compose.waitForIdle()
    }
    @After fun cleanup() {
        if (::model.isInitialized) compose.runOnUiThread { model.viewModelScope.cancel() }
        if (::fixture.isInitialized) fixture.close()
    }
    private fun click(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performTouchInput { click() }
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        val folder = File(compose.activity.getExternalFilesDir(null), "browse-ux").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    @Test fun nativeTouchKeepsListPositionAcrossDetailsSettingsAndTabs() {
        compose.onNodeWithText("Resume").assertIsDisplayed()
        capture("home")
        click("My List")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.waitForIdle()
        val chosen = fixture.movies[8].name
        val before = compose.onNodeWithText(chosen).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        capture("my-list-focused")
        click(chosen)
        compose.waitUntil { model.snapshot().selected != null }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil { model.snapshot().selected == null }
        Assert.assertEquals(before, compose.onNodeWithText(chosen).assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("Settings").performTouchInput { click() }
        compose.onNodeWithContentDescription("Back").performTouchInput { click() }
        Assert.assertEquals(before, compose.onNodeWithText(chosen).assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        click("Home")
        compose.onNodeWithText("Resume").assertIsDisplayed()
        click("My List")
        Assert.assertEquals(before, compose.onNodeWithText(chosen).assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        capture("my-list-return")
        Assert.assertTrue(fixture.imageRoutes.contains("/Items/city8/Images/Primary"))
    }
}
