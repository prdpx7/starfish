package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class PlaybackMethodTest {
    private val session = Session("https://fixture.invalid", "fixture", "viewer", "Viewer", "device")

    private suspend fun verify(source: String, expected: PlayMethod?) {
        var report: JsonObject? = null
        val client = HttpClient(MockEngine { request ->
            val response = if (request.url.encodedPath.endsWith("/PlaybackInfo"))
                """{"MediaSources":[$source],"PlaySessionId":"session"}"""
            else {
                report = StarfishJson.parseToJsonElement((request.body as TextContent).text).jsonObject
                "{}"
            }
            respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        try {
            val api = Jellyfin(client)
            val playback = api.playback(session, MediaItem("movie", "Movie"), buildJsonObject {})
            assertEquals(expected, playback.playMethod)
            // Reporting must not derive protocol facts from translated/presentation copy.
            api.report(session, playback.copy(method = "Direct play"), 12_000, true, "Playing/Progress")
            assertEquals(expected?.wireValue, report!!["PlayMethod"]?.jsonPrimitive?.content)
            assertEquals(120_000_000L, report!!["PositionTicks"]!!.jsonPrimitive.long)
        } finally { client.close() }
    }

    @Test fun directRequestReportsDirectPlay() = runTest {
        verify("""{"Id":"source","SupportsDirectPlay":true}""", PlayMethod.DIRECT_PLAY)
    }
    @Test fun copyingBothStreamsReportsRemuxRatherThanTranscode() = runTest {
        verify("""{"Id":"source","SupportsDirectStream":true,"TranscodingUrl":"/video.m3u8?VideoCodec=copy&AudioCodec=copy"}""",
            PlayMethod.DIRECT_STREAM)
    }
    @Test fun explicitVideoConversionReportsTranscode() = runTest {
        verify("""{"Id":"source","TranscodingUrl":"/video.m3u8?VideoCodec=h264&AllowVideoStreamCopy=false"}""",
            PlayMethod.TRANSCODE)
    }
    @Test fun explicitAudioConversionIsNotClaimedAsACopy() = runTest {
        verify("""{"Id":"source","TranscodingUrl":"/video.m3u8?VideoCodec=copy&AudioCodec=aac&AllowAudioStreamCopy=false"}""",
            PlayMethod.TRANSCODE)
    }
    @Test fun capabilityFlagAndUnspecifiedConversionRemainUnknown() = runTest {
        verify("""{"Id":"source","SupportsDirectStream":true,"TranscodingUrl":"/video.m3u8"}""", null)
        verify("""{"Id":"source","TranscodingUrl":"/video.m3u8?VideoCodec=h264&AllowVideoStreamCopy=true"}""", null)
        verify("""{"Id":"source","TranscodingUrl":"/video.m3u8?VideoCodec=copy"}""", null)
    }
}
