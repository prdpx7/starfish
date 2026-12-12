package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.*
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable private data class LibraryStream(
    @SerialName("Type") val type: String = "",
    @SerialName("Width") val width: Int = 0,
)
@Serializable private data class LibrarySource(
    @SerialName("Id") val id: String = "",
    @SerialName("MediaStreams") val streams: List<LibraryStream> = emptyList(),
)
@Serializable private data class LibraryCandidate(
    @SerialName("Id") val id: String,
    @SerialName("Type") val type: String,
    @SerialName("ProviderIds") val providers: Map<String, String> = emptyMap(),
    @SerialName("LocationType") val location: String? = null,
    @SerialName("MediaSources") val sources: List<LibrarySource> = emptyList(),
)
@Serializable private data class LibraryCandidates(
    @SerialName("Items") val items: List<LibraryCandidate> = emptyList(),
    @SerialName("TotalRecordCount") val total: Int? = null,
)

data class LibraryMatch(val itemId: String, val sourceId: String? = null)
data class LibraryCheck(val confirmed: Boolean, val match: LibraryMatch? = null)

// Names discover candidates only. Provider identity and a viewer-authorized item read establish a match.
class LibraryAvailability(private val client: HttpClient) {
    suspend fun check(s: Session, title: CatalogTitle, is4k: Boolean = false): LibraryCheck {
        val type = if (title.type == "tv") "Series" else "Movie"
        val expected = buildMap {
            put("tmdb", title.id.toString())
            title.imdbId?.takeIf { it.matches(Regex("tt[0-9]+")) }?.let { put("imdb", it) }
            if (title.type == "tv" && (title.tvdbId ?: 0) > 0) put("tvdb", title.tvdbId.toString())
        }
        fun matches(item: LibraryCandidate): Boolean {
            val providers = item.providers.mapKeys { it.key.lowercase() }
            val present = expected.filterKeys { it in providers }
            return item.type == type && present.isNotEmpty() && present.all { providers[it.key] == it.value }
        }
        suspend fun full(id: String): LibraryCandidate? = try {
            client.get("${s.server}/Items/${id.encodeURLPathPart()}") {
                header("Authorization", jellyfinAuthorization(s.token, s.deviceId))
                parameter("UserId", s.userId)
                parameter("Fields", "ProviderIds,MediaSources")
            }.body()
        } catch (e: ClientRequestException) {
            if (e.response.status.value == 404) null else throw e
        }
        fun result(item: LibraryCandidate): LibraryCheck {
            if (!matches(item) || item.location in setOf("Offline", "Virtual")) return LibraryCheck(false)
            if (type == "Series") return LibraryCheck(true, LibraryMatch(item.id))
            val source = item.sources.firstOrNull { source ->
                source.id.isNotBlank() && (!is4k || source.streams.any { it.type == "Video" && it.width >= 3840 })
            } ?: return LibraryCheck(false)
            return LibraryCheck(true, LibraryMatch(item.id, source.id))
        }
        title.mappedLibraryId?.takeIf { it.isNotBlank() }?.let { id ->
            full(id)?.let { return result(it) }
        }
        val page: LibraryCandidates = client.get("${s.server}/Items") {
            header("Authorization", jellyfinAuthorization(s.token, s.deviceId))
            parameter("UserId", s.userId)
            parameter("Recursive", true)
            parameter("IncludeItemTypes", type)
            parameter("SearchTerm", title.name)
            parameter("Limit", 40)
            parameter("EnableTotalRecordCount", true)
            parameter("Fields", "ProviderIds")
            parameter("EnableImages", false)
            parameter("EnableUserData", false)
        }.body()
        if ((page.total ?: page.items.size) > page.items.size || (page.total == null && page.items.size >= 40))
            return LibraryCheck(false)
        val candidates = page.items.filter(::matches).distinctBy { it.id }
        if (candidates.isEmpty()) return LibraryCheck(true)
        if (candidates.size != 1) return LibraryCheck(false)
        return full(candidates.single().id)?.let(::result) ?: LibraryCheck(false)
    }
}
