package dev.starfish.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.starfish.core.*
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = StarfishApplication::class, qualifiers = "w640dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class BrowseUxTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: LibraryModel
    private val session = Session("https://fixture.invalid", "fixture", "viewer", "Sample viewer", "device")
    private val movie = MediaItem("movie", "The Last Orbit", overview = "A crew follows a signal beyond the familiar.", year = 2025)

    @Before fun setup() {
        model = LibraryModel(ApplicationProvider.getApplicationContext(), object : SessionPersistence {
            override fun read(): Session? = null
            override fun save(session: Session) = Unit
            override fun clear() = Unit
        })
    }
    @After fun cleanup() { model.viewModelScope.cancel() }
    private fun render(state: LibraryState) {
        compose.setContent { StarfishTheme { StarfishContent(state, model) } }
        compose.waitForIdle()
    }
    private fun press(label: String) {
        compose.onNode(hasText(label) and hasClickAction())
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter) }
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

    @Test fun upFromTheRelatedRowsReturnsToTheTitleActions() {
        val selected = movie.copy(genres = listOf("Thriller", "Drama"), people = listOf(Person("A Director", type = "Director"),
            Person("Lead Actor", type = "Actor")), taglines = listOf("A tagline."),
            streams = listOf(MediaStream(type = "Video", width = 3840, height = 2160), MediaStream(type = "Audio", language = "eng")))
        val similar = (1..6).map { movie.copy(id = "s$it", name = "Similar $it") }
        val requestable = (1..6).map { CatalogTitle(100 + it, "Request $it", "movie", year = "2020") }
        render(LibraryState(booting = false, session = session, selected = selected,
            related = RelatedTitles(selected.id, similar, requestable)))
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Play").assertIsFocused()
        fun focused() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.joinToString().orEmpty()
        fun key(k: Key) { compose.onRoot().performKeyInput { pressKey(k) }; compose.waitForIdle() }
        val down = mutableListOf<String>()
        repeat(6) { if (!focused().startsWith("Request")) { key(Key.DirectionDown); down += focused() } }
        Assert.assertTrue("Down never reached the request row: $down", focused().startsWith("Request"))
        capture("detail-related-focused")
        val up = mutableListOf<String>()
        repeat(6) { if (compose.onAllNodes(hasText("Play") and isFocused()).fetchSemanticsNodes().isEmpty()) { key(Key.DirectionUp); up += focused() } }
        Assert.assertTrue("Up got stuck: $up", compose.onAllNodes(hasText("Play") and isFocused()).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun returningToTheHeroShowsItsTitleNotASliver() {
        val resumed = movie.copy(id = "resumed", name = "A Journey Beyond", userData = UserData(positionTicks = 30_000_000), runtimeTicks = 900_000_000)
        val others = (1..6).map { movie.copy(id = "m$it", name = "Fixture $it") }
        render(LibraryState(booting = false, session = session, items = others, resume = listOf(resumed) + others.take(3)))
        compose.mainClock.autoAdvance = true
        val card = compose.onAllNodes(hasClickAction() and hasContentDescription("Fixture 1", substring = true))[0]
        card.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        card.performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
        // The hero spotlights the newest title not yet started; what's in progress is the first row.
        compose.onNodeWithText("Play").assertIsFocused()
        compose.onNodeWithText("NEW IN YOUR LIBRARY").assertIsDisplayed()
        compose.onAllNodesWithText("Fixture 4")[0].assertIsDisplayed()
    }

    @Test fun inTheRowsTheBarStepsAsideAndTheSpotlightNamesTheFocusedCard() {
        val others = (1..6).map { movie.copy(id = "m$it", name = "Fixture $it", overview = "Story $it. It goes on.", year = 2000 + it) }
        render(LibraryState(booting = false, session = session, items = others))
        compose.mainClock.autoAdvance = true
        val card = compose.onAllNodes(hasClickAction() and hasContentDescription("Fixture 2", substring = true))[0]
        card.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        // The hero (Fixture 1) is not repeated, so the first row starts at Fixture 2.
        capture("rows-720p")
        compose.onNodeWithText("Story 2. It goes on.").assertIsDisplayed()
        compose.onNodeWithText("2002", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Requests").assertIsNotDisplayed()
        // Back returns to the top of Home rather than leaving.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Play").assertIsFocused()
        compose.onNodeWithText("Requests").assertIsDisplayed()
    }

    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    @Test fun backFromADeepRowReturnsToTheHeroAndTheSpotlightFollowsFocus() {
        val genres = listOf("Drama", "Thriller", "Action", "Comedy")
        val others = (1..16).map { movie.copy(id = "m$it", name = "Fixture $it", overview = "Story $it.",
            genres = listOf(genres[it % 4], genres[(it + 1) % 4]), communityRating = it.toDouble()) }
        val resumed = others.take(2).map { it.copy(userData = UserData(positionTicks = 30_000_000), runtimeTicks = 900_000_000) }
        render(LibraryState(booting = false, session = session, items = resumed + others.drop(2), resume = resumed))
        compose.mainClock.autoAdvance = true
        fun key(k: Key) { compose.onRoot().performKeyInput { pressKey(k) }; compose.waitForIdle() }
        compose.onNodeWithText("Play").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        repeat(5) { key(Key.DirectionDown) }
        key(Key.DirectionRight)
        val focused = compose.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first()
        compose.onNodeWithText(focused.removePrefix("Fixture ").let { "Story $it." }).assertIsDisplayed()
        capture("rows-deep-720p")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        capture("rows-back-720p")
        compose.onNodeWithText("Play").assertIsFocused()
        compose.onNodeWithText("Requests").assertIsDisplayed()
        // Down from the hero lands in Continue watching, the first row.
        key(Key.DirectionDown)
        Assert.assertTrue(compose.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first() in resumed.map { it.playbackTitle })
    }

    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    @Test fun afterReturningFromATitleBackStillLeadsToTheHeroAndTheBackdropFollows() {
        val genres = listOf("Drama", "Thriller", "Action", "Comedy")
        val others = (1..16).map { movie.copy(id = "m$it", name = "Fixture $it", overview = "Story $it.",
            genres = listOf(genres[it % 4], genres[(it + 1) % 4]), communityRating = it.toDouble()) }
        val resumed = others.take(2).map { it.copy(userData = UserData(positionTicks = 30_000_000), runtimeTicks = 900_000_000) }
        var state by mutableStateOf(LibraryState(booting = false, session = session, items = resumed + others.drop(2), resume = resumed))
        compose.setContent { StarfishTheme { StarfishContent(state, model) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = true
        fun key(k: Key) { compose.onRoot().performKeyInput { pressKey(k) }; compose.waitForIdle() }
        fun focusedTitle() = compose.onNode(isFocused()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first()
        compose.onNodeWithText("Play").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.waitForIdle()
        repeat(3) { key(Key.DirectionDown) }
        key(Key.DirectionRight)
        val opened = focusedTitle()
        capture("rows-before-open")
        compose.runOnIdle { state = state.copy(selected = others.first { it.name == opened }) }
        compose.waitForIdle()
        compose.runOnIdle { state = state.copy(selected = null) }
        compose.waitForIdle()
        capture("rows-returned")
        Assert.assertEquals(opened, focusedTitle())
        key(Key.DirectionUp)
        key(Key.DirectionLeft)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        capture("rows-returned-back")
        compose.onNodeWithText("Play").assertIsFocused()
        key(Key.DirectionDown)
        Assert.assertTrue(focusedTitle() in resumed.map { it.playbackTitle })
    }

    @Test fun allNavigationLabelsFitThe720pSafeAreaAndSettingsIsReachable() {
        render(LibraryState(booting = false, session = session, items = listOf(movie)))
        capture("home-720p")
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        listOf("Home", "Search", "Requests").forEach { label ->
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            Assert.assertTrue("$label must not wrap, truncate or lose letters", layouts.all { !it.hasVisualOverflow && it.lineCount == 1 })
            val bounds = compose.onNode(hasText(label) and hasClickAction()).fetchSemanticsNode().boundsInRoot
            Assert.assertTrue("$label leaves the TV safe area: $bounds", bounds.left >= 24 && bounds.right <= root.right - 24)
        }
        val settings = compose.onNode(hasContentDescription("Settings") and hasClickAction())
        val bounds = settings.fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Settings leaves the TV safe area: $bounds", bounds.left >= 24 && bounds.right <= root.right - 24)
        settings.performSemanticsAction(SemanticsActions.RequestFocus) { it() }.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        compose.onNodeWithText("Connect Seerr").assertIsDisplayed()
    }

    @Test fun titleAndViewingActionsFitWithoutScrollingPastAHeaderImage() {
        val selected = movie.copy(name = "A Journey Beyond the Familiar World", overview = "The full story. ".repeat(30),
            userData = UserData(positionTicks = 30_000_000), runtimeTicks = 900_000_000)
        render(LibraryState(booting = false, session = session, selected = selected))
        capture("detail-720p")
        compose.onNodeWithText("Resume").assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("My List").assertDoesNotExist()
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithText("Resume").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Primary action is outside safe area", action.bottom <= root.bottom - 18)
        compose.onNodeWithText("Read more").assertExists()
        // Opening the synopsis is one way: the button goes, no "Less", and focus returns to the main action.
        compose.onNodeWithText("Read more").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        compose.onNodeWithText("Read more").assertDoesNotExist()
        compose.onNodeWithText("Less").assertDoesNotExist()
        compose.onNodeWithText("Resume").assertIsFocused()
    }

    @Test fun largeTextWrapsEpisodeActionsInsteadOfClippingTheirLabels() {
        val selected = movie.copy(type = "Episode", seriesId = "series", seriesName = "The Last Orbit",
            name = "The Crossing", season = 2, episode = 3)
        val state = LibraryState(booting = false, session = session, selected = selected)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                StarfishTheme { StarfishContent(state, model) }
            }
        }
        for (label in listOf("Play", "Browse series")) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            Assert.assertTrue("Large-text action clipped: $label", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        capture("detail-large-text-720p")
    }

    @Test fun unavailableTitleKeepsBackFocusedInsteadOfOfferingAWorkingPlayAction() {
        render(LibraryState(booting = false, session = session, selected = movie.copy(location = "Offline")))
        compose.onNodeWithText("Unavailable").assertIsNotEnabled()
        compose.onNodeWithText("Back").assertIsFocused()
        compose.onNodeWithText("Play").assertDoesNotExist()
    }

    @Test fun homeDoesNotRenderAnEmptyRecentlyAddedRailDuringLoadingOrFailure() {
        render(LibraryState(booting = false, session = session, error = "The library is unavailable."))
        capture("unavailable-720p")
        compose.onNodeWithText("Recently added").assertDoesNotExist()
        compose.onNodeWithText("Your library is unavailable").assertIsDisplayed()
        compose.onNodeWithText("Refresh library").assertIsDisplayed()
    }

    @Test fun changingTheViewerStartsAtHomeInsteadOfRetainingThePreviousTab() {
        var state by mutableStateOf(LibraryState(booting = false, session = session, items = listOf(movie), favorites = listOf(movie)))
        compose.setContent { StarfishTheme { StarfishContent(state, model) } }
        press("Requests")
        compose.runOnIdle { state = state.copy(session = session.copy(userId = "other-viewer")) }
        compose.onNodeWithText("Play").assertIsDisplayed()
        compose.onNodeWithText("Home").assertIsSelected()
    }

    @Test fun heroSpotlightsSomethingNewWhileContinueWatchingLeadsTheRows() {
        val episode = movie.copy(id = "episode", type = "Episode", seriesName = "The Last Orbit",
            name = "The Crossing", season = 2, episode = 3, runtimeTicks = 12_000_000_000,
            userData = UserData(positionTicks = 3_000_000_000))
        render(LibraryState(booting = false, session = session, items = listOf(movie), resume = listOf(episode)))
        capture("resume-720p")
        compose.onNodeWithText("Play").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("More info").assertIsDisplayed()
        compose.onNodeWithText("Continue watching").assertExists()
        // Home cards carry no caption; the card still names the episode for accessibility.
        compose.onNodeWithContentDescription(episode.playbackTitle).assertExists()
    }
}
