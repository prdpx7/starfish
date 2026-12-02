package dev.starfish.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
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
class MobileScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: LibraryModel
    private val session = Session("https://fixture.invalid", "fixture-token", "viewer", "Sample viewer", "phone")
    private val film = MediaItem("movie", "The Last Orbit", overview = "A small crew follows one last signal into the unknown.", year = 2025, runtimeTicks = 6_000_000_000)
    private val store = object : SessionPersistence {
        override fun read(): Session? = null
        override fun save(session: Session) {}
        override fun clear() {}
    }
    @Before fun setup() { model = LibraryModel(ApplicationProvider.getApplicationContext<AndroidClientApplication>().runtime, store) }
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
            val folder = File(requireNotNull(System.getProperty("starfish.screenshots"))).apply { mkdirs() }
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
    @Test fun nativeTrackMenuConcealsTheControlsUnderItsLabels() {
        compose.setContent {}
        compose.runOnIdle {
            val menu = compose.activity.layoutInflater.inflate(androidx.media3.ui.R.layout.exo_styled_settings_list, null)
            menu.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY))
            menu.layout(0, 0, 240, 120)
            fun pixelOver(backdrop: Int): Int {
                val image = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.drawColor(backdrop)
                menu.draw(canvas)
                return image.getPixel(120, 60).also { image.recycle() }
            }
            val bright = pixelOver(android.graphics.Color.WHITE)
            Assert.assertEquals("Native controls must not bleed through the menu", bright, pixelOver(android.graphics.Color.RED))
            Assert.assertTrue(android.graphics.Color.red(bright) < 96)
        }
    }
    @Test fun phoneHasItsOwnTouchShellAndKeepsHomeActionsVisible() {
        render(LibraryState(booting = false, session = session, items = listOf(film), favorites = listOf(film)))
        compose.onNodeWithText("Sample library").assertIsDisplayed()
        compose.onNodeWithText("Play").assertIsDisplayed()
        compose.onNodeWithText("More info").assertIsDisplayed()
        compose.onNodeWithText("Requests").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed()
        capture("home-390")
    }
    @Test @Config(qualifiers = "w320dp-h740dp-port-mdpi")
    fun savedTitlesFit320DpAndNavigationDoesNotCoverThem() {
        val second = film.copy(id = "second", name = "A very long saved title that should wrap without horizontal overflow")
        render(LibraryState(booting = false, session = session, items = listOf(film), favorites = listOf(film, second)))
        click("My List")
        val bounds = compose.onNodeWithText(second.name).fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(bounds.left >= 0 && bounds.right <= 320)
        compose.onNodeWithText("The Last Orbit").assertIsDisplayed()
        compose.onNodeWithText("Requests").assertIsDisplayed()
        capture("my-list-320")
    }
    @Test @Config(qualifiers = "w430dp-h932dp-port-mdpi")
    fun cachedFailureKeepsTitlesAndDoesNotClaimAConfirmedEmptyLibrary() {
        render(LibraryState(booting = false, session = session, items = listOf(film), cached = true,
            cachedAt = 1_800_000_000_000, error = "Library connection is unavailable. Showing saved titles."))
        compose.onNodeWithText("Saved library", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Your library is quiet.").assertDoesNotExist()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        compose.onNodeWithText("More info").assertIsDisplayed()
        capture("home-offline-430")
    }
    @Test fun completeTransferCannotEnablePlayWithoutJellyfinReadiness() {
        render(LibraryState(booting = false, session = session,
            request = RequestStatus(1, 123, "movie", film.name, stage = "importing", percent = 100.0)))
        compose.onNodeWithText("100% transferred").assertIsDisplayed()
        compose.onNodeWithText("Play now").assertDoesNotExist()
        compose.onNodeWithText("Check again").assertIsDisplayed()
        click("What happened")
        compose.onNodeWithText("No additional observations are available.").performScrollTo().assertIsDisplayed()
        capture("journey-importing-390")
    }
    @Test fun seriesRequiresAnExplicitSeasonChoiceBeforeRequesting() {
        render(LibraryState(booting = false, session = session,
            catalogTitle = CatalogTitle(12, "Sample series", "tv", availability = "requestable", seasons = listOf(2, 3))))
        compose.onNodeWithText("Request selected seasons").assertIsNotEnabled()
        click("Season 3")
        compose.onNodeWithText("Request selected seasons").assertIsEnabled()
        capture("season-request-390")
    }
    @Test fun optionalServiceFormNeverBorrowsAnotherServicesKey() {
        render(LibraryState(booting = false, session = session.copy(prowlarr = ApiConnection("https://indexers.invalid", "fixture-private-key"))))
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("qBittorrent").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Password").performScrollTo()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(3)
        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().forEach {
            Assert.assertEquals("", it.config[SemanticsProperties.EditableText].text)
        }
        compose.onNodeWithText("fixture-private-key").assertDoesNotExist()
        compose.onNodeWithText("Verify and save").assertIsNotEnabled()
        capture("connections-390")
    }
    @Test fun secretInputIsNotRestoredAsActivityState() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MobileTheme { MobileContent(LibraryState(booting = false), model) } }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Password").performScrollTo().performTextInput("transient-fixture-secret")
        restoration.emulateSavedInstanceStateRestore()
        compose.mainClock.advanceTimeBy(300)
        val password = compose.onNode(hasSetTextAction() and hasText("Password")).fetchSemanticsNode()
        Assert.assertEquals("", password.config[SemanticsProperties.EditableText].text)
        capture("connect-390")
    }
    @Test @Config(qualifiers = "w320dp-h740dp-port-mdpi")
    fun secureStartupFailureOffersRetryWithoutEnablingCredentialReplacement() {
        render(LibraryState(booting = false, startupFailed = true, error = "Saved connections could not be opened. Retry secure storage."))
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("Connect library").assertDoesNotExist()
        compose.onNodeWithText("Retry saved connection").assertIsEnabled()
        compose.onNodeWithText("Remove saved connection").assertIsEnabled()
        capture("connect-retry-320")
    }
    private class RecoveryStore : SessionPersistence {
        var broken = true
        var failClear = false
        var clears = 0
        override fun read(): Session? { check(!broken); return null }
        override fun save(session: Session) { error("Recovery must not save credentials") }
        override fun clear() { clears++; check(!failClear); broken = false }
    }
    private fun recovery(store: RecoveryStore) {
        model.viewModelScope.cancel()
        model = LibraryModel(ApplicationProvider.getApplicationContext<AndroidClientApplication>().runtime, store)
        compose.setContent { MobileTheme { MobileApp(model) } }
        compose.waitUntil(5_000) { model.snapshot().startupFailed }
        compose.waitForIdle()
    }
    @Test @Config(qualifiers = "w320dp-h740dp-port-mdpi")
    fun recoveryRequiresConfirmationAndCancellationKeepsTheSavedConnection() {
        val store = RecoveryStore()
        recovery(store)
        click("Remove saved connection")
        compose.onNodeWithText("Remove saved connection?").assertIsDisplayed()
        compose.onNodeWithText("Remove connection").assertIsDisplayed()
        click("Keep connection")
        Assert.assertEquals(0, store.clears)
        Assert.assertTrue(store.broken)
        Assert.assertFalse(model.snapshot().confirmConnectionReset)
        click("Remove saved connection")
        click("Remove connection")
        compose.waitUntil(5_000) { !model.snapshot().startupFailed && !model.snapshot().busy }
        compose.onNodeWithText("Jellyfin address").assertExists()
        compose.onNodeWithText("Saved connection removed from this device. Sign in again.").assertIsDisplayed()
        Assert.assertEquals(1, store.clears)
        capture("connect-recovered-320")
    }
    @Test fun failedRemovalKeepsSignInClosedAndRetryMeansRemovalNotRestoration() {
        val store = RecoveryStore().apply { failClear = true }
        recovery(store)
        click("Remove saved connection")
        click("Remove connection")
        compose.waitUntil(5_000) { model.snapshot().connectionRemovalPending && !model.snapshot().busy }
        compose.onNodeWithText("Retry removal").assertIsDisplayed()
        compose.onNodeWithText("Retry saved connection").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        Assert.assertTrue(store.broken)
        store.failClear = false
        click("Retry removal")
        compose.waitUntil(5_000) { !model.snapshot().startupFailed }
        Assert.assertEquals(2, store.clears)
        Assert.assertFalse(store.broken)
    }
    @Test fun seerrOutageDoesNotHideAuthorizedLibrarySearch() {
        render(LibraryState(booting = false, session = session.copy(seerrUrl = "https://requests.invalid", seerrCookie = "fixture", seerrUserId = 1),
            query = "Orbit", search = listOf(film), catalogError = "Seerr could not be reached."))
        click("Discover")
        compose.onNodeWithText(film.name).assertIsDisplayed()
        compose.onNodeWithText("Seerr could not be reached.").assertIsDisplayed()
        compose.onNodeWithText("No matching titles. Try another name.").assertDoesNotExist()
        capture("discovery-partial-390")
    }
}
