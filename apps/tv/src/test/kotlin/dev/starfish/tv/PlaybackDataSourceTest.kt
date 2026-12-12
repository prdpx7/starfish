@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import dev.starfish.platform.dataSourceFactory

import android.net.Uri
import androidx.media3.datasource.DataSpec
import dev.starfish.core.MediaItem
import dev.starfish.core.Playback
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackDataSourceTest {
    private fun playback(server: MockWebServer): Playback {
        val base = server.url("/jellyfin").toString()
        return Playback(MediaItem("movie", "Fixture"), "$base/video.mp4", "source", "session",
            mapOf("Authorization" to "MediaBrowser Token=\"fixture-viewer\""), "Direct play", server = base)
    }

    @Test fun videoSubtitleAndHlsChildRequestsUseHeadersNotQueryCredentials() {
        MockWebServer().use { server ->
            val p = playback(server)
            val factory = p.dataSourceFactory(OkHttpClient())
            for (path in listOf("video.mp4", "Stream.srt", "segment.ts")) {
                server.enqueue(MockResponse().setBody("fixture"))
                val source = factory.createDataSource()
                try {
                    source.open(DataSpec(Uri.parse("${p.server}/$path?ApiKey=fixture&access_token=fixture&segment=7")))
                    assertEquals(1, source.read(ByteArray(1), 0, 1))
                } finally { source.close() }
                val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("/jellyfin/$path?segment=7", request.path)
                assertEquals("fixture-viewer", tokenOf(request.getHeader("Authorization")))
            }
        }
    }

    @Test fun foreignOriginBaseEscapeAndEncodedTraversalAreRejectedBeforeAnyHttpRequest() {
        MockWebServer().use { server ->
            val p = playback(server)
            for (path in listOf(server.url("/seerr/segment.ts").toString(),
                "${p.server}/%252e%252e%252fseerr/segment.ts",
                p.url.replace("localhost", "127.0.0.1"))) {
                val source = p.dataSourceFactory(OkHttpClient()).createDataSource()
                try {
                    source.open(DataSpec(Uri.parse(path)))
                    fail("Unsafe media request was accepted")
                } catch (e: IOException) {
                    assertFalse(e.toString().contains("fixture-viewer"))
                    assertNull(e.cause)
                } finally { source.close() }
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun redirectDoesNotCarryViewerHeadersToAnotherService() {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", other.url("/other/")))
                val p = playback(server)
                val source = p.dataSourceFactory(OkHttpClient()).createDataSource()
                try {
                    source.open(DataSpec(Uri.parse(p.url)))
                    fail("Redirect unexpectedly followed")
                } catch (_: IOException) {
                    assertEquals(1, server.requestCount)
                    assertEquals(0, other.requestCount)
                } finally { source.close() }
            }
        }
    }
}
