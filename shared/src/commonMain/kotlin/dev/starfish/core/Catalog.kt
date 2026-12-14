package dev.starfish.core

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
    val tvdbId: Int? = null,
    val mappedLibraryId: String? = null,
    val requestId: Int? = null,
    val imdbId: String? = null,
    /** TMDB's average score out of 10, as Seerr passes it; null or 0 when nobody has rated it. */
    val rating: Double? = null,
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
    val tvdbId: Int? = null,
    val mappedLibraryId: String? = null,
    val imdbId: String? = null,
    val transfer: TransferDetails? = null,
    val steps: List<JourneyStep> = emptyList(),
    val metadataUnavailable: Boolean = false,
    val seerrDownload: SeerrDownload? = null,
)

@Serializable data class TransferDetails(
    val hash: String, val state: String, val checkedAt: Long,
    val totalBytes: Long? = null, val remainingBytes: Long? = null,
    val bytesPerSecond: Long? = null, val etaSeconds: Long? = null, val connectedSeeds: Int? = null,
)
/**
 * Seerr's copy of Radarr's queue entry for a request (`media.downloadStatus`). Seerr refreshes it about
 * once a minute and shows it to the requester, so a viewer sees progress without any Radarr connection.
 */
@Serializable data class SeerrDownload(
    val status: String = "", val size: Long? = null, val sizeLeft: Long? = null, val timeLeft: String? = null,
    val title: String = "", val downloadId: String? = null,
) {
    val percent: Double? get() = size?.takeIf { it > 0 }?.let { total -> sizeLeft?.let { (total - it).toDouble() / total * 100 } }?.coerceIn(0.0, 100.0)
}
@Serializable data class JourneyStep(val id: String, val status: String, val detail: String, val checkedAt: Long? = null)

fun RequestStatus.keepTracking(previous: RequestStatus?): RequestStatus {
    if (previous?.id != id || previous.mediaId != mediaId || previous.transfer == null) return this
    if ((transfer?.checkedAt ?: 0) >= previous.transfer.checkedAt) return copy(progressStale = true)
    return copy(stage = if (previous.stage == "ready") "available_unconfirmed" else previous.stage, percent = previous.percent, transfer = previous.transfer,
        progressStale = true, progressUpdatedAt = previous.progressUpdatedAt, steps = previous.steps)
}

@Serializable data class RequestEvent(val stage: String, val observedAt: String)
@Serializable data class RequestPage(val items: List<RequestStatus> = emptyList(), val nextStart: Int? = null)
@Serializable data class RequestReceipt(val id: Int, val status: Int)

fun requestLabel(stage: String) = when (stage) {
    "approval" -> "Waiting for approval"
    "denied" -> "Request not approved"
    "requested" -> "Request received"
    "acquiring" -> "Request in progress"
    "available_unconfirmed" -> "Available on your server"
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

fun requestSummary(stage: String): String = when (stage) {
    "approval" -> "An owner needs to approve this request before it downloads."
    "denied" -> "An owner declined this request. It will not be downloaded."
    "requested" -> "Your request is saved. No download has started yet."
    "acquiring" -> "Your request is approved. No download has started yet. The steps below show what each service last reported."
    "available_unconfirmed" -> "Seerr says this is available. Play appears when Jellyfin has it in your library."
    "search_queued" -> "Radarr or Sonarr has queued the search."
    "searching" -> "Radarr or Sonarr is searching your indexers for a matching release."
    "not_found" -> "The search found no releases. Nothing was downloaded."
    "selecting" -> "The search found releases. Radarr or Sonarr picks the one that fits your quality and language rules."
    "indexer_error" -> "Some indexers couldn’t finish the search. Try again later."
    "search_error" -> "Radarr or Sonarr couldn’t finish the search. Your request is saved."
    "rejected" -> "The search found releases, but none fit your quality or language rules."
    "downloading" -> "A matching release is downloading to your server."
    "paused" -> "The download is paused. What it downloaded is kept."
    "stalled" -> "The download isn’t receiving data. Its progress is kept."
    "importing" -> "The download finished. Waiting for Radarr or Sonarr to add the file."
    "import_failed" -> "The file downloaded, but Radarr or Sonarr couldn’t add it to your library. The cause is below."
    "scanning" -> "The file is in your library folder. Waiting for Jellyfin to list it."
    "ready" -> "It’s in your library and ready to play."
    else -> "Couldn’t get the latest status. Check again."
}
