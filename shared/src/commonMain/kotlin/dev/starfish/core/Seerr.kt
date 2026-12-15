package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import io.ktor.client.plugins.timeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.TimeMark
import kotlin.time.TimeSource

class SeerrException(message: String, val expired: Boolean = false) : IllegalStateException(message)

@Serializable private data class SeerrLogin(val username: String, val password: String)
@Serializable private data class SeerrUser(val id: Int, val jellyfinUserId: String? = null, val permissions: Int = 0)
@Serializable private data class RequestServer(val id: Int, val name: String, val is4k: Boolean = false, val isDefault: Boolean = false)
@Serializable private data class RequestProfile(val id: Int, val name: String)
@Serializable private data class RequestServerDetails(val profiles: List<RequestProfile> = emptyList())
data class MovieRequestProfile(val serverId: Int, val profileId: Int, val serverName: String, val name: String)
@Serializable private data class SeerrRadarrSetting(
    val hostname: String = "", val port: Int = 0, val apiKey: String = "", val useSsl: Boolean = false,
    val baseUrl: String = "", val isDefault: Boolean = false, val is4k: Boolean = false,
)
@Serializable private data class SeerrSeason(val seasonNumber: Int)
@Serializable private data class SeerrMedia(
    val tmdbId: Int = 0,
    val tvdbId: Int? = null,
    val status: Int = 1,
    val status4k: Int = 1,
    val jellyfinMediaId: String? = null,
    val jellyfinMediaId4k: String? = null,
    val requests: List<SeerrRequest> = emptyList(),
    val downloadStatus: List<SeerrDownload> = emptyList(),
    val downloadStatus4k: List<SeerrDownload> = emptyList(),
)
@Serializable private data class SeerrTitle(
    val id: Int,
    val mediaType: String = "",
    val title: String? = null,
    val name: String? = null,
    val overview: String = "",
    val releaseDate: String = "",
    val firstAirDate: String = "",
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val mediaInfo: SeerrMedia? = null,
    val seasons: List<SeerrSeason> = emptyList(),
    val imdbId: String? = null,
    val voteAverage: Double? = null,
) {
    fun catalog(type: String = mediaType, userId: Int? = null) = CatalogTitle(
        id, title ?: name ?: "Untitled", type, overview,
        (releaseDate.ifBlank { firstAirDate }).take(4), posterPath, backdropPath,
        status = mediaInfo?.status,
        seasons = seasons.map { it.seasonNumber }.filter { it > 0 }.distinct().sorted(),
        tvdbId = mediaInfo?.tvdbId,
        mappedLibraryId = mediaInfo?.jellyfinMediaId,
        imdbId = imdbId,
        rating = voteAverage,
        requestId = mediaInfo?.requests?.firstOrNull {
            userId != null && it.requestedBy?.id == userId && !it.is4k && it.status in setOf(1, 2, 4, 5)
        }?.id,
    )
}
@Serializable private data class SeerrResults(val results: List<SeerrTitle> = emptyList())
@Serializable private data class SeerrRequest(
    val id: Int,
    val status: Int,
    val type: String = "movie",
    val media: SeerrMedia = SeerrMedia(),
    val requestedBy: SeerrUser? = null,
    val is4k: Boolean = false,
    val seasons: List<SeerrSeason> = emptyList(),
    val createdAt: String? = null,
    val updatedAt: String = "",
)
@Serializable private data class SeerrRequests(val results: List<SeerrRequest> = emptyList())
@Serializable private data class NewRequest(val mediaType: String, val mediaId: Int, val seasons: List<Int>,
    val serverId: Int? = null, val profileId: Int? = null)

class Seerr(private val client: HttpClient) {
    private val submission = Mutex()
    private val metadataLock = Mutex()
    private data class TitleMetadata(val title: CatalogTitle, val at: TimeMark)
    private val metadata = linkedMapOf<String, TitleMetadata>()
    private var metadataGeneration = 0L

