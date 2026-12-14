package dev.starfish.tv

import androidx.compose.ui.unit.dp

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
import dev.starfish.core.*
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
@Config(sdk = [34], application = StarfishApplication::class, qualifiers = "w960dp-h540dp-land-mdpi")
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
            StarfishTheme { Box(Modifier.fillMaxSize().background(Color(0xFF141414))) { content() } }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    @Test
    fun tvInputOpensTheKeyboardOnlyAfterRemoteKeyRelease() {
        var shows = 0
        val keyboard = object : androidx.compose.ui.platform.SoftwareKeyboardController {
            override fun show() { shows++ }
            override fun hide() = Unit
        }
        render {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalSoftwareKeyboardController provides keyboard) {
                Input("", {}, "Search", Modifier)
            }
        }
        val input = compose.onNodeWithText("Search")
        input.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        input.performKeyInput { keyDown(Key.DirectionCenter) }
        compose.runOnIdle { Assert.assertEquals(0, shows) }
        input.performKeyInput { keyUp(Key.DirectionCenter) }
        compose.runOnIdle { Assert.assertEquals(1, shows) }
    }

    @Test
    fun remoteFocusNeverShowsTheImeButCenterDoes() {
        var shows = 0
        var hides = 0
        val keyboard = object : androidx.compose.ui.platform.SoftwareKeyboardController {
            override fun show() { shows++ }
            override fun hide() { hides++ }
        }
        render {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalSoftwareKeyboardController provides keyboard) {
                Input("", {}, "Search", Modifier)
            }
        }
        val input = compose.onNodeWithText("Search")
        input.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(250)
        // Read-only until Center: focus alone opens no input session.
        compose.runOnIdle { Assert.assertEquals(0, shows); Assert.assertTrue(input.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsActions.SetText).not()) }
        input.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { Assert.assertEquals(1, shows) }
    }

    @Test
    fun aClosingControlsKeyUpCannotOpenTheNewlyFocusedTextFieldsKeyboard() {
        var shows = 0
        val keyboard = object : androidx.compose.ui.platform.SoftwareKeyboardController {
            override fun show() { shows++ }
            override fun hide() = Unit
        }
        render {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalSoftwareKeyboardController provides keyboard) {
                androidx.compose.foundation.layout.Column {
                    androidx.tv.material3.Button(onClick = {}) { androidx.tv.material3.Text("Close") }
                    Input("", {}, "Server", Modifier)
                }
            }
        }
        val close = compose.onNodeWithText("Close")
        val input = compose.onNodeWithText("Server")
        close.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        close.performKeyInput { keyDown(Key.DirectionCenter) }
        input.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        input.performKeyInput { keyUp(Key.DirectionCenter) }
        compose.runOnIdle { Assert.assertEquals(0, shows) }
        input.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { Assert.assertEquals(1, shows) }
    }

    @Test
    fun remoteCanLeaveATextFieldAndActivateTheFollowingResult() {
        var opened = false
        render {
            androidx.compose.foundation.layout.Column {
                Input("Arrival", {}, "Search", Modifier)
                androidx.tv.material3.Button(onClick = { opened = true }) { androidx.tv.material3.Text("Result") }
            }
        }
        val input = compose.onNodeWithText("Search")
        input.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        input.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Result").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { Assert.assertTrue(opened) }
    }

    /** Text fields stay read-only until Center, so match on their text rather than the SetText action. */
    private val editable = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.EditableText)

    private fun press(text: String) {
        val node = compose.onNodeWithText(text)
        node.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        node.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun openSettings() {
        val node = compose.onNode(hasContentDescription("Settings") and hasClickAction())
        node.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        node.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(500)
    }

    private fun capture(name: String) {
        val folder =
            File(requireNotNull(System.getProperty("starfish.screenshots"))).apply { mkdirs() }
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
    fun remoteRecoveryDefaultsToKeepAndReturnsFocusWithoutDeletingCredentials() {
        var removed = false
        var clears = 0
        model.viewModelScope.cancel()
        model = LibraryModel(ApplicationProvider.getApplicationContext(), object : SessionPersistence {
            override fun read(): Session? { check(removed); return null }
            override fun save(session: Session) { error("Recovery must not save credentials") }
            override fun clear() { clears++; removed = true }
        })
        render { StarfishApp(model) }
        compose.waitUntil(5_000) { model.snapshot().startupFailed }
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodes(editable).assertCountEquals(0)
        compose.onNodeWithText("Retry saved connection").assertIsFocused()
        capture("connection-recovery-tv")
        press("Remove saved connection")
        compose.onNodeWithText("Keep connection").assertIsFocused()
        press("Keep connection")
        compose.onNodeWithText("Remove saved connection").assertIsFocused()
        Assert.assertEquals(0, clears)
        Assert.assertFalse(removed)
    }

    @Test
    fun offlineWithoutSavedRowsDoesNotClaimTheLibraryIsEmpty() {
        val state = LibraryState(booting = false,
            session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device"),
            error = "Couldn’t reach your library. Check your server connection, then try again.")
        render { StarfishContent(state, model) }
        compose.onNodeWithText("Your library is unavailable").assertIsDisplayed()
        compose.onNodeWithText("Your library is empty").assertDoesNotExist()
        compose.onNodeWithText("Refresh library").assertIsDisplayed()
        capture("home-offline-empty-tv")
    }

    @Test
    fun theFirstLoadShowsTheSplashNotAnEmptyLibrary() {
        val state = LibraryState(booting = false, loading = true,
            session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device"))
        render { StarfishContent(state, model) }
        compose.onNodeWithText("starfish").assertIsDisplayed()
        compose.onNodeWithText("Your library is empty").assertDoesNotExist()
        compose.onNodeWithText("Loading your library…").assertDoesNotExist()
        compose.onNodeWithText("Home").assertDoesNotExist()
        capture("home-first-load-splash-tv")
    }

    @Test
    fun offlineWithSavedRowsKeepsBrowsingAndShowsTheOriginalObservationTime() {
        val state = LibraryState(booting = false,
            session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device"),
            items = listOf(MediaItem("movie", "Saved fixture movie")), cached = true, cachedAt = 1_700_000_000_000,
            error = "Couldn’t reach your library. Check your server connection, then try again.")
        render { StarfishContent(state, model) }
        compose.onNodeWithText("Saved library, checked ${metadataTime(1_700_000_000_000)}").assertIsDisplayed()
        compose.onNodeWithText("Your library is empty").assertDoesNotExist()
        compose.onAllNodesWithText("Saved fixture movie")[0].assertIsDisplayed()
        capture("home-offline-saved-tv")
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
    fun verifiedCatalogActionIsVisibleBeforeALongSynopsis() {
        render {
            CatalogDetail(
                LibraryState(booting = false, catalogTitle = CatalogTitle(
                    123, "The Last Orbit", "movie", overview = "A long synopsis. ".repeat(80),
                    year = "2025", backdropPath = "/fixture-backdrop.jpg",
                    availability = "available", jellyfinItemId = "verified-library-item",
                )), model,
            )
        }
        compose.onNodeWithText("Open in your library").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Request movie").assertDoesNotExist()
        capture("catalog-available-tv")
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
        render { StarfishContent(LibraryState(booting = false), model) }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Jellyfin address", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Private connection URL").assertDoesNotExist()
        compose.onNodeWithText("Username").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Connect library").performScrollTo().assertIsNotEnabled()
        capture("connect-tv")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun directConnectionFits720pWithVisibleFocusAndReachableAction() {
        render { StarfishContent(LibraryState(booting = false), model) }
        compose.onNodeWithText("Jellyfin address", substring = true).assertIsDisplayed().assertIsFocused()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Connect library").performScrollTo().assertIsNotEnabled()
        capture("connect-720p-tv")
    }

    @Test
    fun longConnectionErrorsKeepDirectRetryReachable() {
        render { StarfishContent(LibraryState(booting = false, error = "A long failure explanation. ".repeat(25)), model) }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Connect library").performScrollTo().assertIsDisplayed()
        capture("connect-error-tv")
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
            StarfishContent(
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
        compose.onNodeWithText("NEW IN YOUR LIBRARY").assertExists()
        capture("home-tv")
    }

    @Test
    fun completedSeerrRequestConfirmsOnlyTheRequestUntilJellyfinIsVerified() {
        val request = RequestStatus(33, 123, "movie", "Fixture documentary", stage = "available_unconfirmed",
            steps = listOf(JourneyStep("request", "done", "Seerr approved and saved this request")),
            evidence = listOf("Seerr marks this request complete. Play appears when Jellyfin has it in your library."))
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("Available on your server").assertIsDisplayed()
        compose.onNodeWithText("Requested").assertIsDisplayed()
        compose.onNodeWithText("Seerr · Confirmed").assertIsDisplayed()
        compose.onNodeWithText("Play now", substring = true).assertDoesNotExist()
        compose.onNodeWithText("% downloaded", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Check again").assertIsEnabled()
        capture("request-completed-unverified-tv")
    }

    @Test
    fun realTransferKeepsRemainingBytesAndRateVisibleBeforeImport() {
        val request = RequestStatus(33, 123, "movie", "Fixture documentary", stage = "downloading", percent = 50.0,
            transfer = TransferDetails("a".repeat(40), "downloading", 1_800_000_000_000, 209_715_200, 104_857_600, 262_144, 400))
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("50% downloaded").assertIsDisplayed()
        compose.onNodeWithText("100.0 MiB remaining of 200.0 MiB").assertIsDisplayed()
        compose.onNodeWithText("256.0 KiB/s", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Play now", substring = true).assertDoesNotExist()
        capture("request-downloading-tv")
    }

    @Test
    fun staleTransferRetainsRemainingBytesButDoesNotPresentOldRateAsLive() {
        val request = RequestStatus(33, 123, "movie", "Fixture documentary", stage = "downloading", percent = 50.0,
            progressStale = true, transfer = TransferDetails("a".repeat(40), "downloading", 1_800_000_000_000, 209_715_200, 104_857_600, 262_144, 400))
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("Last confirmed: 50% downloaded").assertIsDisplayed()
        compose.onNodeWithText("100.0 MiB remaining of 200.0 MiB").assertIsDisplayed()
        compose.onNodeWithText("256.0 KiB/s", substring = true).assertDoesNotExist()
        compose.onNodeWithText("ETA", substring = true).assertDoesNotExist()
        capture("request-transfer-stale-tv")
    }

    @Test
    fun downloaderSetupDoesNotBorrowProwlarrCredentialsAndCancelClosesTheForm() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            prowlarr = ApiConnection("https://prowlarr.invalid", "fixture-prowlarr-key"))
        render { TrackingSettings(LibraryState(booting = false, session = session), model) }
        press("Connect qBittorrent")
        val fields = compose.onAllNodes(editable).fetchSemanticsNodes()
        Assert.assertEquals(3, fields.size)
        fields.forEach { Assert.assertEquals("", it.config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text) }
        compose.onNodeWithText("Verify and save qBittorrent").assertIsNotEnabled()
        press("Cancel")
        compose.onAllNodes(editable).assertCountEquals(0)
    }

    @Test
    fun seerrProcessingDoesNotInventDownloadProgressOrPrivilegedRecovery() {
        val request = RequestStatus(1, 123, "movie", "The Last Orbit", stage = "acquiring",
            evidence = listOf("Seerr reports processing. Transfer and import completion have not been observed."))
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("Request in progress").assertIsDisplayed()
        compose.onNodeWithText("Search again").assertDoesNotExist()
        compose.onNodeWithText("Check again").assertIsDisplayed()
        compose.onNodeWithText("Play now", substring = true).assertDoesNotExist()
        compose.onNodeWithText("% downloaded", substring = true).assertDoesNotExist()
        capture("request-processing-tv")
    }

    @Test
    fun ownerReleaseChoiceShowsClaimsAsUnverifiedAndNeedsConfirmation() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            radarr = ApiConnection("https://arr.invalid", "fixture-key"),
            prowlarr = ApiConnection("https://prowlarr.invalid", "fixture-key"),
            downloader = DownloadConnection("https://qbit.invalid", "fixture-user", "fixture-password"))
        val request = RequestStatus(21, 84092, "movie", "Ramayana", stage = "acquiring")
        val candidate = ReleaseCandidate("guid", 4, "Ramayana [HIN-EN-RUS]", "Fixture indexer", 1_500_000_000, 1,
            "torrent", "magnet:?xt=urn:btih:${"c".repeat(40)}", "c".repeat(40))
        render { RequestJourney(LibraryState(booting = false, session = session, request = request,
            releaseSearch = ReleaseSearch(21, "ramayana", listOf(candidate), 1000)), model) }
        // Card merges its text; the unmerged tree avoids re-merging every lookup.
        compose.onNodeWithText("1 seed · Fixture indexer · Title lists Hindi + English + Russian · unverified", substring = true,
            useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Found by Prowlarr · Radarr could not match it", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Download this release").assertDoesNotExist()
        val card = compose.onNode(hasClickAction() and hasText("Ramayana [HIN-EN-RUS]", substring = true))
        card.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        card.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Download this release").assertIsFocused()
        compose.onNodeWithText("% downloaded", substring = true).assertDoesNotExist()
    }

    @Test
    fun radarrAloneIsEnoughToChooseAReleaseAndAWiderSearchIsOffered() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            radarr = ApiConnection("https://arr.invalid", "fixture-key"))
        render { RequestJourney(LibraryState(booting = false, session = session,
            request = RequestStatus(21, 84092, "movie", "Ramayana", stage = "acquiring")), model) }
        compose.onNodeWithText("Find other releases").assertExists()
        compose.onNodeWithText("connect Prowlarr and qBittorrent in Settings", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aReleaseRadarrRejectedShowsWhyAndIsDownloadedOnlyOnPurpose() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            radarr = ApiConnection("https://arr.invalid", "fixture-key"))
        val request = RequestStatus(21, 84092, "movie", "Ramayana", stage = "acquiring")
        val candidate = ReleaseCandidate("guid", 4, "Ramayana 720p", "YTS", 900_000_000, 19, "torrent",
            fromRadarr = true, approved = false, rejection = "Custom Formats have score 0 below Movie's profile minimum 1")
        render { RequestJourney(LibraryState(booting = false, session = session, request = request,
            releaseSearch = ReleaseSearch(21, "ramayana", listOf(candidate), 1000)), model) }
        compose.onNodeWithText("Radarr: Custom Formats have score 0", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Download anyway").assertDoesNotExist()
        val card = compose.onNode(hasClickAction() and hasText("Ramayana 720p", substring = true))
        card.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        card.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Download anyway").assertIsFocused()
    }

    @Test
    fun theRemoteCanScrollToTheEndOfAReadyJourney() {
        val request = RequestStatus(21, 84092, "movie", "Ramayana", stage = "ready", jellyfinItemId = "item", jellyfinSourceId = "source",
            steps = listOf(JourneyStep("request", "done", "Seerr approved and saved this request"),
                JourneyStep("manager", "not_configured", "Connect Radarr in Settings for detailed tracking."),
                JourneyStep("search", "waiting", "No release chosen yet")),
            history = listOf(RequestEvent("requested", "2026-11-16T14:57:38Z")))
        render { RequestJourney(LibraryState(booting = false, request = request), model) }
        compose.onNodeWithText("Setup and connection help").assertDoesNotExist()
        compose.onNodeWithText("Not tracked", substring = true).assertExists()
        // Service evidence and history sit behind one control at the end of the journey.
        val details = compose.onNodeWithText("Service details")
        repeat(12) { compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.mainClock.advanceTimeBy(150) }
        details.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(300)
        val history = compose.onNodeWithText("Request received · 2026-11-16T14:57:38Z")
        repeat(4) { compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; compose.mainClock.advanceTimeBy(150) }
        history.assertIsFocused()
    }

    @Test
    fun signOutAsksBeforeRemovingConnections() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device")
        render { StarfishContent(LibraryState(booting = false, session = session), model) }
        openSettings()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(12)
        compose.mainClock.advanceTimeBy(300)
        press("Sign out")
        compose.onNodeWithText("Sign out of Viewer on this TV?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun deliberateSignOutReturnsToAPrefilledForm() {
        render { StarfishContent(LibraryState(booting = false, connectionMessage = "You’re signed out.",
            signInHint = SignInHint("http://192.168.1.20:8096", "viewer", "http://192.168.1.20:5055")), model) }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Connection removed").assertDoesNotExist()
        compose.onNodeWithText("You’re signed out.").assertIsDisplayed()
        // A returning viewer sees who and where, and only types the password.
        compose.onNodeWithText("Welcome back, viewer").assertIsDisplayed()
        compose.onNodeWithText("Jellyfin at 192.168.1.20").assertIsDisplayed()
        compose.onNodeWithText("Password").assertIsFocused()
    }

    @Test
    fun aRequestPageLeadsOnToMoreLikeIt() {
        render { CatalogDetail(LibraryState(booting = false,
            catalogTitle = CatalogTitle(123, "The Last Orbit", "movie", availability = "missing"),
            catalogRelated = listOf(CatalogTitle(456, "Second Orbit", "movie", year = "2024", rating = 7.84))), model) }
        compose.onNodeWithText("More like this").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Second Orbit").onFirst().assertExists()
        compose.onNodeWithContentDescription("Rated 7.8 out of 10").assertExists()
        capture("catalog-more-like-this-tv")
    }

    @Test
    fun backWalksBackThroughRequestPagesOpenedFromEachOther() {
        val first = CatalogTitle(1, "First", "movie")
        val second = CatalogTitle(2, "Second", "movie")
        val third = CatalogTitle(3, "Third", "movie")
        model.selectCatalog(first)
        model.openRelatedCatalog(second)
        model.openRelatedCatalog(third)
        Assert.assertEquals(3, model.state.value.catalogTitle?.id)
        Assert.assertEquals(listOf(1, 2), model.state.value.catalogTrail.map { it.id })
        model.closeCatalog()
        Assert.assertEquals(2, model.state.value.catalogTitle?.id)
        model.closeCatalog()
        Assert.assertEquals(1, model.state.value.catalogTitle?.id)
        model.closeCatalog()
        Assert.assertNull(model.state.value.catalogTitle)
        // Opening from outside the catalog starts a fresh trail.
        model.openRelatedCatalog(second)
        model.selectCatalog(first)
        Assert.assertTrue(model.state.value.catalogTrail.isEmpty())
    }

    @Test
    fun catalogTitleOpensOnItsMainAction() {
        render { CatalogDetail(LibraryState(booting = false, catalogTitle = CatalogTitle(123, "The Last Orbit", "movie", availability = "missing")), model) }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("Request movie").assertIsFocused()
        compose.onNodeWithText("Acquisition profile", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h720dp-land-mdpi")
    fun seerrSetupUsesAnExistingBackendAndNoApiKeysAt720p() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device")
        render { StarfishContent(LibraryState(booting = false, session = session), model) }
        openSettings()
        compose.onNodeWithText("Connect Seerr").assertIsDisplayed()
        compose.onNodeWithText("Seerr URL").assertIsDisplayed()
        compose.onNodeWithText("Jellyfin password").assertIsDisplayed()
        compose.onNodeWithText("Connect using Jellyfin").assertIsNotEnabled()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(7)
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Clear saved browsing data").assertIsDisplayed()
        capture("settings-720p-tv")
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun connectedSettingsKeepCachePurgeAndUserChoicesSeparateAt1080p() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            seerrUrl = "https://requests.invalid", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        render { StarfishContent(LibraryState(booting = false, session = session), model) }
        openSettings()
        compose.onNodeWithText("Change Seerr connection").assertIsDisplayed()
        compose.onNodeWithText("Connected").assertIsDisplayed()
        compose.onNodeWithText("Clear saved browsing data").assertIsDisplayed()
        compose.onNodeWithText("Autoplay next episode").assertIsDisplayed()
        compose.onNodeWithText("Off").assertIsDisplayed()
        capture("settings-1080p-tv")
    }

    @Test
    fun seerrOutageKeepsAuthorizedLocalSearchUsable() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            seerrUrl = "https://requests.invalid", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        render { StarfishContent(LibraryState(booting = false, session = session, query = "Orbit",
            search = listOf(MediaItem("local", "The Last Orbit")), catalogError = "Seerr is unavailable."), model) }
        press("Search")
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("Discover:library").assertHeightIsAtLeast(180.dp)
        compose.onNodeWithText("The Last Orbit").performScrollTo().assertIsDisplayed()
        capture("discovery-local-artwork-tv")
        compose.onNodeWithText("Retry discovery").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Seerr is unavailable.").assertIsDisplayed()
        compose.onNodeWithText("No matches. Try a different title.").assertDoesNotExist()
        capture("discovery-partial-tv")
    }

    @Test
    fun emptyCatalogWithLibraryFailureOffersRetryInsteadOfClaimingNoMatches() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            seerrUrl = "https://requests.invalid", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        render { StarfishContent(LibraryState(booting = false, session = session, query = "Ramayana",
            librarySearchError = "Couldn’t reach your library. Check your server connection, then try again."), model) }
        press("Search")
        compose.onNodeWithText("Retry library search").assertIsDisplayed()
        compose.onNodeWithText("Check catalog again").assertIsDisplayed()
        compose.onNodeWithText("No matches. Try a different title.").assertDoesNotExist()
        capture("discovery-no-matches-retry-tv")
    }

    @Test
    @Config(qualifiers = "w512dp-h384dp-land-mdpi")
    fun narrowTvNavigationScrollsToKeepSettingsVisible() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device")
        render { StarfishContent(LibraryState(booting = false, session = session), model) }
        compose.onNodeWithContentDescription("Settings").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed()
        capture("navigation-settings-focused-narrow-tv")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun focusedCatalogCardRevealsItsTitleAndYearOnASmallTv() {
        val session = Session("https://media.invalid", "fixture", "viewer", "Viewer", "device",
            seerrUrl = "https://requests.invalid", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        render { StarfishContent(LibraryState(booting = false, session = session, query = "Ramayana",
            catalog = listOf(CatalogTitle(84092, "Ramayana: The Legend of Prince Rama", "movie", year = "1997"))), model) }
        press("Search")
        compose.onNodeWithContentDescription("Ramayana: The Legend of Prince Rama")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("1997 · Movie").assertIsDisplayed()
        capture("discovery-catalog-focused-720p-tv")
    }

    @Test
    fun existingCatalogRequestDoesNotOfferDuplicateAcquisition() {
        render { CatalogDetail(LibraryState(booting = false,
            catalogTitle = CatalogTitle(123, "The Last Orbit", "movie", availability = "requested", requestId = 9)), model) }
        compose.onNodeWithText("Request movie").assertDoesNotExist()
        compose.onNodeWithText("View progress").assertIsDisplayed()
        capture("catalog-requested-tv")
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
