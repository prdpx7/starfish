# State-machine audit

Audit date: 2026-11-03. Scope: every owned runtime-state location in `apps/tv/src/main`, `shared/src/commonMain`, and the separate browser reference in `src/`. This inventories the implementation, not just the intended flows. The superseded Node service, research checkouts, Gradle/build tooling, and internal Android/Media3/Coil machines are not product runtime state.

An implicit machine is a set of values whose valid next value depends on an event and its prior state, even if implemented as booleans, nullable objects, jobs, timers or a mutex. Independent regions are listed separately. Not every boolean requires its own class or state-machine framework. Pure availability/acquisition projections are identified separately from machines that remember history.

Read alongside [flows and states](FLOWS_AND_STATES.md), [implementation status](IMPLEMENTATION_STATUS.md), [failure validation](FAILURE_VALIDATION.md), and [performance policy](PERFORMANCE.md).

## Ownership map

- [LibraryModel](../apps/tv/src/main/kotlin/dev/finesse/tv/LibraryModel.kt) owns most domain/UI observation state, cancellation and request jobs.
- [FinesseApp](../apps/tv/src/main/kotlin/dev/finesse/tv/FinesseApp.kt), [SeriesScreen](../apps/tv/src/main/kotlin/dev/finesse/tv/SeriesScreen.kt), [ServiceScreens](../apps/tv/src/main/kotlin/dev/finesse/tv/ServiceScreens.kt), [SettingsScreen](../apps/tv/src/main/kotlin/dev/finesse/tv/SettingsScreen.kt) and [TrackingSettings](../apps/tv/src/main/kotlin/dev/finesse/tv/TrackingSettings.kt) own local navigation, input and focus state.
- [PlayerScreen](../apps/tv/src/main/kotlin/dev/finesse/tv/PlayerScreen.kt) and [PlaybackPlayer](../apps/tv/src/main/kotlin/dev/finesse/tv/PlaybackPlayer.kt) bridge Compose lifecycle, Media3, text selection and reporting.
- [SessionStore](../apps/tv/src/main/kotlin/dev/finesse/tv/SessionStore.kt) and [MetadataCache](../apps/tv/src/main/kotlin/dev/finesse/tv/MetadataCache.kt) own two different persistence lifecycles. Metadata is evictable; credentials are not metadata.
- Shared [Seerr](../shared/src/commonMain/kotlin/dev/finesse/core/Seerr.kt), [BackendClients](../shared/src/commonMain/kotlin/dev/finesse/core/BackendClients.kt), [RequestTracking](../shared/src/commonMain/kotlin/dev/finesse/core/RequestTracking.kt) and [LibraryAvailability](../shared/src/commonMain/kotlin/dev/finesse/core/LibraryAvailability.kt) own service-session, reconciliation and evidence rules.

## Native app inventory

States below are names for existing combinations, not claims that corresponding enums already exist.

