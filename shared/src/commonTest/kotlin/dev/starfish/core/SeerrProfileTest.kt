package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class SeerrProfileTest {
    private val session = Session("https://media.invalid", "fixture-token", "viewer", "Viewer", "device",
        seerrUrl = "https://requests.invalid", seerrCookie = "connect.sid=fixture", seerrUserId = 7)
    private val choice = MovieRequestProfile(0, 8, "Movies", "Hindi + English (both required)")
    private val item = CatalogTitle(84092, "Ramayana", "movie")

    private fun client(permissions: Int = 2, availableProfile: Int = 8, posted: (JsonObject) -> Unit = {}): HttpClient =
        HttpClient(MockEngine { request ->
            assertEquals("connect.sid=fixture", request.headers[HttpHeaders.Cookie])
            val body = when (request.url.encodedPath) {
                "/api/v1/auth/me" -> """{"id":7,"jellyfinUserId":"viewer","permissions":$permissions}"""
                "/api/v1/service/radarr" -> """[{"id":0,"name":"Movies","isDefault":true},{"id":1,"name":"4K","isDefault":true,"is4k":true}]"""
                "/api/v1/service/radarr/0" -> """{"profiles":[{"id":$availableProfile,"name":"Hindi + English (both required)"}]}"""
                "/api/v1/movie/84092" -> """{"id":84092,"title":"Ramayana","releaseDate":"1997-11-03"}"""
                "/api/v1/request" -> {
                    posted(StarfishJson.parseToJsonElement((request.body as TextContent).text).jsonObject)
                    """{"id":19,"status":2,"type":"movie","media":{"tmdbId":84092},"requestedBy":{"id":7}}"""
                }
                else -> error("Unexpected endpoint ${request.url.encodedPath}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }

    @Test fun authorizedChoiceIsListedRevalidatedAndAttachedToExactlyOneRequest() = runTest {
        var posts = 0
        val client = client { body ->
            posts++
            assertEquals(0, body["serverId"]!!.jsonPrimitive.int)
            assertEquals(8, body["profileId"]!!.jsonPrimitive.int)
            assertEquals(84092, body["mediaId"]!!.jsonPrimitive.int)
        }
        try {
            val api = Seerr(client)
            assertEquals(listOf(choice), api.movieRequestProfiles(session))
            assertEquals(19, api.request(session, item, emptyList(), choice).id)
            assertEquals(1, posts)
        } finally { client.close() }
    }

    @Test fun ordinaryViewerCannotForgeAnAdvancedProfileSelection() = runTest {
        var posts = 0
        val client = client(permissions = 32) { posts++ }
        try {
            assertEquals(emptyList(), Seerr(client).movieRequestProfiles(session), "No choice to offer; the server default applies")
            assertFailsWith<IllegalStateException> { Seerr(client).request(session, item, emptyList(), choice) }
            assertEquals(0, posts)
        } finally { client.close() }
    }

    @Test fun removedProfileCannotSilentlyFallBackToDefaultAndStartAWrongDownload() = runTest {
        var posts = 0
        val client = client(availableProfile = 9) { posts++ }
        try {
            assertFailsWith<IllegalStateException> { Seerr(client).request(session, item, emptyList(), choice) }
            assertEquals(0, posts)
        } finally { client.close() }
    }

    @Test fun defaultRequestDoesNotOverrideServerPolicy() = runTest {
        var posts = 0
        val client = client(permissions = 32) { body ->
            posts++
            assertFalse(body.containsKey("serverId"))
            assertFalse(body.containsKey("profileId"))
        }
        try {
            Seerr(client).request(session, item, emptyList())
            assertEquals(1, posts)
        } finally { client.close() }
    }
}
