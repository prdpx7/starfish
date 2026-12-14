@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import dev.starfish.platform.createPlayer
import dev.starfish.platform.PlaybackDiagnostics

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
import androidx.media3.ui.DefaultTrackNameProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.MediaItem
import dev.starfish.core.Chapter
import dev.starfish.core.Playback
import dev.starfish.core.SubtitleTrack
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
    private lateinit var diagnostics: PlaybackDiagnostics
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

    private fun launch(video: String = "video.mp4", chapters: List<Chapter> = emptyList()) {
        val origin = InstrumentationRegistry.getArguments().getString("fixtureOrigin")!! + "/jellyfin"
        val playback = Playback(MediaItem("fixture-movie", "Local playback fixture"), "$origin/$video", "source", "session",
            mapOf("X-Emby-Token" to "fixture-viewer"), "Direct play",
            subtitles = listOf(SubtitleTrack(0, "$origin/captions.srt", "application/x-subrip", "English", "eng")),
            defaultSubtitleIndex = 0, server = origin)
        diagnostics = PlaybackDiagnostics()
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
            addAnalyticsListener(diagnostics)
        } }
        compose.mainClock.autoAdvance = false
        compose.setContent { StarfishTheme { PlayerTransport(player, "Local playback fixture", "Fixture · no live services", null, { exits++ }, chapters, { diagnostics.snapshot().displayText() }) } }
        compose.mainClock.advanceTimeBy(200)
        main { diagnostics.preparing(); player.prepare(); player.play() }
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
        instrumentation.uiAutomation.waitForIdle(100, 5_000)
        val node = instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(label)
            .firstOrNull { it.text?.toString() == label } ?: run {
                capture("missing-native-track-option")
                throw AssertionError("Native track option was not displayed: $label")
            }
        assertTrue("Native option did not accept input focus: $label", node.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    @Test fun captionsStayVisibleWhileControlsAreOpenAndKeepTheirTrack() {
        launch()
        await("Captions did not arrive") { player.currentCues.cues.isNotEmpty() }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        fun visibility() = main {
            compose.activity.findViewById<androidx.media3.ui.SubtitleView>(androidx.media3.ui.R.id.exo_subtitles).visibility
        }
        // A chosen track must show at once, so captions stay on (lifted above the controls).
        assertEquals(android.view.View.VISIBLE, visibility())
        assertTrue(main { player.currentCues.cues.isNotEmpty() })
        capture("captions-above-controls")
        key(KeyEvent.KEYCODE_BACK)
        assertEquals(android.view.View.VISIBLE, visibility())
        assertFalse(main { player.playWhenReady })
        capture("captions-paused-normal-position")
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        assertEquals(android.view.View.VISIBLE, visibility())
        await("Paused seek did not settle") { player.playbackState == Player.STATE_READY }
        assertFalse(main { player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) })
        assertTrue(main { player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) })
        key(KeyEvent.KEYCODE_BACK)
        assertEquals(android.view.View.VISIBLE, visibility())
        // Cue delivery spanning a seek is a separate Media3 regression; view visibility must
        // neither switch off the selected track nor move/clear its existing cue objects.
        assertEquals(0, exits)
    }

    @After fun release() { if (::player.isInitialized) main {
        if (::diagnostics.isInitialized) { diagnostics.close(); player.removeAnalyticsListener(diagnostics) }
        player.release()
    } }

    @Test fun loadingWithoutASeekableTimelineKeepsControlsAndExitReachable() {
        player = main { ExoPlayer.Builder(compose.activity).build() }
        compose.mainClock.autoAdvance = false
        compose.setContent { StarfishTheme { PlayerTransport(player, "Loading fixture", "Fixture · no live services", null, { exits++ }) } }
        compose.mainClock.advanceTimeBy(6_000)
        compose.onNodeWithText("Rewind").assertIsNotEnabled()
        compose.onNodeWithText("Forward").assertIsNotEnabled()
        compose.onNodeWithText("Audio").assertIsNotEnabled()
        compose.onNodeWithText("Subtitles").assertIsNotEnabled()
        // Loading is shown by the spinner alone: no status words over the picture.
        compose.onNodeWithText("Skipping is available once the movie has loaded.").assertDoesNotExist()
        compose.onNodeWithText("Buffering…").assertDoesNotExist()
        compose.onNodeWithText("Loading…").assertDoesNotExist()
        capture("loading-unseekable")
        focus("Back to title")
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
        compose.onNodeWithText("Forward").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Forward seek was not applied") { player.playbackState == Player.STATE_READY && player.currentPosition == paused + SEEK_STEP_MS }
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithText("Rewind").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Rewind was not applied") { player.playbackState == Player.STATE_READY && player.currentPosition == paused }
        main { assertFalse(player.playWhenReady) }
        capture("paused-remote")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Resume").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Resume did not advance") { player.isPlaying && player.currentPosition > paused + 200 }
        focus("Back to title")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, exits)
    }

    @Test fun pausingKeepsTheDecodedFrameInsteadOfReplacingItWithArtwork() {
        launch()
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await("Pause was not applied") { !player.playWhenReady && player.playbackState == Player.STATE_READY }
        SystemClock.sleep(500)
        val position = main { player.currentPosition }
        val baselines = mutableListOf<Float>()
        listOf("Rewind", "Resume", "Forward", "Audio", "Subtitles", "Details", "Back to title").forEach { label ->
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue("Missing or clipped player label: $label", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            if (label != "Back to title") {
                val bounds = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                baselines += bounds.top + layouts.single().firstBaseline
            }
        }
        assertTrue("Transport labels must share one baseline: $baselines", baselines.max() - baselines.min() <= 1f)
        fun picture(): Bitmap {
            val full = instrumentation.uiAutomation.takeScreenshot()
            return Bitmap.createBitmap(full, full.width / 3, full.height * 2 / 5,
                full.width / 3, full.height / 5).also { full.recycle() }
        }
        val before = picture()
        try {
            val colors = mutableSetOf<Int>()
            for (x in 0 until before.width step 8) for (y in 0 until before.height step 8) colors += before.getPixel(x, y)
            assertTrue("The paused surface must contain decoded picture, not a black shutter", colors.size > 16)
            compose.mainClock.advanceTimeBy(6_000)
            SystemClock.sleep(500)
            val after = picture()
            try { assertTrue("Paused video frame changed or was covered", before.sameAs(after)) }
            finally { after.recycle() }
            main { assertEquals(position, player.currentPosition); assertFalse(player.playWhenReady) }
            compose.onNodeWithText("Resume").assertIsDisplayed()
            capture("paused-frame-retained")
        } finally { before.recycle() }
    }

    @Test fun playbackDetailsStayOutOfThePictureAndBackRestoresTheirOpener() {
        launch()
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        compose.onNodeWithText("Fixture · no live services", substring = true).assertDoesNotExist()
        focus("Details")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.uiAutomation.waitForIdle(100, 5_000)
        assertTrue(instrumentation.uiAutomation.rootInActiveWindow
            .findAccessibilityNodeInfosByText("Fixture · no live services").isNotEmpty())
        capture("playback-details")
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Details").assertIsFocused()
        main { assertFalse(player.playWhenReady) }
        assertEquals(0, exits)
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

    @Test fun actualDecoderMetricsAppearInDetailsWithoutLosingPausedPlayback() {
        launch()
        await("Decoder/first-frame events were not observed") {
            diagnostics.snapshot().let { it.firstFrameMs != null && it.videoDecoder != null && it.renderedFrames > 0 }
        }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        val initial = main { player.currentPosition }
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        await("Seek first-frame metric was not observed") {
            player.currentPosition >= initial + SEEK_STEP_MS && player.playbackState == Player.STATE_READY &&
                diagnostics.snapshot().let { it.seeks == 1 && it.observedSeekFrames == 1 && it.lastSeekFrameMs != null }
        }
        val before = main { player.currentPosition }
        val snapshot = main { diagnostics.snapshot() }
        assertTrue(snapshot.videoFormat!!.contains("video/avc"))
        assertTrue(snapshot.firstFrameMs!! >= 0)
        assertFalse(snapshot.displayText().contains("fixture-viewer"))
        focus("Details")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        nativeAction("Measurements")
        capture("decoder-measurements")
        val ok = instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(compose.activity.getString(android.R.string.ok)).first()
        val bounds = android.graphics.Rect().also(ok::getBoundsInScreen)
        assertTrue("Measurement dialog clips its close action", bounds.bottom <= compose.activity.resources.displayMetrics.heightPixels)
        assertEquals("Measurement dialog cuts off part of its close action", (52 * compose.activity.resources.displayMetrics.density).toInt(), bounds.height())
        repeat(4) { key(KeyEvent.KEYCODE_DPAD_DOWN) }
        capture("decoder-measurements-scrolled")
        val scrolledOk = instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(compose.activity.getString(android.R.string.ok)).first()
        assertEquals("Scrolling metrics moved the fixed close action", bounds, android.graphics.Rect().also(scrolledOk::getBoundsInScreen))
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Details").assertIsFocused()
        main { assertFalse(player.playWhenReady); assertEquals(before, player.currentPosition) }
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "player-ux").apply { mkdirs() }
        File(folder, "diagnostics.txt").writeText(snapshot.displayText())
        File(folder, "diagnostics.json").writeText(dev.starfish.core.StarfishJson.encodeToString(
            dev.starfish.platform.PlaybackDiagnosticSnapshot.serializer(), snapshot))
        File(folder, "device-capabilities.json").writeText(dev.starfish.platform.deviceProfile("AVD fixture observation", compose.activity).toString())
        main { diagnostics.close() }
        val closed = main { diagnostics.snapshot() }
        key(KeyEvent.KEYCODE_MEDIA_PLAY)
        await("Playback did not resume") { player.isPlaying && player.currentPosition > before + 200 }
        main { assertEquals(closed, diagnostics.snapshot()) }
    }

    @Test fun chapterSelectionSeeksWithoutResumingAndBackRestoresMore() {
        launch(chapters = listOf(Chapter(0, "Opening"), Chapter(200_000_000, "Arrival"), Chapter(9_000_000_000, "Beyond duration")))
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await("Pause did not settle") { !player.playWhenReady && player.playbackState == Player.STATE_READY }
        focus("More")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.uiAutomation.waitForIdle(100, 5_000)
        capture("chapter-options")
        assertTrue("Options dialog was not shown", instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("Playback options").isNotEmpty())
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        instrumentation.uiAutomation.waitForIdle(100, 5_000)
        assertTrue("Chapter dialog was not shown", instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("Chapters").isNotEmpty())
        assertTrue(instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("Beyond duration").isEmpty())
        capture("chapters")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await("Chapter seek lost position or paused intent") { player.currentPosition == 20_000L && player.playbackState == Player.STATE_READY && !player.playWhenReady }
        compose.onNodeWithText("More").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("More").assertIsFocused()
        assertEquals(0, exits)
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
        // Media3's localized disable label is "None" on this Sony, but "Off" in the AVD.
        nativeAction(compose.activity.getString(androidx.media3.ui.R.string.exo_track_selection_none))
        nativeAction(compose.activity.getString(android.R.string.ok))
        await("Picker Off did not disable text") { player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) &&
            player.currentCues.cues.isEmpty() && player.playbackState == Player.STATE_READY }
        compose.onNodeWithText("Subtitles").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        val textFormat = main { player.currentTracks.groups.first { it.type == C.TRACK_TYPE_TEXT }.mediaTrackGroup.getFormat(0) }
        nativeAction(DefaultTrackNameProvider(compose.activity.resources).getTrackName(textFormat))
        nativeAction(compose.activity.getString(android.R.string.ok))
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
