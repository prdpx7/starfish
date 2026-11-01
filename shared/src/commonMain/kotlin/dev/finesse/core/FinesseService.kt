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
    val evidence: List<String> = emptyList(),
    val updatedAt: String = "",
    val requestedAt: String? = null,
    val posterPath: String? = null,
    val seasons: List<Int> = emptyList(),
    val history: List<RequestEvent> = emptyList(),
    val jellyfinItemId: String? = null,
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
        "searching" -> "Finding a release"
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
