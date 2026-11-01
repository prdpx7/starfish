package dev.finesse.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.Serializable

@Serializable
data class CatalogTitle(
    val id: Int,
    val name: String,
    val type: String,
    val overview: String = "",
    val year: String = "",
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val status: Int? = null,
    val availability: String = "checking",
    val jellyfinItemId: String? = null,
    val seasons: List<Int> = emptyList(),
)

@Serializable data class CatalogPage(val items: List<CatalogTitle> = emptyList())

@Serializable
data class RequestStatus(
    val id: Int,
    val mediaId: Int,
    val mediaType: String,
    val title: String,
    val overview: String = "",
    val stage: String,
    val percent: Double? = null,
    val progressStale: Boolean = false,
    val progressUpdatedAt: String? = null,
    val evidence: List<String> = emptyList(),
    val updatedAt: String = "",
    val requestedAt: String? = null,
    val posterPath: String? = null,
    val seasons: List<Int> = emptyList(),
    val history: List<RequestEvent> = emptyList(),
    val jellyfinItemId: String? = null,
    val allowedActions: List<String> = emptyList(),
    val jellyfinSourceId: String? = null,
    val is4k: Boolean = false,
)

@Serializable data class RequestEvent(val stage: String, val observedAt: String)

@Serializable data class RequestPage(val items: List<RequestStatus> = emptyList())

@Serializable
private data class ServiceLogin(
    val jellyfinToken: String,
    val username: String,
    val password: String,
)

@Serializable private data class ServiceSession(val token: String, val userId: Int)

@Serializable
private data class NewRequest(
    val mediaType: String,
    val mediaId: Int,
    val seasons: List<Int> = emptyList(),
)

@Serializable data class RequestReceipt(val id: Int, val status: Int)

class FinesseService(private val client: HttpClient) {
    suspend fun login(
        session: Session,
        service: String,
        username: String,
        password: String,
    ): Session {
        val base = serverUrl(service)
        val result: ServiceSession =
            client
                .post("$base/v1/sessions") {
                    contentType(ContentType.Application.Json)
                    setBody(ServiceLogin(session.token, username, password))
                }
                .body()
        return session.copy(serviceUrl = base, serviceToken = result.token)
    }

    suspend fun discover(s: Session, query: String): CatalogPage =
        client
            .get(endpoint(s, if (query.isBlank()) "/v1/discover" else "/v1/search")) {
                authorize(s)
                if (query.isNotBlank()) parameter("q", query)
            }
            .body()

    suspend fun detail(s: Session, item: CatalogTitle): CatalogTitle =
        client.get(endpoint(s, "/v1/catalog/${item.type}/${item.id}")) { authorize(s) }.body()

    suspend fun requests(s: Session): RequestPage =
        client.get(endpoint(s, "/v1/requests")) { authorize(s) }.body()

    suspend fun request(s: Session, item: CatalogTitle, seasons: List<Int>): RequestReceipt {
        return client
            .post(endpoint(s, "/v1/requests")) {
                authorize(s)
                contentType(ContentType.Application.Json)
                setBody(NewRequest(item.type, item.id, seasons))
            }
            .body<RequestReceipt>()
    }

    suspend fun retry(s: Session, request: RequestStatus) {
        client.post(endpoint(s, "/v1/requests/${request.id}/retry")) { authorize(s) }
    }

    suspend fun searchRequest(s: Session, request: RequestStatus) {
        client.post(endpoint(s, "/v1/requests/${request.id}/search")) { authorize(s) }
    }

    suspend fun logout(s: Session) {
        if (s.serviceUrl != null)
            client.delete(endpoint(s, "/v1/sessions/current")) { authorize(s) }
    }

    private fun endpoint(s: Session, path: String) =
        requireNotNull(s.serviceUrl) { "Connect the Finesse service to use requests." } + path

    private fun HttpRequestBuilder.authorize(s: Session) {
        header(HttpHeaders.Authorization, "Bearer ${requireNotNull(s.serviceToken)}")
    }
}

fun requestLabel(stage: String) =
    when (stage) {
        "approval" -> "Waiting for approval"
        "denied" -> "Request not approved"
        "requested" -> "Request received"
        "search_queued" -> "Search queued"
        "searching" -> "Finding a release"
        "selecting" -> "Releases found"
        "search_error" -> "Search needs attention"
        "not_found" -> "No torrent found yet"
        "rejected" -> "No suitable release"
        "indexer_error" -> "Search unavailable"
        "downloading" -> "On its way"
        "stalled" -> "Download stalled"
        "paused" -> "Download paused"
        "importing" -> "Adding to your library"
        "import_failed" -> "Import needs attention"
        "scanning" -> "Almost ready"
        "ready" -> "Ready to watch"
        "failed" -> "Needs attention"
        else -> "Status unavailable"
    }

fun requestSummary(stage: String): String =
    when (stage) {
        "approval" -> "An owner needs to approve this request before acquisition can begin."
        "denied" -> "An owner declined this request. It will not be downloaded."
        "requested" ->
            "Your request is saved. Waiting for the library manager to start acquisition."
        "search_queued" ->
            "The library manager accepted the search. It will run when a worker is available."
        "searching" -> "Your sources are being checked for a matching release."
        "not_found" ->
            "The search finished, but your configured sources returned no releases. Nothing was sent to the downloader."
        "selecting" ->
            "Sources returned releases. The library manager will choose a copy that matches your quality and language rules."
        "indexer_error" ->
            "One or more sources could not finish the search. Availability is not confirmed."
        "search_error" -> "The library manager could not finish the search. Your request is saved."
        "rejected" -> "Releases were found, but none met your quality or language rules."
        "downloading" -> "A matching release is downloading to your Pi."
        "paused" -> "The transfer is paused. Downloaded data is kept."
        "stalled" -> "The transfer is not receiving data. Its progress is kept."
        "importing" -> "The transfer is complete. Waiting for the library manager to add the file."
        "import_failed" ->
            "The file downloaded, but the library manager could not import it. Check the cause below."
        "scanning" -> "The file was imported. Waiting for Jellyfin to make it available."
        "ready" ->
            "The title is available in your library. Playback is checked when you press Play."
        else -> "We could not confirm the current state. Check again for a fresh update."
    }
