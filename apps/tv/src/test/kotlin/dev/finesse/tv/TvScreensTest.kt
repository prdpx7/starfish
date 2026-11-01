package dev.finesse.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
