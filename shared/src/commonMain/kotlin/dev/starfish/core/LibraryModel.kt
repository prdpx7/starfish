package dev.starfish.core

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.ktor.client.plugins.ClientRequestException
import org.kotlincrypto.hash.sha2.SHA256
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

data class SignInHint(val server: String, val userName: String, val seerrUrl: String?)

data class RelatedTitles(val itemId: String, val library: List<MediaItem> = emptyList(),
    val requestable: List<CatalogTitle> = emptyList())

@Serializable
private data class LibraryCache(
    val items: List<MediaItem>,
    val resume: List<MediaItem>,
    val savedAt: Long,
    val favorites: List<MediaItem> = emptyList(),
    val total: Int = items.size,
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
    val startupFailed: Boolean = false,
    val confirmConnectionReset: Boolean = false,
    val connectionRemovalPending: Boolean = false,
    /** Non-secret addresses kept after a deliberate sign-out so the viewer need not retype them. */
    val signInHint: SignInHint? = null,
    val session: Session? = null,
    val items: List<MediaItem> = emptyList(),
    val resume: List<MediaItem> = emptyList(),
    val favorites: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val cached: Boolean = false,
    val selected: MediaItem? = null,
    /** "More like this" for [selected]: Jellyfin's similar library titles and Seerr's related titles to request. */
    val related: RelatedTitles? = null,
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
    /** Titles like [catalogTitle] from Seerr, so a request page leads on to more of the same. */
    val catalogRelated: List<CatalogTitle> = emptyList(),
    /** Request pages opened one from another; Back returns through them. */
    val catalogTrail: List<CatalogTitle> = emptyList(),
    val requests: List<RequestStatus> = emptyList(),
    val request: RequestStatus? = null,
    val releaseSearch: ReleaseSearch? = null,
    val releaseSearchError: String? = null,
    val requestsLoading: Boolean = false,
    val requestsNextStart: Int? = null,
    val requestsStart: Int = 0,
    val cachedAt: Long? = null,
    val catalogCachedAt: Long? = null,
    val requestsCachedAt: Long? = null,
    val catalogError: String? = null,
    val librarySearchError: String? = null,
    val requestsObservedAt: Long? = null,
    val seerrError: String? = null,
    val requestsError: String? = null,
    val connectionError: String? = null,
    val connectionMessage: String? = null,
    val detailLoading: Boolean = false,
    val detailError: String? = null,
) {
    val visibleCatalog: List<CatalogTitle> get() = catalog.filterNot { title ->
        search.any { local -> local.type == (if (title.type == "tv") "Series" else "Movie") &&
            local.providerIds.any { (key, value) -> key.equals("Tmdb", true) && value == title.id.toString() } }
    }
}

