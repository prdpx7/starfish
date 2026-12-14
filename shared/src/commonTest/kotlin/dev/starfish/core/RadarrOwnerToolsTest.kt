package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

/** Radarr-first owner tools: setup from Seerr, Radarr's own search and grab, and progress from its queue. */
class RadarrOwnerToolsTest {
    private val radarr = ApiConnection("https://arr.invalid", "fixture-arr-key")
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val releases = """[
        {"mappedMovieId":null,"guid":"other","indexerId":1,"title":"Unrelated","approved":true},
        {"mappedMovieId":34,"guid":"ok","indexerId":2,"title":"Ramayana 1080p","indexer":"YTS","seeders":47,"approved":true,
         "quality":{"quality":{"id":7}},"languages":[{"id":1,"name":"English"}]},
        {"mappedMovieId":34,"guid":"no","indexerId":3,"title":"Ramayana 720p","seeders":19,"approved":false,
         "rejections":["Custom Formats have score 0 below Movie's profile minimum 1"],
         "quality":{"quality":{"id":4}},"languages":[{"id":1,"name":"English"}]}
    ]"""

    @Test fun radarrSearchKeepsOnlyThisMoviesResultsWithItsVerdict() = runTest {
        val client = HttpClient(MockEngine { r ->
            assertEquals("34", r.url.parameters["movieId"])
            assertEquals("fixture-arr-key", r.headers["X-Api-Key"])
            respond(releases, headers = json)
        }) { starfishDefaults() }
        try {
            val found = BackendClients(client).radarrReleases(radarr, 34)
            assertEquals(listOf("ok", "no"), found.map { it.guid })
            assertTrue(found.all { it.fromRadarr })
            assertTrue(found[0].approved)
            assertEquals("Custom Formats have score 0 below Movie's profile minimum 1", found[1].rejection)
        } finally { client.close() }
    }

