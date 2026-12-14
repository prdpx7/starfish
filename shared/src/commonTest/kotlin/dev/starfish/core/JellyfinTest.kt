package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class JellyfinTest {
    private val session =
        Session("https://media.example", "fixture-session", "user", "Viewer", "device")

    @Test
    fun requestedMediaSourceIsNegotiatedAndSelectedWithoutFallingBackToAnotherEdition() = runTest {
        var calls = 0
        val engine = MockEngine { request ->
            val expectedSource = if (++calls == 1) "uhd" else "missing"
            assertTrue(
                (request.body as TextContent).text.contains("\"MediaSourceId\":\"$expectedSource\"")
            )
            respond(
                """{"MediaSources":[{"Id":"hd","SupportsDirectPlay":true},{"Id":"uhd","SupportsDirectPlay":true}],"PlaySessionId":"play"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { starfishDefaults() }
        try {
            val playback =
                Jellyfin(client)
                    .playback(
                        session,
                        MediaItem("movie", "Movie"),
                        buildJsonObject {},
                        sourceId = "uhd",
                    )
            assertEquals("uhd", playback.sourceId)
            assertEquals("uhd", Url(playback.url).parameters["MediaSourceId"])
            assertFailsWith<IllegalStateException> {
                Jellyfin(client)
                    .playback(
                        session,
                        MediaItem("movie", "Movie"),
                        buildJsonObject {},
                        sourceId = "missing",
                    )
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun explicitCompatibilityKeepsH264FallbackButNormalNegotiationRetainsHevcCopyOption() = runTest {
        val profile = StarfishJson.parseToJsonElement("""{"TranscodingProfiles":[{"Type":"Video","VideoCodec":"h264,hevc","AudioCodec":"aac"}]}""").jsonObject
        var calls = 0
        val client = HttpClient(MockEngine { request ->
            val body = StarfishJson.parseToJsonElement((request.body as TextContent).text).jsonObject
            val codecs = body["DeviceProfile"]!!.jsonObject["TranscodingProfiles"]!!.jsonArray.single().jsonObject["VideoCodec"]!!.jsonPrimitive.content
            assertEquals(if (calls++ == 0) "h264,hevc" else "h264", codecs)
            respond("""{"MediaSources":[{"Id":"selected","SupportsDirectPlay":false,"TranscodingUrl":"/Videos/movie/master.m3u8?VideoCodec=h264"}]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        try {
            Jellyfin(client).playback(session, MediaItem("movie", "Movie"), profile)
            Jellyfin(client).playback(session, MediaItem("movie", "Movie"), profile, compatible = true)
            assertEquals(2, calls)
        } finally { client.close() }
    }

    @Test
    fun audioOnlyConversionCopiesThePictureAndFullConversionStaysWithinWhatASmallServerEncodes() = runTest {
        val profile = StarfishJson.parseToJsonElement("""{"TranscodingProfiles":[{"Type":"Video","VideoCodec":"h264,hevc","AudioCodec":"aac,eac3"}]}""").jsonObject
        val bodies = mutableListOf<JsonObject>()
        val client = HttpClient(MockEngine { request ->
            bodies += StarfishJson.parseToJsonElement((request.body as TextContent).text).jsonObject
            respond("""{"MediaSources":[{"Id":"selected","SupportsDirectPlay":false,"TranscodingUrl":"/Videos/movie/master.m3u8"}]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        try {
            val cheap = Jellyfin(client).playback(session, MediaItem("movie", "Movie"), profile, compatible = true, audioOnly = true)
            Jellyfin(client).playback(session, MediaItem("movie", "Movie"), profile, compatible = true)
            assertTrue(cheap.audioOnly)
            val (keep, full) = bodies
            fun transcoding(b: JsonObject) = b["DeviceProfile"]!!.jsonObject["TranscodingProfiles"]!!.jsonArray.single().jsonObject
            assertEquals("h264,hevc", transcoding(keep)["VideoCodec"]!!.jsonPrimitive.content)
            assertEquals("aac", transcoding(keep)["AudioCodec"]!!.jsonPrimitive.content)
            assertEquals(true, keep["AllowVideoStreamCopy"]!!.jsonPrimitive.boolean)
            assertEquals(false, keep["AllowAudioStreamCopy"]!!.jsonPrimitive.boolean)
            assertEquals(true, keep["EnableDirectStream"]!!.jsonPrimitive.boolean)
            assertEquals(200_000_000, keep["MaxStreamingBitrate"]!!.jsonPrimitive.int)
            assertEquals("h264", transcoding(full)["VideoCodec"]!!.jsonPrimitive.content)
            assertEquals(false, full["AllowVideoStreamCopy"]!!.jsonPrimitive.boolean)
            assertEquals("1920", transcoding(full)["Conditions"]!!.jsonArray.single().jsonObject["Value"]!!.jsonPrimitive.content)
        } finally { client.close() }
    }

    @Test
    fun libraryRequestsOneBoundedPageWithoutPlaybackSources() = runTest {
        val engine = MockEngine { request ->
            assertEquals("40", request.url.parameters["Limit"])
            assertEquals("40", request.url.parameters["StartIndex"])
            assertFalse(request.url.parameters["Fields"].orEmpty().contains("MediaSources"))
            assertEquals("fixture-session", tokenOf(request.headers["Authorization"]))
            assertTrue(request.headers["Authorization"].orEmpty().contains("Client=\"Starfish\""))
            respond(
                """{"Items":[{"Id":"movie","Name":"Arrival","Type":"Movie"}],"TotalRecordCount":1}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { starfishDefaults() }
        try {
            assertEquals("movie", Jellyfin(client).library(session, 40).items.single().id)
        } finally {
            client.close()
        }
    }

    @Test
    fun episodesPageWithinOneAuthorizedSeason() = runTest {
        val engine = MockEngine { request ->
            assertEquals("/Shows/series/Episodes", request.url.encodedPath)
            assertEquals("user", request.url.parameters["UserId"])
            assertEquals("season-two", request.url.parameters["SeasonId"])
            assertEquals("40", request.url.parameters["StartIndex"])
            assertEquals("40", request.url.parameters["Limit"])
            assertEquals("false", request.url.parameters["IsMissing"])
            assertFalse(request.url.parameters["Fields"].orEmpty().contains("MediaSources"))
            respond(
                """{"Items":[{"Id":"e41","Name":"Episode 41","Type":"Episode","SeriesId":"series","ParentIndexNumber":2,"IndexNumber":41}],"TotalRecordCount":65}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { starfishDefaults() }
        try {
            val page = Jellyfin(client).episodes(session, "series", "season-two", 40)
            assertEquals(65, page.total)
            assertEquals(41, page.items.single().episode)
        } finally {
            client.close()
        }
    }

    @Test
    fun nextEpisodeReadsOnlyTwoMetadataItemsWithoutNegotiatingAnotherStream() = runTest {
        var calls = 0
        val current =
            MediaItem(
                "e2",
                "Episode 2",
                type = "Episode",
                seriesId = "series",
                season = 1,
                episode = 2,
            )
        val engine = MockEngine { request ->
            calls++
            assertEquals("/Shows/series/Episodes", request.url.encodedPath)
            assertEquals(current.id, request.url.parameters["StartItemId"])
            assertEquals("user", request.url.parameters["UserId"])
            assertEquals("2", request.url.parameters["Limit"])
            assertNull(request.url.parameters["SeasonId"])
            respond(
                """{"Items":[{"Id":"e2","Name":"Episode 2","Type":"Episode"},{"Id":"e3","Name":"Episode 3","Type":"Episode","SeriesId":"series","ParentIndexNumber":1,"IndexNumber":3}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) { starfishDefaults() }
        try {
            assertEquals("e3", Jellyfin(client).following(session, current)?.item?.id)
            assertEquals(1, calls)
            assertNull(Jellyfin(client).following(session, current.copy(seriesId = null)))
            assertEquals(1, calls)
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
        val client = HttpClient(engine) { starfishDefaults() }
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
        val client = HttpClient(engine) { starfishDefaults() }
        try {
            val p =
                Jellyfin(client).playback(session, MediaItem("movie", "Movie"), buildJsonObject {})
            assertFalse(p.url.contains(session.token))
            assertEquals(session.token, tokenOf(p.headers["Authorization"]))
            assertEquals("Direct play", p.method)
        } finally {
            client.close()
        }
    }
}
