package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable data class ApiConnection(val url: String, val apiKey: String)
@Serializable data class DownloadConnection(val url: String, val username: String, val password: String)
@Serializable private data class BackendStatus(val appName: String, val version: String)
@Serializable data class ArrMovie(val id: Int, val tmdbId: Int, val monitored: Boolean = false, val hasFile: Boolean = false, val title: String = "", val imdbId: String? = null,
    val qualityProfileId: Int? = null, val year: Int? = null)
@Serializable data class ArrMessage(val title: String = "", val messages: List<String> = emptyList())
@Serializable data class ArrQueueItem(
    val movieId: Int? = null, val downloadId: String? = null, val status: String = "",
    val trackedDownloadState: String = "", val statusMessages: List<ArrMessage> = emptyList(),
    val size: Double? = null, val sizeleft: Double? = null, val timeleft: String? = null,
    val trackedDownloadStatus: String = "", val errorMessage: String? = null,
) {
    /** Radarr's own copy of the download client's progress; it refreshes about once a minute. */
    val percent: Double? get() = size?.takeIf { it > 0 }?.let { total -> sizeleft?.let { (total - it) / total * 100 } }?.coerceIn(0.0, 100.0)
    val remainingSeconds: Long? get() = timeleft?.let(::arrDurationSeconds)
}

/** Radarr's "1.02:03:04" (days.hours:min:sec) or "02:03:04"; Seerr passes the same text through. */
fun arrDurationSeconds(text: String): Long? {
    val (days, clock) = if ('.' in text.substringBefore(':')) text.substringBefore('.').toLongOrNull() to text.substringAfter('.') else 0L to text
    val parts = clock.split(':').mapNotNull { it.toLongOrNull() }
    return if (days == null || parts.size != 3) null else days * 86_400 + parts[0] * 3_600 + parts[1] * 60 + parts[2]
}
@Serializable private data class ArrQueue(val records: List<ArrQueueItem> = emptyList(), val totalRecords: Int = 0)
@Serializable data class ArrHistoryItem(
    val movieId: Int, val eventType: String, val date: String = "", val downloadId: String? = null,
    val sourceTitle: String = "", val data: Map<String, String?> = emptyMap(),
)
@Serializable private data class ArrHistory(val records: List<ArrHistoryItem> = emptyList())
@Serializable private data class ArrRelease(
    val mappedMovieId: Int? = null, val approved: Boolean = false,
    val rejections: List<String> = emptyList(),
    val guid: String = "", val indexerId: Int = 0, val title: String = "", val indexer: String = "",
    val size: Long? = null, val seeders: Int? = null, val protocol: String = "",
    val quality: JsonObject? = null, val languages: List<JsonObject> = emptyList(),
    val qualityWeight: Int = 0,
)
@Serializable data class TorrentObservation(
    val hash: String, val state: String = "unknown", val progress: Double? = null,
    val size: Long? = null, @SerialName("amount_left") val remaining: Long? = null,
    @SerialName("dlspeed") val speed: Long? = null, val eta: Long? = null,
    @SerialName("num_seeds") val seeds: Int? = null,
    val name: String = "", val category: String = "", val tags: String = "",
    @SerialName("content_path") val contentPath: String = "", @SerialName("save_path") val savePath: String = "",
) {
    fun hasTag(tag: String) = tags.split(',').any { it.trim() == tag }
}

/**
 * A release the owner may choose. Radarr's own results can be handed straight back to Radarr, which then
 * tracks and imports them; Prowlarr-only results go to qBittorrent. Language words in a title are claims.
 */
@Serializable data class ReleaseCandidate(
    val guid: String, val indexerId: Int, val title: String, val indexer: String = "",
    val size: Long? = null, val seeders: Int? = null, val protocol: String = "",
    val magnetUrl: String? = null, val infoHash: String? = null,
    @kotlinx.serialization.Transient val fromRadarr: Boolean = false,
    @kotlinx.serialization.Transient val approved: Boolean = false,
    @kotlinx.serialization.Transient val rejection: String? = null,
    @kotlinx.serialization.Transient internal val radarrQuality: JsonObject? = null,
    @kotlinx.serialization.Transient internal val radarrLanguages: List<JsonObject> = emptyList(),
    /** Radarr's name and rank for the parsed quality (higher is better in the owner's profile order). */
    @kotlinx.serialization.Transient val qualityName: String? = null,
    @kotlinx.serialization.Transient val qualityWeight: Int? = null,
) {
    /** The indexer-reported identity; the magnet handed to qBittorrent must carry the same hash. */
    val torrentHash: String? get() = infoHash?.lowercase()?.takeIf {
        protocol == "torrent" && it.matches(Regex("[a-f0-9]{40}")) && !magnetUrl.isNullOrBlank()
    }
}
data class ReleaseSearch(val requestId: Int, val query: String, val candidates: List<ReleaseCandidate>, val checkedAt: Long)

