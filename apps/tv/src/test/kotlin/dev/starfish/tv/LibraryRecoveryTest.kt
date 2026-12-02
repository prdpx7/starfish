package dev.starfish.tv

import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import dev.starfish.core.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryRecoveryTest {
    private val app = ApplicationProvider.getApplicationContext<StarfishApplication>()
    private val server = MockWebServer()
    private var owner = ViewModelStore()
    private lateinit var store: MemorySession
    @Volatile private var mode = "online"
    private val posts = AtomicInteger()
    private val logoutRequests = AtomicInteger()
    private val lookupGate = CountDownLatch(1)
    private val searchGate = CountDownLatch(1)
    private val lookupRequests = CopyOnWriteArrayList<String>()
    private val searchRequests = AtomicInteger()
    private val catalogRequests = AtomicInteger()
    private val reportGate = CountDownLatch(1)
    private val reportRequests = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var holdReports = false
    @Volatile private var authenticatedViewer = "viewer"

    private class MemorySession(@Volatile var value: Session?) : SessionPersistence {
        override fun read() = value
        override fun save(session: Session) { value = session }
        override fun clear() { value = null }
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun items(name: String) = """{"Items":[{"Id":"movie","Name":"$name","Type":"Movie"}],"TotalRecordCount":1}"""

    @Before fun setup() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val rawPath = url.encodedPath
                val path = rawPath.removePrefix("/jellyfin")
                if (rawPath.startsWith("/connect/")) return json("""{"protocol":1,"userId":"viewer","userName":"Fixture","token":"${"p".repeat(43)}","jellyfinPath":"/jellyfin","seerrPath":"/seerr","seerrUserId":7,"seerrCookie":"connect.sid=${"p".repeat(43)}"}""")
                if (path == "/Users/Me") return json("""{"Id":"viewer"}""")
                if (path == "/Sessions/Logout" || path.endsWith("/auth/logout")) {
                    logoutRequests.incrementAndGet()
                    return MockResponse().setResponseCode(204)
                }
                if (path == "/Sessions/Playing" || path.startsWith("/Sessions/Playing/")) {
                    reportRequests += request
                    if (holdReports && !reportGate.await(5, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                    return MockResponse().setResponseCode(204)
                }
                if (path == "/Shows/series/Episodes") {
                    val id = url.queryParameter("StartItemId")!!
                    lookupRequests += id
                    if (id == "episode-1") lookupGate.await(5, TimeUnit.SECONDS)
                    return json("""{"Items":[],"TotalRecordCount":0}""")
                }
                if (path.endsWith("/PlaybackInfo")) return json(
                    """{"PlaySessionId":"fixture-play","MediaSources":[{"Id":"fixture-source","SupportsDirectPlay":true}]}"""
                )
                if (path == "/seerr/api/v1/search") {
                    catalogRequests.incrementAndGet()
                    searchGate.await(5, TimeUnit.SECONDS)
                    return json("""{"results":[],"page":1,"totalPages":1,"totalResults":0}""")
                }
                if (path.endsWith("/auth/me")) return json("""{"id":7,"jellyfinUserId":"viewer"}""")
                if (path.endsWith("/movie/42")) {
                    val existing = if (posts.get() == 0) "[]" else """[{"id":33,"status":2,"type":"movie","requestedBy":{"id":7}}]"""
                    return json("""{"id":42,"title":"Fixture","mediaInfo":{"tmdbId":42,"requests":$existing}}""")
                }
                if (path.endsWith("/request") && request.method == "POST") {
                    posts.incrementAndGet()
                    return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                }
                if (mode == "unavailable") return MockResponse().setResponseCode(503)
                if (mode == "expired") return MockResponse().setResponseCode(401)
                if (mode == "timeout") return json(items("Delayed")).setHeadersDelay(20, TimeUnit.SECONDS)
                if (mode == "partial" && (path.endsWith("/Resume") || url.queryParameter("Filters") != null))
                    return MockResponse().setResponseCode(500)
                if (path == "/Users/AuthenticateByName") return json("""{"AccessToken":"fixture-$authenticatedViewer","User":{"Id":"$authenticatedViewer","Name":"Fixture"}}""")
                if (path.endsWith("/auth/jellyfin")) return json("""{"id":7,"jellyfinUserId":"viewer"}""")
                    .addHeader("Set-Cookie", "connect.sid=fixture; Path=/; HttpOnly").setHeadersDelay(600, TimeUnit.MILLISECONDS)
                if (path == "/Items") {
                    val query = url.queryParameter("SearchTerm")
                    if (query == "held") {
                        searchRequests.incrementAndGet()
                        searchGate.await(5, TimeUnit.SECONDS)
                    }
                    return json(items(query ?: "Fixture movie")).apply {
                        if (query == "old" || mode == "delayed") setBodyDelay(250, TimeUnit.MILLISECONDS)
                    }
                }
                if (path.endsWith("/Resume")) return json(items("Resume fixture"))
                return MockResponse().setResponseCode(503)
            }
        }
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        store = MemorySession(Session(server.url("/").toString().trimEnd('/'), "fixture-viewer", "viewer", "Fixture", "device"))
    }

    private fun model(): LibraryModel = LibraryModel(app, store).also { owner.put("model", it) }
    private fun await(message: String, timeout: Long = 5_000, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout)
        while (System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail(message)
    }
    private fun ready(model: LibraryModel) = await("Library did not load: ${model.state.value.error}") {
        !model.state.value.loading && model.state.value.items.isNotEmpty() && model.state.value.cachedAt != null
    }

    @After fun teardown() {
        reportGate.countDown()
        lookupGate.countDown()
        searchGate.countDown()
        owner.clear()
        app.client.close()
        app.metadata.close()
        server.shutdown()
    }

    @Test fun privateUrlEnrollmentPersistsTheVerifiedSessionAndLogoutDoesNotRevokeSharedServices() {
        store.value = null
        val model = model()
        await("Signed-out boot did not finish") { !model.state.value.booting }
        val secret = "s".repeat(43)
        model.connectProxy(server.url("/connect/$secret").toString())
        ready(model)
        val session = store.value!!
        assertEquals(server.url("/").toString().trimEnd('/'), session.proxyOrigin)
        assertTrue(session.seerrConnected)
        assertFalse(StarfishJson.encodeToString(Session.serializer(), session).contains(secret))
        model.signOut()
        await("Proxy sign out did not finish") { !model.state.value.busy && model.state.value.session == null }
        assertNull(store.value)
        assertEquals(0, logoutRequests.get())
    }

    @Test fun coldOfflineFailureRetainsSignInAndCanRetryWithoutAnEmptyLibraryClaim() {
        mode = "unavailable"
        val model = model()
        await("Offline boot remained loading") { model.state.value.error != null && !model.state.value.loading }
        assertNotNull(model.state.value.session)
        assertTrue(model.state.value.items.isEmpty())
        assertFalse(model.state.value.cached)
        mode = "online"
        model.refresh(force = true)
        ready(model)
        assertNull(model.state.value.error)
    }

    @Test fun actualConnectionRefusalDoesNotClearTheStoredViewer() {
        server.shutdown()
        val model = model()
        await("Connection refusal remained loading") { model.state.value.error != null && !model.state.value.loading }
        assertNotNull(model.state.value.session)
        assertNotNull(store.value)
        assertFalse(model.state.value.busy)
    }

    @Test fun recreatedModelShowsSavedRowsAndOriginalTimestampWhenTheServerIsOffline() {
        val first = model()
        ready(first)
        await("Home was not persisted") { app.metadata.readableDatabase.rawQuery("SELECT COUNT(*) FROM metadata", null).use { it.moveToFirst(); it.getInt(0) > 0 } }
        val at = first.state.value.cachedAt
        owner.clear()
        owner = ViewModelStore()
        mode = "unavailable"
        val restored = model()
        await("Recreated model did not recover its saved library") { restored.state.value.error != null && !restored.state.value.loading }
        assertEquals("Fixture movie", restored.state.value.items.single().name)
        assertEquals(at, restored.state.value.cachedAt)
        assertTrue(restored.state.value.cached)
        assertNotNull(restored.state.value.session)
    }

    @Test fun partialRefreshKeepsResumeFavoritesAndTheirPreviousObservationTime() {
        val model = model()
        ready(model)
        val before = model.state.value
        mode = "partial"
        model.refresh(force = true)
        await("Partial failure was not explained") { model.state.value.error != null && !model.state.value.loading }
        assertEquals(before.resume, model.state.value.resume)
        assertEquals(before.favorites, model.state.value.favorites)
        assertEquals(before.cachedAt, model.state.value.cachedAt)
        assertTrue(model.state.value.cached)
    }

    @Test fun apiTimeoutKeepsSavedRowsAndEndsLoadingWithoutLoggingOut() {
        val model = model()
        ready(model)
        val at = model.state.value.cachedAt
        mode = "timeout"
        model.refresh(force = true)
        await("API timeout never ended loading", timeout = 19_000) { model.state.value.error != null && !model.state.value.loading }
        assertEquals("Fixture movie", model.state.value.items.single().name)
        assertEquals(at, model.state.value.cachedAt)
        assertTrue(model.state.value.cached)
        assertNotNull(store.value)
    }

    @Test fun expiredViewerSignsOutInsteadOfTreatingUnauthorizedDataAsOfflineCache() {
        val model = model()
        ready(model)
        mode = "expired"
        model.refresh(force = true)
        await("Expired session was not removed") { model.state.value.session == null && !model.state.value.busy }
        assertNull(store.value)
        assertTrue(model.state.value.items.isEmpty())
        assertTrue(model.state.value.error.orEmpty().contains("session expired"))
    }

    @Test fun retryingTheSameSearchKeepsLoadingUntilTheReplacementFinishes() {
        val model = model()
        ready(model)
        model.search("held")
        await("First search never started") { searchRequests.get() == 1 }
        model.search("held")
        await("Replacement search never started") { searchRequests.get() == 2 }
        assertTrue("Cancelled search cleared its replacement's loading state", model.state.value.searching)
        searchGate.countDown()
        await("Replacement search never completed") { !model.state.value.searching && model.state.value.search.isNotEmpty() }
        model.search("")
        assertFalse(model.state.value.searching)
        assertTrue(model.state.value.search.isEmpty())
    }

    @Test fun retryingTheSameCatalogSearchKeepsLoadingUntilTheReplacementFinishes() {
        store.value = store.value!!.copy(seerrUrl = store.value!!.server + "/seerr", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        val model = model()
        ready(model)
        model.discover("held", force = true)
        await("First catalog search never started") { catalogRequests.get() == 1 }
        model.discover("held", force = true)
        await("Replacement catalog search never started") { catalogRequests.get() == 2 }
        assertTrue("Cancelled catalog search cleared its replacement's loading state", model.state.value.searching)
        searchGate.countDown()
        await("Replacement catalog search never completed") { !model.state.value.searching }
        assertNull(model.state.value.catalogError)
    }

    @Test fun replacingPlaybackCancelsThePreviousEpisodesLookupAndStartsItsOwn() {
        val model = model()
        ready(model)
        val first = MediaItem("episode-1", "First", type = "Episode", seriesId = "series", season = 1, episode = 1)
        model.play(first)
        await("First lookup never started") { lookupRequests.contains(first.id) && !model.state.value.busy }
        val second = first.copy(id = "episode-2", name = "Second", episode = 2)
        model.play(second)
        await("Replacement lookup was blocked by the old episode") { lookupRequests.contains(second.id) }
        await("Replacement lookup did not finish") { model.state.value.nextEpisode?.loading == false }
        lookupGate.countDown()
        assertEquals(second.id, model.state.value.nextEpisode!!.currentId)
    }

    @Test fun cancelledSearchCannotOverwriteTheNewerQuery() {
        val model = model()
        ready(model)
        model.search("old")
        await("Old search never started") { server.requestCount >= 4 }
        model.search("new")
        await("New search never completed") { !model.state.value.searching && model.state.value.search.firstOrNull()?.name == "new" }
        Thread.sleep(300)
        assertEquals("new", model.state.value.query)
        assertEquals("new", model.state.value.search.single().name)
    }

    @Test fun logoutDuringAnInFlightRefreshCannotResurrectRowsOrClearTheNextOwnersState() {
        val model = model()
        ready(model)
        val before = server.requestCount
        mode = "delayed"
        model.refresh(force = true)
        await("Refresh never started") { server.requestCount > before }
        model.signOut()
        await("Sign out stayed busy") { model.state.value.session == null && !model.state.value.busy }
        Thread.sleep(350)
        assertNull(store.value)
        assertTrue(model.state.value.items.isEmpty())
        assertNull(model.state.value.playback)
    }

    @Test fun closingDuringOptionalSeerrLoginDoesNotPersistAPartialOrLateSession() {
        store.value = null
        val model = model()
        await("Signed-out boot never completed") { !model.state.value.booting }
        model.login(server.url("/").toString(), "Fixture", "fixture-password", server.url("/seerr").toString())
        await("Optional authentication never started") { server.requestCount >= 2 }
        owner.clear()
        Thread.sleep(750)
        assertNull(store.value)
        owner = ViewModelStore()
        val restored = model()
        await("Recreated sign-in remained booting") { !restored.state.value.booting }
        assertNull(restored.state.value.session)
        assertFalse(restored.state.value.busy)
        assertEquals(2, server.requestCount)
    }

    @Test fun cachePurgeFailureIsReportedWithoutCrashingOrStayingBusy() {
        val model = model()
        ready(model)
        app.metadata.writableDatabase.execSQL("DROP TABLE metadata")
        model.clearMetadataCache()
        await("Failed purge remained busy") { !model.state.value.busy && model.state.value.error != null }
        assertTrue(model.state.value.error.orEmpty().contains("could not be cleared"))
        assertNotNull(model.state.value.session)
    }

    @Test fun cachedJourneyProgressSurvivesARefreshFailure() {
        store.value = store.value!!.copy(seerrUrl = store.value!!.server + "/seerr", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        val initial = RequestStatus(33, 42, "movie", "Fixture", stage = "requested")
        val previous = initial.copy(stage = "downloading", percent = 55.0,
            transfer = TransferDetails("a".repeat(40), "downloading", 100, remainingBytes = 45))
        val lease = app.metadata.activate(store.value!!)
        app.metadata.write(lease, "request:33", StarfishJson.encodeToString(RequestStatus.serializer(), previous))
        val model = model()
        ready(model)
        model.selectRequest(initial)
        await("Journey failure was not reported") { model.state.value.error != null }
        assertEquals(55.0, model.state.value.request!!.percent!!, 0.0)
        assertEquals(100L, model.state.value.request!!.transfer!!.checkedAt)
        assertTrue(model.state.value.request!!.progressStale)
        assertNull(model.state.value.request!!.jellyfinItemId)
    }

    @Test fun slowPlaybackReportingCoalescesRealTransportEventsAndSendsTheExactFinalStop() {
        val model = model()
        ready(model)
        model.play(model.state.value.items.first())
        await("Playback negotiation did not finish") { model.state.value.playback != null && !model.state.value.busy }
        val p = model.state.value.playback!!
        holdReports = true
        model.report(p, 0, false, "Playing")
        await("Start report never reached HTTP") { reportRequests.size == 1 }
        repeat(2_000) { model.report(p, 10_000L + it, it % 2 == 0, "Playing/Progress") }
        model.closePlayer(1_234)
        assertEquals(1, reportRequests.size)
        holdReports = false
        reportGate.countDown()
        await("Final stop never reached HTTP") { reportRequests.size >= 2 }
        assertEquals(listOf("/Sessions/Playing", "/Sessions/Playing/Stopped"), reportRequests.map { it.requestUrl!!.encodedPath })
        val body = StarfishJson.parseToJsonElement(reportRequests.last().body.clone().readUtf8()).jsonObject
        assertEquals(12_340_000L, body["PositionTicks"]!!.jsonPrimitive.long)
        assertTrue(body["IsPaused"]!!.jsonPrimitive.boolean)
        assertEquals("fixture-source", body["MediaSourceId"]!!.jsonPrimitive.content)
        assertEquals("fixture-play", body["PlaySessionId"]!!.jsonPrimitive.content)
        assertTrue(reportRequests.all { it.getHeader("X-Emby-Token") == "fixture-viewer" })
        assertNull(model.state.value.playback)
        assertEquals(12_340_000L, model.state.value.resume.first().resumeTicks)
    }

    @Test fun logoutDiscardsQueuedPlaybackReportsAndOldCallbacksCannotUseTheNextViewersSession() {
        val model = model()
        ready(model)
        model.play(model.state.value.items.first())
        await("Playback negotiation did not finish") { model.state.value.playback != null && !model.state.value.busy }
        val old = model.state.value.playback!!
        holdReports = true
        model.report(old, 0, false, "Playing")
        await("Start report never reached HTTP") { reportRequests.size == 1 }
        model.report(old, 8_000, true, "Playing/Progress")
        model.closePlayer(8_000)
        model.signOut()
        await("Sign out did not finish") { !model.state.value.busy && model.state.value.session == null }
        holdReports = false
        reportGate.countDown()
        authenticatedViewer = "other"
        model.login(server.url("/").toString(), "Other", "fixture-password")
        await("Next viewer did not sign in") { model.state.value.session?.userId == "other" && !model.state.value.busy }
        model.report(old, 9_000, false, "Playing")
        model.report(old, 9_000, false, "Playing/Progress")
        model.play(old.item)
        await("New viewer playback did not negotiate") { model.state.value.playback != null && !model.state.value.busy }
        val current = model.state.value.playback!!
        model.report(current, 0, false, "Playing")
        await("New viewer report never reached HTTP") { reportRequests.size >= 2 }
        assertEquals(2, reportRequests.size)
        assertEquals(listOf("fixture-viewer", "fixture-other"), reportRequests.map { it.getHeader("X-Emby-Token") })
        assertTrue(reportRequests.all { it.requestUrl!!.encodedPath == "/Sessions/Playing" })
    }

    @Test fun transportDoesNotRepostAfterTheServerDropsARequestAcknowledgement() = runBlocking {
        val s = store.value!!.copy(seerrUrl = store.value!!.server + "/seerr", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
        assertFalse(app.transport.retryOnConnectionFailure)
        val receipt = app.seerr.request(s, CatalogTitle(42, "Fixture", "movie"), emptyList())
        assertEquals(33, receipt.id)
        assertEquals(1, posts.get())
    }
}
