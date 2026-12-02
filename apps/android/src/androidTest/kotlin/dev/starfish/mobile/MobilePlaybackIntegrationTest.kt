@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.mobile

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.graphics.luminance
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.*
import dev.starfish.platform.AndroidClientApplication
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue

/** Real phone UI, MotionEvents, Media3 and authenticated PC media. Service metadata/reports
 * use Ktor's test engine; this does not establish real-service sign-in or report delivery. */
@RunWith(AndroidJUnit4::class)
class MobilePlaybackIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var owner: LibraryOwner
    private lateinit var client: HttpClient
    private lateinit var view: PlayerView
    private val reports = ConcurrentLinkedQueue<JsonObject>()
    private val negotiations = ConcurrentLinkedQueue<JsonObject>()
    private val negotiationItems = ConcurrentLinkedQueue<String>()
    private val followingItems = ConcurrentLinkedQueue<String>()
    private lateinit var fixtureOrigin: String
    private var expectedFailurePlayer: Player? = null
    private val expectedVideoErrors = ConcurrentLinkedQueue<androidx.media3.common.PlaybackException>()
    private var sequence = 0
    private val engineErrors = ConcurrentLinkedQueue<String>()
    private var observedPlayer: Player? = null
    private val releasedPlayers = ConcurrentLinkedQueue<Player>()
    private var renderedFrames = 0
    private var engineFailure: androidx.media3.common.PlaybackException? = null
    private lateinit var layoutObserver: android.view.ViewTreeObserver.OnGlobalLayoutListener
    private val item = MediaItem("fixture-movie", "Phone playback fixture", runtimeTicks = 400_000_000,
        userData = UserData(positionTicks = 30_000_000))
    private val firstEpisode = MediaItem("fixture-episode-1", "First fixture episode", type = "Episode",
        seriesName = "Phone series fixture", seriesId = "fixture-series", season = 1, episode = 1,
        location = "File", runtimeTicks = 400_000_000, userData = UserData(positionTicks = 370_000_000))
    private val secondEpisode = firstEpisode.copy(id = "fixture-episode-2", name = "Second fixture episode",
        episode = 2, userData = UserData())

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }
    private fun expectedVideoError(player: Player?, error: androidx.media3.common.PlaybackException): Boolean =
        player != null && player === expectedFailurePlayer &&
            generateSequence<Throwable>(error) { it.cause }.any {
                it is HttpDataSource.InvalidResponseCodeException && it.responseCode == 403 &&
                    it.dataSpec.uri.path == "/jellyfin/retry-video.mp4"
            }

    private fun await(message: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < end) {
            compose.mainClock.advanceTimeBy(50)
            main {
                engineFailure?.let { throw AssertionError(it.stackTraceToString()) }
                observedPlayer?.let { player -> player.playerError?.let { error ->
                    if (!expectedVideoError(player, error)) throw AssertionError(error.stackTraceToString())
                } }
            }
            if (main(condition)) return
            SystemClock.sleep(50)
        }
        capture("failed")
        fail(message + main { if (::owner.isInitialized) " busy=${owner.model.snapshot().busy} playback=${owner.model.snapshot().playback?.item?.id} error=${owner.model.snapshot().error} negotiations=$sequence engineErrors=$engineErrors tracks=${if (::view.isInitialized) view.player?.currentTracks?.groups?.map { "${it.type}/${it.isSelected}" } else null}" else "" })
    }
    private fun findPlayer(root: View): PlayerView? {
        if (root is PlayerView) return root
        if (root is ViewGroup) for (index in 0 until root.childCount) findPlayer(root.getChildAt(index))?.let { return it }
        return null
    }
    private fun launch(faultableMedia: Boolean = false, episodes: Boolean = false, autoplay: Boolean = false, repeatDescriptor: Boolean = false) {
        fixtureOrigin = InstrumentationRegistry.getArguments().getString("fixtureOrigin")!!
        val server = fixtureOrigin + "/jellyfin"
        val session = Session(server, "fixture-viewer", "viewer", "Fixture", "fixture-phone")
        client = HttpClient(MockEngine { request ->
            val body = when {
                request.url.encodedPath.endsWith("/PlaybackInfo") -> {
                    sequence++
                    negotiationItems.add(request.url.encodedPath.substringAfter("/Items/").substringBefore('/'))
                    negotiations.add(Json.parseToJsonElement((request.body as TextContent).text).jsonObject)
                    val sourceId = if (episodes && negotiationItems.last() == secondEpisode.id) "episode-two-source" else "fixture-source"
                    val media = if (faultableMedia && sequence == 1) "retry-video.mp4" else "video.mp4"
                    // Reorder the response on retry: common source selection must use the saved ID,
                    // not accidentally accept the first source with unrelated content.
                    val other = if (faultableMedia && sequence > 1)
                        """{"Id":"unrelated-source","SupportsDirectPlay":false,"TranscodingUrl":"$server/forbidden.mp4"},""" else ""
                    val sessionId = if (repeatDescriptor) "phone-reused" else "phone-$sequence"
                    """{"PlaySessionId":"$sessionId","MediaSources":[$other{"Id":"$sourceId","SupportsDirectPlay":false,"TranscodingUrl":"$server/$media","DefaultSubtitleStreamIndex":0,"MediaStreams":[{"Index":0,"Type":"Subtitle","Codec":"subrip","DeliveryMethod":"External","DeliveryUrl":"$server/captions.srt","DisplayTitle":"English","Language":"eng"}]}]}"""
                }
                request.url.encodedPath.contains("/Sessions/") -> {
                    reports.add(JsonObject(Json.parseToJsonElement((request.body as TextContent).text).jsonObject +
                        ("event" to JsonPrimitive(request.url.encodedPath.substringAfter("/Sessions/")))))
                    "{}"
                }
                episodes && request.url.encodedPath.endsWith("/Episodes") -> {
                    assertEquals("2", request.url.parameters["Limit"])
                    val current = request.url.parameters["StartItemId"]!!
                    followingItems.add(current)
                    StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(
                        if (current == firstEpisode.id) listOf(firstEpisode, secondEpisode) else listOf(secondEpisode), 2))
                }
                episodes -> StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(firstEpisode, secondEpisode), 2))
                else -> """{"Items":[{"Id":"fixture-movie","Name":"Phone playback fixture","Type":"Movie","RunTimeTicks":400000000,"UserData":{"PlaybackPositionTicks":30000000}}],"TotalRecordCount":1}"""
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        val app = instrumentation.targetContext.applicationContext as AndroidClientApplication
        owner = main { LibraryOwner(ClientRuntime(client, object : MetadataStorage {
            override fun activate(session: Session) = CacheLease("fixture", "lease")
            override fun invalidate(lease: CacheLease) {}
            override fun read(lease: CacheLease, name: String): CachedMetadata? = null
            override fun write(lease: CacheLease, name: String, json: String) {}
            override fun purge(lease: CacheLease) = true
        }, object : SessionPersistence {
            override fun read() = session
            override fun save(session: Session) {}
            override fun clear() {}
        }, object : ClientSettings {
            override fun deviceId() = session.deviceId
            override fun autoplay(session: Session) = autoplay
            override fun setAutoplay(session: Session, enabled: Boolean) {}
        }, app.runtime.clock, app.runtime.profile, "Android phone fixture")) }
        main {
            layoutObserver = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                val player = findPlayer(compose.activity.window.decorView)?.player
                if (player != null && observedPlayer !== player) {
                    observedPlayer = player
                    (player as androidx.media3.exoplayer.ExoPlayer).addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                        override fun onPlayerReleased(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime) { releasedPlayers.add(player) }
                    })
                    player.addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() { renderedFrames++ }
                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            if (expectedVideoError(player, error)) expectedVideoErrors.add(error) else engineFailure = error
                            if (engineErrors.size < 8) engineErrors.add("${error.errorCodeName}: ${error.cause}")
                        }
                    })
                }
            }
            compose.activity.window.decorView.viewTreeObserver.addOnGlobalLayoutListener(layoutObserver)
        }
        compose.setContent { MobileTheme { MobileApp(owner.model) } }
        await("Common library did not load") { owner.model.snapshot().items.isNotEmpty() && !owner.model.snapshot().loading }
        // Enter through the real title screen; only service facts/storage are fixture-owned.
        val selected = if (episodes) firstEpisode else item
        main { owner.model.select(selected) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Resume", useUnmergedTree = true).performClick()
        await("PlayerView was not mounted") {
            findPlayer(compose.activity.window.decorView)?.let { view = it; true } == true
        }
        await("Real Media3 playback did not start") { view.player?.isPlaying == true && view.player!!.currentPosition >= selected.resumeTicks / 10_000 }
    }
    private fun tap(id: Int, fraction: Float = 0.5f) {
        val point = main {
            view.showController()
            val target = view.findViewById<View>(id) ?: error("Missing native control $id")
            check(target.isShown && target.width > 0)
            val position = IntArray(2); target.getLocationOnScreen(position)
            (position[0] + target.width * fraction) to (position[1] + target.height / 2f)
        }
        touch(point.first, point.second)
    }
    private fun touch(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0))
        instrumentation.sendPointerSync(MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0))
        instrumentation.waitForIdleSync()
    }
    private fun nativeOption(label: String, screenshot: String? = null) {
        var node: android.view.accessibility.AccessibilityNodeInfo? = null
        await("Native option was not shown: $label") {
            node = instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)?.firstOrNull { it.text?.toString() == label }
            node != null
        }
        screenshot?.let(::capture)
        val bounds = android.graphics.Rect(); node!!.getBoundsInScreen(bounds)
        touch(bounds.exactCenterX(), bounds.exactCenterY())
    }
    private fun requireFixturePicture() {
        repeat(40) {
            compose.mainClock.advanceTimeBy(50)
            val bounds = main {
                val content = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
                val xy = IntArray(2); content.getLocationOnScreen(xy)
                android.graphics.Rect(xy[0], xy[1], xy[0] + content.width, xy[1] + content.height)
            }
            val image = instrumentation.uiAutomation.takeScreenshot()
            var colored = 0
            for (x in 1..8) for (y in 1..8) {
                val pixel = image.getPixel(bounds.left + bounds.width() * x / 9, bounds.top + bounds.height() * y / 9)
                val channels = listOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
                if (channels.max() - channels.min() > 25) colored++
            }
            image.recycle()
            if (colored >= 8) return
            SystemClock.sleep(100)
        }
        capture("failed")
        fail("The retained paused fixture frame is black; frames=$renderedFrames errors=$engineErrors")
    }
    private fun capture(name: String, settledEndWindow: Boolean = false) {
        instrumentation.waitForIdleSync(); SystemClock.sleep(150)
        var bitmap = instrumentation.uiAutomation.takeScreenshot()
        // Accessibility idle does not mean the ActivityScenario window-slide has finished.
        // End panels are black with inset content: a bright outside edge is another window.
        fun outsideEdgesAreBlack(image: Bitmap) = listOf(2, image.width - 3).all { x ->
            (1..3).all { row ->
                val color = image.getPixel(x, image.height * row / 4)
                maxOf(android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color)) < 30
            }
        }
        if (settledEndWindow) {
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (!outsideEdgesAreBlack(bitmap) && SystemClock.elapsedRealtime() < deadline) {
                bitmap.recycle()
                compose.mainClock.advanceTimeBy(50)
                SystemClock.sleep(100)
                bitmap = instrumentation.uiAutomation.takeScreenshot()
            }
            assertTrue("The actual end-panel window is still sliding/clipped: $name", outsideEdgesAreBlack(bitmap))
        }
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "mobile-player").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun pauseAndSeek() {
        tap(androidx.media3.ui.R.id.exo_play_pause)
        await("Touch Pause did not preserve a ready player") { view.player?.playWhenReady == false && view.player?.playbackState == Player.STATE_READY }
        tap(androidx.media3.ui.R.id.exo_progress, 0.55f)
        await("Paused touch timeline did not seek") { view.player!!.currentPosition in 18_000..26_000 && view.player!!.playbackState == Player.STATE_READY }
        assertFalse(main { view.player!!.playWhenReady })
    }

    @Test fun equalDescriptorsReopenAFreshNativePlayerWithoutRenderingTheIntermediateClose() {
        launch(repeatDescriptor = true)
        tap(androidx.media3.ui.R.id.exo_play_pause)
        val originalPlayer = main { checkNotNull(view.player).also { it.seekTo(3_000) } }
        await("Initial lifetime did not settle at its exact paused resume") {
            originalPlayer.playbackState == Player.STATE_READY && !originalPlayer.isPlaying && originalPlayer.currentPosition == 3_000L
        }
        await("Initial native Start was not reported") { reports.any { it["event"]?.jsonPrimitive?.content == "Playing" } }
        val original = checkNotNull(owner.model.snapshot().playback)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { owner.model.closePlayer(3_000); owner.model.play(item) }
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (SystemClock.elapsedRealtime() < deadline &&
                (owner.model.snapshot().playback == null || owner.model.snapshot().busy)) SystemClock.sleep(20)
            val replacement = checkNotNull(owner.model.snapshot().playback)
            assertNotSame(original, replacement)
            assertEquals(original.item, replacement.item)
            assertEquals(original.url, replacement.url)
            assertEquals(original.sourceId, replacement.sourceId)
            assertEquals(original.playSessionId, replacement.playSessionId)
            assertEquals(original.headers, replacement.headers)
            assertEquals(original.method, replacement.method)
            assertEquals(original.subtitles, replacement.subtitles)
            assertEquals(original.defaultSubtitleIndex, replacement.defaultSubtitleIndex)
            assertEquals(original.subtitleNotice, replacement.subtitleNotice)
            assertEquals(original.server, replacement.server)
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        main { view = checkNotNull(findPlayer(compose.activity.window.decorView)) }
        capture("identity-replacement")
        assertNotSame("Compose retained the disposed lifetime because its descriptor values matched", originalPlayer, main { view.player })
        await("Replacement did not release the old player and produce its own actual Start") {
            view.player!!.isPlaying && originalPlayer in releasedPlayers && reports.count { it["event"]?.jsonPrimitive?.content == "Playing" } == 2
        }
        val replacementPlayer = main { checkNotNull(view.player) }
        tap(androidx.media3.ui.R.id.exo_play_pause)
        await("Replacement did not pause") { !replacementPlayer.isPlaying && replacementPlayer.playbackState == Player.STATE_READY }
        requireFixturePicture()
        capture("identity-replacement")
        val events = reports.map { it["event"]?.jsonPrimitive?.content }
        assertTrue(events.indexOf("Playing/Stopped") < events.lastIndexOf("Playing"))
        assertEquals(2, negotiations.size)
        assertTrue(negotiations.all { it["StartTimeTicks"]!!.jsonPrimitive.long == 30_000_000L })
        compose.onNodeWithText("Back to title").performClick()
        await("Replacement did not release and close its own local reporting lifetime") {
            replacementPlayer in releasedPlayers && reports.count { it["event"]?.jsonPrimitive?.content == "Playing/Stopped" } == 2
        }
        val evidence = buildJsonObject {
            put("matchingDescriptorFields", true); put("freshPlayer", true); put("oldPlayerReleased", true)
            put("replacementReleased", true); put("intermediateCloseFrameAdvanced", false)
            put("negotiationCount", negotiations.size); put("reports", JsonArray(reports.toList()))
        }
        File(instrumentation.targetContext.getExternalFilesDir(null), "mobile-player/identity.json").writeText(evidence.toString())
    }

    @Test fun touchPauseSeekLifecycleAndExitReachTheCommonReporter() {
        launch(); pauseAndSeek()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(item.title).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Player title must inherit readable ink outside a Material Surface", layouts.single().layoutInput.style.color.luminance() > 0.6f)
        capture("paused-seek")
        await("Shared seek report did not preserve pause and position") {
            reports.any { it["event"]?.jsonPrimitive?.content == "Playing/Progress" && it["IsPaused"]?.jsonPrimitive?.boolean == true &&
                (it["PositionTicks"]?.jsonPrimitive?.long ?: 0) >= 180_000_000 }
        }
        tap(androidx.media3.ui.R.id.exo_play_pause)
        await("Touch Resume did not work") { view.player!!.isPlaying }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        await("Background did not pause the player") { !view.player!!.playWhenReady }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertFalse("Returning to the foreground must not silently resume", main { view.player!!.playWhenReady })
        compose.onNodeWithText("Back to title").performClick()
        await("Exit did not produce the ordered terminal report") { reports.lastOrNull()?.get("event")?.jsonPrimitive?.content == "Playing/Stopped" }
        assertEquals("Playing", reports.first()["event"]?.jsonPrimitive?.content)
        assertTrue(reports.all { it["MediaSourceId"]?.jsonPrimitive?.content == "fixture-source" })
        assertNull(main { owner.model.snapshot().playback })
    }

    @Test fun pausedSubtitleDisableAndEnableAtANonzeroPositionKeepsCaptionsAndPause() {
        launch()
        await("Initial external captions were not rendered before seeking") { view.player!!.currentCues.cues.isNotEmpty() }
        pauseAndSeek()
        val pausedPosition = main { view.player!!.currentPosition }
        tap(androidx.media3.ui.R.id.exo_subtitle)
        nativeOption("None", "subtitle-menu")
        await("Subtitle None did not clear selected text and visible cues") { !view.player!!.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) && view.player!!.currentCues.cues.isEmpty() }
        tap(androidx.media3.ui.R.id.exo_subtitle)
        nativeOption("English")
        await("Paused subtitle re-enable lost the cue") { view.player!!.currentCues.cues.isNotEmpty() }
        requireFixturePicture()
        SystemClock.sleep(11_000)
        main { observedPlayer?.playerError?.let { throw AssertionError(it.stackTraceToString()) } }
        requireFixturePicture()
        assertFalse(main { view.player!!.playWhenReady })
        assertEquals(pausedPosition, main { view.player!!.currentPosition })
        capture("subtitles-paused")
        tap(androidx.media3.ui.R.id.exo_settings)
        nativeOption("Audio")
        nativeOption("Auto", "audio-menu")
        assertFalse(main { view.player!!.playWhenReady })
    }
    @Test fun compatibleRetryAfterVideoFailureKeepsTheLatestPositionAndSelectedSource() {
        launch(faultableMedia = true)
        await("Initial caption was not ready before the paused reload") { view.player!!.currentCues.cues.isNotEmpty() }
        pauseAndSeek()
        val originalPlayer = main { view.player!! }
        val paused = main { originalPlayer.currentPosition }
        assertTrue(paused >= 18_000)
        assertNotEquals(item.resumeTicks / 10_000, paused)
        tap(androidx.media3.ui.R.id.exo_subtitle)
        nativeOption("None")
        await("Text did not disable before the controlled reload") { !originalPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
        expectedFailurePlayer = originalPlayer
        val control = URL(fixtureOrigin + "/control/fail-retry-video")
        check(control.protocol == "http" && control.host == "127.0.0.1" && control.port > 0)
        (control.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("X-Emby-Token", "fixture-viewer")
            try { assertEquals(204, responseCode) } finally { disconnect() }
        }
        // A real user track change reparses this same paused item; the PC now refuses its video.
        tap(androidx.media3.ui.R.id.exo_subtitle)
        nativeOption("English")
        await("Controlled video refusal did not reach the player") { expectedVideoErrors.size == 1 }
        compose.onNodeWithText("Playback needs attention").assertIsDisplayed()
        assertEquals(paused, main { originalPlayer.currentPosition })
        assertEquals(1, negotiations.size)
        capture("compatible-error")
        compose.onNodeWithText("Try compatible stream").performClick()
        await("Compatible retry did not mount a replacement native player") {
            findPlayer(compose.activity.window.decorView)?.let { replacement ->
                if (replacement.player != null && replacement.player !== originalPlayer) { view = replacement; true } else false
            } == true
        }
        await("Compatible retry did not render from the retained position") {
            view.player!!.isPlaying && view.player!!.currentPosition in paused..(paused + 5_000)
        }
        requireFixturePicture()
        val retry = negotiations.last()
        assertEquals(2, negotiations.size)
        assertEquals(paused * 10_000, retry["StartTimeTicks"]!!.jsonPrimitive.long)
        assertEquals("fixture-source", retry["MediaSourceId"]!!.jsonPrimitive.content)
        assertFalse(retry["EnableDirectPlay"]!!.jsonPrimitive.boolean)
        assertFalse(retry["EnableDirectStream"]!!.jsonPrimitive.boolean)
        assertTrue(retry["EnableTranscoding"]!!.jsonPrimitive.boolean)
        val playback = main { owner.model.snapshot().playback!! }
        assertEquals("fixture-source", playback.sourceId)
        assertEquals(paused * 10_000, playback.item.resumeTicks)
        assertTrue(playback.url.endsWith("/video.mp4"))
        await("Retry did not order old Stop before new Start with retained source and time") {
            val events = reports.toList()
            val stopped = events.indexOfFirst { it["PlaySessionId"]?.jsonPrimitive?.content == "phone-1" && it["event"]?.jsonPrimitive?.content == "Playing/Stopped" }
            val started = events.indexOfFirst { it["PlaySessionId"]?.jsonPrimitive?.content == "phone-2" && it["event"]?.jsonPrimitive?.content == "Playing" }
            stopped >= 0 && started > stopped && events[started]["MediaSourceId"]?.jsonPrimitive?.content == "fixture-source" &&
                events[started]["PositionTicks"]!!.jsonPrimitive.long >= paused * 10_000
        }
        tap(androidx.media3.ui.R.id.exo_play_pause)
        await("Recovered video did not pause") { view.player!!.playbackState == Player.STATE_READY && !view.player!!.playWhenReady }
        requireFixturePicture()
        capture("compatible-recovered")
        assertEquals(1, expectedVideoErrors.size)
        assertNull(engineFailure)
        compose.onNodeWithText("Back to title").performClick()
        await("Recovered player did not close its own reporting session") {
            reports.lastOrNull()?.let { it["PlaySessionId"]?.jsonPrimitive?.content == "phone-2" && it["event"]?.jsonPrimitive?.content == "Playing/Stopped" } == true
        }
        assertNull(main { owner.model.snapshot().playback })
        val evidence = buildJsonObject {
            put("initialResumeMs", item.resumeTicks / 10_000)
            put("pausedPositionMs", paused)
            put("negotiationCount", negotiations.size)
            put("expectedVideoErrorCallbacks", expectedVideoErrors.size)
            put("request", JsonObject(retry.filterKeys { it in setOf("StartTimeTicks", "MediaSourceId", "EnableDirectPlay", "EnableDirectStream", "EnableTranscoding", "MaxStreamingBitrate") }))
            put("reports", JsonArray(reports.toList()))
        }
        File(instrumentation.targetContext.getExternalFilesDir(null), "mobile-player/compatible-evidence.json").writeText(evidence.toString())
    }

    private fun awaitEpisodeEnd() {
        await("The native engine did not finish the first episode") { owner.model.snapshot().playbackEnded }
        await("The common bounded successor lookup did not return the next episode") {
            owner.model.snapshot().nextEpisode?.continuation?.item?.id == secondEpisode.id
        }
        compose.onNodeWithText("Up next · ${secondEpisode.name}").assertIsDisplayed()
        await("The completed episode did not send its exact final Stop") {
            reports.any { it["ItemId"]?.jsonPrimitive?.content == firstEpisode.id &&
                it["event"]?.jsonPrimitive?.content == "Playing/Stopped" && it["PositionTicks"]!!.jsonPrimitive.long >= 399_000_000 }
        }
        val completed = main { owner.model.snapshot().items.single { it.id == firstEpisode.id } }
        assertTrue(completed.userData.played)
        assertEquals(0L, completed.resumeTicks)
        assertTrue(main { owner.model.snapshot().resume.none { it.id == firstEpisode.id } })
        assertEquals(listOf(firstEpisode.id), negotiationItems.toList())
        assertEquals(listOf(firstEpisode.id), followingItems.toList())
    }

    private fun requireSecondEpisodeAndExit(name: String) {
        await("The common next episode command did not mount a fresh native player") {
            val candidate = findPlayer(compose.activity.window.decorView)
            if (candidate?.player != null) view = candidate
            owner.model.snapshot().playback?.item?.id == secondEpisode.id && candidate?.player?.isPlaying == true
        }
        requireFixturePicture()
        assertEquals(listOf(firstEpisode.id, secondEpisode.id), negotiationItems.toList())
        assertEquals(0L, negotiations.last()["StartTimeTicks"]!!.jsonPrimitive.long)
        assertEquals("episode-two-source", main { owner.model.snapshot().playback!!.sourceId })
        assertTrue("The new episode must not inherit the completed timeline", main { view.player!!.currentPosition in 0..10_000 })
        compose.onNodeWithText("Phone series fixture · S1 · E2 · Second fixture episode").assertIsDisplayed()
        await("Old completion Stop did not precede the new episode's independent Start") {
            val events = reports.toList()
            val stop = events.indexOfFirst { it["ItemId"]?.jsonPrimitive?.content == firstEpisode.id && it["event"]?.jsonPrimitive?.content == "Playing/Stopped" }
            val start = events.indexOfFirst { it["ItemId"]?.jsonPrimitive?.content == secondEpisode.id && it["event"]?.jsonPrimitive?.content == "Playing" }
            stop >= 0 && start > stop && events[start]["PlaySessionId"]?.jsonPrimitive?.content == "phone-2" &&
                events[start]["MediaSourceId"]?.jsonPrimitive?.content == "episode-two-source"
        }
        assertTrue(main { owner.model.snapshot().items.single { it.id == firstEpisode.id }.userData.played })
        capture(name)
        compose.onNodeWithText("Back to title").performClick()
        await("The second episode did not stop on exit") {
            reports.lastOrNull()?.let { it["ItemId"]?.jsonPrimitive?.content == secondEpisode.id && it["event"]?.jsonPrimitive?.content == "Playing/Stopped" } == true
        }
        assertEquals(1, reports.count { it["ItemId"]?.jsonPrimitive?.content == firstEpisode.id && it["event"]?.jsonPrimitive?.content == "Playing/Stopped" })
        val evidence = buildJsonObject {
            put("negotiatedItems", JsonArray(negotiationItems.map(::JsonPrimitive)))
            put("followingLookups", JsonArray(followingItems.map(::JsonPrimitive)))
            put("nextStartTimeTicks", negotiations.last()["StartTimeTicks"]!!)
            put("reports", JsonArray(reports.toList()))
        }
        File(instrumentation.targetContext.getExternalFilesDir(null), "mobile-player/$name.json").writeText(evidence.toString())
    }

    @Test fun episodeCompletionWaitsForAnExplicitNextActionWhenAutoplayIsOff() {
        launch(episodes = true)
        awaitEpisodeEnd()
        capture("episode-manual-ended")
        compose.onNodeWithText("Finished · Phone series fixture · S1 · E1 · First fixture episode").assertIsDisplayed()
        compose.onNodeWithText("Cancel autoplay").assertDoesNotExist()
        SystemClock.sleep(6_000)
        assertEquals("An opt-out must not negotiate another episode", 1, negotiations.size)
        compose.onNodeWithText("Play next episode").performClick()
        requireSecondEpisodeAndExit("episode-manual-next")
    }

    @Test fun enabledAutoplayStartsOneIndependentNextEpisodeAfterTheCountdown() {
        launch(episodes = true, autoplay = true)
        awaitEpisodeEnd()
        compose.onNodeWithText("Cancel autoplay").assertIsDisplayed()
        capture("episode-autoplay-countdown")
        requireSecondEpisodeAndExit("episode-autoplay-next")
    }

    @Test fun backgroundCancelsTheCountdownAndExplicitCancelSurvivesForegroundReturn() {
        launch(episodes = true, autoplay = true)
        awaitEpisodeEnd()
        compose.onNodeWithText("Cancel autoplay").assertIsDisplayed()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        val backgroundStarted = SystemClock.elapsedRealtime()
        SystemClock.sleep(6_000)
        val backgroundHeldMs = SystemClock.elapsedRealtime() - backgroundStarted
        assertEquals("A stopped activity must never auto-negotiate the next episode", 1, negotiations.size)
        assertEquals(firstEpisode.id, main { owner.model.snapshot().playback!!.item.id })
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        instrumentation.uiAutomation.waitForIdle(750, 5_000)
        compose.onNodeWithText("Starting in 5 seconds").assertIsDisplayed()
        capture("episode-autoplay-return", settledEndWindow = true)
        compose.onNodeWithText("Cancel autoplay").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Cancel autoplay").assertDoesNotExist()
        val cancellationStarted = SystemClock.elapsedRealtime()
        SystemClock.sleep(5_500)
        val cancelledHeldMs = SystemClock.elapsedRealtime() - cancellationStarted
        assertEquals("Explicit cancellation must suppress the pending next episode", 1, negotiations.size)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        instrumentation.uiAutomation.waitForIdle(750, 5_000)
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Cancel autoplay").assertDoesNotExist()
        assertTrue(main { owner.model.snapshot().playbackEnded })
        capture("episode-autoplay-cancelled", settledEndWindow = true)
        compose.onNodeWithText("Back to title").performClick()
        assertNull(main { owner.model.snapshot().playback })
        assertEquals(1, reports.count { it["event"]?.jsonPrimitive?.content == "Playing/Stopped" })
        val evidence = buildJsonObject {
            put("backgroundHeldMs", backgroundHeldMs)
            put("cancelledHeldMs", cancelledHeldMs)
            put("negotiationCount", negotiations.size)
            put("returnedCountdownSeconds", 5)
            put("explicitCancelSurvivedSecondForegroundReturn", true)
            put("reports", JsonArray(reports.toList()))
        }
        File(instrumentation.targetContext.getExternalFilesDir(null), "mobile-player/episode-autoplay-cancelled.json").writeText(evidence.toString())
    }

    @After fun close() {
        if (::layoutObserver.isInitialized) main { compose.activity.window.decorView.viewTreeObserver.removeOnGlobalLayoutListener(layoutObserver) }
        if (::owner.isInitialized) main {
            val position = if (::view.isInitialized) view.player?.currentPosition ?: 0 else 0
            owner.model.closePlayer(position); owner.close()
        }
        if (::client.isInitialized) client.close()
    }
}