@Serializable private data class ArrField(val name: String, val value: JsonElement? = null)
@Serializable private data class ArrDownloadClient(
    val enable: Boolean = false, val protocol: String = "", val implementation: String = "",
    val fields: List<ArrField> = emptyList(),
)
@Serializable private data class ArrProfile(val id: Int, val minFormatScore: Int = 0)
@Serializable private data class ArrId(val id: Int)
@Serializable private data class ArrReason(val reason: String = "")
@Serializable private data class ImportPreview(
    val path: String = "", val size: Long = 0, val movie: ArrId? = null,
    val quality: JsonElement? = null, val languages: List<JsonObject> = emptyList(),
    val releaseGroup: String? = null, val customFormatScore: Int = 0, val indexerFlags: Int = 0,
    val rejections: List<ArrReason> = emptyList(),
)
@Serializable internal data class ImportFile(
    val path: String, val movieId: Int, val quality: JsonElement, val languages: List<JsonObject>,
    val releaseGroup: String?, val indexerFlags: Int, val downloadId: String,
)
// StarfishJson omits default values, so command fields are always passed explicitly.
@Serializable private data class ManualImport(val name: String, val importMode: String, val files: List<ImportFile>)
@Serializable private data class ArrCommand(
    val id: Int = 0, val name: String = "", val status: String = "", val body: JsonObject? = null, val message: String? = null,
)
data class ImportCommandStatus(val status: String, val message: String?)

/** Radarr's verdict on a completed download, from the file's own media information. */
class ImportCheck internal constructor(
    val languages: List<String>, val score: Int, val minimum: Int, val reason: String?, internal val file: ImportFile?,
) { val ready: Boolean get() = file != null && reason == null }

fun ownerSelectionTag(movieId: Int) = "starfish-radarr-$movieId"

/**
 * Radarr only evaluates a download's files for a movie (audio languages included) when it can name the movie
 * from the folder; a single-file torrent previewed by download ID is matched by its file name alone.
 */