    suspend fun login(session: Session, server: String, username: String, password: String): Session = call {
        val base = serverUrl(server)
        val response = client.post("$base/api/v1/auth/jellyfin") {
            contentType(ContentType.Application.Json)
            setBody(SeerrLogin(username.trim(), password))
        }
        val user: SeerrUser = response.body()
        val cookie = response.headers.getAll(HttpHeaders.SetCookie).orEmpty()
            .map { it.substringBefore(';') }
            .singleOrNull { it.startsWith("connect.sid=") && it.length > "connect.sid=".length }
            ?: throw SeerrException("Seerr didn’t sign you in.")
        val signedIn = session.copy(seerrUrl = base, seerrCookie = cookie, seerrUserId = user.id)
        if (user.id <= 0 || user.jellyfinUserId != session.userId) {
            runCatching { logout(signedIn) }
            throw SeerrException("This Seerr account isn’t your Jellyfin account.")
        }
        verify(signedIn)
        signedIn
    }

    private suspend fun verify(s: Session): SeerrUser {
        val user: SeerrUser = client.get(endpoint(s, "/auth/me")) { authorize(s) }.body()
        if (user.id != s.seerrUserId || user.jellyfinUserId != s.userId)
            throw SeerrException("Seerr is signed in as a different account. Connect Seerr again.", true)
        return user
    }

    suspend fun movieRequestProfiles(s: Session): List<MovieRequestProfile> = call {
        val user = verify(s)
        // Seerr 3.3: ADMIN=2, REQUEST_ADVANCED=8192. Other viewers get the server default and nothing to choose;
        // Seerr would answer 403. The server still enforces the request policy either way.
        if (user.permissions and (2 or 8192) == 0) return@call emptyList()
        val servers: List<RequestServer> = client.get(endpoint(s, "/service/radarr")) { authorize(s) }.body()
        val server = servers.singleOrNull { it.isDefault && !it.is4k }
            ?: error("A default movie server is not configured in Seerr.")
        val details: RequestServerDetails = client.get(endpoint(s, "/service/radarr/${server.id}")) { authorize(s) }.body()
        details.profiles.take(64).map { MovieRequestProfile(server.id, it.id, server.name, it.name) }
    }

    /**
     * The movie server Seerr already uses, so an owner never types Radarr's address or key.
     * Admin only: Seerr returns its service keys to administrators alone. Null when there is none.
     */
    suspend fun radarrConnection(s: Session): ApiConnection? = call {
        val user = verify(s)
        if (user.permissions and 2 == 0) return@call null
        val servers: List<SeerrRadarrSetting> = client.get(endpoint(s, "/settings/radarr")) { authorize(s) }.body()
        val server = servers.firstOrNull { it.isDefault && !it.is4k } ?: return@call null
        if (server.hostname.isBlank() || server.apiKey.isBlank() || server.port !in 1..65535) return@call null
        val base = server.baseUrl.trim().trimEnd('/').let { if (it.isEmpty() || it.startsWith("/")) it else "/$it" }
        val host = reachableFromHere(server.hostname, s.seerrUrl)
        ApiConnection("${if (server.useSsl) "https" else "http"}://$host:${server.port}$base", server.apiKey)
    }

    suspend fun discover(s: Session, query: String): CatalogPage = call {
        val data: SeerrResults = client.get(endpoint(s, if (query.isBlank()) "/discover/movies" else "/search")) {
            authorize(s)
            parameter("page", 1)
            if (query.isNotBlank()) url {
                encodedParameters.append("query", query.trim().take(200).encodeURLParameter(spaceToPlus = false))
            }
        }.body()
        val titles = data.results.filter { query.isBlank() || it.mediaType in setOf("movie", "tv") }
        CatalogPage(withoutBareDuplicates(titles).take(20).map { it.catalog(if (query.isBlank()) "movie" else it.mediaType) })
    }

