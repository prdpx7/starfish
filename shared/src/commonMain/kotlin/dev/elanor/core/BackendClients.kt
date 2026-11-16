package dev.elanor.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.*
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class ApiConnection(val url: String, val apiKey: String)
@Serializable data class DownloadConnection(val url: String, val username: String, val password: String)
@Serializable private data class BackendStatus(val appName: String, val version: String)
@Serializable data class ArrMovie(val id: Int, val tmdbId: Int, val monitored: Boolean = false, val hasFile: Boolean = false, val title: String = "", val imdbId: String? = null)
@Serializable data class ArrMessage(val title: String = "", val messages: List<String> = emptyList())
@Serializable data class ArrQueueItem(
    val movieId: Int? = null, val downloadId: String? = null, val status: String = "",
    val trackedDownloadState: String = "", val statusMessages: List<ArrMessage> = emptyList(),
)
@Serializable private data class ArrQueue(val records: List<ArrQueueItem> = emptyList(), val totalRecords: Int = 0)
@Serializable data class ArrHistoryItem(
    val movieId: Int, val eventType: String, val date: String = "", val downloadId: String? = null,
    val sourceTitle: String = "", val data: Map<String, String?> = emptyMap(),
)
@Serializable private data class ArrHistory(val records: List<ArrHistoryItem> = emptyList())
@Serializable private data class ArrRelease(
    val mappedMovieId: Int? = null, val approved: Boolean = false,
    val rejections: List<String> = emptyList(),
)
data class ReleaseAssessment(
    val requestId: Int, val matching: Int, val approved: Int, val checkedAt: Long,
    val incomplete: Boolean = false,
)
@Serializable data class TorrentObservation(
    val hash: String, val state: String = "unknown", val progress: Double? = null,
    val size: Long? = null, @SerialName("amount_left") val remaining: Long? = null,
    @SerialName("dlspeed") val speed: Long? = null, val eta: Long? = null,
    @SerialName("num_seeds") val seeds: Int? = null,
)

/** Direct, explicitly scoped owner connections. No global cookies, credential forwarding or redirects. */
class BackendClients(private val client: HttpClient) {
    private val loginLock = Mutex()
    private data class DownloadLogin(val profile: String, val connection: DownloadConnection, val cookie: String)
    private var downloadLogin: DownloadLogin? = null

    suspend fun validate(connection: ApiConnection, prowlarr: Boolean = false) {
        val status: BackendStatus = client.get(connection.url + if (prowlarr) "/api/v1/system/status" else "/api/v3/system/status") {
            header("X-Api-Key", connection.apiKey)
        }.body()
        check(status.appName == if (prowlarr) "Prowlarr" else "Radarr") { "This address is not the selected service." }
        check(status.version.isNotBlank()) { "The service did not identify its version." }
    }

    suspend fun validateDownload(s: Session, connection: DownloadConnection) {
        val cookie = login(s, connection)
        val version = client.get(connection.url + "/api/v2/app/version") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        check(version.startsWith("v")) { "This address did not identify qBittorrent." }
    }

    suspend fun movie(connection: ApiConnection, tmdbId: Int): ArrMovie? {
        val movies: List<ArrMovie> = client.get(connection.url + "/api/v3/movie") {
            header("X-Api-Key", connection.apiKey)
            parameter("tmdbId", tmdbId)
        }.body()
        val matches = movies.filter { it.tmdbId == tmdbId }
        check(matches.size <= 1) { "Radarr returned an ambiguous movie identity." }
        return matches.singleOrNull()
    }

    suspend fun queue(connection: ApiConnection, movieId: Int): List<ArrQueueItem> {
        val page: ArrQueue = client.get(connection.url + "/api/v3/queue") {
            header("X-Api-Key", connection.apiKey)
            parameter("page", 1); parameter("pageSize", 100); parameter("movieIds", movieId)
        }.body()
        // A truncated page is not proof that an absent download failed or completed.
        return page.records.take(100).filter { it.movieId == movieId }
    }

    suspend fun history(connection: ApiConnection, movieId: Int): List<ArrHistoryItem> {
        val page: ArrHistory = client.get(connection.url + "/api/v3/history") {
            header("X-Api-Key", connection.apiKey)
            parameter("page", 1); parameter("pageSize", 20); parameter("movieIds", movieId)
            parameter("sortKey", "date"); parameter("sortDirection", "descending")
        }.body()
        return page.records.take(20).filter { it.movieId == movieId }
    }

    /** On-demand Radarr release read. Never treats an empty result as a completed indexer search. */
    suspend fun releaseAssessment(connection: ApiConnection, movieId: Int, requestId: Int, now: Long): ReleaseAssessment {
        require(movieId > 0 && requestId > 0)
        val releases: List<ArrRelease> = client.get(connection.url + "/api/v3/release") {
            header("X-Api-Key", connection.apiKey)
            parameter("movieId", movieId)
        }.body()
        val mapped = releases.filter { it.mappedMovieId == movieId }
        return ReleaseAssessment(requestId, mapped.size, mapped.count { it.approved }, now,
            incomplete = releases.size > 200)
    }

    suspend fun torrent(s: Session, connection: DownloadConnection, hash: String): TorrentObservation? {
        require(hash.matches(Regex("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}"))) { "A verified torrent identity is required." }
        suspend fun read(cookie: String): List<TorrentObservation> = client.get(connection.url + "/api/v2/torrents/info") {
            header(HttpHeaders.Cookie, cookie)
            parameter("hashes", hash.lowercase())
        }.body()
        val cookie = login(s, connection)
        val values = try { read(cookie) } catch (e: ClientRequestException) {
            if (e.response.status.value !in setOf(401, 403)) throw e
            loginLock.withLock { if (downloadLogin?.cookie == cookie) downloadLogin = null }
            read(login(s, connection))
        }
        return values.singleOrNull { it.hash.equals(hash, true) }
    }

    private suspend fun login(s: Session, connection: DownloadConnection): String = loginLock.withLock {
        val profile = "${s.server}\n${s.userId}"
        downloadLogin?.takeIf { it.profile == profile && it.connection == connection }?.let { return@withLock it.cookie }
        val response = client.submitForm(connection.url + "/api/v2/auth/login", Parameters.build {
            append("username", connection.username); append("password", connection.password)
        }) {
            header(HttpHeaders.Origin, Url(connection.url).protocolWithAuthority)
            header(HttpHeaders.Referrer, connection.url + "/")
        }
        check(response.bodyAsText() == "Ok.") { "qBittorrent did not accept this login." }
        val cookie = response.headers.getAll(HttpHeaders.SetCookie).orEmpty().map { it.substringBefore(';') }
            .singleOrNull { it.startsWith("SID=") && it.length > 4 }
            ?: error("qBittorrent did not establish a session.")
        downloadLogin = DownloadLogin(profile, connection, cookie)
        cookie
    }

    suspend fun clearDownloadSession() = loginLock.withLock { downloadLogin = null }
}
