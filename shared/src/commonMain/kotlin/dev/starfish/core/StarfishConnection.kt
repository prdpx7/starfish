package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable private data class ProxyConnection(
    val protocol: Int,
    val userId: String,
    val userName: String,
    val token: String,
    val jellyfinPath: String,
    val seerrPath: String,
    val seerrUserId: Int,
    val seerrCookie: String,
)
@Serializable private data class ProxyJellyfinUser(val Id: String)
@Serializable private data class ProxySeerrUser(val id: Int, val jellyfinUserId: String? = null)

/** The enrollment secret is consumed once and never becomes a cache key or saved URL. */
suspend fun connectStarfish(client: HttpClient, connectionUrl: String, deviceId: String): Session {
    try {
        val url = Url(connectionUrl.trim())
        require(url.protocol in listOf(URLProtocol.HTTP, URLProtocol.HTTPS) && url.host.isNotBlank() &&
            url.user.isNullOrEmpty() && url.password.isNullOrEmpty() && url.parameters.isEmpty() &&
            url.fragment.isEmpty() && Regex("^/connect/[A-Za-z0-9_-]{43}$").matches(url.encodedPath))
        val origin = URLBuilder(url).apply { encodedPath = "/" }.buildString().trimEnd('/')
        val connection: ProxyConnection = client.get(url).body()
        require(connection.protocol == 1 && connection.userId.isNotBlank() && connection.userName.isNotBlank() &&
            Regex("[A-Za-z0-9_-]{43}").matches(connection.token) && connection.seerrUserId > 0 &&
            connection.jellyfinPath == "/jellyfin" && connection.seerrPath == "/seerr" &&
            connection.seerrCookie == "connect.sid=${connection.token}")
        val session = Session(origin + connection.jellyfinPath, connection.token, connection.userId,
            connection.userName, deviceId, origin + connection.seerrPath, connection.seerrCookie,
            connection.seerrUserId, proxyOrigin = origin)
        val jellyfin: ProxyJellyfinUser = client.get("${session.server}/Users/Me") {
            header("X-Emby-Token", session.token)
        }.body()
        val seerr: ProxySeerrUser = client.get("${session.seerrUrl}/api/v1/auth/me") {
            header(HttpHeaders.Cookie, session.seerrCookie)
        }.body()
        require(jellyfin.Id == session.userId && seerr.id == session.seerrUserId && seerr.jellyfinUserId == session.userId)
        return session
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // HTTP exceptions contain the request URL, including the private enrollment secret.
        throw IllegalStateException("Could not connect to Starfish. Check the private URL and that Jellyfin and Seerr are available, then retry.")
    }
}
