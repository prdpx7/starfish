package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class RequestTrackingTest {
    private val hash = "a".repeat(40)
    private val s = Session("https://jellyfin.invalid", "fixture-viewer-token", "viewer", "Viewer", "device",
        radarr = ApiConnection("https://arr.invalid", "fixture-arr-key"),
        downloader = DownloadConnection("https://qbit.invalid", "fixture-user", "fixture-password"))
    private val request = RequestStatus(33, 123, "movie", "Fixture documentary", stage = "acquiring")
    private inner class Fixture {
        var progress = 0.5
        var unavailable = false
        var emptyQueue = false
        var emptyHistory = false
        var hasFile = false
        var wrongHash = false
        var expireOnce = false
        var logins = 0
        var torrentReads = 0
        val client = HttpClient(MockEngine { r ->
            assertNull(tokenOf(r.headers["Authorization"]))
            assertNull(r.headers[HttpHeaders.Authorization])
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when (r.url.host) {
                "arr.invalid" -> {
                    assertEquals("fixture-arr-key", r.headers["X-Api-Key"])
                    assertNull(r.headers[HttpHeaders.Cookie])
                    if (r.url.encodedPath == "/api/v3/history") {
                        assertEquals("32", r.url.parameters["movieIds"])
                        assertNull(r.url.parameters["movieId"])
                    }
                    when (r.url.encodedPath) {
                        "/api/v3/movie" -> respond("""[{"id":32,"tmdbId":123,"monitored":true,"hasFile":$hasFile}]""", headers = json)
                        "/api/v3/queue" -> respond(if (emptyQueue) """{"records":[]}""" else """{"records":[{"movieId":32,"downloadId":"$hash","trackedDownloadState":"downloading"}]}""", headers = json)
                        "/api/v3/history" -> respond(if (emptyHistory) """{"records":[]}""" else """{"records":[{"movieId":999,"eventType":"movieFileDeleted","sourceTitle":null,"data":{"reason":null}},{"movieId":32,"eventType":"grabbed","downloadId":"$hash","sourceTitle":"Fixture documentary","data":{"indexer":"Fixture indexer (Prowlarr)"}}]}""", headers = json)
                        else -> error("Unexpected Radarr path")
                    }
                }
                "qbit.invalid" -> {
                    assertNull(r.headers["X-Api-Key"])
                    when (r.url.encodedPath) {
                        "/api/v2/auth/login" -> {
                            assertEquals(HttpMethod.Post, r.method)
                            assertEquals("https://qbit.invalid", r.headers[HttpHeaders.Origin])
                            logins++
                            respond("Ok.", headers = headersOf(HttpHeaders.SetCookie, "SID=fixture-$logins; HttpOnly"))
                        }
                        "/api/v2/torrents/info" -> if (r.url.parameters["tag"] == "starfish-radarr-32") respond("[]", headers = json) else {
                            assertEquals(hash, r.url.parameters["hashes"])
                            assertTrue(r.headers[HttpHeaders.Cookie]!!.startsWith("SID=fixture-"))
                            torrentReads++
                            if (unavailable) respond("unavailable", HttpStatusCode.ServiceUnavailable)
                            else if (expireOnce && torrentReads == 1) respond("denied", HttpStatusCode.Forbidden)
                            else respond("""[{"hash":"${if (wrongHash) "b".repeat(40) else hash}","state":"downloading","progress":$progress,"size":2000000,"amount_left":1000000,"dlspeed":1000,"eta":1000,"num_seeds":2}]""", headers = json)
                        }
                        else -> error("Unexpected downloader path")
                    }
                }
                else -> error("Credentials reached an unexpected origin")
            }
        }) { starfishDefaults() }
    }

    @Test fun downloadCompletionStillRequiresImportAndAuthorizedLibraryVerification() = runTest {
        val f = Fixture(); f.progress = 1.0
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals("importing", result.stage)
            assertEquals(100.0, result.percent)
            assertNull(result.jellyfinItemId)
            assertEquals("done", result.steps[2].status)
            assertTrue(result.steps[2].detail.contains("Fixture indexer"))
            assertEquals("active", result.steps[4].status)
            assertEquals("waiting", result.steps[5].status)
        } finally { f.client.close() }
    }

    @Test fun unavailableDownloaderRetainsProgressWithoutRenewingItsObservationTime() = runTest {
        val f = Fixture()
        try {
            val tracker = RequestTracking(BackendClients(f.client))
            val first = tracker.observe(s, request, null, 1000)
            f.unavailable = true
            val stale = tracker.observe(s, request, first, 2000)
            assertEquals(50.0, stale.percent)
            assertTrue(stale.progressStale)
            assertEquals(1000L, stale.transfer!!.checkedAt)
            assertEquals("unavailable", stale.steps[3].status)
            assertEquals(1, f.logins)
        } finally { f.client.close() }
    }

    @Test fun emptyQueueIsNotFailureAndCannotBorrowAnotherRequestsTorrent() = runTest {
        val f = Fixture(); f.emptyQueue = true; f.emptyHistory = true
        try {
            val other = request.copy(id = 999, transfer = TransferDetails(hash, "downloading", 1), percent = 75.0)
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, other, 1000)
            assertEquals("acquiring", result.stage)
            assertNull(result.percent)
            assertEquals(0, f.torrentReads)
            assertEquals("waiting", result.steps[3].status)
        } finally { f.client.close() }
    }

    @Test fun cookieExpiryReauthenticatesOnlyWithTheDownloadersOwnCredentials() = runTest {
        val f = Fixture(); f.expireOnce = true
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals(50.0, result.percent)
            assertEquals(2, f.logins)
            assertEquals(2, f.torrentReads)
        } finally { f.client.close() }
    }

    @Test fun wrongTorrentIdentityNeverSuppliesProgress() = runTest {
        val f = Fixture(); f.wrongHash = true
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertNull(result.percent)
            assertNull(result.transfer)
        } finally { f.client.close() }
    }

    @Test fun importedFileStillDoesNotDeclareReadyOrInventACurrentPercentage() = runTest {
        val f = Fixture(); f.hasFile = true; f.progress = 1.5
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals("scanning", result.stage)
            assertNull(result.percent)
            assertNull(result.jellyfinItemId)
        } finally { f.client.close() }
    }

    @Test fun seerrOnlyRequestsKeepWorkingWithoutPrivilegedTrackingConnections() = runTest {
        val f = Fixture()
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s.copy(radarr = null, downloader = null), request, null, 1000)
            assertEquals("acquiring", result.stage)
            assertEquals("not_configured", result.steps[1].status)
            assertEquals(0, f.logins)
        } finally { f.client.close() }
    }

    @Test fun viewerWithoutRadarrSeesProgressSeerrCopiedFromTheQueue() = runTest {
        val f = Fixture()
        try {
            val download = SeerrDownload("downloading", size = 2_000, sizeLeft = 500, timeLeft = "00:01:30",
                title = "Fixture.Documentary.2008.1080p", downloadId = hash.uppercase())
            val result = RequestTracking(BackendClients(f.client))
                .observe(s.copy(radarr = null, downloader = null), request.copy(seerrDownload = download), null, 1000)
            assertEquals("downloading", result.stage)
            assertEquals(75.0, result.percent)
            assertEquals(90L, result.transfer?.etaSeconds)
            assertNull(result.transfer?.bytesPerSecond, "Seerr reports no speed; it must stay unknown")
            assertEquals("active", result.steps[3].status)
            assertTrue("Fixture.Documentary.2008.1080p" in result.steps[2].detail)
            assertEquals(0, f.logins)
        } finally { f.client.close() }
    }

    @Test fun completedSeerrDownloadStillWaitsForImport() = runTest {
        val f = Fixture()
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s.copy(radarr = null, downloader = null),
                request.copy(seerrDownload = SeerrDownload("completed", size = 2_000, sizeLeft = 0)), null, 1000)
            assertEquals("importing", result.stage)
            assertEquals("active", result.steps[4].status)
            assertEquals("waiting", result.steps[5].status)
        } finally { f.client.close() }
    }

    @Test fun aRemovedDownloadClearsOldProgressSoAnotherReleaseCanBeChosen() = runTest {
        val f = Fixture().apply { emptyQueue = true }
        try {
            val viewer = s.copy(downloader = null)
            val earlier = request.copy(stage = "downloading", percent = 0.0,
                transfer = TransferDetails(hash, "warning", 500, 2_000, 2_000))
            val result = RequestTracking(BackendClients(f.client)).observe(viewer, request, earlier, 1000)
            assertNull(result.transfer, "A download that left Radarr's queue must not keep showing progress")
            assertNull(result.percent)
            assertEquals("acquiring", result.stage)
            assertEquals("unavailable", result.steps[3].status)
            // These are the conditions under which the journey offers "Find other releases".
            assertTrue(result.stage in setOf("requested", "acquiring") && result.transfer == null)
        } finally { f.client.close() }
    }

    @Test fun anImportedMovieDropsTheLastDownloadPercentage() = runTest {
        val f = Fixture().apply { hasFile = true; emptyQueue = true }
        try {
            val earlier = request.copy(stage = "downloading", percent = 54.0, transfer = TransferDetails(hash, "downloading", 500, 2_000, 900))
            val result = RequestTracking(BackendClients(f.client)).observe(s.copy(downloader = null), request, earlier, 1000)
            assertEquals("scanning", result.stage)
            assertNull(result.percent, "A finished import must not keep showing 54% downloaded")
            assertNull(result.transfer)
            assertEquals("done", result.steps[3].status)
            assertEquals("waiting", result.steps[5].status, "Jellyfin availability is still checked separately")
        } finally { f.client.close() }
    }
}
