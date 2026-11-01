package dev.finesse.core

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

    @Test fun directLoginVerifiesIdentityAndUsesOnlyTheSeerrCookieAtItsConfiguredOrigin() = runTest {
        val engine = MockEngine { r ->
            assertEquals("requests.example", r.url.host)
            assertFalse(r.headers.contains("X-Emby-Token"))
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
        val client = HttpClient(engine) { finesseDefaults() }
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
        }) { finesseDefaults() }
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
        }) { finesseDefaults() }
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
        }) { finesseDefaults() }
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
        }) { finesseDefaults() }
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
        }) { finesseDefaults() }
        try { assertFailsWith<SeerrException> { Seerr(client).ownedRequest(session, 10) } }
        finally { client.close() }
    }

    @Test fun expiredSeerrSessionHasAScopedErrorWithoutChangingJellyfinCredentials() = runTest {
        val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.Unauthorized, json) }) { finesseDefaults() }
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
        }) { finesseDefaults() }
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
        }) { finesseDefaults() }
        try {
            val api = Seerr(client)
            assertFailsWith<IllegalArgumentException> { api.request(session, CatalogTitle(123, "Series", "tv"), emptyList()) }
            assertFailsWith<IllegalArgumentException> { api.request(session, CatalogTitle(123, "Series", "tv"), listOf(2)) }
            assertEquals(0, writes)
        } finally { client.close() }
    }
}