fun releaseFolderName(movie: ArrMovie): String {
    val year = checkNotNull(movie.year?.takeIf { it > 0 }) { "Radarr did not report this movie's year." }
    val title = movie.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim()
    check(title.isNotEmpty()) { "Radarr did not report this movie's title." }
    return "$title ($year)"
}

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

    /** Radarr's interactive search for one movie: its parsed, mapped results with its verdict on each. */
    suspend fun radarrReleases(connection: ApiConnection, movieId: Int): List<ReleaseCandidate> {
        require(movieId > 0)
        val releases: List<ArrRelease> = client.get(connection.url + "/api/v3/release") {
            header("X-Api-Key", connection.apiKey)
            parameter("movieId", movieId)
            timeout { requestTimeoutMillis = 120_000; socketTimeoutMillis = 120_000 }
        }.body()
        return releases.filter { it.mappedMovieId == movieId && it.guid.isNotBlank() && it.indexerId > 0 }.take(200).map {
            ReleaseCandidate(it.guid, it.indexerId, it.title, it.indexer, it.size, it.seeders, it.protocol,
                fromRadarr = true, approved = it.approved, rejection = it.rejections.firstOrNull(),
                radarrQuality = it.quality, radarrLanguages = it.languages,
                qualityName = it.quality?.get("quality")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull,
                qualityWeight = it.qualityWeight.takeIf { w -> w > 0 })
        }
    }

    /**
     * Asks Radarr to download one of its own search results (cached by Radarr for 30 minutes). A release its
     * profile rejected is sent as an explicit owner override, as Radarr's own interactive search does.
     * Radarr then tracks and imports it like any grab.
     */
    suspend fun grabRadarrRelease(connection: ApiConnection, candidate: ReleaseCandidate, movieId: Int) {
        require(candidate.fromRadarr && movieId > 0)
        val override = !candidate.approved
        val body = kotlinx.serialization.json.buildJsonObject {
            put("guid", kotlinx.serialization.json.JsonPrimitive(candidate.guid))
            put("indexerId", kotlinx.serialization.json.JsonPrimitive(candidate.indexerId))
            put("movieId", kotlinx.serialization.json.JsonPrimitive(movieId))
            if (override) {
                put("shouldOverride", kotlinx.serialization.json.JsonPrimitive(true))
                put("quality", checkNotNull(candidate.radarrQuality) { "Radarr did not report this release's quality. Search again." })
                put("languages", kotlinx.serialization.json.JsonArray(candidate.radarrLanguages))
            }
        }
        val response = client.post(connection.url + "/api/v3/release") {
            header("X-Api-Key", connection.apiKey)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
            expectSuccess = false
        }
        when (response.status) {
            HttpStatusCode.OK, HttpStatusCode.Created -> Unit
            HttpStatusCode.NotFound -> error("Radarr no longer has this search result. Search again.")
            HttpStatusCode.Conflict -> error("The indexer did not hand over this release. Choose another or search again.")
            else -> error("Radarr couldn’t start this download and answered with error ${response.status.value}.")
        }
    }

    /** Prowlarr queries every enabled indexer; slow indexers make this much longer than a normal read. */
    suspend fun searchReleases(connection: ApiConnection, query: String): List<ReleaseCandidate> {
        require(query.isNotBlank())
        val results: List<ReleaseCandidate> = client.get(connection.url + "/api/v1/search") {
            header("X-Api-Key", connection.apiKey)
            parameter("query", query); parameter("type", "search"); parameter("limit", 100)
            timeout { requestTimeoutMillis = 90_000; socketTimeoutMillis = 90_000 }
        }.body()
        return results.filter { it.torrentHash != null }.distinctBy { it.torrentHash }
    }

    /** The category Radarr watches, so its queue and import see a torrent chosen outside its own search. */
    suspend fun movieCategory(connection: ApiConnection): String {
        val clients: List<ArrDownloadClient> = client.get(connection.url + "/api/v3/downloadclient") {
            header("X-Api-Key", connection.apiKey)
        }.body()
        val categories = clients.filter { it.enable && it.protocol == "torrent" && it.implementation == "QBittorrent" }
            .mapNotNull { c -> c.fields.firstOrNull { it.name == "movieCategory" }?.value?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) }
            .distinct()
        check(categories.size == 1) { "Radarr needs exactly one enabled qBittorrent client with a movie category." }
        return categories.single()
    }

    /**
     * Prowlarr serves magnets through its own download link, which carries its API key. Starfish resolves the
     * redirect itself, only on the configured Prowlarr origin, so qBittorrent receives a plain magnet.
     * A link that does not redirect to the same hash falls back to a hash-only magnet (DHT peers only).
     */
    suspend fun magnetFor(prowlarr: ApiConnection, candidate: ReleaseCandidate): String {
        val hash = checkNotNull(candidate.torrentHash) { "This release has no verifiable torrent identity." }
        val link = candidate.magnetUrl.orEmpty()
        fun carriesHash(value: String) = value.startsWith("magnet:?", true) && value.contains("btih:$hash", true)
        if (carriesHash(link)) return link
        val sameOrigin = runCatching { Url(link).protocolWithAuthority == Url(prowlarr.url).protocolWithAuthority }.getOrDefault(false)
        if (sameOrigin) {
            val location = client.get(link) { expectSuccess = false }.headers[HttpHeaders.Location].orEmpty()
            if (carriesHash(location)) return location
        }
        return "magnet:?xt=urn:btih:$hash&dn=" + candidate.title.encodeURLParameter()
    }

    /** Adds once. An ambiguous add is found again by its hash and tag, never re-sent automatically. */
    suspend fun addTorrent(s: Session, connection: DownloadConnection, candidate: ReleaseCandidate, magnet: String, category: String, tag: String, folder: String): TorrentObservation {
        val hash = checkNotNull(candidate.torrentHash) { "This release has no verifiable torrent identity." }
        require(magnet.startsWith("magnet:?", true) && magnet.contains("btih:$hash", true))
        torrent(s, connection, hash)?.let { existing ->
            check(existing.category == category && existing.hasTag(tag)) { "This release is already in qBittorrent outside Starfish." }
            return existing
        }
        require(folder.isNotBlank() && '/' !in folder)
        val accepted = withDownloadCookie(s, connection) { cookie ->
            val base = client.get(connection.url + "/api/v2/app/defaultSavePath") { header(HttpHeaders.Cookie, cookie) }.bodyAsText().trim().trimEnd('/')
            check(base.startsWith("/")) { "qBittorrent did not report its download folder." }
            client.submitForm(connection.url + "/api/v2/torrents/add", Parameters.build {
                append("urls", magnet); append("category", category); append("tags", tag)
                append("savepath", "$base/$folder")
            }) {
                header(HttpHeaders.Cookie, cookie)
                header(HttpHeaders.Origin, Url(connection.url).protocolWithAuthority)
                header(HttpHeaders.Referrer, connection.url + "/")
            }.bodyAsText().trim()
        }
        check(accepted == "Ok.") { "qBittorrent did not accept this release." }
        return torrent(s, connection, hash) ?: error("qBittorrent accepted the release but has not listed it yet. Check again.")
    }

    suspend fun taggedTorrents(s: Session, connection: DownloadConnection, tag: String): List<TorrentObservation> =
        withDownloadCookie(s, connection) { cookie ->
            client.get(connection.url + "/api/v2/torrents/info") {
                header(HttpHeaders.Cookie, cookie); parameter("tag", tag)
            }.body<List<TorrentObservation>>()
        }.filter { it.hasTag(tag) }

    /** Latest ManualImport command Radarr still remembers for this download, if any. */
    suspend fun importStatus(connection: ApiConnection, hash: String): ImportCommandStatus? {
        val commands: List<ArrCommand> = client.get(connection.url + "/api/v3/command") { header("X-Api-Key", connection.apiKey) }.body()
        return commands.filter { it.name == "ManualImport" }.filter { command ->
            command.body?.get("files")?.jsonArray.orEmpty().any {
                it.jsonObject["downloadId"]?.jsonPrimitive?.contentOrNull.equals(hash, true)
            }
        }.maxByOrNull { it.id }?.let { ImportCommandStatus(it.status.lowercase(), it.message?.takeIf(String::isNotBlank)) }
    }

    /**
     * Radarr reads the downloaded file's audio languages and scores them against the movie's profile.
     * Previewed by the download's own folder (see [releaseFolderName]); the import command still carries the download ID.
     */
    suspend fun importCheck(connection: ApiConnection, movie: ArrMovie, torrent: TorrentObservation): ImportCheck {
        val profile = checkNotNull(movie.qualityProfileId) { "Radarr did not report this movie's profile." }
        val minimum = client.get(connection.url + "/api/v3/qualityprofile/$profile") { header("X-Api-Key", connection.apiKey) }
            .body<ArrProfile>().minFormatScore
        val folder = torrent.savePath.trimEnd('/')
        if (folder.substringAfterLast('/') != releaseFolderName(movie))
            return ImportCheck(emptyList(), 0, minimum, "This download is not in its own movie folder, so Radarr can't check it for this movie.", null)
        val files: List<ImportPreview> = client.get(connection.url + "/api/v3/manualimport") {
            header("X-Api-Key", connection.apiKey)
            parameter("folder", folder); parameter("filterExistingFiles", true)
            timeout { requestTimeoutMillis = 60_000; socketTimeoutMillis = 60_000 }
        }.body()
        val downloadId = torrent.hash.uppercase()
        val file = files.filter { it.movie?.id == movie.id && it.path.startsWith("$folder/") }.maxByOrNull { it.size }
            ?: return ImportCheck(emptyList(), 0, minimum, "Radarr found no movie file for this title in the download.", null)
        val languages = file.languages.mapNotNull { it["name"]?.jsonPrimitive?.contentOrNull }
        val reason = when {
            file.rejections.isNotEmpty() -> file.rejections.joinToString(" · ") { it.reason }.ifBlank { "Radarr rejected this file." }
            file.customFormatScore < minimum -> "Radarr scored this file ${file.customFormatScore}; the profile requires $minimum. It was not imported."
            file.quality == null -> "Radarr did not report this file's quality."
            else -> null
        }
        return ImportCheck(languages, file.customFormatScore, minimum, reason,
            ImportFile(file.path, movie.id, file.quality ?: JsonObject(emptyMap()), file.languages, file.releaseGroup, file.indexerFlags, downloadId))
    }

    /** One import command. Radarr hardlinks the file into the library and notifies Jellyfin as configured. */
    suspend fun importDownload(connection: ApiConnection, check: ImportCheck) {
        require(check.ready)
        val acknowledged: ArrCommand = client.post(connection.url + "/api/v3/command") {
            header("X-Api-Key", connection.apiKey)
            contentType(ContentType.Application.Json)
            setBody(ManualImport("ManualImport", "auto", listOf(check.file!!)))
        }.body()
        check(acknowledged.id > 0 && acknowledged.name == "ManualImport") { "Radarr did not confirm the import command." }
    }

    suspend fun torrent(s: Session, connection: DownloadConnection, hash: String): TorrentObservation? {
        require(hash.matches(Regex("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}"))) { "A verified torrent identity is required." }
        val values = withDownloadCookie(s, connection) { cookie ->
            client.get(connection.url + "/api/v2/torrents/info") {
                header(HttpHeaders.Cookie, cookie)
                parameter("hashes", hash.lowercase())
            }.body<List<TorrentObservation>>()
        }
        return values.singleOrNull { it.hash.equals(hash, true) }
    }

    /** Retries once with a fresh login when qBittorrent has expired the saved session. */
    private suspend fun <T> withDownloadCookie(s: Session, connection: DownloadConnection, block: suspend (String) -> T): T {
        val cookie = login(s, connection)
        return try { block(cookie) } catch (e: ClientRequestException) {
            if (e.response.status.value !in setOf(401, 403)) throw e
            loginLock.withLock { if (downloadLogin?.cookie == cookie) downloadLogin = null }
            block(login(s, connection))
        }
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