    /**
     * TMDB often holds a stub of a well-known film: same name, no poster, no date. Next to the real entry it
     * only looks like a broken card, so it is dropped. A bare entry with no better twin stays: it may be the
     * only record of a small film.
     */
    private fun withoutBareDuplicates(titles: List<SeerrTitle>): List<SeerrTitle> {
        fun SeerrTitle.label() = (title ?: name).orEmpty().trim().lowercase()
        fun SeerrTitle.bare() = posterPath.isNullOrBlank() && releaseDate.isBlank() && firstAirDate.isBlank()
        val dressed = titles.filterNot { it.bare() }.map { it.label() }.toSet()
        return titles.filterNot { it.bare() && it.label() in dressed }
    }

    /**
     * TMDB recommendations through Seerr, the same list Seerr shows under a title. Under a library title, titles
     * already in the library (status 5) are left to Jellyfin's own "more like this"; a request page passes
     * [includeAvailable] so its row can lead back into the library too.
     */
    suspend fun recommendations(s: Session, type: String, tmdbId: Int, includeAvailable: Boolean = false): List<CatalogTitle> = call {
        require(type in setOf("movie", "tv") && tmdbId > 0)
        val data: SeerrResults = client.get(endpoint(s, "/$type/$tmdbId/recommendations")) {
            authorize(s)
            parameter("page", 1)
            timeout { requestTimeoutMillis = 10_000 }
        }.body()
        data.results.filter { (includeAvailable || it.mediaInfo?.status != 5) && (it.title ?: it.name) != null }
            .take(16).map { it.catalog(type, s.seerrUserId) }
    }

    private suspend fun title(s: Session, type: String, id: Int, timeoutMillis: Long = 15_000): SeerrTitle {
        require(type in setOf("movie", "tv") && id > 0) { "Choose a valid movie or series." }
        val result: SeerrTitle = client.get(endpoint(s, "/$type/$id")) {
            authorize(s)
            timeout { requestTimeoutMillis = timeoutMillis }
        }.body()
        check(result.id == id) { "Seerr returned a different media identity. Check again." }
        return result
    }

    suspend fun detail(s: Session, item: CatalogTitle): CatalogTitle = call {
        title(s, item.type, item.id).catalog(item.type, s.seerrUserId)
    }

    suspend fun requests(s: Session, start: Int = 0): RequestPage = call {
        require(start >= 0) { "Choose a valid request page." }
        val page: SeerrRequests = coroutineScope {
            val verified = async { verify(s) }
            val page = async {
                client.get(endpoint(s, "/user/${s.seerrUserId}/requests")) {
                    authorize(s)
                    parameter("take", 20)
                    parameter("skip", start)
                }.body<SeerrRequests>()
            }
            verified.await()
            page.await()
        }
        val owned = page.results.take(20).filter { it.requestedBy?.id == s.seerrUserId }
        // Titles are mostly cached; the rest go out together (OkHttp caps parallel calls per host).
        val items = coroutineScope { owned.map { async { status(s, it) } }.map { it.await() } }
        RequestPage(items, if (page.results.size >= 20) start + 20 else null)
    }

    suspend fun ownedRequest(s: Session, id: Int): RequestStatus = call {
        require(id > 0)
        val request: SeerrRequest = coroutineScope {
            val verified = async { verify(s) }
            val request = async { client.get(endpoint(s, "/request/$id")) { authorize(s) }.body<SeerrRequest>() }
            verified.await()
            request.await()
        }
        check(request.id == id) { "Seerr returned a different request identity. Check again." }
        checkOwner(s, request)
        status(s, request)
    }

    private fun checkOwner(s: Session, request: SeerrRequest) {
        if (request.requestedBy?.id != s.seerrUserId)
            throw SeerrException("This request belongs to another profile.")
    }

