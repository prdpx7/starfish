package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString

class StarfishConnectionTest {
    private val secret = "c".repeat(43)
    private val token = "a".repeat(43)
    private val bootstrap = """{"protocol":1,"userId":"viewer","userName":"Viewer","token":"$token","jellyfinPath":"/jellyfin","seerrPath":"/seerr","seerrUserId":7,"seerrCookie":"connect.sid=$token"}"""
    @Test fun privateUrlBecomesVerifiedOpaqueSessionWithoutPersistingEnrollmentSecret() = runTest {
        val calls = mutableListOf<String>()
        val c = HttpClient(MockEngine { req ->
            calls += req.url.encodedPath
            val body = when(req.url.encodedPath) {
                "/connect/$secret" -> { assertFalse(req.headers.contains("Cookie")); bootstrap }
                "/jellyfin/Users/Me" -> { assertEquals(token,req.headers["X-Emby-Token"]); assertFalse(req.headers.contains("Cookie")); """{"Id":"viewer"}""" }
                "/seerr/api/v1/auth/me" -> { assertEquals("connect.sid=$token",req.headers["Cookie"]); assertFalse(req.headers.contains("X-Emby-Token")); """{"id":7,"jellyfinUserId":"viewer"}""" }
                else -> error("Unexpected request")
            }
            respond(body,headers=headersOf(HttpHeaders.ContentType,"application/json"))
        }) { starfishDefaults() }
        try {
            val s = connectStarfish(c,"http://fixture.invalid/connect/$secret","device")
            assertEquals("http://fixture.invalid/jellyfin",s.server)
            assertEquals("http://fixture.invalid",s.proxyOrigin)
            assertTrue(s.seerrConnected)
            assertFalse(StarfishJson.encodeToString(s).contains(secret))
            assertEquals(3,calls.size)
        } finally { c.close() }
    }
    @Test fun mismatchedViewerAndUntrustedServicePathsAreRejectedWithoutLeakingPrivateUrl() = runTest {
        for (data in listOf(bootstrap,bootstrap.replace("/seerr","https://foreign.invalid"))) {
            val c = HttpClient(MockEngine { req ->
                respond(if(req.url.encodedPath.startsWith("/connect/")) data else """{"Id":"wrong","id":8,"jellyfinUserId":"wrong"}""",
                    headers=headersOf(HttpHeaders.ContentType,"application/json"))
            }) { starfishDefaults() }
            try {
                val e=assertFailsWith<IllegalStateException>{connectStarfish(c,"http://fixture.invalid/connect/$secret","device")}
                assertFalse(e.toString().contains(secret))
                assertNull(e.cause)
            } finally { c.close() }
        }
    }
    @Test fun invalidOrRejectedUrlNeverExposesEnrollmentSecretInError() = runTest {
        var calls=0
        val c=HttpClient(MockEngine { calls++; respond("",HttpStatusCode.Unauthorized) }){starfishDefaults()}
        try {
            for(url in listOf("http://viewer:password@fixture.invalid/connect/$secret","http://fixture.invalid/connect/$secret?token=x","http://fixture.invalid/connect/$secret")) {
                val e=assertFailsWith<IllegalStateException>{connectStarfish(c,url,"device")}
                assertFalse(e.toString().contains(secret))
            }
            assertEquals(1,calls)
        } finally {c.close()}
    }
}
