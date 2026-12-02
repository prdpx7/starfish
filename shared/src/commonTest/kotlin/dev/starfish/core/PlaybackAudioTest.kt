package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class PlaybackAudioTest {
    private val session = Session("https://media.invalid", "fixture-token", "viewer", "Viewer", "device")
    private val streams = """[
        {"Index":0,"Type":"Video","Codec":"hevc"},
        {"Index":1,"Type":"Audio","Codec":"ac3","Language":"hin","DisplayTitle":"Hindi - Dolby Digital - Stereo"},
        {"Index":2,"Type":"Audio","Codec":"ac3","Language":"eng","DisplayTitle":"English - Dolby Digital - Stereo"}
    ]"""

    private suspend fun negotiate(source: String, audioIndex: Int?): Pair<Playback, JsonObject> {
        var body: JsonObject? = null
        val client = HttpClient(MockEngine { request ->
            body = StarfishJson.parseToJsonElement((request.body as TextContent).text).jsonObject
            respond("""{"MediaSources":[$source],"PlaySessionId":"session"}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        try {
            return Jellyfin(client).playback(session, MediaItem("movie", "Movie"), buildJsonObject {}, audioIndex = audioIndex) to body!!
        } finally { client.close() }
    }

    @Test fun convertedStreamOffersSourceAudioAndAsksTheServerForTheChosenTrack() = runTest {
        val (playback, body) = negotiate("""{"Id":"source","DefaultAudioStreamIndex":1,"TranscodingUrl":"/video.m3u8?AudioStreamIndex=2","MediaStreams":$streams}""", 2)
        assertEquals(2, body["AudioStreamIndex"]?.jsonPrimitive?.int)
        assertEquals(listOf(1, 2), playback.audioChoices.map { it.index })
        assertEquals("English - Dolby Digital - Stereo", playback.audioChoices.last().label)
        assertEquals(2, playback.audioIndex)
    }

    @Test fun progressReportsNameTheServerChosenTrack() = runTest {
        val (playback, _) = negotiate("""{"Id":"source","DefaultAudioStreamIndex":1,"TranscodingUrl":"/video.m3u8","MediaStreams":$streams}""", 2)
        var report: JsonObject? = null
        val client = HttpClient(MockEngine { request ->
            report = StarfishJson.parseToJsonElement((request.body as TextContent).text).jsonObject
            respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        try { Jellyfin(client).report(session, playback, 1_000, false, "Playing/Progress") } finally { client.close() }
        assertEquals(2, report!!["AudioStreamIndex"]?.jsonPrimitive?.int)
    }

    @Test fun serverDefaultIsTheCurrentTrackWhenNoneWasChosen() = runTest {
        val (playback, body) = negotiate("""{"Id":"source","DefaultAudioStreamIndex":1,"TranscodingUrl":"/video.m3u8","MediaStreams":$streams}""", null)
        assertNull(body["AudioStreamIndex"])
        assertEquals(1, playback.audioIndex)
    }

    @Test fun directPlayLeavesTrackChoiceToThePlayer() = runTest {
        val (playback, _) = negotiate("""{"Id":"source","SupportsDirectPlay":true,"DefaultAudioStreamIndex":1,"MediaStreams":$streams}""", null)
        assertTrue(playback.audioChoices.isEmpty())
        assertNull(playback.audioIndex)
    }
}
