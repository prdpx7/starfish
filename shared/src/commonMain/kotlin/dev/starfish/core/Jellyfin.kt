package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

val StarfishJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

fun HttpClientConfig<*>.starfishDefaults() {
    expectSuccess = true
    followRedirects = false
    install(ContentNegotiation) { json(StarfishJson) }
    install(HttpTimeout) {
        connectTimeoutMillis = 5_000
        requestTimeoutMillis = 15_000
        socketTimeoutMillis = 15_000
    }
}

fun serverUrl(input: String): String {
    val value = input.trim().trimEnd('/')
    require(value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
        "Include http:// or https:// in the server address."
    }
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

class Jellyfin(private val client: HttpClient, private val deviceName: String = "Android TV") {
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
                parameter("Fields", "Overview,Genres,DateCreated")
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
                parameter("Fields", "Overview,Genres")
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
                parameter("Fields", "Overview,ProviderIds")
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
                parameter("Fields", "Overview,Chapters,MediaStreams,Genres,People,Taglines")
            }
            .body()

    /** Jellyfin's own "more like this" from the viewer's library: shared genres, people and studios. */
    suspend fun similar(s: Session, id: String): List<MediaItem> =
        client
            .get("${s.server}/Items/$id/Similar") {
                authenticate(s)
                parameter("UserId", s.userId)
                parameter("Limit", 16)
                parameter("Fields", "Overview")
            }
            .body<ItemPage>().items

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
        audioIndex: Int? = null,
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
                            put("DeviceProfile", if (!compatible) profile else buildJsonObject {
                                profile.forEach { (key, value) -> put(key, value) }
                                putJsonArray("TranscodingProfiles") {
                                    addJsonObject {
                                        put("Type", "Video"); put("Container", "ts"); put("Protocol", "hls")
                                        put("VideoCodec", "h264"); put("AudioCodec", "aac")
                                        put("Context", "Streaming"); put("MaxAudioChannels", "2")
                                    }
                                }
                            })
                            put("StartTimeTicks", item.resumeTicks)
                            put("IsPlayback", true)
                            if (sourceId != null) put("MediaSourceId", sourceId)
                            // A converted stream carries one audio track; the server must be told which.
                            if (audioIndex != null) put("AudioStreamIndex", audioIndex)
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
                        "This format cannot be played directly on this device. A compatible stream is not available."
                    )
        val url = jellyfinStreamUrl(s.server, if (direct) s.server + path else path)
        val textStreams = source.streams.filter { it.type == "Subtitle" }
        val subtitles = textStreams.take(64).mapNotNull { it.subtitle(s.server) }.distinctBy { it.index }
        val subtitleNotice = when {
            textStreams.isEmpty() -> "Jellyfin has no subtitle tracks for this source."
            textStreams.any { it.deliveryMethod == "External" && subtitles.none { subtitle -> subtitle.index == it.index } } ->
                "Some subtitle tracks cannot be offered by this client. Other tracks and video are still available."
            textStreams.any { it.deliveryMethod == "Encode" } ->
                "Some subtitles require a server-compatible stream rather than local text rendering."
            else -> null
        }
        val playMethod = negotiatedPlayMethod(direct, source, url)
        val audioChoices = if (direct) emptyList() else source.streams.filter { it.type == "Audio" && it.index >= 0 }.take(32)
            .map { AudioChoice(it.index, it.displayTitle.ifBlank { it.language ?: "Audio track ${it.index + 1}" },
                it.language?.takeIf { code -> code.isNotBlank() && code != "und" }, it.channels) }
        return Playback(
            item,
            url,
            source.id,
            info.sessionId,
            source.headers + mapOf("Authorization" to jellyfinAuthorization(s.token, s.deviceId, deviceName)) +
                (if (s.proxyOrigin != null) mapOf("X-Emby-Device-Id" to s.deviceId) else emptyMap()),
            playMethod?.displayName ?: "Server-compatible stream",
            subtitles, source.defaultSubtitleIndex, subtitleNotice, server = s.server, playMethod = playMethod,
            audioChoices = audioChoices,
            audioIndex = (audioIndex ?: source.defaultAudioIndex)?.takeIf { index -> audioChoices.any { it.index == index } },
            compatible = compatible,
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
                    p.playMethod?.let { put("PlayMethod", it.wireValue) }
                    p.audioIndex?.let { put("AudioStreamIndex", it) }
                }
            )
        }
    }

    suspend fun logout(s: Session) {
        client.post("${s.server}/Sessions/Logout") { authenticate(s) }
    }

    private fun HttpRequestBuilder.authenticate(s: Session) {
        header("Authorization", jellyfinAuthorization(s.token, s.deviceId, deviceName))
        if (s.proxyOrigin != null) {
            header("X-Emby-Device-Id", s.deviceId)
            header("X-Emby-Client", "Starfish")
            header("X-Emby-Device-Name", deviceName)
            header("X-Emby-Client-Version", "0.1.0")
        }
    }

    private fun authorization(id: String) = jellyfinAuthorization(null, id, deviceName)
}

/**
 * Jellyfin's `Authorization: MediaBrowser ...` header. Jellyfin 12 accepts the access token only here
 * (it rejects `X-Emby-Token`); 10.x accepts it here too, so this is the one form every server takes.
 */
fun jellyfinAuthorization(token: String?, deviceId: String? = null, deviceName: String? = null): String =
    buildList {
        add("Client=\"Starfish\"")
        deviceName?.let { add("Device=\"$it\"") }
        deviceId?.let { add("DeviceId=\"$it\"") }
        add("Version=\"0.1.0\"")
        token?.let { add("Token=\"$it\"") }
    }.joinToString(", ", prefix = "MediaBrowser ")
