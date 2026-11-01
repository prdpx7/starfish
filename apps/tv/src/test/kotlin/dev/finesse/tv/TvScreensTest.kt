package dev.finesse.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import dev.finesse.core.*
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = FinesseApplication::class, qualifiers = "w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class TvScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: LibraryModel

    @Before
    fun prepare() {
        model = LibraryModel(ApplicationProvider.getApplicationContext())
    }

    @After
    fun release() {
        model.viewModelScope.cancel()
    }

    private fun render(content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FinesseTheme { Box(Modifier.fillMaxSize().background(Color(0xFF141414))) { content() } }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun press(text: String) {
        val node = compose.onNodeWithText(text)
        node.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        node.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun capture(name: String) {
        val folder =
            File(requireNotNull(System.getProperty("finesse.screenshots"))).apply { mkdirs() }
        compose.runOnIdle {
            val view = compose.activity.findViewById<View>(android.R.id.content)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(folder, "$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    @Test
    fun seriesShowsSelectedSeasonAndKeepsEpisodeIdentity() {
        val series =
            MediaItem(
                "series",
                "The Last Orbit",
                type = "Series",
                overview = "A crew follows a distant signal beyond the edge of the familiar.",
            )
        val episodes =
            listOf(
                MediaItem(
                    "s2e1",
                    "The Crossing",
                    type = "Episode",
                    seriesId = "series",
                    season = 2,
                    episode = 1,
                    runtimeTicks = 24_000_000_000,
                    userData = UserData(positionTicks = 6_000_000_000),
                ),
                MediaItem(
                    "s2e2",
                    "The Signal",
                    type = "Episode",
                    seriesId = "series",
                    season = 2,
                    episode = 2,
                ),
            )
        val state =
            LibraryState(
                booting = false,
                selected = series,
                session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device"),
                series =
                    SeriesDetails(
                        "series",
                        listOf(Season("s1", "Season 1", 1), Season("s2", "Season 2", 2)),
                        "s2",
                        episodes,
                        total = 65,
                        nextIndex = 2,
                        loading = false,
                    ),
            )
        render { SeriesScreen(state, model) }
        compose.onNodeWithText("Season 2").assertIsSelected()
        compose.onNodeWithText("Season 1").assertIsNotSelected()
        compose.onNodeWithText("S2 · E1    The Crossing").assertIsDisplayed()
        compose.onNodeWithText("Resume · 40 min").assertIsDisplayed()
        compose.onNodeWithText("2 of 65 available episodes").assertIsDisplayed()
        compose.onNodeWithText("S2 · E1    The Crossing").performSemanticsAction(
            SemanticsActions.RequestFocus
        ) {
            it()
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("S2 · E1    The Crossing").assertIsFocused()
        capture("series-tv")
    }

    @Test
    fun episodePageFailureKeepsLoadedEpisodesAndOffersRetry() {
        val episode =
            MediaItem(
                "s1e1",
                "The Crossing",
                type = "Episode",
                seriesId = "series",
                season = 1,
                episode = 1,
            )
        val state =
            LibraryState(
                booting = false,
                selected = MediaItem("series", "The Last Orbit", type = "Series"),
                series =
                    SeriesDetails(
                        "series",
                        listOf(Season("s1", "Season 1", 1)),
                        "s1",
                        listOf(episode),
                        total = 65,
                        nextIndex = 1,
                        loading = false,
                        error = "Couldn’t load more episodes. Your current list is kept.",
                    ),
            )
        render { SeriesScreen(state, model) }
        compose.onNodeWithText("S1 · E1    The Crossing").assertExists()
        compose.onNodeWithText("Retry episodes").performScrollTo().assertIsDisplayed()
        capture("series-error-tv")
    }

    @Test
    fun nextEpisodeHasExplicitPlayAndCancellableAutoplay() {
        var cancelled by mutableStateOf(false)
        var plays = 0
        val next =
            MediaItem(
                "s1e3",
                "The Signal",
                type = "Episode",
                seriesId = "series",
                season = 1,
                episode = 3,
                overview = "An unexpected transmission changes the crew’s course.",
            )
        render {
            PlaybackEndPanel(
                "The Last Orbit",
                true,
                NextEpisodeState("s1e2", EpisodeContinuation(next, true), loading = false),
                if (cancelled) null else 5,
                false,
                null,
                onPlay = { plays++ },
                onCancel = { cancelled = true },
                onRetry = {},
                onBack = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        compose.onNodeWithText("Playing in 5 seconds").assertIsDisplayed()
        compose.onNodeWithText("S1 · E3    The Signal").assertIsDisplayed()
        compose.onNodeWithText("Play next episode").assertIsFocused()
        capture("next-episode-tv")
        press("Cancel autoplay")
        compose.onNodeWithText("Cancel autoplay").assertDoesNotExist()
        compose.onNodeWithText("Play next episode").assertIsFocused()
        Assert.assertEquals(0, plays)
        press("Play next episode")
        Assert.assertEquals(1, plays)
    }

    @Test
    fun nextPreparationFailureKeepsRecoveryVisible() {
        var retries = 0
        val next =
            MediaItem(
                "s1e3",
                "The Signal Across the Last Quiet Reach of the Outer System",
                type = "Episode",
                seriesId = "series",
                season = 1,
                episode = 3,
                overview = "This synopsis gives way to the playback failure.",
            )
        val failure =
            "A compatible stream was not returned. Check this profile’s playback permissions and the server’s supported formats, or return to the series to choose another episode."
        render {
            PlaybackEndPanel(
                "The Last Orbit",
                true,
                NextEpisodeState("s1e2", EpisodeContinuation(next, true), loading = false),
                null,
                false,
                failure,
                onPlay = { retries++ },
                onCancel = {},
                onRetry = {},
                onBack = {},
                modifier = Modifier.fillMaxSize(),
                onSeries = {},
            )
        }
        compose.onNodeWithText(next.overview).assertDoesNotExist()
        compose.onNodeWithText(failure).assertIsDisplayed()
        compose.onNodeWithText("Play next episode").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Back to title").assertIsDisplayed()
        capture("next-failed-tv")
        press("Play next episode")
        Assert.assertEquals(1, retries)
    }

    @Test
    fun nextEpisodeOutageDoesNotInventAPlayAction() {
        var retries = 0
        var browses = 0
        render {
            PlaybackEndPanel(
                "The Last Orbit",
                true,
                NextEpisodeState(
                    "s1e2",
                    loading = false,
                    error = "Couldn’t check the next episode. Your playback progress is kept.",
                ),
                null,
                false,
                null,
                onPlay = {},
                onCancel = {},
                onRetry = { retries++ },
                onBack = {},
                modifier = Modifier.fillMaxSize(),
                onSeries = { browses++ },
            )
        }
        compose.onNodeWithText("Play next episode").assertDoesNotExist()
        compose.onNodeWithText("Retry next episode").assertIsEnabled()
        press("Retry next episode")
        Assert.assertEquals(1, retries)
        press("Browse series")
        Assert.assertEquals(1, browses)
        capture("next-unavailable-tv")
    }

    @Test
    fun catalogDoesNotOfferDuplicateRequestWhileLibraryAvailabilityIsUnconfirmed() {
        render {
            CatalogDetail(
                LibraryState(
                    booting = false,
                    catalogTitle =
                        CatalogTitle(123, "The Last Orbit", "movie", availability = "unconfirmed"),
                ),
                model,
            )
        }
        compose.onNodeWithText("Request movie").assertDoesNotExist()
        compose.onNodeWithText("Check library again").assertIsDisplayed().assertIsEnabled()
        capture("catalog-unconfirmed-tv")
    }

    @Test
    fun catalogWaitsForIdentityVerificationBeforeShowingAnAcquisitionAction() {
        render {
            CatalogDetail(
                LibraryState(
                    booting = false,
                    catalogTitle = CatalogTitle(123, "The Last Orbit", "movie"),
                ),
                model,
            )
        }
        compose.onNodeWithText("Checking your library…").assertIsDisplayed()
        compose.onNodeWithText("Request movie").assertDoesNotExist()
        compose.onNodeWithText("Open in your library").assertDoesNotExist()
    }

    @Test
    fun signInIsExplicitAndHasNoFakeLibrary() {
        render { FinesseContent(LibraryState(booting = false), model) }
        compose.onNodeWithText("Connect library").assertIsNotEnabled()
        compose.onNodeWithText("Username").assertIsDisplayed()
        capture("connect-tv")
    }

    @Test
    fun nativeHomeKeepsLibraryAndRequestNavigationVisible() {
        val item =
            MediaItem(
                "fixture-movie",
                "The Last Orbit",
                overview = "A journey across the edge of the familiar.",
                year = 2025,
            )
        render {
            FinesseContent(
                LibraryState(
                    booting = false,
                    session =
                        Session(
                            "https://media.invalid",
                            "fixture-session",
                            "viewer",
                            "Viewer",
                            "device",
                        ),
                    items = listOf(item),
                ),
                model,
            )
        }
        compose.onNodeWithText("Requests").assertIsDisplayed()
        compose.onNodeWithText("Recently added").assertExists()
        capture("home-tv")
    }

    @Test
    fun confirmedEmptySearchOffersScopedRecovery() {
        val request =
            RequestStatus(
                1,
                123,
                "movie",
                "The Last Orbit",
                stage = "not_found",
                allowedActions = listOf("search"),
                evidence =
                    listOf(
                        "The search completed and all 4 configured sources successfully returned zero hits."
                    ),
            )
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("No torrent found yet").assertIsDisplayed()
        compose.onNodeWithText("Search again").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Check again").assertIsDisplayed()
        compose.onNodeWithText("Play now", substring = true).assertDoesNotExist()
        capture("request-not-found-tv")
    }

    @Test
    fun unavailableTransferKeepsExplicitlyStaleProgress() {
        val request =
            RequestStatus(
                2,
                123,
                "movie",
                "The Last Orbit",
                stage = "unknown",
                percent = 64.0,
                progressStale = true,
                progressUpdatedAt = "2026-11-01T15:00:00Z",
                evidence =
                    listOf(
                        "Transfer status could not be refreshed. The percentage is the last confirmed value."
                    ),
            )
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("Last confirmed: 64% downloaded").assertIsDisplayed()
        compose.onNodeWithText("Search again").assertDoesNotExist()
        compose.onNodeWithText("Play now", substring = true).assertDoesNotExist()
        capture("request-stale-tv")
    }

    @Test
    fun importFailureOffersEvidenceInsteadOfPlay() {
        val request =
            RequestStatus(
                1,
                123,
                "movie",
                "The Last Orbit",
                stage = "import_failed",
                percent = 100.0,
                evidence = listOf("The destination folder is not writable."),
            )
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("Import needs attention").assertIsDisplayed()
        compose.onNodeWithText("Play now", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Check again").assertIsDisplayed()
        capture("request-import-failed-tv")
    }
}
