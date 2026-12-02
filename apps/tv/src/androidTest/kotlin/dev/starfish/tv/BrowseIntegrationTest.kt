package dev.starfish.tv

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
        compose.runOnUiThread { model = LibraryModel(fixture.runtime) }
        compose.setContent {
            val state by model.state.collectAsStateWithLifecycle()
            StarfishTheme { StarfishContent(state, model, sample = true) }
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
    private fun key(code: Int) { instrumentation.sendKeyDownUpSync(code); compose.waitForIdle() }
    private fun capture(name: String) {
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        val folder = File(compose.activity.getExternalFilesDir(null), "browse-ux").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun navigation(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
    }
    @Test fun nativeRemoteReturnsToTheHeroOpenerAndKeepsEpisodeArtwork() {
        compose.onNodeWithText("Home").assertIsFocused()
        listOf("Home", "Discover", "My List", "Requests", "Settings").forEach { label ->
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            Assert.assertTrue("Clipped navigation: $label", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        capture("home")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Resume").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("More info").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil { model.snapshot().selected?.id == fixture.episode.id }
        compose.waitUntil { !model.snapshot().detailLoading }
        compose.onNodeWithText("Resume").assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("My List").assertIsDisplayed()
        compose.onNodeWithText("Browse series").assertIsDisplayed()
        val actionBaselines = listOf("Resume", "My List", "Browse series").map { label ->
            val node = compose.onNodeWithText(label, useUnmergedTree = true)
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            Assert.assertTrue("Clipped title action: $label", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            node.fetchSemanticsNode().boundsInRoot.top + layouts.single().firstBaseline
        }
        Assert.assertTrue("Title action labels are not aligned: $actionBaselines", actionBaselines.max() - actionBaselines.min() <= 1f)
        capture("title-detail")
        key(KeyEvent.KEYCODE_BACK)
        compose.waitUntil { model.snapshot().selected == null }
        compose.onNodeWithText("More info").assertIsFocused()
        capture("hero-return")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNode(hasText("The Last Orbit") and hasText("S2 · E3 · The Crossing") and hasClickAction()).assertIsFocused()
        val focusedBounds = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        val density = compose.activity.resources.displayMetrics.density
        val safeBottom = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom -
            (if (compose.activity.resources.configuration.screenHeightDp < 400) 18 else 28) * density
        Assert.assertTrue("The whole focus outline must remain in the TV safe area: $focusedBounds",
            focusedBounds.bottom + 6 * density <= safeBottom + 1)
        capture("continue-focused")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil { model.snapshot().selected != null }
        key(KeyEvent.KEYCODE_BACK)
        compose.onNode(hasText("The Last Orbit") and hasText("S2 · E3 · The Crossing") and hasClickAction()).assertIsFocused()
        navigation("Settings")
        compose.onNodeWithText("Connect Seerr").assertExists()
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Home").assertIsFocused()
    }
    @Test fun myListHasItsOwnRowOffsetAndRestoresTheOpenedCard() {
        navigation("My List")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        repeat(5) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        val chosen = compose.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
        val before = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        capture("my-list-focused")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil { model.snapshot().selected != null }
        key(KeyEvent.KEYCODE_BACK)
        Assert.assertEquals(chosen, compose.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text })
        Assert.assertEquals(before, compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot)
        navigation("Home")
        compose.onNodeWithText("Resume").assertIsDisplayed()
        navigation("My List")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        capture("my-list-return")
        Assert.assertEquals(chosen, compose.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text })
    }
}
