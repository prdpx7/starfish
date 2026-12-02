package dev.starfish.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.starfish.core.*
import dev.starfish.platform.AndroidClientApplication
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = AndroidClientApplication::class, qualifiers = "w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class BrowseUxTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: LibraryModel
    private val session = Session("https://fixture.invalid", "fixture", "viewer", "Sample viewer", "device")
    private val movie = MediaItem("movie", "The Last Orbit", overview = "A crew follows a signal beyond the familiar.", year = 2025)
    private val favorites = (1..24).map { movie.copy(id = "saved-$it", name = "Saved story $it") }
    @Before fun setup() {
        model = LibraryModel(ApplicationProvider.getApplicationContext<AndroidClientApplication>().runtime, object : SessionPersistence {
            override fun read(): Session? = null
            override fun save(session: Session) = Unit
            override fun clear() = Unit
        })
    }
    @After fun cleanup() { model.viewModelScope.cancel() }
    private fun render(state: LibraryState) {
        compose.setContent { MobileTheme { MobileContent(state, model, sample = true) } }
        compose.waitForIdle()
    }
    private fun click(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performClick()
        compose.waitForIdle()
    }
    private fun capture(name: String) {
        compose.runOnIdle {
            val view = compose.activity.findViewById<View>(android.R.id.content)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val folder = File(System.getProperty("starfish.screenshots"), "browse-ux").apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun switchingTabsAndReturningFromSettingsKeepsTheSavedListPosition() {
        render(LibraryState(booting = false, session = session, items = listOf(movie), favorites = favorites))
        click("My List")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.waitForIdle()
        val before = compose.onNodeWithText("Saved story 9").fetchSemanticsNode().boundsInRoot
        capture("list-before")
        click("Home")
        click("My List")
        Assert.assertEquals("Switching tabs must not reset the list", before,
            compose.onNodeWithText("Saved story 9").assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        Assert.assertEquals("Settings must not reset the list", before,
            compose.onNodeWithText("Saved story 9").assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        capture("list-return")
    }

    @Test fun loadingAndFailedFavoritesNeverPretendTheListIsConfirmedEmpty() {
        var state by mutableStateOf(LibraryState(booting = false, session = session, loading = true))
        compose.setContent { MobileTheme { MobileContent(state, model, sample = true) } }
        click("My List")
        capture("list-loading")
        compose.onNodeWithText("Your next watch starts here.", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Loading your list…").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(loading = false, error = "The library could not be reached.") }
        compose.onNodeWithText("Your list is unavailable").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        capture("list-unavailable")
    }

    @Test @Config(qualifiers = "w320dp-h740dp-port-mdpi")
    fun largeTextGrowsTheHeroAndKeepsBothActionsReachableWithoutOverlappingNavigation() {
        val longTitle = movie.copy(name = "The Last Orbit: Across the Quiet Beyond", overview = "A longer description that must yield space to the viewing controls.")
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.5f)) {
                MobileTheme { MobileContent(LibraryState(booting = false, session = session, items = listOf(longTitle)), model, sample = true) }
            }
        }
        compose.onNodeWithText("More info").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Play").assertIsDisplayed()
        val play = compose.onNodeWithText("Play").fetchSemanticsNode().boundsInRoot
        val info = compose.onNodeWithText("More info").fetchSemanticsNode().boundsInRoot
        Assert.assertFalse("Hero actions overlap", play.overlaps(info))
        val navigation = compose.onNode(hasText("Requests") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Navigation covers hero actions", maxOf(play.bottom, info.bottom) <= navigation.top)
        capture("hero-large-text-320")
        listOf("Play", "More info", "Home", "Discover", "Requests").forEach { label ->
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            // A wrap-content label can retain a wider paragraph constraint. Inspect painted
            // line bounds, not paragraph width, and still reject wrapping/ellipsis/height loss.
            Assert.assertTrue("Large text clipped: $label", layouts.isNotEmpty() && layouts.all {
                it.lineCount == 1 && !it.didOverflowHeight && !it.isLineEllipsized(0) &&
                    it.getLineLeft(0) >= 0 && it.getLineRight(0) <= it.size.width && it.getLineBottom(0) <= it.size.height
            })
        }
        capture("hero-large-text-320")
    }

    @Test fun aDifferentViewerDoesNotInheritThePreviousViewersTabOrScrollPosition() {
        var state by mutableStateOf(LibraryState(booting = false, session = session, items = listOf(movie), favorites = favorites))
        compose.setContent { MobileTheme { MobileContent(state, model, sample = true) } }
        click("My List")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.runOnIdle { state = state.copy(session = session.copy(userId = "other-viewer")) }
        capture("viewer-changed")
        compose.onNodeWithText("Play").assertIsDisplayed()
        click("My List")
        compose.onNodeWithText("Saved story 1").assertIsDisplayed()
        compose.onNodeWithText("Saved story 9").assertIsNotDisplayed()
    }

    @Test fun aResumeEpisodeWinsTheHeroOverAnUnrelatedRecentlyAddedMovie() {
        val episode = movie.copy(id = "episode", type = "Episode", seriesName = "The Last Orbit", name = "The Crossing",
            season = 2, episode = 3, runtimeTicks = 12_000_000_000, userData = UserData(positionTicks = 3_000_000_000))
        render(LibraryState(booting = false, session = session, items = listOf(movie), resume = listOf(episode)))
        capture("resume")
        compose.onNodeWithText("Resume").assertIsDisplayed().assertIsEnabled()
        compose.onAllNodesWithText("S2 · E3 · The Crossing")[0].assertIsDisplayed()
    }
}