    @Test fun anApprovedReleaseIsGrabbedPlainlyAndARejectedOneAsAnExplicitOverride() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val client = HttpClient(MockEngine { r ->
            if (r.method == HttpMethod.Get) respond(releases, headers = json) else {
                assertEquals("/api/v3/release", r.url.encodedPath)
                bodies += StarfishJson.parseToJsonElement((r.body as TextContent).text).jsonObject
                respond("{}", headers = json)
            }
        }) { starfishDefaults() }
        try {
            val api = BackendClients(client)
            val (approved, rejected) = api.radarrReleases(radarr, 34)
            api.grabRadarrRelease(radarr, approved, 34)
            api.grabRadarrRelease(radarr, rejected, 34)
            assertEquals("ok", bodies[0]["guid"]!!.jsonPrimitive.content)
            assertNull(bodies[0]["shouldOverride"], "An approved release needs no override")
            assertEquals(34, bodies[1]["movieId"]!!.jsonPrimitive.int)
            assertTrue(bodies[1]["shouldOverride"]!!.jsonPrimitive.boolean)
            assertEquals(4, bodies[1]["quality"]!!.jsonObject["quality"]!!.jsonObject["id"]!!.jsonPrimitive.int)
            assertEquals("English", bodies[1]["languages"]!!.jsonArray[0].jsonObject["name"]!!.jsonPrimitive.content)
        } finally { client.close() }
    }

    @Test fun anExpiredSearchResultAsksForANewSearchInsteadOfFailingSilently() = runTest {
        val client = HttpClient(MockEngine { r ->
            if (r.method == HttpMethod.Get) respond(releases, headers = json) else respond("gone", HttpStatusCode.NotFound)
        }) { starfishDefaults() }
        try {
            val api = BackendClients(client)
            val candidate = api.radarrReleases(radarr, 34).first()
            val error = assertFailsWith<IllegalStateException> { api.grabRadarrRelease(radarr, candidate, 34) }
            assertEquals("Radarr no longer has this search result. Search again.", error.message)
        } finally { client.close() }
    }

    private val seerrSession = Session("https://media.invalid", "fixture-token", "viewer", "Viewer", "device",
        seerrUrl = "https://requests.invalid", seerrCookie = "connect.sid=fixture", seerrUserId = 7)

    private fun seerr(permissions: Int, onSettings: () -> Unit = {}) = HttpClient(MockEngine { r ->
        assertEquals("connect.sid=fixture", r.headers[HttpHeaders.Cookie])
        respond(when (r.url.encodedPath) {
            "/api/v1/auth/me" -> """{"id":7,"jellyfinUserId":"viewer","permissions":$permissions}"""
            "/api/v1/settings/radarr" -> { onSettings(); """[
                {"hostname":"10.0.0.9","port":7879,"apiKey":"uhd-key","useSsl":false,"isDefault":true,"is4k":true},
                {"hostname":"192.168.1.20","port":7878,"apiKey":"fixture-arr-key","useSsl":false,"baseUrl":"radarr","isDefault":true,"is4k":false}
            ]""" }
            else -> error("Unexpected endpoint ${r.url.encodedPath}")
        }, headers = json)
    }) { starfishDefaults() }

    @Test fun anAdminGetsSeerrsDefaultMovieServerWithoutTyping() = runTest {
        val client = seerr(permissions = 2)
        try {
            assertEquals(ApiConnection("http://192.168.1.20:7878/radarr", "fixture-arr-key"), Seerr(client).radarrConnection(seerrSession))
        } finally { client.close() }
    }

    @Test fun aRadarrAddressOnlyTheServerKnowsBecomesTheAddressUsedForSeerr() {
        val seerrUrl = "http://192.168.1.20:5055"
        assertEquals("192.168.1.20", reachableFromHere("radarr", seerrUrl), "Docker service name")
        assertEquals("192.168.1.20", reachableFromHere("localhost", seerrUrl))
        assertEquals("192.168.1.20", reachableFromHere("127.0.0.1", seerrUrl))
        assertEquals("nas.local", reachableFromHere("radarr", "http://nas.local:5055"))
        assertEquals("192.168.1.30", reachableFromHere("192.168.1.30", seerrUrl), "A LAN address is kept")
        assertEquals("radarr.example.com", reachableFromHere("radarr.example.com", seerrUrl))
        assertEquals("radarr", reachableFromHere("radarr", null), "Without a Seerr address nothing changes")
    }

    @Test fun aViewerWhoIsNotAnAdminNeverReadsServiceKeys() = runTest {
        var reads = 0
        val client = seerr(permissions = 32) { reads++ }
        try {
            assertNull(Seerr(client).radarrConnection(seerrSession))
            assertEquals(0, reads)
        } finally { client.close() }
    }

    @Test fun withoutQbittorrentProgressComesFromRadarrsQueueAndKeepsSpeedUnknown() = runTest {
        val hash = "a".repeat(40)
        val client = HttpClient(MockEngine { r ->
            assertEquals("arr.invalid", r.url.host, "qBittorrent is not connected, so it must not be called")
            respond(when (r.url.encodedPath) {
                "/api/v3/movie" -> """[{"id":32,"tmdbId":123,"monitored":true,"hasFile":false}]"""
                "/api/v3/queue" -> """{"records":[{"movieId":32,"downloadId":"$hash","status":"downloading","trackedDownloadState":"downloading",
                    "size":2000000,"sizeleft":500000,"timeleft":"00:12:30"}]}"""
                "/api/v3/history" -> """{"records":[{"movieId":32,"eventType":"grabbed","downloadId":"$hash","sourceTitle":"Fixture","data":{"indexer":"YTS"}}]}"""
                else -> error("Unexpected Radarr path ${r.url.encodedPath}")
            }, headers = json)
        }) { starfishDefaults() }
        try {
            val s = Session("https://jellyfin.invalid", "token", "viewer", "Viewer", "device", radarr = radarr)
            val result = RequestTracking(BackendClients(client)).observe(s,
                RequestStatus(33, 123, "movie", "Fixture", stage = "acquiring"), null, 1000)
            assertEquals("downloading", result.stage)
            assertEquals(75.0, result.percent)
            assertEquals(750L, result.transfer?.etaSeconds)
            assertNull(result.transfer?.bytesPerSecond)
            assertEquals("active", result.steps[3].status)
        } finally { client.close() }
    }

    @Test fun aStalledRadarrDownloadSaysSoInsteadOfLookingActive() = runTest {
        val hash = "a".repeat(40)
        val client = HttpClient(MockEngine { r ->
            respond(when (r.url.encodedPath) {
                "/api/v3/movie" -> """[{"id":32,"tmdbId":123,"monitored":true,"hasFile":false}]"""
                "/api/v3/queue" -> """{"records":[{"movieId":32,"downloadId":"$hash","status":"warning","trackedDownloadState":"downloading",
                    "trackedDownloadStatus":"warning","size":2000000,"sizeleft":1000000,
                    "statusMessages":[{"title":"Fixture","messages":["The download is stalled with no connections"]}]}]}"""
                "/api/v3/history" -> """{"records":[]}"""
                else -> error("Unexpected Radarr path ${r.url.encodedPath}")
            }, headers = json)
        }) { starfishDefaults() }
        try {
            val s = Session("https://jellyfin.invalid", "token", "viewer", "Viewer", "device", radarr = radarr)
            val result = RequestTracking(BackendClients(client)).observe(s,
                RequestStatus(33, 123, "movie", "Fixture", stage = "acquiring"), null, 1000)
            assertEquals("stalled", result.stage)
            assertEquals("The download is stalled with no connections", result.steps[3].detail)
        } finally { client.close() }
    }
}
