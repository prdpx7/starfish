package dev.finesse.core

import kotlinx.coroutines.CancellationException

/** Enriches an owned Seerr request. Absence never means a failed search or a playable file. */
class RequestTracking(private val backends: BackendClients) {
    suspend fun observe(s: Session, fresh: RequestStatus, last: RequestStatus?, now: Long): RequestStatus {
        val previous = last?.takeIf { it.id == fresh.id && it.mediaId == fresh.mediaId && it.mediaType == fresh.mediaType }
        val steps = mutableListOf(
            JourneyStep("request", if (fresh.stage == "approval") "active" else if (fresh.stage == "unknown") "waiting" else "done",
                if (fresh.stage in setOf("requested", "acquiring", "available_unconfirmed")) "Seerr approved and saved this request" else requestLabel(fresh.stage), now),
            JourneyStep("manager", "waiting", "Library manager not yet observed"),
            JourneyStep("search", "waiting", "Release selection not yet observed"),
            JourneyStep("download", "waiting", "No linked torrent observed"),
            JourneyStep("import", "waiting", "Waiting for an imported movie file"),
            JourneyStep("library", "waiting", "A playable Jellyfin source has not been confirmed"),
        )
        var result = fresh.keepTracking(previous)
        fun finish() = result.copy(steps = steps.toList())
        if (fresh.stage in setOf("approval", "denied", "failed")) return fresh.copy(steps = steps)
        if (fresh.mediaType != "movie" || fresh.is4k) {
            steps[1] = JourneyStep("manager", "not_configured", if (fresh.mediaType == "tv")
                "Sonarr tracking is not connected. Seerr can still handle configured TV requests."
                else "A separate UHD tracking connection has not been configured.")
            return finish()
        }
        val connection = s.radarr ?: run {
            steps[1] = JourneyStep("manager", "not_configured", "Connect Radarr in Settings for detailed tracking. Requests still run through Seerr.")
            return finish()
        }
        val movie = try { backends.movie(connection, fresh.mediaId) } catch (e: Exception) {
            if (e is CancellationException) throw e
            steps[1] = JourneyStep("manager", "unavailable", "Radarr could not be checked. Last confirmed progress is retained.")
            return finish()
        }
        if (movie == null) {
            steps[1] = JourneyStep("manager", "waiting", "Radarr has not listed this movie. This does not establish a failure.", now)
            return finish()
        }
        if (fresh.metadataUnavailable && movie.title.isNotBlank()) result = result.copy(title = movie.title, imdbId = movie.imdbId ?: fresh.imdbId)
        steps[1] = JourneyStep("manager", "done", if (movie.monitored) "Radarr is monitoring this movie" else "Movie exists in Radarr but is not monitored", now)
        val queue = optional { backends.queue(connection, movie.id) }
        val history = optional { backends.history(connection, movie.id) }.orEmpty()
        val hashes = queue.orEmpty().mapNotNull { it.downloadId?.takeIf(String::isNotBlank)?.lowercase() }.distinct()
        if (hashes.size > 1) {
            steps[3] = JourneyStep("download", "unavailable", "Several downloads match this movie. Progress is unconfirmed.", now)
            return finish()
        }
        val grabbed = history.firstOrNull { it.eventType == "grabbed" && (hashes.isEmpty() || it.downloadId?.lowercase() == hashes.single()) }
        val hash = hashes.singleOrNull() ?: grabbed?.downloadId ?: previous?.transfer?.hash
        if (grabbed != null) {
            steps[2] = JourneyStep("search", "done", "Radarr selected ${grabbed.sourceTitle.ifBlank { "a release" }} via ${grabbed.data["indexer"] ?: "an indexer"} · ${grabbed.date}", now)
        } else if (hashes.isNotEmpty()) {
            steps[2] = JourneyStep("search", "done", "Radarr linked a selected release to its download queue. Indexer details were not observed.", now)
        }
        val record = queue.orEmpty().singleOrNull()
        if (movie.hasFile) {
            steps[4] = JourneyStep("import", "done", "Radarr reports an imported movie file", now)
            result = result.copy(stage = "scanning")
        }
        if (hash == null) {
            if (queue == null) steps[3] = JourneyStep("download", "unavailable", "Radarr queue could not be checked. An empty or unavailable queue is not a search outcome.")
            return finish()
        }
        if (previous?.transfer?.hash?.equals(hash, true) == false)
            result = result.copy(percent = null, transfer = null, progressStale = false)
        val downloader = s.downloader ?: run {
            steps[3] = JourneyStep("download", "not_configured", "Radarr linked a download. Connect qBittorrent in Settings to see its progress.", now)
            return finish()
        }
        val torrent = try { backends.torrent(s, downloader, hash) } catch (e: Exception) {
            if (e is CancellationException) throw e
            steps[3] = JourneyStep("download", "unavailable", "qBittorrent could not be checked. Last confirmed progress is retained.")
            return finish()
        }
        if (torrent == null) {
            steps[3] = JourneyStep("download", "waiting", "The linked torrent was not returned. Import or removal has not been inferred.", now)
            return finish()
        }
        val percent = torrent.progress?.takeIf { it.isFinite() && it in 0.0..1.0 }?.times(100)
        val complete = percent == 100.0
        val state = when (torrent.state) {
            "pausedDL", "stoppedDL" -> "paused"
            "stalledDL" -> "stalled"
            "error", "missingFiles" -> "failed"
            else -> if (complete) "importing" else "downloading"
        }
        result = result.copy(
            stage = if (movie.hasFile) "scanning" else state, percent = percent, progressStale = false,
            transfer = TransferDetails(torrent.hash, torrent.state, now,
                torrent.size?.takeIf { it > 0 }, torrent.remaining?.takeIf { it >= 0 },
                torrent.speed?.takeIf { it >= 0 }, torrent.eta?.takeIf { it in 1 until 8_640_000 }, torrent.seeds?.takeIf { it >= 0 }),
        )
        val detail = when (torrent.state) {
            "metaDL", "forcedMetaDL" -> "Fetching torrent metadata"
            "checkingDL", "checkingResumeData", "checkingUP" -> "qBittorrent is checking files"
            "stalledDL" -> "qBittorrent reports a stalled download"
            "pausedDL", "stoppedDL" -> "Download is paused"
            "error", "missingFiles" -> "qBittorrent reports ${torrent.state}"
            else -> if (complete) "Download complete. Import and library verification are still required." else "Downloading · ${torrent.seeds ?: "unknown"} connected seeds"
        }
        steps[3] = JourneyStep("download", if (complete) "done" else if (state == "failed") "unavailable" else "active", detail, now)
        if (!movie.hasFile && complete) steps[4] = JourneyStep("import", "active", "Waiting for Radarr to import the completed download", now)
        if (record?.trackedDownloadState in setOf("importBlocked", "failedPending", "failed")) {
            val reason = record!!.statusMessages.flatMap { listOf(it.title) + it.messages }.filter { it.isNotBlank() }.take(4).joinToString(" · ")
            result = result.copy(stage = "import_failed")
            steps[4] = JourneyStep("import", "unavailable", reason.ifBlank { "Radarr reports ${record.trackedDownloadState}" }, now)
        }
        return finish()
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try { block() } catch (e: Exception) {
        if (e is CancellationException) throw e
        null
    }
}