    private suspend fun status(s: Session, r: SeerrRequest): RequestStatus {
        val key = "${s.seerrUrl}:${s.seerrUserId}:${r.type}:${r.media.tmdbId}"
        val (generation, cached) = metadataLock.withLock {
            metadataGeneration to metadata[key]?.takeIf { it.at.elapsedNow().inWholeMinutes < 5 }?.title
        }
        var metadataUnavailable = false
        val fetched = cached ?: try {
            title(s, r.type, r.media.tmdbId, timeoutMillis = 3_000).catalog(r.type, s.seerrUserId).also { title ->
                metadataLock.withLock {
                    if (generation != metadataGeneration) return@withLock
                    metadata.entries.removeAll { it.value.at.elapsedNow().inWholeMinutes >= 5 }
                    if (metadata.size >= 64) metadata.remove(metadata.keys.first())
                    metadata[key] = TitleMetadata(title, TimeSource.Monotonic.markNow())
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is ResponseException && e.response.status.value in setOf(401, 403)) throw e
            null
        }
        val title = fetched ?: run {
            metadataUnavailable = true
            CatalogTitle(r.media.tmdbId, "${if (r.type == "tv") "TV" else "Movie"} request #${r.id}", r.type)
        }
        val availability = if (r.is4k) r.media.status4k else r.media.status
        val stage = when {
            r.status == 1 -> "approval"
            r.status == 3 -> "denied"
            r.status == 4 -> "failed"
            r.status !in setOf(2, 5) -> "unknown"
            availability in setOf(4, 5) -> "available_unconfirmed"
            availability == 3 -> "acquiring"
            else -> "requested"
        }
        return RequestStatus(
            r.id, r.media.tmdbId, r.type, title.name, title.overview, stage,
            evidence = listOf(when (r.status) {
                1 -> "Seerr is waiting for an owner to approve this request."
                2 -> "Seerr approved this request. The steps below follow the download and import."
                3 -> "Seerr reports that this request was declined."
                4 -> "Seerr reports that this request failed. Check it in Seerr before you retry."
                5 -> "Seerr marks this request complete. Play appears when Jellyfin has it in your library."
                else -> "Seerr returned a status Starfish doesn’t know. Check the request in Seerr."
            }),
            updatedAt = r.updatedAt, requestedAt = r.createdAt, posterPath = title.posterPath,
            seasons = r.seasons.map { it.seasonNumber }.distinct().sorted(),
            is4k = r.is4k, tvdbId = r.media.tvdbId, imdbId = title.imdbId, metadataUnavailable = metadataUnavailable,
            mappedLibraryId = if (r.is4k) r.media.jellyfinMediaId4k else r.media.jellyfinMediaId,
            // Several entries (e.g. a re-grab) make progress ambiguous; show none rather than guess.
            seerrDownload = (if (r.is4k) r.media.downloadStatus4k else r.media.downloadStatus).singleOrNull(),
        )
    }

    suspend fun request(s: Session, item: CatalogTitle, seasons: List<Int>, profile: MovieRequestProfile? = null): RequestReceipt = submission.withLock {
        call {
            require(item.type in setOf("movie", "tv") && item.id > 0)
            require(item.type != "tv" || (seasons.isNotEmpty() && seasons.all { it in 0..100 })) {
                "Select seasons explicitly."
            }
            verify(s)
            val current = title(s, item.type, item.id)
            require(item.type != "tv" || seasons.all { n -> current.seasons.any { it.seasonNumber == n } }) {
                "Choose seasons listed for this series."
            }
            existing(s, current, item.type, seasons)?.let { return@call RequestReceipt(it.id, it.status) }
            if (profile != null) {
                require(item.type == "movie") { "A movie quality profile can’t be used for a series." }
                check(movieRequestProfiles(s).any { it.serverId == profile.serverId && it.profileId == profile.profileId }) {
                    "This quality profile no longer exists. Choose another."
                }
            }
            try {
                val accepted: SeerrRequest = client.post(endpoint(s, "/request")) {
                    authorize(s)
                    contentType(ContentType.Application.Json)
                    setBody(NewRequest(item.type, item.id, seasons.distinct().sorted(), profile?.serverId, profile?.profileId))
                }.body()
                checkOwner(s, accepted)
                check(accepted.id > 0 && accepted.media.tmdbId == item.id && accepted.type == item.type && !accepted.is4k) {
                    "Seerr didn’t confirm which title you requested. Check Requests."
                }
                RequestReceipt(accepted.id, accepted.status)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Reconcile a lost acknowledgment, but never repeat the POST automatically.
                val found = existing(s, title(s, item.type, item.id), item.type, seasons)
                if (found != null) RequestReceipt(found.id, found.status)
                else throw SeerrException("Seerr didn’t confirm the request. Check Requests before you try again.")
            }
        }
    }

    private fun existing(s: Session, title: SeerrTitle, type: String, seasons: List<Int>): SeerrRequest? {
        val active = title.mediaInfo?.requests.orEmpty().filter { !it.is4k && it.status in setOf(1, 2, 4, 5) }
        val own = active.firstOrNull {
            it.requestedBy?.id == s.seerrUserId && (type == "movie" || it.seasons.map { s -> s.seasonNumber }.containsAll(seasons))
        }
        if (own != null) return own
        if (active.any { type == "movie" || it.seasons.any { s -> s.seasonNumber in seasons } })
            throw SeerrException("An existing request already covers this selection. Check its status instead of submitting another copy.")
        return null
    }

    suspend fun logout(s: Session) {
        metadataLock.withLock { metadata.clear(); metadataGeneration++ }
        if (s.seerrUrl != null && s.seerrCookie != null)
            client.post(endpoint(s, "/auth/logout")) { authorize(s) }
    }

    private fun endpoint(s: Session, path: String) =
        requireNotNull(s.seerrUrl) { "Connect Seerr to discover and request titles." } + "/api/v1" + path

    private fun HttpRequestBuilder.authorize(s: Session) {
        header(HttpHeaders.Cookie, requireNotNull(s.seerrCookie))
    }

    private suspend fun <T> call(work: suspend () -> T): T = try {
        work()
    } catch (e: ResponseException) {
        if (e.response.status.value == 401) metadataLock.withLock { metadata.clear(); metadataGeneration++ }
        throw when (e.response.status.value) {
            401 -> SeerrException("Your Seerr session expired. Connect Seerr again in Settings. Your library still works.", true)
            403 -> SeerrException("Your Seerr account isn’t allowed to do this.")
            400 -> {
                val message = runCatching {
                    StarfishJson.parseToJsonElement(e.response.bodyAsText()).jsonObject["message"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()?.take(200)
                SeerrException("Seerr rejected this request${message?.let { ". Seerr says: $it" }.orEmpty()}")
            }
            else -> SeerrException("Seerr couldn’t do this and answered with error ${e.response.status.value}. Try again.")
        }
    }
}

/**
 * Seerr often reaches Radarr by a Docker service name (`radarr`) or by loopback, which only work on the server
 * itself. Radarr then runs on the same machine as Seerr, so the address this device already uses for Seerr
 * reaches it too. Any other host name or address is kept as Seerr has it.
 */
internal fun reachableFromHere(hostname: String, seerrUrl: String?): String {
    val host = hostname.trim()
    val seerrHost = seerrUrl?.let { runCatching { Url(it).host }.getOrNull() }?.takeIf { it.isNotBlank() } ?: return host
    val loopback = host.equals("localhost", ignoreCase = true) || host.startsWith("127.") ||
        host == "0.0.0.0" || host.trim('[', ']') == "::1"
    val serviceName = '.' !in host && ':' !in host
    return if (loopback || serviceName) seerrHost else host
}
