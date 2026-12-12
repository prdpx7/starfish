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
    "approval" -> "An owner needs to approve this request before acquisition can begin."
    "denied" -> "An owner declined this request. It will not be downloaded."
    "requested" -> "Your request is saved. No transfer has been confirmed yet."
    "acquiring" -> "Your request is approved. A transfer has not been confirmed. Check the journey below for current observations."
    "available_unconfirmed" -> "Seerr reports availability. A matching copy must still be confirmed in your authorized Jellyfin library before Play is offered."
    "search_queued" -> "The library manager accepted the search. It will run when a worker is available."
    "searching" -> "Your sources are being checked for a matching release."
    "not_found" -> "The search finished, but your configured sources returned no releases. Nothing was sent to the downloader."
    "selecting" -> "Sources returned releases. The library manager will choose a copy that matches your quality and language rules."
    "indexer_error" -> "One or more sources could not finish the search. Availability is not confirmed."
    "search_error" -> "The library manager could not finish the search. Your request is saved."
    "rejected" -> "Releases were found, but none met your quality or language rules."
    "downloading" -> "A matching release is downloading to your server."
    "paused" -> "The transfer is paused. Downloaded data is kept."
    "stalled" -> "The transfer is not receiving data. Its progress is kept."
    "importing" -> "The transfer is complete. Waiting for the library manager to add the file."
    "import_failed" -> "The file downloaded, but the library manager could not import it. Check the cause below."
    "scanning" -> "The file was imported. Waiting for Jellyfin to make it available."
    "ready" -> "The title is available in your library. Playback is checked when you press Play."
    else -> "We could not confirm the current state. Check again for a fresh update."
}