| ID | Machine and implementation | States and events | Persistence / reset / side effects |
|---|---|---|---|
| N01 | Bootstrap, `LibraryModel.init` | Starting → device ID/session read → signed out or authenticated → cache hydration → live refresh. Cancellation must stop late hydration. | Device ID and encrypted session survive process death; `LibraryState` does not. |
| N02 | Jellyfin sign-in/out, `login`, `signOut` | Idle → authenticating → optional Seerr sign-in → secure save → connected; error → retry. Connected → signing out → local removal and best-effort remote logout. HTTP 401 during Home refresh also signs out. | `authJob`, `busy`, `session`, `error`; credentials in secure storage, never SQLite. Cancellation must not turn into successful authentication. |
| N03 | Encrypted session persistence, `SessionStore` | Absent → encrypted saved → decrypted/readable; invalid ciphertext/key → clear → signed out. | AES-GCM and Android Keystore; no plaintext fallback. Storage failure is not equivalent to a network timeout. |
| N04 | Root destination/overlay priority, `FinesseContent` | Player > boot > sign-in > catalog detail > journey > library/series detail > selected main page. Back dismisses the current layer or returns Home. | `page` is saveable; `selected`, `catalogTitle`, `request`, `playback` are model memory. Background layers intentionally coexist with player context. No durable full navigation stack. |
| N05 | Focus and scroll restoration, `FinesseContent`, `SeriesScreen` | Default navigation focus → card/episode focused → detail/player → return to prior target; season change resets episode scroll. Removed targets fall back. | Lazy-list/saveable detail state plus remembered focus maps. Full restoration depends on owning data still existing. |
| N06 | TV input / IME, `Input` | Unfocused → focused without IME → remote key-down consumed → key-up opens IME; vertical remote navigation hides IME and moves focus. | Local platform state; password text is not saveable. Key-down and key-up are separate events. |
| N07 | Home refresh and freshness, `refresh` | No data/loading; live complete; partial rows retained; saved/stale with error; unauthorized. Retry and foreground return refresh under a 60-second successful-load throttle. | `loadJob`, `loading`, `loadedAt`, `cached`, `cachedAt`, rows and error. Only a complete observation advances the complete timestamp and disk snapshot. |
| N08 | Home pagination, `loadMore` | More available → loading next page → append/deduplicate or error/retain → retry; terminal at total or 200 in-memory items. | Shares `loadJob/loading` with refresh. Additional pages are not a second durable library store. |
| N09 | Local search, `search` | Blank → debounce → fetching → results/empty/error; a newer query cancels and supersedes the old one. | `searchJob`, `query`, `search`, `librarySearchError`; identity/query checks reject late responses. Query/results are not a durable history. |
| N10 | Catalog discovery/search, `discover` | Cached results → live fetch → fresh results/empty; failure retains saved results; Seerr expiration disconnects only Seerr. Without Seerr, local search remains. | `catalogJob`, `catalogAt/catalogQuery`, `searching`, `catalogCachedAt`, `catalogError`; scoped bounded SQLite entries. Runs independently of N09, although the UI currently shares `searching`. |
| N11 | Catalog detail and request eligibility, `selectCatalog` | Checking → available / requested / requestable / unconfirmed. Explicit season selection precedes TV requests. | `detailJob`, `catalogTitle`, local selected-season set. Back cancels detail observation, not a service request. Play/request eligibility requires fresh authorized evidence. |
| N12 | Series/season selection, `select`, `loadSeries`, `selectSeason` | Loading seasons → chosen season → episode load; empty seasons; recoverable error. Changing series/season supersedes previous work. | `detailJob`, `SeriesDetails`; matching series/season and session own updates. Selection is not restored durably after process death. |
| N13 | Episode paging, `loadEpisodePage`, `loadMoreEpisodes`, `retrySeries` | Initial page → more pages → exhausted; failed page retains prior episodes and cursor; repeated/empty inconsistent pages become errors. | `episodes`, `total`, `nextIndex`, `loading/error`; scrolling can trigger loading. A retry must not skip the failed cursor. |
| N14 | Playback negotiation, `play`, `playRequest`, `Jellyfin.playback` | Idle → negotiating → selected source active or failure. Compatible retry retains source identity. Ready-request Play rechecks exact item/source first. | `playJob`, `busy`, `playback`; negotiated URLs/headers are memory only. Missing editions fail rather than silently switching copies. |
| N15 | Media3 player / screen lifecycle, `PlayerScreen` | Preparing/buffering → playing ↔ paused → ended or error; background STOP pauses; return does not automatically play; Retry prepares; dispose releases player/session. | Media3 owns decoder/buffer state; Compose remembers it per `Playback`. Initial listeners attach before prepare. App process death does not reconstruct this player automatically. |
| N16 | Audio/text selection, `mediaItem`, `createPlayer`, Media3 controls | Viewer default / explicit Off / selected external track; selection can change while paused or playing. Actual stream indices, not list offsets, identify tracks. | Per-player parameters and overrides, not global saved preferences. Paused text re-selection needs a Media3 1.6 cue-refresh workaround ending at the exact same position. Audio focus/noisy-device handling is delegated to Media3. |
| N17 | Subtitle failure fallback, `SubtitleRecovery` | Sidecars enabled → matching load/text failure → one video rebuild without sidecars → warning. Reopening playback creates a fresh attempt. Video failures are not text failures. | `used`, last correlated text load error, UI `subtitlesFailed`; preserves current position/play intent. Explicit Off does not trigger unused-sidecar recovery. Load errors matter even when Media3 suppresses fatal `onPlayerError`. |
| N18 | Playback reporting, `report` / `PlaybackReports` / player listeners | Not started → Start dispatched once → latest progress → Stop dispatched once; player replacement, overload eviction of entirely unsent sessions, failure or cancellation. Dispatch does not imply acknowledgement. | One sender/in-flight request, at most four pending session records and one latest progress per record. Stop supersedes unsent progress; arrival order preserves rewinds. Old-player callbacks are rejected. Logout drops/cancels; VM disposal cancels. No automatic POST replay or durable outbox. See [reporting policy](PERFORMANCE.md#bounded-playback-reporting). |
| N19 | Local viewing-position/completion projection, `recordPosition`, `closePlayer`, `finishPlayback` | Partial progress → resume row; completed → watched + remove resume; close returns to prior context. | In-memory updates plus Jellyfin reports. **No durable local playback journal or offline report outbox.** A crash can lose unacknowledged progress. |
| N20 | Next episode lookup, `refreshNextEpisode`, `followingEpisode` | Ineligible / loading → verified continuation / none / retryable error. Only a consecutive same-series episode can autoplay; a new season requires confirmation. | `nextEpisodeJob`, `NextEpisodeState.currentId`; old-player results must not attach to a replacement player. |
| N21 | Autoplay countdown, `PlayerScreen` | Ended + eligible + enabled → five-second RESUMED countdown → attempted once; cancel suppresses; background suspends/resets countdown; explicit play remains. | `autoplayCancelled`, `autoplayAttempted`, `countdown`; reset for a new playback. Persistent autoplay preference is separate. |
| N22 | Seerr connection/identity, `connectSeerr`, `verify`, `handleSeerrFailure` | Not configured → connecting → verified matching viewer; 401 → expired/disconnected; 403 → denied without pretending the service is absent; network error → existing connection retained. | Profile-scoped encrypted cookie/user ID; no global cookie jar or owner impersonation. Jellyfin playback remains independent. |
| N23 | Request submission and lost acknowledgement, `submitRequest`, `Seerr.request` | Verify identity/policy/library absence → reconcile existing → submit once → receipt; lost reply → read-only reconciliation → confirmed or uncertain/check Requests. | Submission mutex is in-process only. Durable requests live in Seerr. No request POST is replayed automatically on boot. Ktor and OkHttp transport retries are explicitly disabled. No durable client submission-intent journal. |
| N24 | Requests list paging/refresh, `loadRequests`, `RequestUpdates` | Saved page/live page → refreshing → fresh or stale/error; previous/next page; disconnected. Visible/resumed polling every 30 seconds. | `requestsJob`, `requestsAt`, paging offsets, cached/observed timestamps; list refresh must not erase the selected detailed journey. Background stops the polling loop, not necessarily an already bounded in-flight read. |
| N25 | Selected request journey, `selectRequest`, `RequestTracking.observe` | Owned request → manager/search/download/import observations → authorized Jellyfin verification. Each checkpoint can be waiting/active/done/unavailable/not configured. Transfer failure retains prior bytes/percent/time but hides stale speed/ETA. | `detailJob`, cached detailed observation; visible/resumed polling every ten seconds. Request completion, download completion, import and Play readiness remain separate facts. |
| N26 | Availability verification, `LibraryAvailability.check` | Unknown → bounded candidate search/provider match → authorized playable selected source / confirmed absent / unconfirmed. | Stateless observation protocol, not a durable readiness flag. At most 40 candidates; conflicting provider IDs fail closed. Fresh checks gate dangerous/request/play actions. |
| N27 | Downloader authentication, `BackendClients.login/torrent` | No session → mutex-protected login → reusable profile/connection cookie → 401/403 invalidation → one renewal/read retry; logout clears. | In-memory cookie; encrypted per-profile reauthentication details. Connection/profile changes cannot reuse another connection's cookie. |
| N28 | Optional tracking connection configuration, `configureTracking` | Editing → validating selected service/version → secure save + cache-scope replacement; failure retains old config; remove disconnects without cancelling Seerr requests. | `authJob`, `busy`, `connectionError/Message`, editor state. Radarr/Prowlarr credentials cannot substitute for downloader credentials. |
| N29 | Cache ownership, `MetadataCache.activate/invalidate/purge` | No lease → active token → invalidated/replaced; old reads/writes rejected; optional purge can fail without crashing live access. | Atomic active lease plus synchronized DB operations. Scope includes origin, viewer, downstream origins/identities. SQLite contains no service credentials. |
| N30 | Metadata entry lifecycle, `read/write/expire/evict` | Missing → fresh retained entry → accessed/LRU → expired/evicted/purged; oversized writes rejected; SQL failure falls back to live access. | 64 entries, 2 MiB total, 256 KiB/entry, 24-hour retention. Cache time is observation time, not a timestamp rewritten on failure. |
| N31 | Seerr title enrichment cache, `Seerr.status/logout` | Missing/expired → fetch under a three-second request timeout → bounded retained title; optional metadata failure keeps request identity/status. Logout generation rejects late writes. | Mutex, generation, 64 entries, five-minute TTL; not a second persistent catalog. 401 invalidates it. |
| N32 | My List mutation, `toggleFavorite` | Confirmed favorite state → mutation pending → server-confirmed changed state or error/retain. | `busy`; Jellyfin owns favorites. Saving is not requesting/downloading. No offline favorite mutation outbox. |
| N33 | Personal preference persistence, `setAutoplay` | Read profile default → toggle in memory → asynchronous preference save → read after restart. | Separate profile-hashed preferences, not metadata SQLite. Global audio/subtitle preference editing is not implemented. |
| N34 | Connection forms, `ConnectScreen`, `SeerrConnection`, `TrackingSettings` | Closed/viewing → editing → validating → confirmed/failed/cancelled. Nonsecret fields can be saveable; secret editor contents are remembered only. | Editor cancellation is not cancellation of an already accepted service action. Credential text must not enter saved Activity state. |
| N35 | Setup guidance/external links, `SetupHelp` | Collapsed ↔ expanded → open official URL; unavailable handler → display fallback URL. | Local/saveable expanded state; no installation or background service orchestration. Missing config does not mean missing installation. |
| N36 | Error/controls presentation, `PlayerScreen`, `ErrorBanner` | Hidden/visible controls → notice; fatal playback error → controller hidden + retry focus; clear/retry/dismiss. | Distinct error fields exist for library, local search, catalog, requests, connections and series. Generic root Retry still targets Home refresh, not every originating operation. |

Artwork has a delegated loading/decoded/error/cache lifecycle in Coil, configured in `FinesseApplication` and `Artwork`. The app supplies authenticated bounded image requests and a 64 MiB disk cache; it does not own a separate image-fetch state reducer. Android audio focus, lifecycle dispatch, decoder states and SQLite transactions are also delegated machines, not additional invented app enums.

## Derived status projections, not independent workflow engines

- `Models.acquisitionStage` is an explicit enum plus a pure precedence function over `AcquisitionObservation`. It does not start searches, import files or persist acquisition work.
- `RequestStatus.stage`, `CatalogTitle.availability`, `JourneyStep.status` and the `requestLabel/requestSummary` string maps encode implicit vocabularies. Their **owners and transitions** are N11, N23–N26, not independent workers.
- `RequestStatus.keepTracking` merges observations. Readiness must not survive as an actionable promise merely because old transfer evidence is retained.
- Seerr, Radarr, qBittorrent and Jellyfin each own external machines. Finesse observes/correlates them. A single linear `requested → downloading → ready` enum cannot represent approval, stale observations, subtitles, permissions and transport availability simultaneously.

## Cross-region invariants

1. `playbackEnded` and `nextEpisode` require a current playback; next-episode identity must match that playback.
2. `series.seasonId`, loaded episodes, cursor and focus belong to the selected series/season and current viewer.
3. Multiple background contexts behind a player are intentional. Multiple simultaneously actionable foreground overlays are not. The current root uses priority, not an explicit navigation stack.
4. A cancelled or older session/query/season job cannot clear a newer operation's loading/busy state or publish a late result.
5. A transient timeout/offline response does not sign out the viewer. HTTP 401, HTTP 403 and absent optional configuration are different outcomes.
6. A nonempty cache is not live evidence. Failed or partial refreshes retain the original observation timestamp.
7. A lost request acknowledgement must not become an automatic second POST. Transport implementation defaults count as retries too.
8. A stale transfer keeps confirmed bytes/percent/time, not a newly invented speed, ETA, failure or Play action.
9. Media child requests obey the configured Jellyfin origin **and base path**, have credential query parameters stripped, use viewer headers and do not follow redirects.
10. Subtitle Off, failed subtitles and missing subtitles are different states. Neither failure nor absence automatically makes otherwise playable video unavailable.
11. Backgrounding cannot silently resume playback or an autoplay countdown; process death cannot silently replay a request submission.
12. Metadata purge is not media deletion, request cancellation, favorite removal or credential deletion.

## Highest-risk boundaries found

| Priority | Boundary | Audit outcome |
|---|---|---|
| High | Ktor engine overrides preconfigured retry policy | A real dropped-ack transport regression observed **two POSTs** despite the preconfigured OkHttp client having retries disabled. Fixed with explicit engine configuration; test requires exactly one POST plus reconciliation. |
| High | Media3 suppresses fatal text errors | Confirmed on AVD. Recovery now observes matching subtitle load failures and warns, rather than waiting only for `onPlayerError`. |
| High | Nested HLS requests escape top-level sanitization | Fixed by resolving/validating every media `DataSpec`, including nested manifests/segments; base-escape/foreign-origin tests assert zero HTTP requests. |
| Medium | Async callbacks after cancellation/sign-out | Added cooperative cancellation/session checks at playback/series publication, isolated/cancelled reporting work, and guarded loading/busy cleanup. This is not a proof that every interleaving is race-free. |
| Medium | Cached journey overwritten on failed refresh | Fixed to retain the currently displayed cached detailed observation rather than copying the less-detailed original list argument. |
| Medium | Metadata purge SQL failure | Was an uncaught coroutine failure. Purge now reports failure without crashing or claiming a successful reset. |
| Medium | Offline empty-state copy | Empty failed fetch no longer says that the actual library is empty. |
| Medium | Paused caption re-selection | Confirmed missing cues on AVD; guarded adjacent-seek workaround refreshes cues at the exact paused position. Requires physical-TV/performance review. |
| Open | Crash/offline progress durability | No local playback journal/report outbox. Last Jellyfin-acknowledged progress can survive; unsent progress is not guaranteed. |
| Open | Full screen restoration after process death | Remembered/saveable UI fragments are not a durable route containing verified title/request/source identities. Reopening Home safely is not exact detail/player restoration. |
| Open | Global `busy`, shared `searching`, shared `detailJob` | Several independent machines share ownership flags/jobs. This permits subtle cancellation/finally races and misleading global retry actions. Prefer small typed operation states when changing these regions, not one giant replacement framework. |
| Fixed locally | Urgent playback-report backlog | Replaced job chains with one sender, conflated wakeups, latest-value progress and a four-record pending-session cap. Stress/real-transport tests cover ordering, rewind, final Stop, failures and logout. This does not provide crash-safe progress or measured TV performance. |
| Open | Secure preference clearing/storage failure | Session save checks durable commit; clear does not currently surface a failed preference commit. Keystore loss returns to sign-in. Disk-full/key-invalidation recovery needs dedicated fault injection. |

## Separate browser-reference inventory

[Browser model](../src/model.js) and [browser UI](../src/app.js) are a simulation, not the native runtime or a backend.

| ID | Machine | Representation and transitions |
|---|---|---|
| B01 | Navigation/search/filter/TV mode | `page`, `filter`, `query`, `activityFilter`, `tv`; navigation resets query/filter, Escape returns Home, TV toggle changes layout/focus. No persistent route stack. |
| B02 | Modal detail/journey/player and return focus | `dialog.open`, `activeTitle`, `trackingId`, `opener`; switching content preserves the modal, close clears mock playback and restores surviving focus/fallback. |
| B03 | Simulated request lifecycle | `state.requests`, `setRequestStage`, `advanceRequest`, scenario selector and 30-event history; explicit recovery mappings, pause, sample readiness. No live service action or evidence. |
| B04 | Simulated playback/episode/autoplay | `playing`, interval `timer`, progress/episode dictionaries; play/pause, seek/rewind, completion, next episode, dialog close. No native decoder or audio/video delivery. |
| B05 | Browser persistence/preferences/bookmarks | `loadState`, `persist`, saved IDs, audio/subtitle/autoplay; valid localStorage → bounded validated fixture values; corrupt/missing storage → defaults; failed write → session-only warning; reset → sample defaults. |
| B06 | Toast lifecycle | Show → replacement/restarted three-second timeout → hidden. Notification only, not the sole error state. |
| B07 | Spatial focus/row scrolling | Arrow-key directional scoring, input/select exemption, dialog scope, fallback target; row controls and reduced-motion scrolling. This is not proof of Android TV remote behavior. |

`deriveAcquisition` is the browser's pure evidence-precedence projection, analogous to the shared projection, not an autonomous acquisition machine. Browser `ready`, simulated rates and fixture preferences must never be interpreted as native/live service facts.

## Recommended next refactors

1. Add a bounded per-profile playback checkpoint and explicitly designed report outbox before promising crash-safe/offline viewing progress. Keep secrets and permanent viewing state out of the evictable metadata cache.
2. Represent operation ownership explicitly: separate library refresh, local search, catalog search, authentication/configuration and playback negotiation state. Preserve independent stale data and errors.
3. Introduce a small saved navigation destination with stable identities and revalidation on recreation. Never persist tokens, stream URLs or passwords in Activity state.
4. Make terminal request outcomes and uncertain submission acknowledgement typed states. Keep the existing service policy checks and one-POST invariant.
5. Bounded/coalesced in-memory reporting is implemented; preserve its start/stop ordering, finite overload policy and cancellation tests when adding durable checkpoints/outbox behavior. Do not equate dispatch with server acknowledgement.
6. Derive UI actions from validated state, not arbitrary combinations of nullable IDs and string stages. Keep freshness and service transport state orthogonal to acquisition progress.

These are targeted follow-ups, not a claim that a framework migration or every recovery guarantee has already shipped.
