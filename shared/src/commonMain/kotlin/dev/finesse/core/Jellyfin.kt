package dev.finesse.core

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

val FinesseJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

fun HttpClientConfig<*>.finesseDefaults() {
    expectSuccess = true
    followRedirects = false
    HttpResponseValidator {
        handleResponseExceptionWithRequest { cause, request ->
            val response = (cause as? ResponseException)?.response
            if (response != null && request.url.encodedPath.startsWith("/v1/")) {
                val body = response.bodyAsText()
                val error =
                    if (body.length < 4096)
                        runCatching {
                                FinesseJson.parseToJsonElement(body)
                                    .jsonObject["error"]
                                    ?.jsonPrimitive
                                    ?.content
                            }
                            .getOrNull()
                    else null
                if (error != null && error.length < 300) throw IllegalStateException(error)
            }
        }
    }
    install(ContentNegotiation) { json(FinesseJson) }
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        requestTimeoutMillis = 15_000
        socketTimeoutMillis = 15_000
    }
}

fun serverUrl(input: String): String {
    val value = input.trim().trimEnd('/')
    val url = Url(value)
    require(url.protocol == URLProtocol.HTTPS || url.protocol == URLProtocol.HTTP) {
        "Use an http:// or https:// server address."
    }
    require(
        url.host.isNotBlank() &&
            url.user.isNullOrEmpty() &&
            url.password.isNullOrEmpty() &&
            url.fragment.isEmpty() &&
            url.parameters.isEmpty()
    ) {
        "Use a server address without credentials, query or fragment."
    }
    return value
}

@Serializable
private data class Login(
    @SerialName("Username") val username: String,
    @SerialName("Pw") val password: String,
)

@Serializable
private data class User(@SerialName("Id") val id: String, @SerialName("Name") val name: String)

@Serializable
private data class LoginResult(
    @SerialName("AccessToken") val token: String,
    @SerialName("User") val user: User,
)

