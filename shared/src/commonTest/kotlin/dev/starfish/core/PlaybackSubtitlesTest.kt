package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.*

class PlaybackSubtitlesTest {
    private val s = Session("https://media.example/jellyfin", "fixture-viewer-token", "viewer", "Viewer", "device")

    private suspend fun playback(response: String, source: String? = null): Playback {
        val client = HttpClient(MockEngine { request ->
            assertEquals("media.example", request.url.host)
            assertEquals(s.token, tokenOf(request.headers["Authorization"]))
            respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        return try { Jellyfin(client).playback(s, MediaItem("movie", "Fixture movie"), buildJsonObject {}, sourceId = source) }
        finally { client.close() }
    }

    @Test fun jellyfinDeliversSubtitleIndexZeroSeparatelyFromDirectVideo() = runTest {
        val p = playback("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true,"DefaultSubtitleStreamIndex":0,"MediaStreams":[
            {"Type":"Subtitle","Index":0,"Codec":"subrip","Language":"eng","DisplayTitle":"English - External","DeliveryMethod":"External","DeliveryUrl":"/Videos/movie/source/Subtitles/0/0/Stream.srt?ApiKey=fixture-url-token&copyTimestamps=true"},
            {"Type":"Video","Index":1,"Codec":"h264"}]}]}""")
        assertEquals("Direct play", p.method)
        assertEquals(0, p.defaultSubtitleIndex)
        val track = p.subtitles.single()
        assertEquals(0, track.index)
        assertEquals("eng", track.language)
        assertEquals("application/x-subrip", track.mimeType)
        assertEquals("English - External", track.label)
        assertEquals("https://media.example/jellyfin/Videos/movie/source/Subtitles/0/0/Stream.srt?copyTimestamps=true", track.url)
        assertFalse(track.url.contains("token"))
        assertEquals(s.token, tokenOf(p.headers["Authorization"]))
        assertNull(p.subtitleNotice)
    }

    @Test fun selectedEditionAndNegotiatedFormatControlSubtitlesNotTheOriginalCodec() = runTest {
        val p = playback("""{"MediaSources":[
            {"Id":"hd","SupportsDirectPlay":true,"MediaStreams":[{"Type":"Subtitle","Index":0,"DeliveryMethod":"External","DeliveryUrl":"/wrong/Stream.srt"}]},
            {"Id":"uhd","TranscodingUrl":"/Videos/movie/master.m3u8?ApiKey=fixture-url-token&PlaySessionId=play","DefaultSubtitleStreamIndex":7,"MediaStreams":[
            {"Type":"Subtitle","Index":7,"Codec":"ass","Language":"fra","IsForced":true,"IsHearingImpaired":true,"DeliveryMethod":"External","DeliveryUrl":"/Videos/movie/uhd/Subtitles/7/0/Stream.vtt?api_key=fixture-url-token"}]}]}""", "uhd")
        assertFalse(p.url.contains("ApiKey"))
        assertEquals("play", Url(p.url).parameters["PlaySessionId"])
        assertEquals("Server-compatible stream", p.method)
        assertEquals(7, p.subtitles.single().index)
        assertEquals(7, p.defaultSubtitleIndex)
        assertEquals("text/vtt", p.subtitles.single().mimeType)
        assertTrue(p.subtitles.single().forced)
        assertTrue(p.subtitles.single().hearingImpaired)
    }

    @Test fun serverOffPreferenceIsNotReplacedByTheFirstAvailableTrack() = runTest {
        val p = playback("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true,"DefaultSubtitleStreamIndex":-1,"MediaStreams":[
            {"Type":"Subtitle","Index":3,"DeliveryMethod":"External","DeliveryUrl":"/Videos/movie/source/Subtitles/3/0/Stream.srt"}]}]}""")
        assertEquals(-1, p.defaultSubtitleIndex)
        assertEquals(3, p.subtitles.single().index)
    }

    @Test fun unsafeOrUnsupportedSubtitleDoesNotBlockVideoOrReceiveViewerCredentials() = runTest {
        for (url in listOf("https://foreign.example/Stream.srt", "//foreign.example/Stream.srt",
            "https://viewer:password@media.example/jellyfin/Stream.srt", "/../seerr/Stream.srt", "/%2e%2e/seerr/Stream.srt", "/Videos/movie/Stream.pgs")) {
            val p = playback("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true,"MediaStreams":[
                {"Type":"Subtitle","Index":0,"DeliveryMethod":"External","DeliveryUrl":"$url"}]}]}""")
            assertEquals("Direct play", p.method)
            assertTrue(p.subtitles.isEmpty(), url)
            assertNotNull(p.subtitleNotice)
            assertFalse(p.subtitleNotice!!.contains("password"))
        }
    }

    @Test fun emptyAndEmbeddedTracksDoNotInventSidecarDownloads() = runTest {
        val empty = playback("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true}]}""")
        assertTrue(empty.subtitles.isEmpty())
        assertTrue(empty.subtitleNotice!!.contains("no subtitle tracks"))
        val embedded = playback("""{"MediaSources":[{"Id":"source","SupportsDirectPlay":true,"MediaStreams":[
            {"Type":"Subtitle","Index":2,"DeliveryMethod":"Embed","Codec":"subrip"}]}]}""")
        assertTrue(embedded.subtitles.isEmpty())
        assertNull(embedded.subtitleNotice)
    }

    @Test fun encodedSeparatorsAndRepeatedEncodingCannotEscapeTheServiceBase() {
        for (path in listOf("/%2e%2e%2fseerr/Stream.srt", "/%2e%2e%5cseerr/Stream.srt",
            "/%252e%252e%252fseerr/Stream.srt", "/Videos\\\\..\\\\..\\\\seerr/Stream.srt")) {
            assertFailsWith<IllegalArgumentException>(path) { jellyfinStreamUrl(s.server, path) }
        }
        assertEquals("https://media.example/jellyfin/Videos/movie/Stream.srt?name=100%25",
            jellyfinStreamUrl(s.server, "/Videos/movie/Stream.srt?name=100%25"))
    }

    @Test fun signedUrlsAreSanitizedCaseInsensitivelyWithoutDuplicatingTheBasePath() {
        val path = "/jellyfin/Videos/movie/master.m3u8?ApiKey=a&API_KEY=b&access_token=c&X-Emby-Token=d&Authorization=e&PlaySessionId=play#token"
        assertEquals("https://media.example/jellyfin/Videos/movie/master.m3u8?PlaySessionId=play", jellyfinStreamUrl(s.server, path))
        assertFailsWith<IllegalArgumentException> { jellyfinStreamUrl(s.server, "https://media.example/seerr/Stream.srt") }
    }
}
