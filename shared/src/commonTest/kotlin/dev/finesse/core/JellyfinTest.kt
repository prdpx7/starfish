package dev.finesse.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject

class JellyfinTest {
    private val session =
        Session("https://media.example", "fixture-session", "user", "Viewer", "device")

    @Test
    fun libraryRequestsOneBoundedPageWithoutPlaybackSources() = runTest {
        val engine = MockEngine { request ->
            assertEquals("40", request.url.parameters["Limit"])
            assertEquals("40", request.url.parameters["StartIndex"])
            assertFalse(request.url.parameters["Fields"].orEmpty().contains("MediaSources"))
            assertEquals("fixture-session", request.headers["X-Emby-Token"])
            respond(
                """{"Items":[{"Id":"movie","Name":"Arrival","Type":"Movie"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { finesseDefaults() }
        try {
            assertEquals("movie", Jellyfin(client).library(session, 40).items.single().id)
        } finally {
            client.close()
        }
    }

    @Test
    fun untrustedPlaybackOriginDoesNotReceiveToken() = runTest {
        val engine = MockEngine {
            respond(
                """{"MediaSources":[{"Id":"source","TranscodingUrl":"https://other.example/video.m3u8"}],"PlaySessionId":"play"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { finesseDefaults() }
        try {
            assertFails {
                Jellyfin(client).playback(session, MediaItem("movie", "Movie"), buildJsonObject {})
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun directPlaybackCarriesAuthorizationInHeaders() = runTest {
        val engine = MockEngine {
            respond(
                """{"MediaSources":[{"Id":"source","SupportsDirectPlay":true}],"PlaySessionId":"play"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { finesseDefaults() }
        try {
            val p =
                Jellyfin(client).playback(session, MediaItem("movie", "Movie"), buildJsonObject {})
            assertFalse(p.url.contains(session.token))
            assertEquals(session.token, p.headers["X-Emby-Token"])
            assertEquals("Direct play", p.method)
        } finally {
            client.close()
        }
    }
}
