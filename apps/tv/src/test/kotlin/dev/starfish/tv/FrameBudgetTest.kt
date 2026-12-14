package dev.starfish.tv

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.starfish.core.*
import kotlinx.coroutines.cancel
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

/**
 * Work budgets, counted in frames that recompose anything. A screen at rest composes nothing; a focus move
 * composes once and then animates in the draw layer only; the player's controls, hidden, ignore player events.
 * The TV library's surfaces broke the second (every frame of a lift recomposed), and the player broke the third.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = StarfishApplication::class, qualifiers = "w640dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class FrameBudgetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var model: LibraryModel
    private val session = Session("https://fixture.invalid", "fixture", "viewer", "Sample viewer", "device")

    @Before fun setup() {
        model = LibraryModel(ApplicationProvider.getApplicationContext(), object : SessionPersistence {
            override fun read(): Session? = null
            override fun save(session: Session) = Unit
            override fun clear() = Unit
        })
    }
    @After fun cleanup() { model.viewModelScope.cancel() }

    /** Every run of any composable, the app's or a library's, as composition tracing reports it. */
    private var runs = 0
    @Before fun traceComposition() {
        @OptIn(androidx.compose.runtime.InternalComposeTracingApi::class)
        androidx.compose.runtime.Composer.setTracer(object : androidx.compose.runtime.CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                runs++
            }
            override fun traceEventEnd() = Unit
        })
    }

    /** Steps [frames] frames by hand and returns the ones (0-based) in which any composable ran. */
    private fun recomposingFrames(frames: Int): List<Int> = (0 until frames).filter {
        val before = runs
        compose.mainClock.advanceTimeByFrame()
        org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
        runs != before
    }

    private fun homeInTheRows() {
        val titles = (1..6).map { MediaItem("m$it", "Fixture $it", overview = "Story $it.", year = 2000 + it) }
        compose.setContent { StarfishTheme { StarfishContent(LibraryState(booting = false, session = session, items = titles), model) } }
        compose.waitForIdle()
        compose.onAllNodes(hasClickAction() and hasContentDescription("Fixture 2", substring = true))[0]
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        // Let the spotlight pause, backdrop fade and every animation finish.
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    @Test fun homeAtRestComposesNothing() {
        homeInTheRows()
        assertEquals(emptyList<Int>(), recomposingFrames(120))
    }

    @Test fun aFocusMoveComposesInItsFirstFramesThenAnimatesInTheDrawLayerOnly() {
        homeInTheRows()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        // ~330 ms: the whole lift, and less than the spotlight's 380 ms pause before it changes the backdrop.
        val frames = recomposingFrames(20)
        compose.onAllNodes(hasClickAction() and hasContentDescription("Fixture 3", substring = true))[0].assertIsFocused()
        // The cards on the key press's frame, the spotlight panel's text on the next; nothing after that.
        assertTrue("Recomposed during the focus animation, frames $frames", frames.all { it <= 2 })
    }

    @Test fun hiddenPlayerControlsIgnorePlayerEvents() {
        val player = TickingPlayer()
        compose.setContent { StarfishTheme { PlayerTransport(player, "Fixture", "Direct play", null, {}) } }
        compose.waitForIdle()
        // The controls leave the picture five seconds after the last press while the film plays.
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        compose.onNodeWithText("Fixture").assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        var events = 0
        player.addListener(object : Player.Listener { override fun onEvents(p: Player, e: Player.Events) { events++ } })
        val frames = (0 until 10).flatMap {
            compose.runOnUiThread { player.tick() }
            // Deliver the player's listener callbacks, which it posts to the main looper.
            recomposingFrames(6)
        }
        assertEquals("the player reported its loads", 10, events)
        assertEquals(emptyList<Int>(), frames)
    }

    /** Plays forever, starting or stopping a load and moving on a second each tick, as ExoPlayer reports. */
    private class TickingPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var loading = false
        private var position = 0L
        fun tick() { loading = !loading; position += 1_000; invalidateState() }
        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(listOf(MediaItemData.Builder("film").setDurationUs(600_000_000).setIsSeekable(true).build()))
            .setPlaybackState(Player.STATE_READY)
            .setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setIsLoading(loading)
            .setContentPositionMs(position)
            .build()
        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()
        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
    }
}