open class LibraryModel(
    private val app: ClientRuntime,
    private val store: SessionPersistence = app.sessions,
) : ViewModel() {
    private val api by lazy { app.jellyfin }
    private val seerr by lazy { app.seerr }
    private val cache by lazy { app.metadata }
    private var cacheLease: CacheLease? = null
    private var authJob: Job? = null
    private var catalogJob: Job? = null
    private var requestsJob: Job? = null
    private val mutable = MutableStateFlow(LibraryState())
    val state = mutable.asStateFlow()
    fun snapshot(): LibraryState = state.value
    fun observeState(observer: (LibraryState) -> Unit): StateObservation =
        StateObservation(viewModelScope.launch { state.collect(observer) })

    private var startupJob: Job? = null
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
    private var reports: PlaybackReports? = null

    private fun isCurrent(s: Session) = mutable.value.session == s

    /**
     * OkHttp reports a read cancelled by a newer job as IOException("Canceled"), not as a
     * CancellationException; a cancelled job's failure must never reach the viewer as an error.
     */
    private suspend fun Exception.rethrowIfCancelled() {
        if (this is CancellationException) throw this
        currentCoroutineContext().ensureActive()
    }

    /**
     * `busy` belongs to the signed-in viewer, not to one Session value: a Seerr cookie expiry replaces
     * the Session mid-operation and must not leave every action disabled. Sign-out clears the viewer
     * and keeps its own `busy` while removing saved connections.
     */
    private fun releaseBusy(s: Session) = mutable.update {
        val current = it.session
        if (current != null && current.server == s.server && current.userId == s.userId) it.copy(busy = false) else it
    }

    /** A playback negotiation still in flight must not open the player after the viewer navigated away. */
    private fun cancelPendingPlayback() {
        if (mutable.value.playback != null || playJob?.isActive != true) return
        playJob?.cancel()
        playJob = null
        mutable.update { it.copy(busy = false) }
    }

    private fun catalogCacheKey(query: String) = "catalog:" +
        SHA256().digest(query.encodeToByteArray())
            .joinToString("") { it.toUByte().toString(16).padStart(2, '0') }

    private fun readAutoplay(s: Session) = app.settings.autoplay(s)

    fun setAutoplay(enabled: Boolean) {
        val session = mutable.value.session ?: return
        val previous = mutable.value.autoplay
        mutable.update { it.copy(autoplay = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                app.settings.setAutoplay(session, enabled)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                mutable.update {
                    if (it.session == session && it.autoplay == enabled)
                        it.copy(autoplay = previous, error = "Starfish couldn’t save autoplay. It keeps your previous choice.")
                    else it
                }
            }
        }
    }

    fun configureTracking(service: String, server: String, credential: String, username: String = "") {
        val s = mutable.value.session ?: return
        if (mutable.value.busy) return
        require(service in setOf("radarr", "prowlarr", "qbit"))
        mutable.update { it.copy(busy = true, connectionError = null, connectionMessage = null) }
        authJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val url = server.takeIf { it.isNotBlank() }?.let(::serverUrl)
                val next = when (service) {
                    "qbit" -> {
                        val connection = url?.let { DownloadConnection(it, username.trim(), credential) }
                        app.backends.clearDownloadSession()
                        if (connection != null) app.backends.validateDownload(s, connection)
                        s.copy(downloader = connection)
                    }
                    else -> {
                        val connection = url?.let { ApiConnection(it, credential.trim()) }
                        if (connection != null) app.backends.validate(connection, prowlarr = service == "prowlarr")
                        if (service == "radarr") s.copy(radarr = connection) else s.copy(prowlarr = connection)
                    }
                }
                ensureActive()
                if (!isCurrent(s)) return@launch
                detailJob?.cancelAndJoin()
                requestsJob?.cancelAndJoin()
                store.save(next)
                ensureActive()
                cacheLease?.let { cache.invalidate(it); cache.purge(it) }
                val lease = cache.activate(next)
                cacheLease = lease
                mutable.update { if (it.session == s) it.copy(session = next, requests = emptyList(), request = null, releaseSearch = null,
                    connectionMessage = if (url == null) "Connection removed. Seerr requests are not cancelled." else "Connection verified and saved securely.") else it }
                if (!isCurrent(next)) { cache.invalidate(lease); cache.purge(lease) }
                requestsAt = 0
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isCurrent(s)) mutable.update { it.copy(connectionError = "Could not connect to $service. Check its address and authentication. No connection was changed.") }
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    init { restoreSession() }

    fun restoreSession() {
        val current = mutable.value
        if (current.busy || current.connectionRemovalPending || current.session != null ||
            (current.booting && startupJob?.isActive == true)) return
        val previous = startupJob
        mutable.update { it.copy(booting = true, startupFailed = false, confirmConnectionReset = false, error = null) }
        startupJob = viewModelScope.launch(Dispatchers.IO) {
            previous?.join()
            try {
                deviceId = app.settings.deviceId()
                val session = store.read()
                ensureActive()
                mutable.update {
                    // A signed-in start is loading until its first refresh ends: an empty list before that is
                    // not an empty library, and must not say so.
                    it.copy(booting = false, session = session, loading = session != null,
                        autoplay = session?.let(::readAutoplay) ?: false)
                }
                if (session != null) {
                    val lease = cache.activate(session).also { cacheLease = it }
                    val saved = cache.read(lease, "home")?.let {
                        runCatching { StarfishJson.decodeFromString<LibraryCache>(it.json) }.getOrNull()
                    }
                    if (saved != null && isCurrent(session)) mutable.update {
                        it.copy(items = saved.items, resume = saved.resume, favorites = saved.favorites,
                            total = saved.total, cached = true, cachedAt = saved.savedAt)
                    }
                    if (isCurrent(session)) refresh()
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                cacheLease?.let(cache::invalidate)
                cacheLease = null
                mutable.value = LibraryState(booting = false, startupFailed = true,
                    error = "Starfish couldn’t open your saved connections. Retry before you sign in. Your saved sign-in is unchanged.")
            }
        }
    }

    fun requestConnectionReset() {
        val current = mutable.value
        if (current.startupFailed && !current.booting && !current.busy && current.session == null &&
            !current.connectionRemovalPending) mutable.update { it.copy(confirmConnectionReset = true) }
    }

    fun cancelConnectionReset() {
        mutable.update { it.copy(confirmConnectionReset = false) }
    }

    fun confirmConnectionReset() {
        if (!mutable.value.confirmConnectionReset) return
        removeSavedConnection()
    }

    fun retrySavedConnection() {
        // A failed, explicitly authorized removal must never restore the previous viewer.
        if (mutable.value.connectionRemovalPending) removeSavedConnection() else restoreSession()
    }

    private fun removeSavedConnection() {
        val current = mutable.value
        if (!current.startupFailed || current.booting || current.busy || current.session != null ||
            (!current.confirmConnectionReset && !current.connectionRemovalPending)) return
        val previous = startupJob
        mutable.update { it.copy(busy = true, confirmConnectionReset = false, connectionRemovalPending = true, error = null) }
        startupJob = viewModelScope.launch(Dispatchers.IO) {
            previous?.join()
            clearSavedConnection()
        }
    }

    private suspend fun clearSavedConnection(hint: SignInHint? = null): Boolean = try {
        val identity = deviceId.ifEmpty { app.settings.deviceId() }
        store.clear()
        check(store.read() == null)
        currentCoroutineContext().ensureActive()
        deviceId = identity
        mutable.value = LibraryState(booting = false, error = mutable.value.error, signInHint = hint,
            connectionMessage = if (hint != null) "You’re signed out." else "Saved connection removed from this device. Sign in again.")
        true
    } catch (e: Exception) {
        e.rethrowIfCancelled()
        mutable.value = LibraryState(booting = false, startupFailed = true, connectionRemovalPending = true,
            error = "Starfish couldn’t confirm that it removed the connection. Viewing and sign-in stay closed until you retry the removal. The saved sign-in may still be on this device.")
        false
    }

    fun connectProxy(connectionUrl: String) {
        if (mutable.value.busy || mutable.value.booting || mutable.value.startupFailed || mutable.value.session != null) return
        mutable.update { it.copy(busy = true, error = null) }
        authJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val session = connectStarfish(app.client, connectionUrl, deviceId)
                ensureActive()
                store.save(session)
                cacheLease = cache.activate(session)
                mutable.value = LibraryState(booting = false, session = session, loading = true, autoplay = readAutoplay(session))
                loadedAt = 0
                refresh(force = true)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun login(server: String, user: String, password: String, seerrUrl: String = "") {
        if (mutable.value.busy || mutable.value.booting || mutable.value.startupFailed) return
        mutable.update { it.copy(busy = true, error = null) }
        authJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                var session = api.login(server, user, password, deviceId)
                var warning: String? = null
                if (seerrUrl.isNotBlank()) try {
                    session = seerr.login(session, seerrUrl, user, password)
                    session = withSeerrRadarr(session)
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    warning = "Library connected. ${failureMessage(e)}"
                }
                ensureActive()
                store.save(session)
                cacheLease = cache.activate(session)
                mutable.update {
                    LibraryState(
                        booting = false,
                        session = session,
                        loading = true,
                        autoplay = readAutoplay(session),
                        seerrError = warning,
                    )
                }
                refresh(force = true)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (e is ClientRequestException && e.response.status.value == 401) {
                    mutable.update { it.copy(error = "Wrong username or password.") }
                } else fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun refresh(force: Boolean = false) {
        val s = mutable.value.session ?: return
        if (
            loadJob?.isActive == true ||
                (!force && loadedAt != 0L && app.clock.elapsedMillis() - loadedAt < 60_000)
        )
            return
        loadJob =
            viewModelScope.launch(Dispatchers.IO) {
                mutable.update { it.copy(loading = true, error = null) }
                try {
                    supervisorScope {
                        var partial = false
                        val library = async { api.library(s) }
                        val resume = async {
                            try {
                                api.resume(s).items
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                partial = true
                                mutable.value.resume
                            }
                        }
                        val favorites = async {
                            try {
                                api.library(s, favorites = true).items
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                partial = true
                                mutable.value.favorites
                            }
                        }
                        val page = library.await()
                        val watching = resume.await()
                        val saved = favorites.await()
                        ensureActive()
                        if (!isCurrent(s)) return@supervisorScope
                        val observedAt = app.clock.epochMillis()
                        mutable.update {
                            it.copy(
                                items = page.items,
                                resume = watching,
                                favorites = saved,
                                total = page.total,
                                cached = partial,
                                cachedAt = if (partial) it.cachedAt else observedAt,
                                error = if (partial) "Some rows didn’t refresh. Starfish keeps the rows it loaded before." else null,
                            )
                        }
                        loadedAt = app.clock.elapsedMillis()
                        cacheLease?.takeUnless { partial }?.let { lease ->
                            cache.write(lease, "home", StarfishJson.encodeToString(
                                LibraryCache(page.items, watching, observedAt, saved, page.total)))
                        }
                    }
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    if (isCurrent(s)) {
                        if (e is ClientRequestException && e.response.status.value == 401) {
                            signOut()
                            mutable.update { it.copy(error = "Your Jellyfin session expired. Sign in again.") }
                            return@launch
                        }
                        fail(e)
                        mutable.update { it.copy(cached = it.items.isNotEmpty()) }
                    }
                } finally {
                    if (isActive) mutable.update { if (it.session == s) it.copy(loading = false) else it }
                }
            }
    }

    fun loadMore() {
        val s = mutable.value.session ?: return
        if (loadJob?.isActive == true || mutable.value.items.size >= minOf(mutable.value.total, 200)) return
        loadJob =
            viewModelScope.launch(Dispatchers.IO) {
                mutable.update { it.copy(loading = true) }
                try {
                    val page = api.library(s, mutable.value.items.size)
                    ensureActive()
                    if (!isCurrent(s)) return@launch
                    mutable.update {
                        it.copy(
                            items = (it.items + page.items).distinctBy(MediaItem::id).take(200),
                            total = page.total,
                        )
                    }
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    if (isCurrent(s)) fail(e)
                } finally {
                    if (isActive) mutable.update { if (it.session == s) it.copy(loading = false) else it }
                }
            }
    }

    private var relatedJob: Job? = null

    private suspend fun <T> quietly(block: suspend () -> T): T? = try { block() } catch (e: Exception) {
        e.rethrowIfCancelled(); null
    }

    /**
     * Both lists load beside the title details and never block or fail them: Jellyfin's similar titles at once,
     * Seerr's related titles once the TMDB id is known (list rows do not carry it).
     */
    private fun loadRelated(session: Session, item: MediaItem, detail: Deferred<MediaItem?>) {
        relatedJob?.cancel()
        if (item.type !in setOf("Movie", "Series")) return
        relatedJob = viewModelScope.launch(Dispatchers.IO) {
            fun publish(change: (RelatedTitles) -> RelatedTitles) = mutable.update {
                if (it.session == session && it.selected?.id == item.id)
                    it.copy(related = change(it.related?.takeIf { r -> r.itemId == item.id } ?: RelatedTitles(item.id))) else it
            }
            coroutineScope {
                launch {
                    val library = quietly { api.similar(session, item.id) }.orEmpty().filter { it.id != item.id }
                    publish { it.copy(library = library) }
                }
                if (session.seerrConnected) launch {
                    val tmdb = (item.providerIds["Tmdb"] ?: detail.await()?.providerIds?.get("Tmdb"))?.toIntOrNull() ?: return@launch
                    val requestable = quietly { seerr.recommendations(session, if (item.type == "Series") "tv" else "movie", tmdb) }.orEmpty()
                    publish { it.copy(requestable = requestable) }
                }
            }
        }
    }

    fun select(item: MediaItem?) {
        if (item == null) cancelPendingPlayback()
        detailJob?.cancel()
        if (item == null || item.id != mutable.value.related?.itemId) { relatedJob?.cancel(); mutable.update { it.copy(related = null) } }
        mutable.update {
            it.copy(
                selected = item,
                series = item?.takeIf { it.type == "Series" }?.let { SeriesDetails(it.id) },
                detailLoading = item != null && item.type != "Series",
                detailError = null,
                error = null,
            )
        }
        if (item == null) return
        val session = mutable.value.session ?: return
        val fetched = CompletableDeferred<MediaItem?>()
        if (mutable.value.related?.itemId != item.id) loadRelated(session, item, fetched)
        detailJob = viewModelScope.launch(Dispatchers.IO) {
            if (item.type == "Series") { fetched.complete(null); loadSeries(session, item) }
            else try {
                val detail = api.item(session, item.id).also { fetched.complete(it) }
                check(detail.id == item.id)
                ensureActive()
                mutable.update {
                    if (it.session == session && it.selected?.id == item.id) {
                        // A slow metadata read must not rewind a newer local watch/favorite change.
                        val current = it.selected!!
                        it.copy(selected = if (current.userData != item.userData) detail.copy(userData = current.userData) else detail,
                            detailLoading = false)
                    } else it
                }
            } catch (e: Exception) {
                fetched.complete(null)
                e.rethrowIfCancelled()
                mutable.update {
                    if (it.session == session && it.selected?.id == item.id)
                        it.copy(detailLoading = false, detailError = "Some details couldn’t load. You can still play this title.") else it
                }
            }
        }
    }

    private suspend fun loadSeries(session: Session, item: MediaItem) {
        try {
            val seasons =
                api.seasons(session, item.id)
                    .items
                    .sortedWith(compareBy<Season> { it.number ?: Int.MAX_VALUE }.thenBy { it.name })
            val first = seasons.firstOrNull { (it.number ?: 0) > 0 } ?: seasons.firstOrNull()
            currentCoroutineContext().ensureActive()
            mutable.update { state ->
                if (state.session == session && state.series?.id == item.id)
                    state.copy(
                        series = SeriesDetails(item.id, seasons, first?.id, loading = first != null)
                    )
                else state
            }
            if (first != null) loadEpisodePage(session, item.id, first.id, 0)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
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
                    ensureActive()
                    if (!isCurrent(session)) return@launch
                    mutable.update { it.copy(selected = series, series = SeriesDetails(series.id)) }
                    loadSeries(session, series)
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    if (isCurrent(session)) fail(e)
                } finally {
                    if (isActive) releaseBusy(session)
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
            currentCoroutineContext().ensureActive()
            mutable.update { state ->
                val series = state.series
                if (state.session != session || series?.id != seriesId || series.seasonId != seasonId) state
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
            e.rethrowIfCancelled()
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
        val s = mutable.value.session ?: return
        mutable.update {
            it.copy(query = query, searching = if (s.seerrConnected) it.searching else query.isNotBlank(), search = emptyList(), librarySearchError = null)
        }
        if (query.isBlank()) return
        searchJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    delay(300)
                    val page = api.search(s, query)
                    ensureActive()
                    if (isCurrent(s) && mutable.value.query == query) mutable.update { it.copy(search = page.items) }
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    // A replaced search's cancelled read surfaces from OkHttp as an IOException.
                    if (!isActive) throw CancellationException("Search replaced")
                    val message = failureMessage(e)
                    if (isCurrent(s) && mutable.value.query == query) mutable.update { it.copy(librarySearchError = message) }
                } finally {
                    if (isActive && !s.seerrConnected && isCurrent(s)) mutable.update { if (it.query == query) it.copy(searching = false) else it }
                }
            }
    }

    fun play(item: MediaItem, compatible: Boolean = false, sourceId: String? = null, audioIndex: Int? = null, remux: Boolean = false,
        audioOnly: Boolean = false) {
        if (mutable.value.busy || item.location in setOf("Virtual", "Offline")) return
        val session = mutable.value.session ?: return
        mutable.update { it.copy(busy = true, error = null) }
        playJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val playback = api.playback(session, item, app.profile, compatible, sourceId, audioIndex, remux, audioOnly)
                    ensureActive()
                    if (!isCurrent(session)) return@launch
                    nextEpisodeJob?.cancel()
                    nextEpisodeJob = null
                    mutable.update {
                        it.copy(playback = playback, playbackEnded = false, nextEpisode = null)
                    }
                    refreshNextEpisode()
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    if (isCurrent(session)) fail(e)
                } finally {
                    if (isActive) releaseBusy(session)
                }
            }
    }

    /** Optional playback metadata must never delay first picture or replace its player lifetime. */
    suspend fun playbackChapters(playback: Playback): List<Chapter> {
        val session = mutable.value.session ?: return emptyList()
        if (mutable.value.playback !== playback) return emptyList()
        return try {
            val chapters = playback.item.chapters.ifEmpty { api.item(session, playback.item.id)
                .takeIf { it.id == playback.item.id }?.chapters.orEmpty() }
            currentCoroutineContext().ensureActive()
            if (mutable.value.session == session && mutable.value.playback === playback)
                chapters.take(200).filter { it.startTicks >= 0 }.distinctBy { it.startTicks }.sortedBy { it.startTicks }
            else emptyList()
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            emptyList()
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
                    ensureActive()
                    mutable.update {
                        if (it.session == session && it.playback === playback)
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
                        if (it.session == session && it.playback === playback)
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
    ) {
        val current = mutable.value
        val s = current.session ?: return
        if (!viewModelScope.isActive || current.playback !== p || current.playbackEnded || p.server != s.server) return
        val sender = reports ?: PlaybackReports(viewModelScope) { report ->
            api.report(report.session, report.playback, report.positionMs, report.paused, report.event)
        }.also { reports = it }
        sender.offer(s, p, position, paused, event)
    }

    fun finishPlayback(playback: Playback, positionMs: Long) {
        if (mutable.value.playback !== playback || mutable.value.playbackEnded) return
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

    fun retryPlayback(positionMs: Long, compatible: Boolean, audioIndex: Int? = mutable.value.playback?.audioIndex,
        remux: Boolean = mutable.value.playback?.remux == true,
        audioOnly: Boolean = compatible && mutable.value.playback?.audioOnly == true) {
        val previous = mutable.value.playback ?: return
        val item = previous.item.copy(userData = previous.item.userData.copy(positionTicks = positionMs.coerceAtLeast(0) * 10_000))
        closePlayer(positionMs)
        play(item, compatible = compatible, sourceId = previous.sourceId, audioIndex = audioIndex, remux = remux, audioOnly = audioOnly)
    }

    /** Renegotiates a converted stream with another source audio track, continuing from the same position. */
    fun switchAudio(index: Int, positionMs: Long) {
        val playback = mutable.value.playback ?: return
        if (index == playback.audioIndex || playback.audioChoices.none { it.index == index }) return
        retryPlayback(positionMs, playback.compatible, index)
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
        authJob?.cancel()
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
        reports?.close()
        reports = null
        val lease = cacheLease
        lease?.let(cache::invalidate)
        cacheLease = null
        mutable.value = LibraryState(booting = false, busy = true, startupFailed = true, connectionRemovalPending = true)
        startupJob = viewModelScope.launch(Dispatchers.IO) {
            authJob?.join()
            app.backends.clearDownloadSession()
            // The lease is already invalid. A metadata-purge failure must not prevent
            // removing credentials; private cached rows remain subject to normal eviction.
            runCatching { lease?.let(cache::purge) }
            if (!clearSavedConnection(SignInHint(s.server, s.userName, s.seerrUrl))) return@launch
            if (s.proxyOrigin == null) {
                runCatching { seerr.logout(s) }
                runCatching { api.logout(s) }
            }
        }
    }

    fun connectSeerr(server: String, username: String, password: String) {
        val s = mutable.value.session ?: return
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        authJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val connected = withSeerrRadarr(seerr.login(s, server, username, password))
                ensureActive()
                if (!isCurrent(s)) return@launch
                catalogJob?.cancel()
                requestsJob?.cancel()
                cacheLease?.let(cache::purge)
                store.save(connected)
                cacheLease = cache.activate(connected)
                catalogAt = 0; requestsAt = 0; catalogQuery = null
                mutable.update { it.copy(session = connected, catalog = emptyList(), requests = emptyList(), catalogError = null, requestsError = null, seerrError = null) }
                loadedAt = 0
                refresh(force = true)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isCurrent(s)) fail(e)
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Owners never type Radarr's address or key: Seerr already holds them and shows them to admins.
     * Silent when Seerr has none, the viewer is not an admin, or the address does not answer from here.
     */
    private suspend fun withSeerrRadarr(s: Session): Session {
        if (s.radarr != null || s.seerrCookie == null || s.proxyOrigin != null) return s
        return try {
            val connection = seerr.radarrConnection(s) ?: return s
            app.backends.validate(connection)
            s.copy(radarr = connection)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            s
        }
    }

    /** Settings action for a session that predates automatic setup, or whose Radarr connection was removed. */
    fun useSeerrRadarr() {
        val s = mutable.value.session ?: return
        if (mutable.value.busy || s.radarr != null) return
        mutable.update { it.copy(busy = true, connectionError = null, connectionMessage = null) }
        authJob = viewModelScope.launch(Dispatchers.IO) {
            var found: ApiConnection? = null
            try {
                found = seerr.radarrConnection(s) ?: error("Seerr has no movie server this account can use.")
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isCurrent(s)) mutable.update { it.copy(connectionError = (e as? IllegalStateException)?.message
                    ?: "Couldn’t read Radarr’s settings from Seerr. Connect Radarr manually.") }
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
            found?.let { configureTracking("radarr", it.url, it.apiKey) }
        }
    }

    private fun handleSeerrFailure(s: Session, error: Exception) {
        if (error !is SeerrException || !error.expired || !isCurrent(s)) return
        val disconnected = s.copy(seerrCookie = null, seerrUserId = null)
        cacheLease?.let(cache::purge)
        cacheLease = cache.activate(disconnected)
        store.save(disconnected)
        mutable.update { it.copy(session = disconnected, catalog = emptyList(), requests = emptyList(), searching = false, requestsLoading = false, seerrError = error.message) }
    }

    fun clearMetadataCache() {
        val s = mutable.value.session ?: return
        if (mutable.value.busy) return
        loadJob?.cancel(); catalogJob?.cancel(); requestsJob?.cancel()
        val lease = cacheLease ?: return
        cache.invalidate(lease)
        mutable.update { it.copy(busy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val purged = cache.purge(lease)
            if (!isCurrent(s)) { releaseBusy(s); return@launch }
            cacheLease = cache.activate(s)
            loadedAt = 0; requestsAt = 0; catalogAt = 0; catalogQuery = null
            mutable.update { it.copy(items = emptyList(), resume = emptyList(), favorites = emptyList(), catalog = emptyList(), requests = emptyList(), cached = false, cachedAt = null, catalogCachedAt = null, requestsCachedAt = null, busy = false,
                error = if (purged) null else "Starfish couldn’t clear the saved browsing data. Your library still loads from the server.") }
            if (purged) refresh(force = true)
        }
    }

    fun discover(query: String, force: Boolean = false) {
        if (!force && catalogQuery == query && app.clock.elapsedMillis() - catalogAt < 60_000) return
        catalogJob?.cancel()
        val s = mutable.value.session ?: return
        if (!s.seerrConnected) {
            search(query)
            return
        }
        search(query)
        mutable.update { it.copy(query = query, searching = true, catalog = emptyList(), catalogError = null, catalogCachedAt = null) }
        val lease = cacheLease
        catalogJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val key = catalogCacheKey(query)
                lease?.let { cache.read(it, key) }?.let { saved ->
                    val page = runCatching { StarfishJson.decodeFromString<CatalogPage>(saved.json) }.getOrNull()
                    if (page != null && isCurrent(s) && mutable.value.query == query)
                        mutable.update { it.copy(catalog = page.items, catalogCachedAt = saved.savedAt) }
                }
                if (query.isNotBlank()) delay(300)
                val page = seerr.discover(s, query)
                ensureActive()
                if (!isCurrent(s) || mutable.value.query != query) return@launch
                lease?.let { cache.write(it, key, StarfishJson.encodeToString(page)) }
                catalogAt = app.clock.elapsedMillis()
                catalogQuery = query
                mutable.update { it.copy(catalog = page.items, catalogCachedAt = null) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                val message = failureMessage(e)
                if (isCurrent(s) && mutable.value.query == query) {
                    handleSeerrFailure(s, e)
                    mutable.update { it.copy(catalogError = message) }
                }
            } finally {
                if (isActive && isCurrent(s)) mutable.update { if (it.query == query) it.copy(searching = false) else it }
            }
        }
    }

    /** Opens a request page from outside (search, a library title); starts a fresh trail. */
    fun selectCatalog(item: CatalogTitle?) = showCatalog(item, emptyList())

    /** Opens a title from "More like this" on a request page; Back returns to the page it came from. */
    fun openRelatedCatalog(item: CatalogTitle) {
        val current = mutable.value.catalogTitle ?: return selectCatalog(item)
        showCatalog(item, (mutable.value.catalogTrail + current).takeLast(20))
    }

    /** Back from a request page: the previous one in the trail, or out of the catalog. */
    fun closeCatalog() {
        val trail = mutable.value.catalogTrail
        if (trail.isEmpty()) showCatalog(null, emptyList()) else showCatalog(trail.last(), trail.dropLast(1))
    }

    /** Checks the current request page again without losing the way back. */
    fun refreshCatalog() {
        mutable.value.catalogTitle?.let { showCatalog(it, mutable.value.catalogTrail) }
    }

    private fun showCatalog(item: CatalogTitle?, trail: List<CatalogTitle>) {
        detailJob?.cancel()
        mutable.update {
            it.copy(catalogTitle = item?.copy(availability = "checking"), error = null,
                catalogRelated = if (item != null && it.catalogTitle?.id == item.id && it.catalogTitle.type == item.type) it.catalogRelated else emptyList(),
                catalogTrail = if (item == null) emptyList() else trail)
        }
        val s = mutable.value.session ?: return
        if (item == null) return
        detailJob =
            viewModelScope.launch(Dispatchers.IO) {
                // More like this loads beside the details and never blocks or fails them.
                launch {
                    val related = quietly { seerr.recommendations(s, item.type, item.id, includeAvailable = true) }.orEmpty()
                    if (isCurrent(s)) mutable.update {
                        if (it.catalogTitle?.id == item.id && it.catalogTitle.type == item.type) it.copy(catalogRelated = related) else it
                    }
                }
                try {
                    val detail = seerr.detail(s, item)
                    val library = app.availability.check(s, detail)
                    val available = detail.copy(
                        availability = when {
                            library.match != null -> "available"
                            !library.confirmed -> "unconfirmed"
                            detail.requestId != null || detail.status in setOf(2, 3, 4, 5) -> "requested"
                            else -> "requestable"
                        },
                        jellyfinItemId = library.match?.itemId,
                    )
                    ensureActive()
                    if (!isCurrent(s)) return@launch
                    mutable.update {
                        if (it.catalogTitle?.id == item.id && it.catalogTitle.type == item.type)
                            it.copy(catalogTitle = available)
                        else it
                    }
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    if (!isCurrent(s)) return@launch
                    fail(e)
                    handleSeerrFailure(s, e)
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

    suspend fun movieRequestProfiles(): List<MovieRequestProfile> = withContext(Dispatchers.IO) {
        val session = mutable.value.session ?: error("Sign in before choosing a profile.")
        val profiles = seerr.movieRequestProfiles(session)
        check(isCurrent(session)) { "The active profile changed. Open the title again." }
        profiles
    }

    fun submitRequest(item: CatalogTitle, seasons: List<Int>) = submitRequest(item, seasons, null)

    fun submitRequest(item: CatalogTitle, seasons: List<Int>, profile: MovieRequestProfile?) {
        if (mutable.value.busy) return
        val s = mutable.value.session ?: return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val current = seerr.detail(s, item)
                val library = app.availability.check(s, current)
                check(library.confirmed && library.match == null) { "Starfish couldn’t confirm whether this title is in your library. Check again before you request it." }
                val receipt = seerr.request(s, current, seasons, profile)
                ensureActive()
                if (!isCurrent(s)) return@launch
                val accepted =
                    RequestStatus(
                        receipt.id,
                        item.id,
                        item.type,
                        item.name,
                        item.overview,
                        when (receipt.status) { 1 -> "approval"; 2 -> "requested"; 3 -> "denied"; 4 -> "failed"; else -> "unknown" },
                        evidence =
                            listOf(
                                "Seerr received this request. Approval and the download come next."
                            ),
                        seasons = seasons, imdbId = current.imdbId,
                    )
                mutable.update { it.copy(catalogTitle = null, catalogTrail = emptyList(), catalogRelated = emptyList(), request = accepted) }
                loadRequests(force = true)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isCurrent(s)) { fail(e); handleSeerrFailure(s, e) }
            } finally {
                if (isActive) mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun openCatalogRequest(id: Int) {
        val s = mutable.value.session ?: return
        detailJob?.cancel()
        detailJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val request = seerr.ownedRequest(s, id)
                ensureActive()
                if (isCurrent(s)) {
                    mutable.update { it.copy(catalogTitle = null, catalogTrail = emptyList(), catalogRelated = emptyList()) }
                    selectRequest(request)
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isCurrent(s)) { fail(e); handleSeerrFailure(s, e) }
            }
        }
    }

    fun loadRequests(force: Boolean = false, start: Int = mutable.value.requestsStart) {
        val s = mutable.value.session ?: return
        if (
            !s.seerrConnected ||
                requestsJob?.isActive == true ||
                (!force && requestsAt != 0L && app.clock.elapsedMillis() - requestsAt < 10_000)
        )
            return
        requestsJob =
            viewModelScope.launch(Dispatchers.IO) {
                mutable.update { it.copy(requestsLoading = true, requestsError = null) }
                try {
                    val lease = cacheLease
                    (if (mutable.value.requests.isEmpty() || mutable.value.requestsStart != start) lease?.let { cache.read(it, "requests:$start") } else null)?.let { saved ->
                        val page = runCatching { StarfishJson.decodeFromString<RequestPage>(saved.json) }.getOrNull()
                        if (page != null && isCurrent(s)) mutable.update { it.copy(requests = page.items, requestsStart = start,
                            requestsNextStart = page.nextStart, requestsCachedAt = saved.savedAt, requestsObservedAt = saved.savedAt) }
                    }
                    val live = seerr.requests(s, start)
                    val page = live.copy(items = live.items.map { fresh ->
                        val old = mutable.value.requests.firstOrNull { it.id == fresh.id && it.mediaId == fresh.mediaId }
                        val named = if (fresh.metadataUnavailable && old != null) fresh.copy(title = old.title,
                            overview = old.overview, posterPath = old.posterPath, imdbId = old.imdbId) else fresh
                        named.keepTracking(old)
                    })
                    ensureActive()
                    if (!isCurrent(s)) return@launch
                    cacheLease?.let { cache.write(it, "requests:$start", StarfishJson.encodeToString(page)) }
                    requestsAt = app.clock.elapsedMillis()
                    mutable.update {
                        it.copy(
                            requests = page.items,
                            requestsNextStart = page.nextStart,
                            requestsStart = start,
                            requestsCachedAt = null,
                            requestsObservedAt = app.clock.epochMillis(),
                            requestsError = null,
                        )
                    }
                    mutable.value.request?.let(::selectRequest)
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    val message = failureMessage(e)
                    if (isCurrent(s)) {
                        handleSeerrFailure(s, e)
                        mutable.update { it.copy(requestsError = message, requestsCachedAt = it.requestsCachedAt ?: it.requestsObservedAt) }
                    }
                } finally {
                    if (isCurrent(s)) mutable.update { it.copy(requestsLoading = false) }
                }
            }
    }

    fun selectRequest(request: RequestStatus?) {
        if (request == null) cancelPendingPlayback()
        if (request != null && mutable.value.request?.id == request.id && detailJob?.isActive == true) return
        detailJob?.cancel()
        mutable.update { it.copy(request = request, error = null,
            releaseSearch = it.releaseSearch?.takeIf { search -> search.requestId == request?.id },
            releaseSearchError = it.releaseSearchError?.takeIf { _ -> it.request?.id == request?.id }) }
        val s = mutable.value.session ?: return
        if (request == null) return
        detailJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val lease = cacheLease
                val cached = lease?.let { cache.read(it, "request:${request.id}") }?.let {
                    runCatching { StarfishJson.decodeFromString<RequestStatus>(it.json) }.getOrNull()
                }
                val previous = request.keepTracking(cached)
                if (isCurrent(s)) mutable.update { if (it.request?.id == request.id) it.copy(request = previous) else it }
                val response = seerr.ownedRequest(s, request.id)
                val fresh = if (response.metadataUnavailable) response.copy(title = request.title, overview = request.overview,
                    posterPath = request.posterPath, imdbId = request.imdbId) else response
                val checked = setOf("requested", "acquiring", "available_unconfirmed", "scanning")
                fun libraryTitle(r: RequestStatus) = CatalogTitle(r.mediaId, r.title, r.mediaType,
                    tvdbId = r.tvdbId, mappedLibraryId = r.mappedLibraryId, imdbId = r.imdbId)
                val (observed, library) = supervisorScope {
                    // The Jellyfin check needs only Seerr's identity, so it runs alongside the download tracking.
                    // A placeholder title would search by the wrong name; then it waits for Radarr's title.
                    val early = if (fresh.stage in checked && !fresh.metadataUnavailable)
                        async { app.availability.check(s, libraryTitle(fresh), fresh.is4k) } else null
                    val observed = try { app.tracking.observe(s, fresh, previous, app.clock.epochMillis()) }
                        catch (e: Exception) { early?.cancel(); throw e }
                    val library = when {
                        observed.stage !in checked -> { early?.cancel(); null }
                        early != null -> early.await()
                        else -> app.availability.check(s, libraryTitle(observed), observed.is4k)
                    }
                    observed to library
                }
                val match = library?.match
                val confirmed = if (observed.mediaType == "movie" && match?.sourceId != null)
                    observed.copy(stage = "ready", jellyfinItemId = match.itemId, jellyfinSourceId = match.sourceId,
                        steps = observed.steps.map { if (it.id == "library") JourneyStep("library", "done", "In your Jellyfin library and ready to play", app.clock.epochMillis()) else it },
                        evidence = observed.evidence + "Jellyfin has this title in your library and can play it.") else observed
                ensureActive()
                if (isCurrent(s)) {
                    lease?.let { cache.write(it, "request:${request.id}", StarfishJson.encodeToString(confirmed)) }
                    mutable.update { if (it.request?.id == request.id) it.copy(request = confirmed,
                        requests = it.requests.map { row -> if (row.id == confirmed.id) confirmed else row }) else it }
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isCurrent(s)) {
                    fail(e)
                    handleSeerrFailure(s, e)
                    mutable.update { state ->
                        val last = state.request
                        if (last?.id == request.id) state.copy(request = last.copy(
                            stage = if (last.transfer != null) last.stage else "unknown", progressStale = last.transfer != null,
                            jellyfinItemId = null, jellyfinSourceId = null,
                            steps = last.steps.map { step -> if (step.id == "request") step.copy(status = "unavailable", detail = "Couldn’t reach Seerr. Showing what it last reported.") else step },
                        )) else state
                    }
                }
            }
        }
    }

    /** Movie requests with no linked transfer, once Radarr is connected. Prowlarr and qBittorrent only widen the search. */
    fun canChooseRelease(session: Session?, request: RequestStatus?): Boolean =
        session?.radarr != null && request != null && request.mediaType == "movie" && !request.is4k &&
            request.stage in setOf("requested", "acquiring") && request.transfer == null

    /** Whether a wider Prowlarr search (sent to qBittorrent) is available besides Radarr's own search. */
    fun canSearchWidely(session: Session?): Boolean = session?.prowlarr != null && session.downloader != null

    fun findReleases() {
        val snapshot = mutable.value
        val request = snapshot.request ?: return
        val session = snapshot.session ?: return
        if (snapshot.busy || !canChooseRelease(session, request)) return
        mutable.update { it.copy(busy = true, releaseSearchError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val radarr = session.radarr!!
                val movie = app.backends.movie(radarr, request.mediaId) ?: error("Radarr has not listed this movie yet.")
                // Radarr's results first: choosing one keeps Radarr in charge of tracking and import.
                val own = app.backends.radarrReleases(radarr, movie.id)
                val query = releaseQuery(request.title)
                val wide = if (canSearchWidely(session)) app.backends.searchReleases(session.prowlarr!!, query)
                    .filter { matchesRequestedTitle(request.title, it.title) }
                    .filterNot { candidate -> own.any { it.title.equals(candidate.title, true) } } else emptyList()
                ensureActive()
                if (isCurrent(session)) mutable.update {
                    if (it.request?.id == request.id) it.copy(releaseSearch = ReleaseSearch(request.id, query,
                        rankReleases(own + wide).take(40), app.clock.epochMillis())) else it
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                val message = (e as? IllegalStateException)?.takeIf { it !is io.ktor.client.plugins.ResponseException }?.message
                if (isCurrent(session)) mutable.update {
                    if (it.request?.id == request.id) it.copy(releaseSearchError = message
                        ?: "Couldn’t search for releases. Try again; nothing was downloaded.") else it
                }
            } finally {
                if (isActive) releaseBusy(session)
            }
        }
    }

    /**
     * Radarr's own result goes back to Radarr, which downloads, tracks and imports it. A Prowlarr-only result is
     * sent to qBittorrent in Radarr's category; Radarr still decides whether the file is imported.
     */
    fun chooseRelease(candidate: ReleaseCandidate) {
        val snapshot = mutable.value
        val request = snapshot.request ?: return
        val session = snapshot.session ?: return
        if (snapshot.busy || !canChooseRelease(session, request) ||
            snapshot.releaseSearch?.candidates?.contains(candidate) != true) return
        if (!candidate.fromRadarr && !canSearchWidely(session)) return
        val radarr = session.radarr!!
        mutable.update { it.copy(busy = true, releaseSearchError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val movie = app.backends.movie(radarr, request.mediaId) ?: error("Radarr has not listed this movie yet.")
                check(!movie.hasFile) { "Radarr already has a file for this movie. Check again." }
                check(app.backends.queue(radarr, movie.id).isEmpty()) { "Radarr is already downloading this movie." }
                if (candidate.fromRadarr) app.backends.grabRadarrRelease(radarr, candidate, movie.id)
                else {
                    val downloader = session.downloader!!
                    val tag = ownerSelectionTag(movie.id)
                    check(app.backends.taggedTorrents(session, downloader, tag).isEmpty()) {
                        "A release chosen in Starfish is already in qBittorrent for this movie. Check again."
                    }
                    val magnet = app.backends.magnetFor(session.prowlarr!!, candidate)
                    app.backends.addTorrent(session, downloader, candidate, magnet, app.backends.movieCategory(radarr), tag, releaseFolderName(movie))
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                val message = (e as? IllegalStateException)?.takeIf { it !is io.ktor.client.plugins.ResponseException }?.message
                if (isCurrent(session)) mutable.update {
                    if (it.request?.id == request.id) it.copy(releaseSearchError = message
                        ?: "Couldn’t start this download. Check again before choosing it again.") else it
                }
            } finally {
                if (isActive) {
                    releaseBusy(session)
                    if (isCurrent(session)) mutable.value.request?.takeIf { it.id == request.id }?.let(::selectRequest)
                }
            }
        }
    }

    fun openAvailable(item: CatalogTitle) {
        val s = mutable.value.session ?: return
        val id = item.jellyfinItemId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val checked = app.availability.check(s, item)
                check(checked.match?.itemId == id) { "Library availability changed. Check the title again." }
                val media = api.item(s, id)
                ensureActive()
                if (!isCurrent(s)) return@launch
                mutable.update { it.copy(catalogTitle = null, catalogTrail = emptyList(), catalogRelated = emptyList()) }
                select(media)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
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
                ensureActive()
                if (!isCurrent(s)) return@launch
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
                e.rethrowIfCancelled()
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
                    val checked = app.availability.check(session, CatalogTitle(request.mediaId, request.title, request.mediaType,
                        tvdbId = request.tvdbId, mappedLibraryId = id, imdbId = request.imdbId), request.is4k)
                    check(checked.match?.itemId == id && checked.match?.sourceId == request.jellyfinSourceId) {
                        "The confirmed library copy is no longer available. Check the request again."
                    }
                    val item = api.item(session, id)
                    val playback =
                        api.playback(
                            session,
                            item,
                            app.profile,
                            sourceId = request.jellyfinSourceId,
                        )
                    ensureActive()
                    if (!isCurrent(session)) return@launch
                    nextEpisodeJob?.cancel()
                    nextEpisodeJob = null
                    mutable.update {
                        it.copy(playback = playback, playbackEnded = false, nextEpisode = null)
                    }
                    refreshNextEpisode()
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    if (isCurrent(session)) fail(e)
                } finally {
                    if (isActive) releaseBusy(session)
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
                e is io.ktor.client.plugins.ResponseException ->
                    "The server couldn’t do this and answered with error ${e.response.status.value}. Try again."
                e is IllegalArgumentException -> e.message ?: "Check the server address."
                e is IllegalStateException ->
                    e.message ?: "The server could not complete this action."
                else -> "Couldn’t reach your library. Check your server connection, then try again."
            }
        return message
    }

    private fun fail(e: Exception) {
        val message = failureMessage(e)
        mutable.update { it.copy(error = message) }
    }
}
