package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class SeerrTest {
    private val session = Session("https://library.example", "jf-token", "jf-user", "Viewer", "device",
        seerrUrl = "https://requests.example/seerr", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val me = """{"id":7,"jellyfinUserId":"jf-user"}"""
    private fun request(id: Int = 10, owner: Int = 7, status: Int = 2, availability: Int = 3) =
        """{"id":$id,"status":$status,"type":"movie","requestedBy":{"id":$owner},"media":{"tmdbId":123,"status":$availability},"createdAt":"2026-11-01T10:00:00Z"}"""

    @Test fun searchDropsABareStubOfAFilmItAlsoFindsWithArtwork() = runTest {
        val client = HttpClient(MockEngine { respond("""{"results":[
            {"id":10378,"mediaType":"movie","title":"Big Buck Bunny","posterPath":"/bbb.jpg","releaseDate":"2008-05-30"},
            {"id":999,"mediaType":"movie","title":"Big Buck Bunny"},
            {"id":555,"mediaType":"movie","title":"Tiny Short"}]}""", headers = json) }) { starfishDefaults() }
        assertEquals(listOf(10378, 555), Seerr(client).discover(session, "bunny").items.map { it.id })
    }

    @Test fun directLoginVerifiesIdentityAndUsesOnlyTheSeerrCookieAtItsConfiguredOrigin() = runTest {
        val engine = MockEngine { r ->
            assertEquals("requests.example", r.url.host)
            assertNull(tokenOf(r.headers["Authorization"]))
            assertFalse(r.headers.contains(HttpHeaders.Authorization))
            when (r.url.encodedPath) {
                "/seerr/api/v1/auth/jellyfin" -> {
                    assertNull(r.headers[HttpHeaders.Cookie])
                    assertTrue((r.body as TextContent).text.contains("fixture-password"))
                    respond(me, headers = headersOf(HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("connect.sid=fixture; Path=/; HttpOnly", "other=not-forwarded; Path=/")))
                }
                "/seerr/api/v1/auth/me" -> {
                    assertEquals("connect.sid=fixture", r.headers[HttpHeaders.Cookie]); respond(me, headers = json)
                }
                "/seerr/api/v1/search" -> {
                    assertEquals("connect.sid=fixture", r.headers[HttpHeaders.Cookie])
                    assertEquals("Arrival", r.url.parameters["query"])
                    assertEquals("1", r.url.parameters["page"])
                    respond("""{"results":[{"id":123,"mediaType":"movie","title":"Arrival"},{"id":9,"mediaType":"person","name":"Actor"}]}""", headers = json)
                }
                "/seerr/api/v1/auth/logout" -> { assertEquals(HttpMethod.Post, r.method); respond("{}", headers = json) }
                else -> error("Unexpected path ${r.url.encodedPath}")
            }
        }
        val client = HttpClient(engine) { starfishDefaults() }
        try {
            val api = Seerr(client)
            val signedIn = api.login(session.copy(seerrUrl = null, seerrCookie = null, seerrUserId = null), session.seerrUrl!!, "Viewer", "fixture-password")
            assertEquals("jf-token", signedIn.token)
            assertTrue(signedIn.seerrConnected)
            assertEquals(listOf("Arrival"), api.discover(signedIn, "Arrival").items.map { it.name })
            api.logout(signedIn)
        } finally { client.close() }
    }

    @Test fun searchesUsePercentEncodingRequiredBySeerrQueryValidation() = runTest {
        val query = "The Social Network & A/B"
        val client = HttpClient(MockEngine { r ->
            assertEquals(query, r.url.parameters["query"])
            assertTrue(r.url.toString().contains("query=The%20Social%20Network%20%26%20A%2FB"))
            respond("""{"results":[{"id":37799,"title":"The Social Network","mediaType":"movie"}]}""", headers = json)
        }) { starfishDefaults() }
        try {
            assertEquals("The Social Network", Seerr(client).discover(session, query).items.single().name)
        } finally { client.close() }
    }

    @Test fun mismatchedViewerIsRejectedAndItsCookieIsRevoked() = runTest {
        var revoked = false
        val client = HttpClient(MockEngine { r ->
            if (r.url.encodedPath.endsWith("/logout")) { revoked = true; respond("{}", headers = json) }
            else respond("""{"id":8,"jellyfinUserId":"someone-else"}""", headers = headersOf(
                HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.SetCookie to listOf("connect.sid=wrong; HttpOnly")))
        }) { starfishDefaults() }
        try {
            assertFailsWith<SeerrException> { Seerr(client).login(session, session.seerrUrl!!, "Viewer", "password") }
            assertTrue(revoked)
        } finally { client.close() }
    }

    @Test fun ownedPagesStayBoundedAndSeerrAvailabilityNeverCreatesPlayOrDownloadProgress() = runTest {
        var titleReads = 0
        val client = HttpClient(MockEngine { r ->
            when {
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                r.url.encodedPath.endsWith("/user/7/requests") -> {
                    assertEquals("20", r.url.parameters["take"])
                    assertEquals("20", r.url.parameters["skip"])
                    respond("""{"results":[${request(availability = 5)},${request(id = 11, owner = 8)}]}""", headers = json)
                }
                r.url.encodedPath.endsWith("/movie/123") -> { titleReads++; respond("""{"id":123,"title":"Arrival"}""", headers = json) }
                else -> error("Unexpected request")
            }
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            repeat(2) {
                val status = api.requests(session, 20).items.single()
                assertEquals(10, status.id)
                assertEquals("available_unconfirmed", status.stage)
                assertNull(status.percent); assertNull(status.jellyfinItemId)
                assertTrue(status.allowedActions.isEmpty())
            }
            assertEquals(1, titleReads, "Repeated request refreshes reuse compact title metadata, not availability")
        } finally { client.close() }
    }

    @Test fun completedRequestKeepsItsJourneyAndCannotBePostedOrDeclaredPlayableAgain() = runTest {
        var writes = 0
        val completed = request(status = 5, availability = 5)
        val client = HttpClient(MockEngine { r ->
            when {
                r.method == HttpMethod.Post -> { writes++; error("A completed request must not be submitted again") }
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                r.url.encodedPath.endsWith("/user/7/requests") -> respond("""{"results":[$completed]}""", headers = json)
                r.url.encodedPath.endsWith("/request/10") -> respond(completed, headers = json)
                r.url.encodedPath.endsWith("/movie/123") -> respond(
                    """{"id":123,"title":"Arrival","mediaInfo":{"status":5,"requests":[$completed]}}""", headers = json)
                else -> error("Unexpected request")
            }
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            val page = api.requests(session).items.single()
            val selected = api.ownedRequest(session, page.id)
            assertEquals("available_unconfirmed", page.stage)
            assertEquals("available_unconfirmed", selected.stage)
            assertTrue(selected.evidence.single().contains("marks this request complete"))
            assertNull(selected.percent)
            assertNull(selected.jellyfinItemId)
            assertNull(selected.jellyfinSourceId)
            assertTrue(selected.allowedActions.isEmpty())
            val journey = RequestTracking(BackendClients(client)).observe(session, selected, null, 1_000)
            assertEquals("done", journey.steps.first().status)
            assertEquals("available_unconfirmed", journey.stage)
            assertEquals("waiting", journey.steps.last().status)
            assertNull(journey.jellyfinItemId)
            val detail = api.detail(session, CatalogTitle(123, "Arrival", "movie"))
            assertEquals(10, detail.requestId)
            assertEquals(RequestReceipt(10, 5), api.request(session, detail, emptyList()))
            assertEquals(0, writes)
        } finally { client.close() }
    }

    @Test fun discoveryCannotInferRequestOwnershipFromMissingIdentityFields() = runTest {
        val ownerless = request(status = 5).replace("\"requestedBy\":{\"id\":7},", "")
        val client = HttpClient(MockEngine {
            respond("""{"results":[{"id":123,"title":"Arrival","mediaType":"movie","mediaInfo":{"requests":[$ownerless]}}]}""", headers = json)
        }) { starfishDefaults() }
        try {
            assertNull(Seerr(client).discover(session, "Arrival").items.single().requestId)
        } finally { client.close() }
    }

    @Test fun anotherProfilesCompletedRequestCannotBeBorrowedOrDuplicated() = runTest {
        var writes = 0
        val completed = request(owner = 8, status = 5, availability = 5)
        val client = HttpClient(MockEngine { r ->
            when {
                r.method == HttpMethod.Post -> { writes++; error("Do not submit a duplicate") }
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                else -> respond("""{"id":123,"title":"Arrival","mediaInfo":{"requests":[$completed]}}""", headers = json)
            }
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            val detail = api.detail(session, CatalogTitle(123, "Arrival", "movie"))
            assertNull(detail.requestId)
            assertFailsWith<SeerrException> { api.request(session, detail, emptyList()) }
            assertEquals(0, writes)
        } finally { client.close() }
    }

    @Test fun requestLifecycleDoesNotConfuseCatalogAvailabilityWithApprovalOrReadiness() = runTest {
        var lifecycle = 1
        val client = HttpClient(MockEngine { r ->
            when {
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                r.url.encodedPath.endsWith("/request/10") -> respond(request(status = lifecycle, availability = 5), headers = json)
                else -> respond("""{"id":123,"title":"Arrival"}""", headers = json)
            }
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            for ((status, stage) in mapOf(1 to "approval", 2 to "available_unconfirmed", 3 to "denied",
                4 to "failed", 5 to "available_unconfirmed", 99 to "unknown")) {
                lifecycle = status
                val result = api.ownedRequest(session, 10)
                assertEquals(stage, result.stage, "Request lifecycle $status must remain distinct from media status 5")
                assertNull(result.jellyfinItemId)
                assertNull(result.percent)
                if (status !in setOf(2, 5)) assertFalse(result.evidence.single().contains("Seerr approved"))
            }
        } finally { client.close() }
    }

    @Test fun oneUnavailableSynopsisDoesNotEraseOwnedRequestStatuses() = runTest {
        val second = request(id = 11).replace("\"tmdbId\":123", "\"tmdbId\":124")
        val client = HttpClient(MockEngine { r ->
            when {
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                r.url.encodedPath.endsWith("/requests") -> respond("""{"results":[${request()},$second]}""", headers = json)
                r.url.encodedPath.endsWith("/movie/123") -> respond("{}", HttpStatusCode.InternalServerError, headers = json)
                r.url.encodedPath.endsWith("/movie/124") -> respond("""{"id":124,"title":"Known title"}""", headers = json)
                else -> error("Unexpected request")
            }
        }) { starfishDefaults() }
        try {
            val rows = Seerr(client).requests(session).items
            assertEquals(2, rows.size)
            assertEquals(listOf("acquiring", "acquiring"), rows.map { it.stage })
            assertTrue(rows.first().metadataUnavailable)
            assertEquals("Known title", rows.last().title)
        } finally { client.close() }
    }

    @Test fun foreignOwnedRequestIsNotExposedEvenToAnOwnerSession() = runTest {
        val client = HttpClient(MockEngine { r ->
            if (r.url.encodedPath.endsWith("/auth/me")) respond(me, headers = json)
            else respond(request(owner = 8), headers = json)
        }) { starfishDefaults() }
        try { assertFailsWith<SeerrException> { Seerr(client).ownedRequest(session, 10) } }
        finally { client.close() }
    }

    @Test fun expiredSeerrSessionHasAScopedErrorWithoutChangingJellyfinCredentials() = runTest {
        val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.Unauthorized, json) }) { starfishDefaults() }
        try {
            val error = assertFailsWith<SeerrException> { Seerr(client).requests(session) }
            assertTrue(error.expired)
            assertEquals("jf-token", session.token)
        } finally { client.close() }
    }

    @Test fun concurrentSubmissionsAndLostAcknowledgmentReconcileWithoutASecondPost() = runTest {
        var writes = 0
        var accepted = false
        val client = HttpClient(MockEngine { r ->
            when {
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                r.url.encodedPath.endsWith("/movie/123") -> respond(
                    """{"id":123,"title":"Arrival","mediaInfo":{"requests":[${if (accepted) request() else ""}]}}""", headers = json)
                r.url.encodedPath.endsWith("/request") -> {
                    assertEquals(HttpMethod.Post, r.method)
                    val body = (r.body as TextContent).text
                    assertFalse(body.contains("userId")); assertFalse(body.contains("rootFolder"))
                    assertFalse(body.contains("profileId"))
                    writes++; accepted = true
                    throw IllegalStateException("lost acknowledgment")
                }
                else -> error("Unexpected request")
            }
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            val first = async { api.request(session, CatalogTitle(123, "Arrival", "movie"), emptyList()) }
            val second = async { api.request(session, CatalogTitle(123, "Arrival", "movie"), emptyList()) }
            assertEquals(10, first.await().id); assertEquals(10, second.await().id)
            assertEquals(1, writes)
        } finally { client.close() }
    }

    @Test fun seriesSubmissionRequiresExplicitVerifiedSeasonScope() = runTest {
        var writes = 0
        val client = HttpClient(MockEngine { r ->
            if (r.method == HttpMethod.Post) writes++
            if (r.url.encodedPath.endsWith("/auth/me")) respond(me, headers = json)
            else respond("""{"id":123,"name":"Series","seasons":[{"seasonNumber":1}]}""", headers = json)
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            assertFailsWith<IllegalArgumentException> { api.request(session, CatalogTitle(123, "Series", "tv"), emptyList()) }
            assertFailsWith<IllegalArgumentException> { api.request(session, CatalogTitle(123, "Series", "tv"), listOf(2)) }
            assertEquals(0, writes)
        } finally { client.close() }
    }

    @Test fun requestCarriesSeerrsQueueCopyOnlyWhenItIsUnambiguous() = runTest {
        val entry = """{"mediaType":"movie","externalId":32,"size":2000,"sizeLeft":500,"status":"downloading","timeLeft":"00:01:30","estimatedCompletionTime":"2026-12-03T10:00:00Z","title":"Arrival.2016.1080p","downloadId":"ABC"}"""
        var entries = listOf(entry)
        val client = HttpClient(MockEngine { r ->
            when {
                r.url.encodedPath.endsWith("/auth/me") -> respond(me, headers = json)
                r.url.encodedPath.endsWith("/request/10") -> respond(request().replace("\"status\":3}",
                    "\"status\":3,\"downloadStatus\":[${entries.joinToString(",")}]}"), headers = json)
                else -> respond("""{"id":123,"title":"Arrival"}""", headers = json)
            }
        }) { starfishDefaults() }
        try {
            val api = Seerr(client)
            val download = assertNotNull(api.ownedRequest(session, 10).seerrDownload)
            assertEquals("downloading", download.status)
            assertEquals(75.0, download.percent)
            assertEquals("Arrival.2016.1080p", download.title)
            entries = listOf(entry, entry.replace("ABC", "DEF"))
            assertNull(api.ownedRequest(session, 10).seerrDownload, "Two queue entries must not be merged into one progress value")
        } finally { client.close() }
    }
}