class Jellyfin(private val client: HttpClient) {
    suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        val base = serverUrl(server)
        val result: LoginResult =
            client
                .post("$base/Users/AuthenticateByName") {
                    header("Authorization", authorization(deviceId))
                    contentType(ContentType.Application.Json)
                    setBody(Login(username.trim(), password))
                }
                .body()
        return Session(base, result.token, result.user.id, result.user.name, deviceId)
    }

    suspend fun library(s: Session, start: Int = 0, favorites: Boolean = false): ItemPage =
        client
            .get("${s.server}/Items") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("Recursive", true)
                parameter("IncludeItemTypes", "Movie,Series")
                parameter("SortBy", "DateCreated")
                parameter("SortOrder", "Descending")
                parameter("Limit", 40)
                parameter("StartIndex", start)
                parameter("Fields", "Overview")
                parameter("EnableTotalRecordCount", true)
                if (favorites) parameter("Filters", "IsFavorite")
            }
            .body()

    suspend fun resume(s: Session): ItemPage =
        client
            .get("${s.server}/UserItems/Resume") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("Limit", 16)
                parameter("MediaTypes", "Video")
                parameter("Fields", "Overview")
            }
            .body()

    suspend fun search(s: Session, query: String): ItemPage =
        client
            .get("${s.server}/Items") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("Recursive", true)
                parameter("IncludeItemTypes", "Movie,Series")
                parameter("SearchTerm", query)
                parameter("Limit", 40)
                parameter("Fields", "Overview")
            }
            .body()

    suspend fun favorite(s: Session, item: MediaItem): UserData =
        client
            .request("${s.server}/Users/${s.userId}/FavoriteItems/${item.id}") {
                authenticate(s)
                method = if (item.userData.favorite) HttpMethod.Delete else HttpMethod.Post
            }
            .body()

    suspend fun item(s: Session, id: String): MediaItem =
        client
            .get("${s.server}/Items/$id") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("Fields", "Overview")
            }
            .body()

    suspend fun seasons(s: Session, seriesId: String): SeasonPage =
        client
            .get("${s.server}/Shows/$seriesId/Seasons") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("IsMissing", false)
                parameter("EnableImages", false)
                parameter("EnableUserData", false)
            }
            .body()

    suspend fun episodes(s: Session, seriesId: String, seasonId: String, start: Int = 0): ItemPage =
        client
            .get("${s.server}/Shows/$seriesId/Episodes") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("Fields", "Overview")
                parameter("SeasonId", seasonId)
                parameter("StartIndex", start)
                parameter("IsMissing", false)
                parameter("Limit", 40)
            }
            .body()

    suspend fun following(s: Session, current: MediaItem): EpisodeContinuation? {
        val seriesId = current.seriesId ?: return null
        val page: ItemPage =
            client
                .get("${s.server}/Shows/$seriesId/Episodes") {
                    authenticate(s)
                    parameter("UserId", s.userId)
                    parameter("StartItemId", current.id)
                    parameter("IsMissing", false)
                    parameter("Limit", 2)
                    parameter("Fields", "Overview")
                }
                .body()
        return followingEpisode(current, page.items)
    }

    suspend fun playback(
        s: Session,
        item: MediaItem,
        profile: JsonObject,
        compatible: Boolean = false,
        sourceId: String? = null,
    ): Playback {
        val info: PlaybackInfo =
            client
                .post("${s.server}/Items/${item.id}/PlaybackInfo") {
                    authenticate(s)
                    parameter("UserId", s.userId)
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("UserId", s.userId)
                            put("DeviceProfile", profile)
                            put("StartTimeTicks", item.resumeTicks)
                            put("IsPlayback", true)
                            if (sourceId != null) put("MediaSourceId", sourceId)
                            put("AutoOpenLiveStream", true)
                            put("EnableDirectPlay", !compatible)
                            put("EnableDirectStream", !compatible)
                            put("EnableTranscoding", true)
                            put("MaxStreamingBitrate", if (compatible) 20_000_000 else 200_000_000)
                        }
                    )
                }
                .body()
        val source =
            (if (sourceId == null) info.sources.firstOrNull()
            else info.sources.find { it.id == sourceId })
                ?: error(
                    "No playable source was returned. Check the item and your Jellyfin playback permissions."
                )
        val direct = source.directPlay && !compatible
        val path =
            if (direct) "/Videos/${item.id}/stream?Static=true&MediaSourceId=${source.id}"
            else
                source.transcodingUrl
                    ?: error(
                        "This format cannot be played directly on this TV. A compatible stream is not available."
                    )
        val address = if (path.startsWith('/')) s.server + path else path
        val builder = URLBuilder(address)
        for (name in listOf("api_key", "access_token", "token")) builder.parameters.remove(name)
        val url = builder.buildString()
        require(
            Url(url).host == Url(s.server).host &&
                Url(url).port == Url(s.server).port &&
                Url(url).protocol == Url(s.server).protocol
        ) {
            "The server returned a stream on an unexpected origin."
        }
        return Playback(
            item,
            url,
            source.id,
            info.sessionId,
            source.headers + mapOf("X-Emby-Token" to s.token),
            if (direct) "Direct play" else "Server-compatible stream",
        )
    }

    suspend fun report(s: Session, p: Playback, positionMs: Long, paused: Boolean, event: String) {
        require(event in setOf("Playing", "Playing/Progress", "Playing/Stopped"))
        client.post("${s.server}/Sessions/$event") {
            authenticate(s)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("ItemId", p.item.id)
                    put("MediaSourceId", p.sourceId)
                    put("PlaySessionId", p.playSessionId)
                    put("PositionTicks", positionMs * 10_000)
                    put("IsPaused", paused)
                    put("CanSeek", true)
                    put("PlayMethod", if (p.method == "Direct play") "DirectPlay" else "Transcode")
                }
            )
        }
    }

    suspend fun logout(s: Session) {
        client.post("${s.server}/Sessions/Logout") { authenticate(s) }
    }

    private fun HttpRequestBuilder.authenticate(s: Session) {
        header("X-Emby-Token", s.token)
        header("Authorization", authorization(s.deviceId))
    }

    private fun authorization(id: String) =
        "MediaBrowser Client=\"Finesse\", Device=\"Android TV\", DeviceId=\"$id\", Version=\"0.1.0\""
}
