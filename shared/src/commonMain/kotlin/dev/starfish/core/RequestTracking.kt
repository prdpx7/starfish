package dev.starfish.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Enriches an owned Seerr request. Absence never means a failed search or a playable file.
 * The one write: a release the owner chose in Starfish is handed to Radarr's import once complete,
 * and only when Radarr's check of the actual file meets the movie's profile.
 */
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
            val download = fresh.seerrDownload ?: run {
                steps[1] = JourneyStep("manager", "not_configured", "Connect Radarr in Settings for detailed tracking. Requests still run through Seerr.")
                return finish()
            }
            val (next, nextSteps) = seerrProgress(download, result, steps, now)
            result = next; steps.clear(); steps.addAll(nextSteps)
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
        val tag = ownerSelectionTag(movie.id)
        // Independent reads go out together: Radarr's queue and history, and releases chosen in Starfish.
        val (queue, history, tagged) = coroutineScope {
            val queue = async { optional { backends.queue(connection, movie.id) } }
            val history = async { optional { backends.history(connection, movie.id) }.orEmpty() }
            val tagged = async { s.downloader?.let { optional { backends.taggedTorrents(s, it, tag) } }.orEmpty() }
            Triple(queue.await(), history.await(), tagged.await())
        }
        val hashes = queue.orEmpty().mapNotNull { it.downloadId?.takeIf(String::isNotBlank)?.lowercase() }.distinct()
        if (hashes.size > 1) {
            steps[3] = JourneyStep("download", "unavailable", "Several downloads match this movie. Progress is unconfirmed.", now)
            return finish()
        }
        val grabbed = history.firstOrNull { it.eventType == "grabbed" && (hashes.isEmpty() || it.downloadId?.lowercase() == hashes.single()) }
        var hash = hashes.singleOrNull() ?: grabbed?.downloadId ?: previous?.transfer?.hash
        if (hash == null && s.downloader != null) {
            val chosen = tagged
            if (chosen.size > 1) {
                steps[3] = JourneyStep("download", "unavailable", "Several releases chosen in Starfish match this movie. Progress is unconfirmed.", now)
                return finish()
            }
            hash = chosen.singleOrNull()?.hash
        }
        if (grabbed != null) {
            steps[2] = JourneyStep("search", "done", "Radarr selected ${grabbed.sourceTitle.ifBlank { "a release" }} via ${grabbed.data["indexer"] ?: "an indexer"} · ${grabbed.date}", now)
        } else if (hashes.isNotEmpty()) {
            steps[2] = JourneyStep("search", "done", "Radarr linked a selected release to its download queue. Indexer details were not observed.", now)
        }
        // Radarr can grab its own release after the owner chose one; do not let that choice vanish silently.
        if ((grabbed != null || hashes.isNotEmpty()) && s.downloader != null) {
            val left = tagged.filterNot { it.hash.equals(hash, true) }
            if (left.isNotEmpty()) steps[2] = steps[2].copy(detail = steps[2].detail +
                " Your earlier choice ${left.first().name.ifBlank { "in Starfish" }} is still in qBittorrent and will not be imported.")
        }
        val record = queue.orEmpty().singleOrNull()
        if (movie.hasFile) {
            steps[3] = JourneyStep("download", "done", "Download finished", now)
            steps[4] = JourneyStep("import", "done", "Radarr reports an imported movie file", now)
            // The transfer is over; an old percentage would read as an unfinished download.
            result = result.copy(stage = "scanning", percent = null, transfer = null, progressStale = false, progressUpdatedAt = null)
        }
        if (hash == null) {
            if (queue == null) steps[3] = JourneyStep("download", "unavailable", "Radarr queue could not be checked. An empty or unavailable queue is not a search outcome.")
            return finish()
        }
        if (previous?.transfer?.hash?.equals(hash, true) == false)
            result = result.copy(percent = null, transfer = null, progressStale = false)
        val downloader = s.downloader ?: return queueProgress(record, hash, movie, if (queue != null) fresh else null, result, steps, now)
            .let { (next, nextSteps) -> result = next; steps.clear(); steps.addAll(nextSteps); finish() }
        val torrent = try { backends.torrent(s, downloader, hash) } catch (e: Exception) {
            if (e is CancellationException) throw e
            steps[3] = JourneyStep("download", "unavailable", "qBittorrent could not be checked. Last confirmed progress is retained.")
            return finish()
        }
        if (torrent == null) {
            steps[3] = JourneyStep("download", "waiting", "The linked torrent was not returned. Import or removal has not been inferred.", now)
            return finish()
        }
        val ownerChosen = grabbed == null && torrent.hasTag(tag)
        if (ownerChosen) steps[2] = JourneyStep("search", "done",
            "You chose ${torrent.name.ifBlank { "this release" }} in Starfish. Radarr checks the file before import.", now)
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
        if (!movie.hasFile && complete) steps[4] = if (ownerChosen) importChosen(connection, movie, torrent, now)
            else JourneyStep("import", "active", "Waiting for Radarr to import the completed download", now)
        if (steps[4].status == "unavailable") result = result.copy(stage = "import_failed")
        if (!ownerChosen && record?.trackedDownloadState in setOf("importBlocked", "failedPending", "failed")) {
            val reason = record!!.statusMessages.flatMap { listOf(it.title) + it.messages }.filter { it.isNotBlank() }.take(4).joinToString(" · ")
            result = result.copy(stage = "import_failed")
            steps[4] = JourneyStep("import", "unavailable", reason.ifBlank { "Radarr reports ${record.trackedDownloadState}" }, now)
        }
        return finish()
    }

    /**
     * Progress from Radarr's own view of the download, used when qBittorrent is not connected. Radarr polls
     * the download client about once a minute and reports no speed or seeds; those stay unknown.
     */
    private fun queueProgress(record: ArrQueueItem?, hash: String, movie: ArrMovie, queueRead: RequestStatus?, current: RequestStatus,
        steps: List<JourneyStep>, now: Long): Pair<RequestStatus, List<JourneyStep>> {
        val next = steps.toMutableList()
        if (record == null || !record.downloadId.equals(hash, true)) {
            if (movie.hasFile) return current to next
            // A queue Radarr actually returned, no file, and no entry: the download was removed or failed. Drop the
            // old progress so the viewer is not left on "0% downloaded" and can choose another release.
            if (queueRead != null && !movie.hasFile && record == null) {
                next[3] = JourneyStep("download", "unavailable", "The download Radarr chose is no longer in its queue. Find another release to continue.", now)
                return queueRead.copy(percent = null, transfer = null, progressStale = false, progressUpdatedAt = null) to next
            }
            next[3] = JourneyStep("download", "waiting", "Radarr linked a download that is not in its queue now. Import or removal has not been inferred.", now)
            return current to next
        }
        val messages = record.statusMessages.flatMap { listOf(it.title) + it.messages }.filter { it.isNotBlank() }
        val stalled = messages.any { it.contains("stalled", true) }
        val percent = record.percent
        val complete = record.status == "completed" || percent == 100.0
        val stage = when {
            movie.hasFile -> "scanning"
            record.status == "paused" -> "paused"
            stalled -> "stalled"
            record.status == "failed" || record.trackedDownloadStatus == "error" -> "failed"
            complete -> "importing"
            else -> "downloading"
        }
        val total = record.size?.takeIf { it > 0 }?.toLong()
        val result = current.copy(stage = stage, percent = percent, progressStale = false,
            transfer = TransferDetails(hash, record.status.ifBlank { "unknown" }, now, total,
                record.sizeleft?.takeIf { it >= 0 }?.toLong(), null, record.remainingSeconds?.takeIf { it in 1 until 8_640_000 }, null))
        next[3] = JourneyStep("download", when { complete -> "done"; stage == "failed" -> "unavailable"; else -> "active" }, when {
            stalled -> messages.first { it.contains("stalled", true) }
            stage == "paused" -> "Download is paused"
            stage == "failed" -> record.errorMessage ?: messages.firstOrNull() ?: "Radarr reports the download failed"
            complete -> "Download complete. Import and library verification are still required."
            else -> "Downloading · from Radarr, updated about every minute"
        }, now)
        if (!movie.hasFile && complete) next[4] = JourneyStep("import", "active", "Waiting for Radarr to import the completed download", now)
        if (record.trackedDownloadState in setOf("importBlocked", "failedPending", "failed")) {
            next[4] = JourneyStep("import", "unavailable", messages.take(4).joinToString(" · ").ifBlank { "Radarr reports ${record.trackedDownloadState}" }, now)
            return result.copy(stage = "import_failed") to next
        }
        return result to next
    }

    /**
     * Progress Seerr copied from Radarr's queue, for viewers without a Radarr connection. It says a release
     * was grabbed and how much is left; speed and seeds are not part of it and stay unknown.
     */
    private fun seerrProgress(download: SeerrDownload, current: RequestStatus, steps: List<JourneyStep>, now: Long):
        Pair<RequestStatus, List<JourneyStep>> {
        val next = steps.toMutableList()
        val percent = download.percent
        val complete = download.status == "completed" || percent == 100.0
        val stage = when (download.status) {
            "paused" -> "paused"
            "failed" -> "failed"
            "warning" -> "stalled"
            else -> if (complete) "importing" else "downloading"
        }
        next[1] = JourneyStep("manager", "done", "Seerr sent this request to Radarr", now)
        next[2] = JourneyStep("search", "done", "Radarr selected ${download.title.ifBlank { "a release" }}", now)
        next[3] = JourneyStep("download", when { complete -> "done"; stage == "failed" -> "unavailable"; else -> "active" }, when (stage) {
            "paused" -> "Download is paused"
            "failed" -> "Radarr reports the download failed"
            "stalled" -> "Radarr reports a problem with this download. Connect Radarr in Settings for the reason."
            "importing" -> "Download complete. Import and library verification are still required."
            else -> "Downloading · from Seerr, updated about every minute"
        }, now)
        if (complete) next[4] = JourneyStep("import", "active", "Waiting for Radarr to import the completed download", now)
        val result = current.copy(stage = stage, percent = percent, progressStale = false,
            transfer = TransferDetails(download.downloadId?.lowercase() ?: "seerr", download.status.ifBlank { "unknown" }, now,
                download.size?.takeIf { it > 0 }, download.sizeLeft?.takeIf { it >= 0 }, null,
                download.timeLeft?.let(::arrDurationSeconds)?.takeIf { it in 1 until 8_640_000 }, null))
        return result to next
    }

    private suspend fun importChosen(connection: ApiConnection, movie: ArrMovie, torrent: TorrentObservation, now: Long): JourneyStep {
        val status = try { backends.importStatus(connection, torrent.hash) } catch (e: Exception) {
            if (e is CancellationException) throw e
            return JourneyStep("import", "unavailable", "Radarr's import activity could not be checked. Nothing was imported.", now)
        }
        importOutcome(status, now)?.let { return it }
        val check = try { backends.importCheck(connection, movie, torrent) } catch (e: Exception) {
            if (e is CancellationException) throw e
            return JourneyStep("import", "unavailable", "Radarr could not check the downloaded file. Nothing was imported.", now)
        }
        val audio = check.languages.takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { "Radarr reads audio: $it. " }.orEmpty()
        if (!check.ready) return JourneyStep("import", "unavailable", audio + check.reason, now)
        // The preview can take seconds; another device may have started the import meanwhile.
        val latest = try { backends.importStatus(connection, torrent.hash) } catch (e: Exception) {
            if (e is CancellationException) throw e
            return JourneyStep("import", "unavailable", "Radarr's import activity could not be checked. Nothing was imported.", now)
        }
        importOutcome(latest, now)?.let { return it }
        return try {
            backends.importDownload(connection, check)
            JourneyStep("import", "active", "${audio}Score ${check.score} meets the profile minimum ${check.minimum}. Radarr is importing it.", now)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            JourneyStep("import", "unavailable", "${audio}Radarr did not confirm the import. Check again before retrying.", now)
        }
    }

    /**
     * Reported, never resubmitted: the movie still has no file here, so a completed command
     * imported nothing. Radarr forgets commands on restart, which then allows one fresh attempt.
     */
    private fun importOutcome(command: ImportCommandStatus?, now: Long): JourneyStep? {
        val reason = command?.message?.let { " Radarr says: $it." }.orEmpty()
        return when (command?.status) {
            null -> null
            "queued", "started" -> JourneyStep("import", "active", "Radarr is importing the file", now)
            "completed" -> JourneyStep("import", "unavailable", "Radarr finished without adding the file.$reason Check Radarr, then choose Check again.", now)
            else -> JourneyStep("import", "unavailable", "Radarr reported the import as ${command.status}.$reason Check Radarr before retrying.", now)
        }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try { block() } catch (e: Exception) {
        if (e is CancellationException) throw e
        null
    }
}
