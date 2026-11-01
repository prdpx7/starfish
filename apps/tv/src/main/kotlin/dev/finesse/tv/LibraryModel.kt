package dev.finesse.tv

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.finesse.core.*
import io.ktor.client.plugins.ClientRequestException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
private data class LibraryCache(
    val items: List<MediaItem>,
    val resume: List<MediaItem>,
    val savedAt: Long,
    val favorites: List<MediaItem> = emptyList(),
)

data class SeriesDetails(
    val id: String,
    val seasons: List<Season> = emptyList(),
    val seasonId: String? = null,
    val episodes: List<MediaItem> = emptyList(),
    val total: Int = 0,
    val nextIndex: Int = 0,
    val loading: Boolean = true,
    val error: String? = null,
)

data class NextEpisodeState(
    val currentId: String,
    val continuation: EpisodeContinuation? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

data class LibraryState(
    val booting: Boolean = true,
    val session: Session? = null,
    val items: List<MediaItem> = emptyList(),
    val resume: List<MediaItem> = emptyList(),
    val favorites: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val cached: Boolean = false,
    val selected: MediaItem? = null,
    val series: SeriesDetails? = null,
    val playback: Playback? = null,
    val playbackEnded: Boolean = false,
    val nextEpisode: NextEpisodeState? = null,
    val autoplay: Boolean = false,
    val busy: Boolean = false,
    val query: String = "",
    val search: List<MediaItem> = emptyList(),
    val searching: Boolean = false,
    val total: Int = 0,
    val catalog: List<CatalogTitle> = emptyList(),
    val catalogTitle: CatalogTitle? = null,
    val requests: List<RequestStatus> = emptyList(),
    val request: RequestStatus? = null,
    val requestsLoading: Boolean = false,
)

class LibraryModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FinesseApplication
    private val api by lazy { app.jellyfin }
    private val service by lazy { app.service }
    private var catalogJob: Job? = null
    private var requestsJob: Job? = null
    private val store = SessionStore(app)
    private val mutable = MutableStateFlow(LibraryState())
    val state = mutable.asStateFlow()
    private var loadJob: Job? = null
    private var detailJob: Job? = null
    private var searchJob: Job? = null
    private var loadedAt = 0L
    private var requestsAt = 0L
    private var catalogAt = 0L
    private var catalogQuery: String? = null
    private var deviceId = ""
    private var playJob: Job? = null
    private var nextEpisodeJob: Job? = null
    private var reportJob: Job? = null
    private var progressReport: Job? = null

    private fun profileKey(s: Session): String =
        MessageDigest.getInstance("SHA-256")
            .digest((s.server + ":" + s.userId).toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun cacheFile(s: Session) = app.cacheDir.resolve("library-${profileKey(s)}.json")

    private fun readAutoplay(s: Session) =
        app.getSharedPreferences("viewing", 0).getBoolean("${profileKey(s)}:autoplay", false)

    fun setAutoplay(enabled: Boolean) {
        val session = mutable.value.session ?: return
        mutable.update { it.copy(autoplay = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            app.getSharedPreferences("viewing", 0)
                .edit()
                .putBoolean("${profileKey(session)}:autoplay", enabled)
                .apply()
        }
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            deviceId =
                app.getSharedPreferences("device", 0).let { p ->
                    p.getString("id", null)
                        ?: UUID.randomUUID().toString().also {
                            p.edit().putString("id", it).apply()
                        }
                }
            val session = store.read()
            mutable.update {
                it.copy(
                    booting = false,
                    session = session,
                    autoplay = session?.let(::readAutoplay) ?: false,
                )
            }
            if (session != null) {
                val cache =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                FinesseJson.decodeFromString<LibraryCache>(
                                    cacheFile(session).readText()
                                )
                            }
                            .getOrNull()
                    }
                if (cache != null)
                    mutable.update {
                        it.copy(
                            items = cache.items,
                            resume = cache.resume,
                            favorites = cache.favorites,
                            cached = true,
                        )
                    }
                refresh()
            }
        }
    }

    fun login(server: String, user: String, password: String, serviceUrl: String = "") {
        if (mutable.value.busy) return
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(busy = true, error = null) }
            try {
                var session = api.login(server, user, password, deviceId)
                if (serviceUrl.isNotBlank())
                    session = service.login(session, serviceUrl, user, password)
                withContext(Dispatchers.IO) { store.save(session) }
                mutable.update {
                    LibraryState(
                        booting = false,
                        session = session,
                        autoplay = readAutoplay(session),
                    )
                }
                refresh(force = true)
            } catch (e: Exception) {
                fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun refresh(force: Boolean = false) {
        val s = mutable.value.session ?: return
        if (
            loadJob?.isActive == true ||
                (!force && loadedAt != 0L && SystemClock.elapsedRealtime() - loadedAt < 60_000)
        )
            return
        loadJob =
            viewModelScope.launch(Dispatchers.IO) {
                mutable.update { it.copy(loading = true, error = null) }
                try {
                    supervisorScope {
                        val library = async { api.library(s) }
                        val resume = async {
                            try {
                                api.resume(s).items
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                mutable.value.resume
                            }
                        }
                        val favorites = async {
                            try {
                                api.library(s, favorites = true).items
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                mutable.value.favorites
                            }
                        }
                        val page = library.await()
                        val watching = resume.await()
                        val saved = favorites.await()
                        mutable.update {
                            it.copy(
                                items = page.items,
                                resume = watching,
                                favorites = saved,
                                total = page.total,
                                cached = false,
                            )
                        }
                        loadedAt = SystemClock.elapsedRealtime()
                        withContext(Dispatchers.IO) {
                            val target = cacheFile(s)
                            val temporary = target.resolveSibling(target.name + ".tmp")
                            temporary.writeText(
                                FinesseJson.encodeToString(
                                    LibraryCache(
                                        page.items,
                                        watching,
                                        System.currentTimeMillis(),
                                        saved,
                                    )
                                )
                            )
                            temporary.renameTo(target)
                        }
                    }
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { it.copy(loading = false) }
                }
            }
    }

    fun loadMore() {
        val s = mutable.value.session ?: return
        if (loadJob?.isActive == true || mutable.value.items.size >= mutable.value.total) return
        loadJob =
            viewModelScope.launch(Dispatchers.IO) {
                mutable.update { it.copy(loading = true) }
                try {
                    val page = api.library(s, mutable.value.items.size)
                    mutable.update {
                        it.copy(
                            items = (it.items + page.items).distinctBy(MediaItem::id),
                            total = page.total,
                        )
                    }
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { it.copy(loading = false) }
                }
            }
    }

    fun select(item: MediaItem?) {
        detailJob?.cancel()
        mutable.update {
            it.copy(
                selected = item,
                series = item?.takeIf { it.type == "Series" }?.let { SeriesDetails(it.id) },
                error = null,
            )
        }
        if (item?.type != "Series") return
        val session = mutable.value.session ?: return
        detailJob = viewModelScope.launch(Dispatchers.IO) { loadSeries(session, item) }
    }

    private suspend fun loadSeries(session: Session, item: MediaItem) {
        try {
            val seasons =
                api.seasons(session, item.id)
                    .items
                    .sortedWith(compareBy<Season> { it.number ?: Int.MAX_VALUE }.thenBy { it.name })
            val first = seasons.firstOrNull { (it.number ?: 0) > 0 } ?: seasons.firstOrNull()
            mutable.update { state ->
                if (state.series?.id == item.id)
                    state.copy(
                        series = SeriesDetails(item.id, seasons, first?.id, loading = first != null)
                    )
                else state
            }
            if (first != null) loadEpisodePage(session, item.id, first.id, 0)
        } catch (e: Exception) {
            seriesFailure(item.id, e)
        }
    }

    fun browseSeries(item: MediaItem, positionMs: Long? = null) {
        val session = mutable.value.session ?: return
        val seriesId = item.seriesId ?: return
        if (mutable.value.busy) return
        if (positionMs != null) closePlayer(positionMs)
        detailJob?.cancel()
        mutable.update { it.copy(busy = true, error = null) }
        detailJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val series = api.item(session, seriesId)
                    check(series.type == "Series") {
                        "This episode's series is not available to your profile."
                    }
                    mutable.update { it.copy(selected = series, series = SeriesDetails(series.id)) }
                    loadSeries(session, series)
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { it.copy(busy = false) }
                }
            }
    }

    fun selectSeason(id: String, force: Boolean = false) {
        val session = mutable.value.session ?: return
        val series = mutable.value.series ?: return
        if (
            series.seasons.none { it.id == id } ||
                (series.seasonId == id && series.error == null && !force)
        )
            return
        detailJob?.cancel()
        mutable.update {
            it.copy(
                series =
                    series.copy(
                        seasonId = id,
                        episodes = emptyList(),
                        total = 0,
                        nextIndex = 0,
                        loading = true,
                        error = null,
                    )
            )
        }
        detailJob =
            viewModelScope.launch(Dispatchers.IO) { loadEpisodePage(session, series.id, id, 0) }
    }

    fun loadMoreEpisodes() {
        val session = mutable.value.session ?: return
        val series = mutable.value.series ?: return
        val seasonId = series.seasonId ?: return
        if (series.loading || (series.error == null && series.nextIndex >= series.total)) return
        mutable.update { it.copy(series = series.copy(loading = true, error = null)) }
        detailJob =
            viewModelScope.launch(Dispatchers.IO) {
                loadEpisodePage(session, series.id, seasonId, series.nextIndex)
            }
    }

    fun retrySeries() {
        val series = mutable.value.series ?: return
        if (series.seasonId == null) select(mutable.value.selected)
        else if (series.error != null && series.nextIndex > 0) loadMoreEpisodes()
        else selectSeason(series.seasonId, force = true)
    }

    private suspend fun loadEpisodePage(
        session: Session,
        seriesId: String,
        seasonId: String,
        start: Int,
    ) {
        try {
            val page = api.episodes(session, seriesId, seasonId, start)
            if (start > 0 && page.items.isNotEmpty()) {
                val loaded =
                    mutable.value.series
                        ?.takeIf { it.id == seriesId && it.seasonId == seasonId }
                        ?.episodes
                        ?.mapTo(HashSet(), MediaItem::id)
                        .orEmpty()
                check(page.items.any { it.id !in loaded }) {
                    "Jellyfin repeated an episode page. Refresh this season to continue."
                }
            }
            if (page.items.isEmpty() && page.total > start)
                error("Jellyfin returned an empty episode page. Try again.")
            mutable.update { state ->
                val series = state.series
                if (series?.id != seriesId || series.seasonId != seasonId) state
                else
                    state.copy(
                        series =
                            series.copy(
                                episodes = (series.episodes + page.items).distinctBy(MediaItem::id),
                                total = page.total,
                                nextIndex = start + page.items.size,
                                loading = false,
                                error = null,
                            )
                    )
            }
        } catch (e: Exception) {
            seriesFailure(seriesId, e, seasonId)
        }
    }

    private fun seriesFailure(id: String, e: Exception, seasonId: String? = null) {
        val explanation = failureMessage(e)
        mutable.update { state ->
            if (state.series?.id == id && (seasonId == null || state.series.seasonId == seasonId))
                state.copy(series = state.series.copy(loading = false, error = explanation))
            else state
        }
    }

    fun search(query: String) {
        searchJob?.cancel()
        mutable.update {
            it.copy(query = query, searching = query.isNotBlank(), search = emptyList())
        }
        val s = mutable.value.session ?: return
        if (query.isBlank()) return
        searchJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    delay(300)
                    val page = api.search(s, query)
                    mutable.update { it.copy(search = page.items) }
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { if (it.query == query) it.copy(searching = false) else it }
                }
            }
    }

    fun play(item: MediaItem, compatible: Boolean = false, sourceId: String? = null) {
        if (mutable.value.busy || item.location in setOf("Virtual", "Offline")) return
        val session = mutable.value.session ?: return
        mutable.update { it.copy(busy = true, error = null) }
        playJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val playback = api.playback(session, item, app.profile, compatible, sourceId)
                    mutable.update {
                        it.copy(playback = playback, playbackEnded = false, nextEpisode = null)
                    }
                    refreshNextEpisode()
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { it.copy(busy = false) }
                }
            }
    }

    fun refreshNextEpisode() {
        val playback = mutable.value.playback ?: return
        val session = mutable.value.session ?: return
        if (
            playback.item.type != "Episode" ||
                playback.item.seriesId == null ||
                nextEpisodeJob?.isActive == true
        )
            return
        mutable.update { it.copy(nextEpisode = NextEpisodeState(playback.item.id)) }
        nextEpisodeJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val continuation = api.following(session, playback.item)
                    mutable.update {
                        if (it.playback == playback)
                            it.copy(
                                nextEpisode =
                                    NextEpisodeState(
                                        playback.item.id,
                                        continuation,
                                        loading = false,
                                    )
                            )
                        else it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    mutable.update {
                        if (it.playback == playback)
                            it.copy(
                                nextEpisode =
                                    NextEpisodeState(
                                        playback.item.id,
                                        loading = false,
                                        error =
                                            "Couldn’t check the next episode. Your playback progress is kept.",
                                    )
                            )
                        else it
                    }
                }
            }
    }

    fun playNextEpisode() {
        if (!mutable.value.playbackEnded) return
        val next = mutable.value.nextEpisode?.continuation?.item ?: return
        play(next)
    }

    fun report(
        p: Playback,
        position: Long,
        paused: Boolean,
        event: String,
        urgent: Boolean = false,
    ) {
        val s = mutable.value.session ?: return
        if (event == "Playing/Progress" && progressReport?.isActive == true && !urgent) return
        val previous = reportJob
        val task =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    previous?.join()
                    api.report(s, p, position, paused, event)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    /* Reporting failure must not interrupt media playback. */
                }
            }
        reportJob = task
        if (event == "Playing/Progress") progressReport = task
    }

    fun finishPlayback(playback: Playback, positionMs: Long) {
        if (mutable.value.playback != playback || mutable.value.playbackEnded) return
        report(playback, positionMs, true, "Playing/Stopped")
        recordPosition(playback, positionMs, completed = true)
        mutable.update { it.copy(playbackEnded = true) }
        loadedAt = 0
    }

    private fun recordPosition(playback: Playback, positionMs: Long, completed: Boolean) {
        val item = playback.item
        val changed =
            item.copy(
                userData =
                    item.userData.copy(
                        positionTicks = if (completed) 0 else positionMs.coerceAtLeast(0) * 10_000,
                        played = completed || item.userData.played,
                    )
            )
        mutable.update { state ->
            state.copy(
                selected = state.selected?.let { if (it.id == changed.id) changed else it },
                items = state.items.map { if (it.id == changed.id) changed else it },
                favorites = state.favorites.map { if (it.id == changed.id) changed else it },
                series =
                    state.series?.let {
                        it.copy(
                            episodes =
                                it.episodes.map { episode ->
                                    if (episode.id == changed.id) changed else episode
                                }
                        )
                    },
                resume =
                    if (completed) state.resume.filterNot { it.id == changed.id }
                    else (listOf(changed) + state.resume.filterNot { it.id == changed.id }).take(16),
            )
        }
    }

    fun closePlayer(positionMs: Long) {
        val playback = mutable.value.playback ?: return
        playJob?.cancel()
        nextEpisodeJob?.cancel()
        if (!mutable.value.playbackEnded) report(playback, positionMs, true, "Playing/Stopped")
        recordPosition(playback, positionMs, mutable.value.playbackEnded)
        mutable.update {
            it.copy(playback = null, playbackEnded = false, nextEpisode = null, busy = false)
        }
        loadedAt = 0
    }

    fun signOut() {
        val s = mutable.value.session ?: return
        loadedAt = 0
        requestsAt = 0
        catalogAt = 0
        catalogQuery = null
        loadJob?.cancel()
        playJob?.cancel()
        nextEpisodeJob?.cancel()
        detailJob?.cancel()
        searchJob?.cancel()
        catalogJob?.cancel()
        requestsJob?.cancel()
        mutable.value = LibraryState(booting = false)
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.IO) {
                store.clear()
                cacheFile(s).delete()
            }
            runCatching { service.logout(s) }
            runCatching { api.logout(s) }
        }
    }

    fun discover(query: String) {
        if (catalogQuery == query && SystemClock.elapsedRealtime() - catalogAt < 60_000) return
        catalogJob?.cancel()
        val s = mutable.value.session ?: return
        if (s.serviceUrl == null) {
            search(query)
            return
        }
        mutable.update { it.copy(query = query, searching = true) }
        catalogJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    if (query.isNotBlank()) delay(300)
                    val page = service.discover(s, query)
                    catalogAt = SystemClock.elapsedRealtime()
                    catalogQuery = query
                    mutable.update { if (it.query == query) it.copy(catalog = page.items) else it }
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { if (it.query == query) it.copy(searching = false) else it }
                }
            }
    }

    fun selectCatalog(item: CatalogTitle?) {
        detailJob?.cancel()
        mutable.update {
            it.copy(catalogTitle = item?.copy(availability = "checking"), error = null)
        }
        val s = mutable.value.session ?: return
        if (item == null) return
        detailJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val detail = service.detail(s, item)
                    mutable.update {
                        if (it.catalogTitle?.id == item.id && it.catalogTitle.type == item.type)
                            it.copy(catalogTitle = detail)
                        else it
                    }
                } catch (e: Exception) {
                    fail(e)
                    mutable.update { state ->
                        if (
                            state.catalogTitle?.id == item.id &&
                                state.catalogTitle.type == item.type
                        )
                            state.copy(
                                catalogTitle = state.catalogTitle.copy(availability = "unconfirmed")
                            )
                        else state
                    }
                }
            }
    }

    fun submitRequest(item: CatalogTitle, seasons: List<Int>) {
        if (mutable.value.busy) return
        val s = mutable.value.session ?: return
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(busy = true, error = null) }
            try {
                val receipt = service.request(s, item, seasons)
                val accepted =
                    RequestStatus(
                        receipt.id,
                        item.id,
                        item.type,
                        item.name,
                        item.overview,
                        if (receipt.status == 1) "approval" else "requested",
                        evidence =
                            listOf(
                                "Seerr acknowledged this request. Acquisition progress will be checked next."
                            ),
                        seasons = seasons,
                    )
                mutable.update { it.copy(catalogTitle = null, request = accepted) }
                loadRequests(force = true)
            } catch (e: Exception) {
                fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun loadRequests(force: Boolean = false) {
        val s = mutable.value.session ?: return
        if (
            s.serviceUrl == null ||
                requestsJob?.isActive == true ||
                (!force && requestsAt != 0L && SystemClock.elapsedRealtime() - requestsAt < 10_000)
        )
            return
        requestsJob =
            viewModelScope.launch(Dispatchers.IO) {
                mutable.update { it.copy(requestsLoading = true, error = null) }
                try {
                    val page = service.requests(s)
                    requestsAt = SystemClock.elapsedRealtime()
                    mutable.update {
                        it.copy(
                            requests = page.items,
                            request =
                                it.request?.let { current ->
                                    page.items.find { r -> r.id == current.id } ?: current
                                },
                        )
                    }
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { it.copy(requestsLoading = false) }
                }
            }
    }

    fun selectRequest(request: RequestStatus?) {
        mutable.update { it.copy(request = request) }
    }

    fun searchRequest(request: RequestStatus) {
        val session = mutable.value.session ?: return
        if (mutable.value.busy || "search" !in request.allowedActions) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                service.searchRequest(session, request)
                mutable.update {
                    it.copy(
                        request =
                            it.request
                                ?.takeIf { selected -> selected.id == request.id }
                                ?.copy(
                                    stage = "search_queued",
                                    evidence =
                                        listOf(
                                            "The library manager acknowledged the search. Waiting for a fresh observation."
                                        ),
                                ) ?: it.request
                    )
                }
                loadRequests(force = true)
            } catch (e: Exception) {
                fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun retryRequest(request: RequestStatus) {
        if (mutable.value.busy) return
        val s = mutable.value.session ?: return
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(busy = true, error = null) }
            try {
                service.retry(s, request)
                loadRequests(force = true)
            } catch (e: Exception) {
                fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun openAvailable(item: CatalogTitle) {
        val s = mutable.value.session ?: return
        val id = item.jellyfinItemId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val media = api.item(s, id)
                mutable.update { it.copy(catalogTitle = null) }
                select(media)
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun toggleFavorite(item: MediaItem) {
        val s = mutable.value.session ?: return
        if (mutable.value.busy) return
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(busy = true) }
            try {
                val data = api.favorite(s, item)
                val changed = item.copy(userData = data)
                mutable.update { current ->
                    current.copy(
                        selected =
                            if (current.selected?.id == item.id) changed else current.selected,
                        favorites =
                            if (data.favorite)
                                (listOf(changed) + current.favorites.filterNot { it.id == item.id })
                            else current.favorites.filterNot { it.id == item.id },
                        items = current.items.map { if (it.id == item.id) changed else it },
                    )
                }
            } catch (e: Exception) {
                fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun playRequest(request: RequestStatus) {
        val session = mutable.value.session ?: return
        val id = request.jellyfinItemId ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        playJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val item = api.item(session, id)
                    val playback =
                        api.playback(
                            session,
                            item,
                            app.profile,
                            sourceId = request.jellyfinSourceId,
                        )
                    mutable.update {
                        it.copy(playback = playback, playbackEnded = false, nextEpisode = null)
                    }
                    refreshNextEpisode()
                } catch (e: Exception) {
                    fail(e)
                } finally {
                    mutable.update { it.copy(busy = false) }
                }
            }
    }

    fun clearError() {
        mutable.update { it.copy(error = null) }
    }

    private fun failureMessage(e: Exception): String {
        if (e is CancellationException) throw e
        val message =
            when {
                e is ClientRequestException && e.response.status.value in listOf(401, 403) ->
                    "Access was denied. Check your sign-in and Jellyfin permissions."
                e is IllegalArgumentException -> e.message ?: "Check the server address."
                e is IllegalStateException ->
                    e.message ?: "The server could not complete this action."
                else -> "Couldn’t reach your library. Check the Pi connection, then try again."
            }
        return message
    }

    private fun fail(e: Exception) {
        val message = failureMessage(e)
        mutable.update { it.copy(error = message) }
    }
}
