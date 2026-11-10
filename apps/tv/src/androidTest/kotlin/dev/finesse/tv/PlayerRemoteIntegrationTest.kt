@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.finesse.tv

import dev.finesse.platform.createPlayer

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.Player
import androidx.media3.common.C
import android.view.accessibility.AccessibilityNodeInfo
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.finesse.core.MediaItem
import dev.finesse.core.Playback
import dev.finesse.core.SubtitleTrack
import okhttp3.OkHttpClient
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** Actual remote events through Compose + AndroidView while real Media3 decodes local fixtures. */
@RunWith(AndroidJUnit4::class)
class PlayerRemoteIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var player: ExoPlayer
    private var exits = 0
    private val trace = ArrayDeque<String>()

    private fun <T> main(block: () -> T): T {
        var value: Result<T>? = null
        instrumentation.runOnMainSync { value = runCatching(block) }
        return value!!.getOrThrow()
    }

    private fun await(message: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < end) {
            compose.mainClock.advanceTimeBy(50)
            if (main(condition)) return
            Thread.sleep(50)
        }
        capture("failed-remote-state")
        fail(message + main { " state=${player.playbackState} position=${player.currentPosition} playing=${player.playWhenReady}" +
            " disabled=${player.trackSelectionParameters.disabledTrackTypes} cues=${player.currentCues.cues.size}" +
            " text=${player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.map { it.isSelected }} trace=$trace" })
    }

    private fun launch(video: String = "video.mp4") {
        val origin = InstrumentationRegistry.getArguments().getString("fixtureOrigin")!! + "/jellyfin"
        val playback = Playback(MediaItem("fixture-movie", "Local playback fixture"), "$origin/$video", "source", "session",
            mapOf("X-Emby-Token" to "fixture-viewer"), "Direct play",
            subtitles = listOf(SubtitleTrack(0, "$origin/captions.srt", "application/x-subrip", "English", "eng")),
            defaultSubtitleIndex = 0, server = origin)
        player = main { playback.createPlayer(compose.activity, OkHttpClient()).apply {
            addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (trace.size == 40) trace.removeFirst()
                    trace.addLast("state=${player.playbackState}/pos=${player.currentPosition}/cues=${player.currentCues.cues.size}" +
                        "/off=${player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)}" +
                        "/overrides=${player.trackSelectionParameters.overrides.values.map { it.trackIndices }}" +
                        "/text=${player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)}")
                }
            })
        } }
        compose.mainClock.autoAdvance = false
        compose.setContent { FinesseTheme { PlayerTransport(player, "Local playback fixture", "Fixture · no Pi services", null, { exits++ }) } }
        compose.mainClock.advanceTimeBy(200)
        main { player.prepare(); player.play() }
        await("Fixture did not start real playback") { player.isPlaying && player.currentPosition > 300 }
    }

    private fun key(code: Int) {
        instrumentation.sendKeyDownUpSync(code)
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
    }

    private fun focus(label: String) {
        compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText(label).assertIsFocused()
    }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(100)
        instrumentation.waitForIdleSync()
        // Native dialog/window rendering is not advanced by Compose's virtual test clock.
        SystemClock.sleep(250)
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "player-ux").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
    }

    private fun nativeAction(label: String) {
        val node = instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(label)
            .first { it.text?.toString() == label }
        assertTrue("Native option did not accept input focus: $label", node.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    @After fun release() { if (::player.isInitialized) main { player.release() } }

    @Test fun loadingWithoutASeekableTimelineKeepsControlsAndExitReachable() {
        player = main { ExoPlayer.Builder(compose.activity).build() }
        compose.mainClock.autoAdvance = false
        compose.setContent { FinesseTheme { PlayerTransport(player, "Loading fixture", "Fixture · no Pi services", null, { exits++ }) } }
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithText("−10 sec").assertIsNotEnabled()
        compose.onNodeWithText("+10 sec").assertIsNotEnabled()
        compose.onNodeWithText("Audio").assertIsNotEnabled()
        compose.onNodeWithText("Subtitles").assertIsNotEnabled()
        compose.onNodeWithText("This stream does not currently support seeking.").assertIsDisplayed()
        capture("loading-unseekable")
        focus("Exit")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, exits)
    }

    @Test fun remoteCanPauseSeekBothDirectionsResumeAndExitAfterVideoStarts() {
        launch()
        focus("Pause")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Pause did not reach the player") { !player.playWhenReady && player.playbackState == Player.STATE_READY }
        val paused = main { player.currentPosition }
        compose.onNodeWithText("Resume").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("+10 sec").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Forward seek was not applied") { player.playbackState == Player.STATE_READY && player.currentPosition == paused + SEEK_STEP_MS }
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithText("−10 sec").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Rewind was not applied") { player.playbackState == Player.STATE_READY && player.currentPosition == paused }
        main { assertFalse(player.playWhenReady) }
        capture("paused-remote")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Resume").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Resume did not advance") { player.isPlaying && player.currentPosition > paused + 200 }
        focus("Exit")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, exits)
    }

    @Test fun hiddenControlsConsumeTheWholeRevealPressAndMediaButtonsStillWork() {
        launch()
        compose.mainClock.advanceTimeBy(5_200)
        compose.onNodeWithText("Pause").assertDoesNotExist()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Pause").assertIsFocused()
        main { assertTrue("Reveal must not pause playback on key-up", player.playWhenReady) }
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Pause").assertDoesNotExist()
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await("Dedicated Pause did not work with hidden controls") { !player.playWhenReady }
        val position = main { player.currentPosition }
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        await("Dedicated Forward did not seek") { player.currentPosition == position + SEEK_STEP_MS && player.playbackState == Player.STATE_READY }
        key(KeyEvent.KEYCODE_MEDIA_REWIND)
        await("Dedicated Rewind did not seek") { player.currentPosition == position && player.playbackState == Player.STATE_READY }
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithText("Resume").assertIsDisplayed()
        capture("paused-controls-stay-visible")
        key(KeyEvent.KEYCODE_MEDIA_PLAY)
        await("Dedicated Play did not resume") { player.isPlaying }
        key(KeyEvent.KEYCODE_BACK)
        assertEquals(0, exits)
        key(KeyEvent.KEYCODE_BACK)
        assertEquals(1, exits)
    }

    @Test fun hlsTimelineSeeksAreBoundedAndDoNotResumePausedPlayback() {
        launch("master.m3u8")
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await("HLS pause was not ready") { !player.playWhenReady && player.playbackState == Player.STATE_READY }
        focus("Resume")
        key(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithContentDescription("Seek playback").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        await("HLS timeline forward failed") { player.currentPosition >= SEEK_STEP_MS && player.playbackState == Player.STATE_READY }
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_LEFT) }
        await("Rewind was not clamped at zero") { player.currentPosition == 0L && player.playbackState == Player.STATE_READY }
        main { assertFalse(player.playWhenReady) }
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithContentDescription("Seek playback").assertIsFocused()
        repeat(5) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        main { assertTrue(player.currentPosition <= player.duration); assertFalse(player.playWhenReady) }
        // Move back from the end and leave the seek bar through actual D-pad navigation.
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        await("HLS seek back from end failed") { player.playbackState == Player.STATE_READY }
        capture("hls-seek-focused")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Resume").assertIsFocused()
    }

    @Test fun trackDialogBackRestoresItsOpenerInsteadOfExitingPlayback() {
        launch()
        await("Initial captions never rendered") { player.currentCues.cues.isNotEmpty() }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await("Tracks did not load") { player.currentTracks.groups.any { it.type == androidx.media3.common.C.TRACK_TYPE_TEXT } }
        focus("Subtitles")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        capture("subtitles-picker")
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Subtitles").assertIsFocused()
        main { assertFalse(player.playWhenReady) }
        assertEquals(0, exits)
        val position = main { player.currentPosition }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        nativeAction("Off")
        nativeAction("OK")
        await("Picker Off did not disable text") { player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) &&
            player.currentCues.cues.isEmpty() && player.playbackState == Player.STATE_READY }
        compose.onNodeWithText("Subtitles").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        nativeAction("English")
        nativeAction("OK")
        await("Picker did not re-enable paused captions") { !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) && player.currentCues.cues.isNotEmpty() }
        main { assertFalse(player.playWhenReady); assertEquals(position, player.currentPosition) }
        compose.onNodeWithText("Subtitles").assertIsFocused()
        focus("Audio")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        capture("audio-picker")
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Audio").assertIsFocused()
        assertEquals(0, exits)
    }
}
