@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/** Real TV PlayerScreen/common model, D-pad and Media3; services and persistence are fixture-owned RAM. */
class CommonPlayerIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val negotiations = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private val reports = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private val following = CopyOnWriteArrayList<String>()
    private val unexpectedErrors = CopyOnWriteArrayList<String>()
    private val observed = mutableSetOf<ExoPlayer>()
    private val released = mutableSetOf<ExoPlayer>()
    private var repeatDescriptor = false
    private val layoutObserver = android.view.ViewTreeObserver.OnGlobalLayoutListener { findPlayer(root)?.let(::observe) }
    private var client: HttpClient? = null
    private var owner: LibraryOwner? = null
    private var autoplay = false
    private var allowInitialRefusal = false
    private var port = 0
    private val root get() = compose.activity.window.decorView
    private val base get() = "http://127.0.0.1:$port/jellyfin"
    private val model get() = checkNotNull(owner).model
    private val first = MediaItem("tv-episode-one", "Season one finale", type = "Episode",
        seriesId = "tv-series", seriesName = "Remote continuation fixture", season = 1,
        episode = 9, runtimeTicks = 400_000_000L, userData = UserData(positionTicks = 370_000_000L))
    private val next = MediaItem("tv-episode-two", "Next chapter", type = "Episode",
        seriesId = "tv-series", seriesName = "Remote continuation fixture", season = 2,
        episode = 1, runtimeTicks = 400_000_000L,
        overview = "A new season begins with an unexpected transmission.")

    @Before fun setup() {
        port = InstrumentationRegistry.getArguments().getString("fixturePort")?.toIntOrNull()
            ?: error("Run scripts/tv-common-player-integration.sh with its local media fixture.")
        check(port in 1024..65535)
        // Observing actual native errors must survive a PlayerView being removed by the error panel.
        compose.runOnUiThread { root.viewTreeObserver.addOnGlobalLayoutListener(layoutObserver) }
    }

    @After fun cleanup() {
        compose.runOnUiThread {
            root.viewTreeObserver.removeOnGlobalLayoutListener(layoutObserver)
            owner?.close()
        }
        client?.close()
    }

    @Test fun dpadCompatibleRetryKeepsResumeAndSelectedSourceWithoutInventingAStart() {
        val movie = MediaItem("tv-retry", "TV retry fixture", userData = UserData(positionTicks = 80_000_000L),
            runtimeTicks = 400_000_000L)
        allowInitialRefusal = true
        val control = URL("http://127.0.0.1:$port/control/fail-retry-video").openConnection() as HttpURLConnection
        try {
            control.requestMethod = "POST"
            control.connectTimeout = 5_000
            control.readTimeout = 5_000
            control.setRequestProperty("X-Emby-Token", "fixture-viewer")
            assertEquals(204, control.responseCode)
        } finally { control.disconnect() }
        mount(movie)
        await { model.state.value.playback != null && visible("Try compatible stream") }
        compose.onNodeWithText("Retry").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Try compatible stream").assertIsFocused()
        capture("compatible-focused")
        // A refused first source did not actually start; never invent a Start/Stop pair for it.
        assertTrue(reports.none { it.second["PlaySessionId"]?.jsonPrimitive?.content == "tv-1" })
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await { negotiations.size == 2 && ready() }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await { onMain { player()?.isPlaying == false } }
        val position = onMain { checkNotNull(player()).currentPosition }
        assertTrue("Retry lost its nonzero resume: $position", position in 8_000..14_000)
        val retry = negotiations[1].second
        assertEquals(80_000_000L, retry["StartTimeTicks"]?.jsonPrimitive?.long)
        assertEquals("fixture-source", retry["MediaSourceId"]?.jsonPrimitive?.content)
        assertEquals(false, retry["EnableDirectPlay"]?.jsonPrimitive?.boolean)
        assertEquals(false, retry["EnableDirectStream"]?.jsonPrimitive?.boolean)
        assertEquals(true, retry["EnableTranscoding"]?.jsonPrimitive?.boolean)
        await { reports.any { it.first == "/Sessions/Playing" } }
        assertEquals("fixture-source", reports.first { it.first == "/Sessions/Playing" }
            .second["MediaSourceId"]?.jsonPrimitive?.content)
        assertPicture()
        capture("compatible-playing")
        exitWithRemote()
        await { reports.any { it.first == "/Sessions/Playing/Stopped" } }
        assertTrue(reports.all { it.second["PlaySessionId"]?.jsonPrimitive?.content == "tv-2" })
        evidence("compatible", buildJsonObject {
            put("initialResumeMs", 8_000); put("replacementPausedMs", position)
            put("retry", retry); put("unstartedSessionReported", false)
        })
    }

    @Test fun crossSeasonCompletionRequiresDpadConfirmationEvenWithAutoplayEnabled() {
        autoplay = true
        mount(first)
        await { ready() }
        capture("season-playing")
        assertUnclipped(first.playbackTitle)
        await { model.state.value.playbackEnded && model.state.value.nextEpisode?.continuation != null }
        val finished = model.state.value
        assertTrue("Fixture must actually restore opt-in autoplay into common state", finished.autoplay)
        assertEquals(false, finished.nextEpisode?.continuation?.canAutoplay)
        assertTrue(finished.items.single { it.id == first.id }.userData.played)
        assertTrue(finished.resume.none { it.id == first.id })
        compose.onNodeWithText("Next season · select Play to continue.").assertIsDisplayed()
        compose.onNodeWithText("Play next episode").assertIsFocused()
        capture("season-confirmation")
        assertUnclipped("Finished · ${first.playbackTitle}")
        compose.onNodeWithText(next.overview).assertIsDisplayed()
        compose.onNodeWithText("Back to title").assertIsDisplayed()
        val began = SystemClock.elapsedRealtime()
        SystemClock.sleep(6_000)
        compose.waitForIdle()
        assertEquals("Cross-season playback must not auto-negotiate", 1, negotiations.size)
        assertFalse(visible("Playing in", substring = true))
        val heldMs = SystemClock.elapsedRealtime() - began
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await { model.state.value.playback?.item?.id == next.id && ready() }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await { onMain { player()?.isPlaying == false } }
        val active = checkNotNull(model.state.value.playback)
        assertEquals("tv-2", active.playSessionId)
        assertEquals("next-source", active.sourceId)
        assertTrue(model.state.value.items.single { it.id == first.id }.userData.played)
        assertTrue(model.state.value.resume.none { it.id == first.id })
        assertEquals(0L, negotiations[1].second["StartTimeTicks"]?.jsonPrimitive?.long)
        assertTrue(onMain { checkNotNull(player()).currentPosition } < 5_000)
        await { reports.any { it.first == "/Sessions/Playing" && it.second["ItemId"]?.jsonPrimitive?.content == next.id } }
        val oldStops = reports.withIndex().filter { it.value.first == "/Sessions/Playing/Stopped" &&
            it.value.second["ItemId"]?.jsonPrimitive?.content == first.id }
        val newStarts = reports.withIndex().filter { it.value.first == "/Sessions/Playing" &&
            it.value.second["ItemId"]?.jsonPrimitive?.content == next.id }
        assertEquals(1, oldStops.size)
        assertEquals(1, newStarts.size)
        assertTrue(oldStops.single().index < newStarts.single().index)
        assertTrue(oldStops.single().value.second["PositionTicks"]!!.jsonPrimitive.long >= 395_000_000L)
        assertUnclipped(active.item.playbackTitle)
        assertPicture()
        capture("season-next")
        exitWithRemote()
        await { reports.any { it.first == "/Sessions/Playing/Stopped" && it.second["ItemId"]?.jsonPrimitive?.content == next.id } }
        evidence("cross-season", buildJsonObject {
            put("autoplayEnabled", finished.autoplay); put("canAutoplay", finished.nextEpisode?.continuation?.canAutoplay)
            put("confirmationHeldMs", heldMs)
            put("nextStartTicks", negotiations[1].second["StartTimeTicks"]!!)
            put("successorQueries", JsonArray(following.map(::JsonPrimitive)))
        })
    }

    @Test fun equalDescriptorsReopenAFreshNativePlayerWithoutRenderingTheIntermediateClose() {
        repeatDescriptor = true
        val movie = MediaItem("tv-identical", "TV playback lifetime fixture",
            userData = UserData(positionTicks = 80_000_000L), runtimeTicks = 400_000_000L)
        mount(movie)
        await { ready() && reports.any { it.first == "/Sessions/Playing" } }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        val originalPlayer = onMain { checkNotNull(player()).also { it.seekTo(8_000) } }
        await { onMain { originalPlayer.playbackState == Player.STATE_READY && !originalPlayer.isPlaying && originalPlayer.currentPosition == 8_000L } }
        val original = checkNotNull(model.snapshot().playback)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { model.closePlayer(8_000); model.play(movie) }
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (SystemClock.elapsedRealtime() < deadline &&
                (model.snapshot().playback == null || model.snapshot().busy)) SystemClock.sleep(20)
            val replacement = checkNotNull(model.snapshot().playback)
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
        capture("identity-replacement")
        assertNotSame("Compose retained the disposed lifetime because its descriptor values matched",
            originalPlayer, onMain { player() })
        await { ready() && reports.count { it.first == "/Sessions/Playing" } == 2 && onMain { originalPlayer in released } }
        val replacementPlayer = onMain { checkNotNull(player()) }
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        await { onMain { !replacementPlayer.isPlaying && replacementPlayer.playbackState == Player.STATE_READY } }
        assertPicture()
        capture("identity-replacement")
        val events = reports.map { it.first }
        assertTrue(events.indexOf("/Sessions/Playing/Stopped") < events.lastIndexOf("/Sessions/Playing"))
        assertEquals(2, negotiations.size)
        assertTrue(negotiations.all { it.second["StartTimeTicks"]!!.jsonPrimitive.long == 80_000_000L })
        exitWithRemote()
        await { reports.count { it.first == "/Sessions/Playing/Stopped" } == 2 && onMain { replacementPlayer in released } }
        evidence("identity", buildJsonObject {
            put("matchingDescriptorFields", true); put("freshPlayer", true); put("oldPlayerReleased", true)
            put("replacementReleased", true); put("startCount", 2); put("stopCount", 2)
            put("intermediateCloseFrameAdvanced", false)
        })
    }

    private fun mount(item: MediaItem) {
        val connection = Session(base, "fixture-viewer", "viewer", "Fixture", "fixture-device")
        val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/jellyfin")
            val body = when {
                path.endsWith("/PlaybackInfo") -> {
                    val id = path.substringAfter("/Items/").substringBefore('/')
                    val payload = Json.parseToJsonElement((request.body as io.ktor.http.content.TextContent).text).jsonObject
                    negotiations += id to payload
                    val source = if (id == next.id) "next-source" else "fixture-source"
                    val route = if (id == "tv-retry" && negotiations.size == 1) "retry-video.mp4" else "video.mp4"
                    val media = """{"Id":"$source","SupportsDirectPlay":false,"SupportsDirectStream":false,"SupportsTranscoding":true,"TranscodingUrl":"$base/$route","TranscodingContainer":"mp4"}"""
                    val sources = if (id == "tv-retry" && negotiations.size == 2)
                        """{"Id":"wrong-source","SupportsTranscoding":true,"TranscodingUrl":"$base/forbidden.mp4"},$media""" else media
                    val sessionId = if (repeatDescriptor) "tv-reused" else "tv-${negotiations.size}"
                    """{"PlaySessionId":"$sessionId","MediaSources":[$sources]}"""
                }
                path.startsWith("/Sessions/") -> {
                    reports += path to Json.parseToJsonElement((request.body as io.ktor.http.content.TextContent).text).jsonObject
                    "{}"
                }
                path.endsWith("/Episodes") -> {
                    assertEquals("2", request.url.parameters["Limit"])
                    val current = checkNotNull(request.url.parameters["StartItemId"])
                    following += current
                    if (current == first.id) """{"Items":[{"Id":"${first.id}","Name":"${first.name}","Type":"Episode","SeriesId":"tv-series","SeriesName":"${first.seriesName}","ParentIndexNumber":1,"IndexNumber":9},{"Id":"${next.id}","Name":"${next.name}","Type":"Episode","SeriesId":"tv-series","SeriesName":"${first.seriesName}","ParentIndexNumber":2,"IndexNumber":1,"Overview":"${next.overview}","RunTimeTicks":400000000}],"TotalRecordCount":2}"""
                    else """{"Items":[],"TotalRecordCount":0}"""
                }
                path.endsWith("/Items/Resume") || path.endsWith("/Items") ->
                    StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(item), 1))
                else -> error("Unexpected fixture metadata route: $path")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        client = HttpClient(engine) { starfishDefaults() }
        val app = compose.activity.application as StarfishApplication
        val runtime = ClientRuntime(checkNotNull(client), object : MetadataStorage {
            override fun activate(session: Session) = CacheLease("tv-fixture", "lease")
            override fun invalidate(lease: CacheLease) = Unit
            override fun read(lease: CacheLease, name: String): CachedMetadata? = null
            override fun write(lease: CacheLease, name: String, json: String) = Unit
            override fun purge(lease: CacheLease) = true
        }, object : SessionPersistence {
            override fun read() = connection
            override fun save(session: Session) = error("Fixture cannot persist credentials")
            override fun clear() = error("Fixture cannot remove saved viewers")
        }, object : ClientSettings {
            override fun deviceId() = "fixture-device"
            override fun autoplay(session: Session) = autoplay
            override fun setAutoplay(session: Session, enabled: Boolean) { autoplay = enabled }
        }, object : ClientClock {
            override fun epochMillis() = System.currentTimeMillis()
            override fun elapsedMillis() = SystemClock.elapsedRealtime()
        }, app.profile, "Android TV fixture")
        compose.runOnUiThread { owner = LibraryOwner(runtime) }
        compose.setContent {
            val state by model.state.collectAsStateWithLifecycle()
            StarfishTheme { if (state.playback != null) PlayerScreen(state, model) else androidx.tv.material3.Text("Fixture title returned") }
        }
        await { model.state.value.session != null && !model.state.value.loading }
        compose.runOnUiThread { model.play(item) }
    }

    private fun observe(player: ExoPlayer) {
        if (!observed.add(player)) return
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onPlayerReleased(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime) { released += player }
        })
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val expected = allowInitialRefusal && negotiations.size == 1 &&
                    player.currentMediaItem?.localConfiguration?.uri?.path == "/jellyfin/retry-video.mp4" &&
                    generateSequence(error as Throwable?) { it.cause }.any {
                        it is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException && it.responseCode == 403
                    }
                if (!expected) unexpectedErrors += "${error.errorCodeName}: ${error.message}"
            }
        })
    }

    private fun player() = findPlayer(root)
    private fun findPlayer(view: View): ExoPlayer? {
        if (view is PlayerView) return view.player as? ExoPlayer
        if (view is ViewGroup) for (index in 0 until view.childCount) findPlayer(view.getChildAt(index))?.let { return it }
        return null
    }
    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun ready() = onMain { player()?.let { observe(it); it.isPlaying && it.videoSize.width > 0 } == true }
    private fun visible(text: String, substring: Boolean = false) = runCatching {
        compose.onNodeWithText(text, substring = substring).assertIsDisplayed(); true
    }.getOrDefault(false)
    private fun await(timeout: Long = 20_000, predicate: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            check(unexpectedErrors.isEmpty()) { unexpectedErrors.joinToString() }
            compose.mainClock.advanceTimeBy(100)
            if (predicate()) { compose.waitForIdle(); return }
            SystemClock.sleep(50)
        }
        compose.onRoot().printToLog("StarfishTvCommonFixture")
        error("Timed out waiting for the TV/common player fixture")
    }
    private fun key(code: Int) { instrumentation.sendKeyDownUpSync(code); compose.mainClock.advanceTimeBy(100); compose.waitForIdle() }
    private fun assertUnclipped(text: String) {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(text).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Missing actual text layout", layouts.isNotEmpty())
        assertFalse("TV hides episode identity: $text", layouts.any { it.hasVisualOverflow })
    }
    private fun exitWithRemote() {
        key(KeyEvent.KEYCODE_MEDIA_PAUSE)
        // The exit action is in the header, above the timeline, not among track controls.
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("Back to title").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await { model.state.value.playback == null }
        check(unexpectedErrors.isEmpty()) { unexpectedErrors.joinToString() }
    }
    private fun assertPicture() {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        try {
            val colors = mutableSetOf<Int>()
            var bright = 0
            for (x in bitmap.width / 3 until bitmap.width * 2 / 3 step 12)
                for (y in bitmap.height * 2 / 5 until bitmap.height * 3 / 5 step 12) {
                    val pixel = bitmap.getPixel(x, y)
                    colors += pixel
                    if (maxOf(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel)) > 40) bright++
                }
            assertTrue("The native video surface is black", bright > 50 && colors.size > 30)
        } finally { bitmap.recycle() }
    }
    private fun capture(name: String) {
        instrumentation.uiAutomation.waitForIdle(500, 5_000)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        try { File(output(), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
    }
    private fun evidence(name: String, facts: JsonObject) {
        val value = buildJsonObject {
            put("facts", facts)
            put("negotiatedItems", JsonArray(negotiations.map { JsonPrimitive(it.first) }))
            put("reports", JsonArray(reports.map { (path, payload) -> buildJsonObject { put("path", path); put("payload", payload) } }))
            put("unexpectedErrors", JsonArray(unexpectedErrors.map(::JsonPrimitive)))
        }
        File(output(), "$name.json").writeText(value.toString())
    }
    private fun output() = File(checkNotNull(compose.activity.getExternalFilesDir(null)), "tv-common-player").apply { mkdirs() }
}
