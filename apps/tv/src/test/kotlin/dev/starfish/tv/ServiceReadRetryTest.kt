package dev.starfish.tv

import androidx.test.core.app.ApplicationProvider
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiceReadRetryTest {
    @Test fun closedReadConnectionRetriesButAnAmbiguousPostIsNeverRepeated() = runBlocking {
        val server = MockWebServer()
        // Literal IP: the client disables OkHttp route fallback, so "localhost" resolving to ::1 first would fail.
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        try {
            val client = ApplicationProvider.getApplicationContext<StarfishApplication>().client
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody("ready"))
            assertEquals("ready", client.get("http://127.0.0.1:${server.port}/read").bodyAsText())
            assertEquals("GET", server.takeRequest().method)
            assertEquals("GET", server.takeRequest().method)
            assertEquals(2, server.requestCount)

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody("must-not-be-used"))
            runCatching { client.post("http://127.0.0.1:${server.port}/request").bodyAsText() }
                .onSuccess { error("An ambiguous POST was treated as acknowledged") }
            assertEquals("POST", server.takeRequest().method)
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
