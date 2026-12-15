package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryModelTest {
    private val session = Session("https://fixture.invalid", "fixture-token", "viewer", "Fixture", "device")
    private val owners = mutableListOf<LibraryOwner>()
    private val clients = mutableListOf<HttpClient>()

    @BeforeTest fun mainDispatcher() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun cleanup() {
        owners.forEach { it.close() }
        clients.forEach { it.close() }
        Dispatchers.resetMain()
    }

    private class Sessions(var value: Session?) : SessionPersistence {
        var failRead = false
        var failClear = false
        var writes = 0
        var clears = 0
        var ignoreClear = false
        var onClear: (() -> Unit)? = null
        override fun read(): Session? { check(!failRead || value == null); return value }
        override fun save(session: Session) { writes++; value = session }
        override fun clear() { clears++; onClear?.invoke(); check(!failClear); if (!ignoreClear) value = null }
    }
    private class Settings : ClientSettings {
        var value = false
        var failWrite = false
        var failDeviceId = false
        override fun deviceId(): String { check(!failDeviceId); return "fixture-device" }
        override fun autoplay(session: Session) = value
        override fun setAutoplay(session: Session, enabled: Boolean) { check(!failWrite); value = enabled }
    }
    private class Cache : MetadataStorage {
        private var active: CacheLease? = null
        override fun activate(session: Session) = CacheLease(session.server + session.userId, "lease").also { active = it }
        override fun invalidate(lease: CacheLease) { if (active == lease) active = null }
        override fun read(lease: CacheLease, name: String): CachedMetadata? = null
        override fun write(lease: CacheLease, name: String, json: String) {}
        override fun purge(lease: CacheLease): Boolean { invalidate(lease); return true }
    }
    private fun owner(
        store: Sessions = Sessions(session),
        settings: Settings = Settings(),
        requests: Channel<HttpRequestData> = Channel(64),
        profile: () -> JsonObject = { buildJsonObject {} },
        block: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { request ->
            requests.trySend(request)
            val json = when {
                request.url.encodedPath.endsWith("/AuthenticateByName") -> """{"AccessToken":"fixture-token","User":{"Id":"viewer","Name":"Fixture"}}"""
                request.url.encodedPath.contains("/FavoriteItems/") -> """{"IsFavorite":true}"""
                request.url.encodedPath.endsWith("/Logout") -> "{}"
                else -> """{"Items":[{"Id":"movie","Name":"Fixture film","Type":"Movie"}],"TotalRecordCount":1}"""
            }
            respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ): LibraryOwner {
        val client = HttpClient(MockEngine(block)) { starfishDefaults() }.also { clients += it }
        return LibraryOwner(ClientRuntime(client, Cache(), store, settings, object : ClientClock {
            override fun epochMillis() = 1_800_000_000_000L
            override fun elapsedMillis() = 1_000L
        }, profile, "Fixture iOS")).also { owners += it }
    }
    private suspend fun await(model: LibraryModel, predicate: (LibraryState) -> Boolean) =
        withContext(Dispatchers.Default) { withTimeout(5_000) { model.state.first(predicate) } }

    @Test fun rejectedPlaybackDoesNotExposeRawHttpBodyOrUrl() = runTest {
        val owner = owner { request ->
            if (request.url.encodedPath.endsWith("/PlaybackInfo"))
                respond("""{"errors":{"secret":"private-response-marker"}}""", HttpStatusCode.BadRequest,
                    headersOf(HttpHeaders.ContentType, "application/json"))
            else respond("""{"Items":[]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val model = owner.model
        await(model) { !it.booting && it.session != null }
        model.play(MediaItem("private-item-id", "Movie"))
        val failed = await(model) { !it.busy && it.error != null }
        assertEquals("The server couldn’t do this and answered with error 400. Try again.", failed.error)
        assertFalse(failed.error!!.contains("private-"))
        assertNull(failed.playback)
    }

    private val episode = MediaItem("episode-one", "First", type = "Episode", seriesId = "series", season = 1, episode = 1)
    private val successor = episode.copy(id = "episode-two", name = "Second", episode = 2)
    private val playbackJson = """{"MediaSources":[{"Id":"selected","SupportsDirectPlay":true}],"PlaySessionId":"fixture-playback"}"""

    private fun episodeModel(
        current: MediaItem = episode,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): LibraryModel = owner(block = { request ->
        val path = request.url.encodedPath
        if (path.endsWith("/PlaybackInfo") || path.endsWith("/Episodes") || path.startsWith("/Sessions/"))
            handler(request)
        else respond(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(current), 1)),
            headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }).model

    private suspend fun <T> receive(channel: Channel<T>): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { channel.receive() } }

    @Test fun capabilityQueryIsDeferredUntilPlaybackNegotiation() = runTest {
        var queries = 0
        val model = owner(profile = { queries++; buildJsonObject {} }, block = { request ->
            respond(if (request.url.encodedPath.endsWith("/PlaybackInfo")) playbackJson
                else """{"Items":[{"Id":"movie","Name":"Fixture"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        val ready = await(model) { !it.loading && it.items.isNotEmpty() }
        assertEquals(0, queries)
        model.play(ready.items.single())
        await(model) { it.playback != null }
        assertEquals(1, queries)
    }

    @Test fun failedDetailRefreshRetainsTheSummaryAndRetryLoadsRealChapters() = runTest {
        var reads = 0
        val summary = MediaItem("movie", "Fixture film")
        val detail = summary.copy(overview = "Full details", chapters = listOf(Chapter(200_000_000, "Arrival")))
        val model = owner(block = { request ->
            if (request.url.encodedPath == "/Items/movie") {
                assertEquals("Overview,Chapters,MediaStreams,Genres,People,Taglines", request.url.parameters["Fields"])
                if (++reads == 1) respond("{}", HttpStatusCode.ServiceUnavailable)
                else respond(StarfishJson.encodeToString(MediaItem.serializer(), detail), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else respond(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(summary), 1)), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { !it.loading && it.items.isNotEmpty() }
        model.select(summary)
        val failed = await(model) { !it.detailLoading && it.detailError != null }
        assertEquals(summary, failed.selected)
        assertNull(failed.error)
        model.select(summary)
        val refreshed = await(model) { !it.detailLoading && it.selected?.chapters?.isNotEmpty() == true }
        assertNull(refreshed.detailError)
        assertEquals(detail, refreshed.selected)
        assertEquals(2, reads)
    }

    @Test fun leavingDetailsRejectsAnUncooperativeLateResponse() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val summary = MediaItem("movie", "Fixture film")
        val model = owner(block = { request ->
            if (request.url.encodedPath == "/Items/movie") withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
                finished.complete(Unit)
                respond(StarfishJson.encodeToString(MediaItem.serializer(), summary.copy(name = "Late title")), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else respond(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(summary), 1)), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { !it.loading && it.items.isNotEmpty() }
        try {
            model.select(summary)
            withContext(Dispatchers.Default) { withTimeout(5_000) { started.await() } }
            model.select(null)
            release.complete(Unit)
            withContext(Dispatchers.Default) { withTimeout(5_000) { finished.await() }; delay(50) }
            assertNull(model.snapshot().selected)
            assertFalse(model.snapshot().detailLoading)
        } finally { release.complete(Unit) }
    }

    @Test fun slowDetailRefreshCannotRewindNewerPlaybackProgress() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val summary = MediaItem("movie", "Fixture film")
        val model = owner(block = { request ->
            when {
                request.url.encodedPath == "/Items/movie" -> {
                    started.complete(Unit)
                    release.await()
                    respond(StarfishJson.encodeToString(MediaItem.serializer(), summary.copy(overview = "Fresh metadata")), headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
                request.url.encodedPath.endsWith("/PlaybackInfo") -> respond(playbackJson, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                else -> respond(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(summary), 1)), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }).model
        await(model) { !it.loading && it.items.isNotEmpty() }
        try {
            model.select(summary)
            withContext(Dispatchers.Default) { withTimeout(5_000) { started.await() } }
            model.play(summary)
            await(model) { it.playback != null }
            model.closePlayer(8_000)
            release.complete(Unit)
            val refreshed = await(model) { !it.detailLoading }
            assertEquals("Fresh metadata", refreshed.selected?.overview)
            assertEquals(80_000_000L, refreshed.selected?.resumeTicks)
        } finally { release.complete(Unit) }
    }

    @Test fun optionalChaptersAreBoundedOrderedAndCannotBeReadForADisposedPlayback() = runTest {
        val summary = MediaItem("movie", "Fixture film")
        var metadataReads = 0
        val detail = summary.copy(chapters = listOf(Chapter(20, "Second"), Chapter(-1, "Invalid"), Chapter(0, "First"), Chapter(20, "Duplicate")))
        val model = owner(block = { request ->
            val body = when {
                request.url.encodedPath.endsWith("/PlaybackInfo") -> playbackJson
                request.url.encodedPath == "/Items/movie" -> { metadataReads++; StarfishJson.encodeToString(MediaItem.serializer(), detail) }
                else -> StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(summary), 1))
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { !it.loading && it.items.isNotEmpty() }
        model.play(summary)
        val playback = await(model) { it.playback != null }.playback!!
        assertEquals(listOf(Chapter(0, "First"), Chapter(20, "Second")), model.playbackChapters(playback))
        model.closePlayer(0)
        assertTrue(model.playbackChapters(playback).isEmpty())
        assertEquals(1, metadataReads)
    }

    @Test fun commonModelRestoresAndLoadsTheSameAuthorizedLibraryWithoutAndroid() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val model = owner(requests = requests).model
        val state = await(model) { it.items.isNotEmpty() && !it.loading }
        assertEquals("movie", state.items.single().id)
        assertEquals("viewer", state.session?.userId)
        repeat(3) {
            val request = requests.receive()
            assertEquals("fixture-token", tokenOf(request.headers["Authorization"]))
            assertEquals("viewer", request.url.parameters["UserId"])
        }
    }

    @Test fun aSignedInStartIsLoadingUntilTheLibraryAnswersNeverEmpty() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val model = owner(block = { request ->
            gate.await()
            respond("""{"Items":[{"Id":"movie","Name":"Fixture film","Type":"Movie"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        // Every state between start and the first answer is booting or loading: none can read as an empty library.
        val started = await(model) { !it.booting && it.session != null }
        assertTrue(started.loading, "A restored session must show loading, not an empty library, before Jellyfin answers")
        gate.complete(Unit)
        val loaded = await(model) { !it.loading }
        assertEquals("movie", loaded.items.single().id)
    }

    @Test fun secureStorageFailureIsRetryableAndCannotReplaceSavedCredentials() = runTest {
        val store = Sessions(session).apply { failRead = true }
        val owner = owner(store)
        val model = owner.model
        val failed = await(model) { it.startupFailed }
        assertFalse(failed.booting)
        assertNull(failed.session)
        model.login(session.server, "another-viewer", "not-persisted")
        assertEquals(0, store.writes)
        store.failRead = false
        model.retrySavedConnection()
        val restored = await(model) { it.items.isNotEmpty() && !it.loading }
        assertEquals(session, restored.session)
        assertFalse(restored.startupFailed)
        assertEquals(0, store.writes)
    }

    @Test fun bareServerNameShowsAnAddressErrorWithoutSendingCredentialsOrSavingAConnection() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val store = Sessions(null)
        val model = owner(store, requests = requests).model
        await(model) { !it.booting }
        model.login("jellyfin.local", "Fixture", "transient-password")
        val finished = await(model) { !it.busy && (it.error != null || it.session != null) }
        assertNull(finished.session)
        assertEquals("Include http:// or https:// in the server address.", finished.error)
        assertEquals(0, store.writes)
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test fun platformIdentityAndPerDeviceSessionAreUsedAtSharedSignIn() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val store = Sessions(null)
        val model = owner(store, requests = requests).model
        await(model) { !it.booting }
        model.login(session.server, "Fixture", "transient-password")
        await(model) { it.session != null && !it.loading && it.items.isNotEmpty() }
        val login = requests.receive()
        assertEquals("/Users/AuthenticateByName", login.url.encodedPath)
        assertTrue(login.headers["Authorization"].orEmpty().contains("Device=\"Fixture iOS\""))
        assertEquals("fixture-device", store.value?.deviceId)
        assertFalse(SessionCodec.encode(store.value!!).contains("transient-password"))
    }

    @Test fun favoriteMutationNeverRequestsOrDownloadsMedia() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val model = owner(requests = requests).model
        val loaded = await(model) { it.items.isNotEmpty() && !it.loading }
        repeat(3) { requests.receive() }
        model.toggleFavorite(loaded.items.single())
        val state = await(model) { it.favorites.firstOrNull()?.userData?.favorite == true && !it.busy }
        assertTrue(state.items.single().userData.favorite)
        val write = requests.receive()
        assertEquals(HttpMethod.Post, write.method)
        assertEquals("/Users/viewer/FavoriteItems/movie", write.url.encodedPath)
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test fun failedPreferenceWriteRollsBackRatherThanClaimingPersistence() = runTest {
        val settings = Settings().apply { failWrite = true }
        val model = owner(settings = settings).model
        await(model) { !it.booting && !it.loading && it.items.isNotEmpty() }
        model.setAutoplay(true)
        val failed = await(model) { it.error?.contains("couldn’t save autoplay") == true }
        assertFalse(failed.autoplay)
        assertFalse(settings.value)
    }

    @Test fun swiftObservationCanBeCancelledAndOwnerClearCancelsAnInFlightFetch() = runTest {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val owner = owner(block = {
            entered.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        })
        val model = owner.model
        val states = Channel<LibraryState>(64)
        val observation = model.observeState { states.trySend(it) }
        withContext(Dispatchers.Default) { withTimeout(5_000) { entered.await() } }
        observation.cancel()
        owner.close()
        withContext(Dispatchers.Default) { withTimeout(5_000) { cancelled.await() } }
        assertTrue(states.tryReceive().isSuccess)
    }

    @Test fun failedSecureLogoutClosesViewingButDoesNotClaimCredentialsWereDeleted() = runTest {
        val store = Sessions(session).apply { failClear = true }
        val model = owner(store).model
        await(model) { it.items.isNotEmpty() && !it.loading }
        model.signOut()
        val failed = await(model) { it.startupFailed && !it.busy }
        assertNull(failed.session)
        assertTrue(failed.items.isEmpty())
        assertTrue(failed.connectionRemovalPending)
        assertTrue(failed.error.orEmpty().contains("saved sign-in may still be on this device"))
        assertEquals(session, store.value)
        model.restoreSession() // A read-only retry must not undo explicit sign-out intent.
        assertNull(model.snapshot().session)
        store.failClear = false
        model.retrySavedConnection()
        val removed = await(model) { !it.startupFailed && !it.busy }
        assertNull(removed.session)
        assertNull(store.value)
        assertEquals(2, store.clears)
    }

    @Test fun healthySessionsCannotBeRemovedThroughStartupRecovery() = runTest {
        val store = Sessions(session)
        val model = owner(store).model
        await(model) { it.items.isNotEmpty() && !it.loading }
        model.requestConnectionReset()
        model.confirmConnectionReset()
        assertFalse(model.snapshot().confirmConnectionReset)
        assertEquals(0, store.clears)
        assertEquals(session, model.snapshot().session)
    }

    @Test fun cancellingRecoveryPreservesCredentialsAndDoesNotCallAnyService() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val store = Sessions(session).apply { failRead = true }
        val model = owner(store, requests = requests).model
        await(model) { it.startupFailed }
        model.confirmConnectionReset() // No destructive action before confirmation is requested.
        assertEquals(0, store.clears)
        model.requestConnectionReset()
        assertTrue(model.snapshot().confirmConnectionReset)
        model.cancelConnectionReset()
        model.confirmConnectionReset()
        assertFalse(model.snapshot().confirmConnectionReset)
        assertEquals(0, store.clears)
        assertEquals(session, store.value)
        assertTrue(model.snapshot().startupFailed)
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test fun confirmedRecoveryRemovesOnlyTheLocalConnectionAndAllowsFreshSignIn() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val store = Sessions(session).apply { failRead = true }
        val settings = Settings().apply { value = true }
        val model = owner(store, settings, requests).model
        await(model) { it.startupFailed }
        model.requestConnectionReset()
        model.confirmConnectionReset()
        val cleared = await(model) { !it.startupFailed && !it.busy }
        assertNull(cleared.session)
        assertFalse(cleared.confirmConnectionReset)
        assertFalse(cleared.connectionRemovalPending)
        assertTrue(cleared.connectionMessage.orEmpty().contains("removed from this device"))
        assertEquals(1, store.clears)
        assertNull(store.value)
        assertTrue(settings.value) // Local preferences/device identity are not an app-data reset.
        assertTrue(requests.tryReceive().isFailure) // No logout, request or media mutations.
        model.login(session.server, "Fixture", "transient-password")
        await(model) { it.items.isNotEmpty() && !it.loading }
        assertEquals("/Users/AuthenticateByName", requests.receive().url.encodedPath)
        assertEquals("fixture-device", store.value?.deviceId)
        assertEquals(1, store.writes)
    }

    @Test fun failedConfirmedRemovalRetainsIntentAndNeverReopensTheOldViewer() = runTest {
        val requests = Channel<HttpRequestData>(64)
        val store = Sessions(session).apply { failRead = true; failClear = true }
        val model = owner(store, requests = requests).model
        await(model) { it.startupFailed }
        model.requestConnectionReset()
        model.confirmConnectionReset()
        val failed = await(model) { it.connectionRemovalPending && !it.busy }
        assertFalse(failed.confirmConnectionReset)
        assertEquals(session, store.value)
        assertEquals(1, store.clears)
        assertTrue(failed.error.orEmpty().contains("couldn’t confirm that it removed the connection"))
        store.failRead = false // Credentials becoming readable is not consent to restore them.
        model.restoreSession()
        model.login(session.server, "other", "unused")
        assertNull(model.snapshot().session)
        assertEquals(0, store.writes)
        store.failClear = false
        model.retrySavedConnection()
        await(model) { !it.startupFailed && !it.busy }
        assertEquals(2, store.clears)
        assertNull(store.value)
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test fun storageThatClaimsDeletionButStillReturnsCredentialsCannotUnlockSignIn() = runTest {
        val store = Sessions(session).apply { failRead = true; ignoreClear = true; onClear = { failRead = false } }
        val model = owner(store).model
        await(model) { it.startupFailed }
        model.requestConnectionReset()
        model.confirmConnectionReset()
        val failed = await(model) { it.connectionRemovalPending && !it.busy }
        assertTrue(failed.startupFailed)
        assertNull(failed.session)
        assertEquals(session, store.value)
        assertNull(failed.connectionMessage)
    }

    @Test fun busyRemovalRejectsDuplicateRemovalRestoreAndSignIn() = runTest {
        val store = Sessions(session).apply { failRead = true }
        val model = owner(store).model
        await(model) { it.startupFailed }
        store.onClear = {
            assertTrue(model.snapshot().busy)
            model.requestConnectionReset()
            model.confirmConnectionReset()
            model.retrySavedConnection()
            model.restoreSession()
            model.login(session.server, "other", "unused")
        }
        model.requestConnectionReset()
        model.confirmConnectionReset()
        await(model) { !it.startupFailed && !it.busy }
        assertEquals(1, store.clears)
        assertEquals(0, store.writes)
    }

    @Test fun unavailableDeviceIdentityCannotBeBypassedByRemovingCredentials() = runTest {
        val store = Sessions(session)
        val settings = Settings().apply { failDeviceId = true }
        val model = owner(store, settings).model
        await(model) { it.startupFailed }
        model.requestConnectionReset()
        model.confirmConnectionReset()
        await(model) { it.connectionRemovalPending && !it.busy }
        assertEquals(0, store.clears)
        assertEquals(session, store.value)
        settings.failDeviceId = false
        model.retrySavedConnection()
        await(model) { !it.startupFailed && !it.busy }
        assertEquals(1, store.clears)
        assertNull(store.value)
    }

    @Test fun compatibleRetryKeepsSourceAndLatestPositionInTheCommonNegotiation() = runTest {
        val negotiations = Channel<HttpRequestData>(4)
        val model = owner(block = { request ->
            val json = when {
                request.url.encodedPath.endsWith("/PlaybackInfo") -> {
                    negotiations.trySend(request)
                    """{"MediaSources":[{"Id":"other","SupportsDirectPlay":true},{"Id":"selected","SupportsDirectPlay":true,"TranscodingUrl":"/compatible.m3u8"}],"PlaySessionId":"fixture-playback"}"""
                }
                request.url.encodedPath.startsWith("/Sessions/") -> "{}"
                else -> """{"Items":[{"Id":"movie","Name":"Fixture film","Type":"Movie"}],"TotalRecordCount":1}"""
            }
            respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        val loaded = await(model) { !it.loading && it.items.isNotEmpty() }
        model.play(loaded.items.single(), sourceId = "selected")
        val first = await(model) { it.playback != null && !it.busy }.playback!!
        negotiations.receive()
        model.retryPlayback(12_345, compatible = true)
        val retried = await(model) { it.playback != null && it.playback !== first && !it.busy }
        assertEquals("selected", retried.playback?.sourceId)
        assertEquals(123_450_000L, retried.playback?.item?.resumeTicks)
        assertEquals("Compatible stream", retried.playback?.method)
        val request = negotiations.receive()
        val body = (request.body as io.ktor.http.content.TextContent).text
        assertTrue(body.contains("\"StartTimeTicks\":123450000"))
        assertTrue(body.contains("\"MediaSourceId\":\"selected\""))
        assertTrue(body.contains("\"EnableDirectPlay\":false"))
        assertEquals(123_450_000L, retried.resume.single().resumeTicks)
    }

    @Test fun missingGapAndUnavailableSuccessorsNeverBecomeAutomaticOrManualPlaybackCandidates() = runTest {
        val pages = listOf(
            emptyList(), listOf(episode), listOf(successor), listOf(episode, episode),
            listOf(episode, successor.copy(episode = 3)),
            listOf(episode, successor.copy(seriesId = "another-series")),
            listOf(episode, successor.copy(location = "Virtual")),
            listOf(episode, successor.copy(location = "Offline")),
            listOf(episode, successor.copy(episode = null)),
        )
        for (items in pages) {
            val negotiations = Channel<HttpRequestData>(4)
            val model = episodeModel { request ->
                val json = if (request.url.encodedPath.endsWith("/PlaybackInfo")) {
                    negotiations.trySend(request)
                    playbackJson
                } else StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(items, items.size))
                respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
            await(model) { !it.loading && it.items.isNotEmpty() }
            model.setAutoplay(true)
            model.play(episode)
            val ready = await(model) { !it.busy && it.nextEpisode?.loading == false }
            receive(negotiations)
            assertTrue(ready.autoplay)
            assertNull(ready.nextEpisode?.error)
            assertNull(ready.nextEpisode?.continuation, "Unsafe candidate page: $items")
            model.finishPlayback(ready.playback!!, 40_000)
            model.playNextEpisode()
            assertSame(ready.playback, model.snapshot().playback)
            assertTrue(model.snapshot().playbackEnded)
            assertTrue(model.snapshot().items.single().userData.played)
            assertTrue(model.snapshot().resume.isEmpty())
            assertTrue(negotiations.tryReceive().isFailure)
        }
    }

    @Test fun failedSuccessorLookupCanRetryAfterCompletionWithoutLosingTheFinishedEpisode() = runTest {
        val replies = Channel<String?>(4)
        val lookups = Channel<HttpRequestData>(4)
        val negotiations = Channel<HttpRequestData>(4)
        replies.send(null)
        val model = episodeModel { request ->
            if (request.url.encodedPath.endsWith("/Episodes")) {
                lookups.send(request)
                val reply = replies.receive()
                respond(reply ?: "{}", if (reply == null) HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                negotiations.trySend(request)
                respond(playbackJson, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        await(model) { !it.loading && it.items.isNotEmpty() }
        model.play(episode)
        val failed = await(model) { !it.busy && it.nextEpisode?.error != null }
        receive(negotiations)
        val request = receive(lookups)
        assertEquals("2", request.url.parameters["Limit"])
        assertEquals(episode.id, request.url.parameters["StartItemId"])
        assertEquals(session.userId, request.url.parameters["UserId"])
        assertEquals(session.token, tokenOf(request.headers["Authorization"]))
        assertNull(failed.nextEpisode?.continuation)
        assertTrue(failed.nextEpisode?.error.orEmpty().contains("progress is kept"))
        val playback = failed.playback!!
        model.finishPlayback(playback, 40_000)
        model.playNextEpisode()
        assertTrue(negotiations.tryReceive().isFailure)
        model.refreshNextEpisode()
        receive(lookups) // Hold the replacement request while the old completed item remains visible.
        assertTrue(model.snapshot().nextEpisode!!.loading)
        assertSame(playback, model.snapshot().playback)
        assertTrue(model.snapshot().playbackEnded)
        assertTrue(model.snapshot().items.single().userData.played)
        assertTrue(model.snapshot().resume.isEmpty())
        model.refreshNextEpisode() // Busy lookup must not start a duplicate request.
        replies.send(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(episode, successor), 2)))
        val recovered = await(model) { it.nextEpisode?.continuation != null }
        assertNull(recovered.nextEpisode?.error)
        assertEquals(successor.id, recovered.nextEpisode?.continuation?.item?.id)
        assertTrue(recovered.nextEpisode!!.continuation!!.canAutoplay)
        assertTrue(recovered.playbackEnded)
        assertTrue(recovered.items.single().userData.played)
        assertTrue(recovered.resume.isEmpty())
        assertTrue(negotiations.tryReceive().isFailure) // Metadata recovery alone cannot negotiate video.
        assertTrue(lookups.tryReceive().isFailure)
    }

    @Test fun failedNextNegotiationKeepsCompletionAndNeedsAnExplicitRetry() = runTest {
        val nextReplies = Channel<HttpStatusCode>(4)
        val negotiations = Channel<HttpRequestData>(4)
        nextReplies.send(HttpStatusCode.ServiceUnavailable)
        nextReplies.send(HttpStatusCode.OK)
        val model = episodeModel { request ->
            val path = request.url.encodedPath
            val status = if (path.endsWith("/PlaybackInfo")) {
                negotiations.send(request)
                if (path.contains(successor.id)) nextReplies.receive() else HttpStatusCode.OK
            } else HttpStatusCode.OK
            val json = if (path.endsWith("/Episodes")) {
                val items = if (request.url.parameters["StartItemId"] == episode.id) listOf(episode, successor) else listOf(successor)
                StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(items, items.size))
            } else playbackJson
            respond(json, status, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        await(model) { !it.loading && it.items.isNotEmpty() }
        model.play(episode)
        val first = await(model) { !it.busy && it.nextEpisode?.continuation != null }.playback!!
        receive(negotiations)
        model.playNextEpisode() // Before EOS, even a valid successor must not replace current playback.
        assertTrue(negotiations.tryReceive().isFailure)
        model.finishPlayback(first, 40_000)
        model.playNextEpisode()
        val failed = await(model) { !it.busy && it.error != null }
        assertEquals("/Items/${successor.id}/PlaybackInfo", receive(negotiations).url.encodedPath)
        assertSame(first, failed.playback)
        assertTrue(failed.playbackEnded)
        assertTrue(failed.items.single().userData.played)
        assertTrue(failed.resume.isEmpty())
        assertEquals(successor.id, failed.nextEpisode?.continuation?.item?.id)
        assertTrue(negotiations.tryReceive().isFailure) // No service-POST replay or automatic restart.
        model.playNextEpisode()
        val next = await(model) { !it.busy && it.playback?.item?.id == successor.id }
        assertEquals("/Items/${successor.id}/PlaybackInfo", receive(negotiations).url.encodedPath)
        assertFalse(next.playbackEnded)
        assertNull(next.error)
        assertEquals(0L, next.playback?.item?.resumeTicks)
        assertTrue(next.items.single().userData.played)
        assertTrue(next.resume.isEmpty())
    }

    @Test fun closingPlaybackCancelsLookupAndALateReplyCannotResurrectItsContinuation() = runTest {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val model = episodeModel { request ->
            if (request.url.encodedPath.endsWith("/Episodes")) {
                entered.complete(Unit)
                try { awaitCancellation() } catch (_: CancellationException) {
                    cancelled.complete(Unit)
                    // Deliberately uncooperative fixture: attempt a reply after player removal.
                    withContext(NonCancellable) { release.await() }
                }
                val response = respond(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(episode, successor), 2)),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
                returned.complete(Unit)
                response
            } else respond(playbackJson, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        try {
            await(model) { !it.loading && it.items.isNotEmpty() }
            model.play(episode)
            withContext(Dispatchers.Default) { withTimeout(5_000) { entered.await() } }
            await(model) { !it.busy }
            model.closePlayer(12_345)
            withContext(Dispatchers.Default) { withTimeout(5_000) { cancelled.await() } }
            release.complete(Unit)
            withContext(Dispatchers.Default) { withTimeout(5_000) { returned.await() } }
            val closed = model.snapshot()
            assertNull(closed.playback)
            assertNull(closed.nextEpisode)
            assertFalse(closed.playbackEnded)
            assertEquals(123_450_000L, closed.resume.single().resumeTicks)
            assertFalse(closed.resume.single().userData.played)
        } finally { release.complete(Unit) }
    }

    @Test fun lateEndFromAnEqualButDisposedPlaybackCannotFinishTheReplacement() = runTest {
        val reports = Channel<HttpRequestData>(8)
        val model = episodeModel { request ->
            val path = request.url.encodedPath
            val json = when {
                path.startsWith("/Sessions/") -> { reports.send(request); "{}" }
                path.endsWith("/Episodes") -> StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(listOf(episode), 1))
                else -> playbackJson // Servers can reuse or omit a play-session identifier.
            }
            respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        await(model) { !it.loading && it.items.isNotEmpty() }
        model.play(episode)
        val first = await(model) { !it.busy && it.nextEpisode?.loading == false }.playback!!
        model.report(first, 0, false, "Playing")
        assertEquals("/Sessions/Playing", receive(reports).url.encodedPath)
        model.closePlayer(0)
        assertEquals("/Sessions/Playing/Stopped", receive(reports).url.encodedPath)
        model.play(episode)
        val replacement = await(model) { !it.busy && it.nextEpisode?.loading == false }.playback!!
        assertEquals(first.item, replacement.item)
        assertEquals(first.url, replacement.url)
        assertEquals(first.sourceId, replacement.sourceId)
        assertEquals(first.playSessionId, replacement.playSessionId)
        assertEquals(first.headers, replacement.headers)
        assertEquals(first.method, replacement.method)
        assertEquals(first.subtitles, replacement.subtitles)
        assertEquals(first.defaultSubtitleIndex, replacement.defaultSubtitleIndex)
        assertEquals(first.subtitleNotice, replacement.subtitleNotice)
        assertEquals(first.server, replacement.server)
        assertNotEquals(first, replacement)
        assertNotSame(first, replacement)
        model.report(replacement, 1_000, false, "Playing")
        assertEquals("/Sessions/Playing", receive(reports).url.encodedPath)
        model.finishPlayback(first, 40_000) // Delayed callback from the disposed engine, not this lifetime.
        val retained = model.snapshot()
        assertSame(replacement, retained.playback)
        assertFalse(retained.playbackEnded, "An equal descriptor is not the active playback lifetime")
        assertFalse(retained.items.single().userData.played)
        assertFalse(retained.resume.single().userData.played)
        assertTrue(reports.tryReceive().isFailure)
        model.finishPlayback(replacement, 40_000)
        val stopped = receive(reports)
        assertEquals("/Sessions/Playing/Stopped", stopped.url.encodedPath)
        assertTrue((stopped.body as io.ktor.http.content.TextContent).text.contains("\"PositionTicks\":400000000"))
        model.finishPlayback(replacement, 40_000)
        assertTrue(reports.tryReceive().isFailure)
        assertTrue(model.snapshot().playbackEnded)
        assertTrue(model.snapshot().items.single().userData.played)
        assertTrue(model.snapshot().resume.isEmpty())
    }

    @Test fun discoverDeduplicationUsesProviderAndMediaTypeNotTitleText() {
        val sameMovie = CatalogTitle(42, "Different localization", "movie")
        val seriesWithSameNumber = CatalogTitle(42, "Series", "tv")
        val sameNameDifferentId = CatalogTitle(43, "Library name", "movie")
        val state = LibraryState(
            search = listOf(MediaItem("library-id", "Library name", providerIds = mapOf("tMdB" to "42"))),
            catalog = listOf(sameMovie, seriesWithSameNumber, sameNameDifferentId),
        )
        assertEquals(listOf(seriesWithSameNumber, sameNameDifferentId), state.visibleCatalog)
    }

    @Test fun secureSessionCodecRoundTripsAndBoundsUntrustedStorage() {
        assertEquals(session, SessionCodec.decode(SessionCodec.encode(session)))
        assertFailsWith<IllegalArgumentException> { SessionCodec.encode(session.copy(token = "x".repeat(65_537))) }
        assertFailsWith<IllegalArgumentException> { SessionCodec.decode("x".repeat(65_537)) }
    }

    @Test fun signOutReturnsToSignInWithAddressesButNoSecrets() = runTest {
        val store = Sessions(session.copy(seerrUrl = "https://requests.invalid"))
        val model = owner(store).model
        await(model) { it.items.isNotEmpty() && !it.loading }
        model.signOut()
        val out = await(model) { it.session == null && !it.busy && !it.startupFailed }
        assertEquals(SignInHint(session.server, "Fixture", "https://requests.invalid"), out.signInHint)
        assertEquals("You’re signed out.", out.connectionMessage)
        assertNull(store.value)
    }

    @Test fun wrongPasswordIsNamedAsSuch() = runTest {
        val store = Sessions(null)
        val model = owner(store, block = { request ->
            if (request.url.encodedPath.endsWith("/AuthenticateByName")) respond("", HttpStatusCode.Unauthorized)
            else respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { !it.booting }
        model.login(session.server, "Fixture", "wrong")
        val failed = await(model) { !it.busy && it.error != null }
        assertEquals("Wrong username or password.", failed.error)
        assertNull(failed.session)
    }

    @Test fun leavingBeforePlaybackIsNegotiatedNeverOpensThePlayer() = runTest {
        val release = CompletableDeferred<Unit>()
        val model = owner(block = { request ->
            if (request.url.encodedPath.endsWith("/PlaybackInfo")) {
                release.await()
                respond("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true}],"PlaySessionId":"session"}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else respond("""{"Items":[{"Id":"movie","Name":"Fixture film","Type":"Movie"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { it.items.isNotEmpty() && !it.loading }
        val item = model.snapshot().items.first()
        model.select(item)
        model.play(item)
        await(model) { it.busy }
        model.select(null)
        val left = await(model) { !it.busy }
        release.complete(Unit)
        withContext(Dispatchers.Default) { delay(200) }
        assertNull(model.snapshot().playback)
        assertNull(left.selected)
    }

    @Test fun replacingASearchWithTheSameTextDoesNotSurfaceACancellationAsAnError() = runTest {
        var reads = 0
        val gate = CompletableDeferred<Unit>()
        val model = owner(block = { request ->
            if (request.url.parameters["SearchTerm"] != null) { reads++; gate.await() }
            respond("""{"Items":[{"Id":"movie","Name":"Fixture film","Type":"Movie"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { it.items.isNotEmpty() && !it.loading }
        model.search("fixture")
        withContext(Dispatchers.Default) { delay(400) }
        model.search("fixture") // The IME commits its composing text again.
        gate.complete(Unit)
        val found = await(model) { it.search.isNotEmpty() }
        assertNull(found.librarySearchError)
        assertEquals(2, reads)
    }

    @Test fun aRefreshReplacedByANewerOneIsNotShownAsAFailure() = runTest {
        val first = CompletableDeferred<Unit>()
        var reads = 0
        val summary = MediaItem("movie", "Fixture film")
        val model = owner(block = { request ->
            if (request.url.encodedPath == "/Items/movie") {
                // The replaced read fails the way OkHttp reports a cancelled call.
                if (++reads == 1) { first.await(); throw java.io.IOException("Canceled") }
                respond(StarfishJson.encodeToString(MediaItem.serializer(), summary.copy(overview = "Full details")),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else respond("""{"Items":[{"Id":"movie","Name":"Fixture film","Type":"Movie"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }).model
        await(model) { it.items.isNotEmpty() && !it.loading }
        model.select(summary)
        withContext(Dispatchers.Default) { delay(100) }
        model.select(summary)
        first.complete(Unit)
        val done = await(model) { !it.detailLoading && it.selected?.overview == "Full details" }
        withContext(Dispatchers.Default) { delay(200) }
        assertNull(model.snapshot().detailError)
        assertNull(done.error)
    }
}
