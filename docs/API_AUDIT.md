# API inventory and integration gaps

Research date: 2026-11-01. This is an initial integration audit using official documentation and upstream files available through web browsing. Full Git clones initially failed under workspace restrictions. After network access was enabled, all eight source checkouts downloaded successfully. See `upstream-lock.json` for exact commits. The legacy Jellyseerr URL resolved to Seerr; historical Jellyseerr compatibility remains unverified. This initial audit preceded installed-service inspection. Later authorized live checks and the completed movie request-to-emulator-playback test are recorded in [implementation status](IMPLEMENTATION_STATUS.md) and [the session handoff](HANDOFF.md); do not treat the initial unknowns below as current verification results. “Latest default branch” is research material, not a claim about the latest stable release or compatibility with the Pi.

## Shared completion lifetime and episode faults, 2026-11-11

A common-model regression exposed mismatched callback guards: reporting required the current `Playback` object, but completion accepted a structurally equal descriptor from a disposed lifetime. That stale end could mark a replacement completed/erase resume without an accepted Stop. `finishPlayback` now uses reference identity consistently. Five added common model/MockEngine cases cover that failure plus missing/gap/unavailable successors, lookup and next-negotiation failure/manual retry and cancellation/late-response attempts. This changes no upstream API or schema and is not a live-service acknowledgement test.

`artifacts/multiplatform/episode-recovery/` retains failing-before XML and passing **167 JVM / 53 serially rerun AVD** evidence. Main and **common-test KLIBs** compile for all three Apple targets; tests are not linked/executed there. Fresh core header export has the same 4,156-line declarations/hash but no binary. Swift sources and prior 25 Foundation/11 host checks remain matched, not rerun or presented as actual Swift/KMP typing/linking. The full iOS build remains incomplete.

## Actual TV PlayerScreen/common-model boundaries, 2026-11-10

`CommonPlayerIntegrationTest` mounts the real TV `PlayerScreen` with a common `LibraryOwner`/`LibraryModel`, actual D-pad events and Media3. The screen now accepts the common model directly rather than requiring the TV lifecycle-factory subclass. Its initial-refusal case uses a narrowly scoped synthetic video HTTP 403 before playback ever starts: compatible retry retains an 8-second resume and the chosen source despite wrong-first metadata, disables direct flags, renders actual replacement video, and reports only the session that really started. This complements the phone's after-start/latest-seek retry; it does not imply live format conversion or timestamp-offset acceptance.

Actual EOS from a 37-second resume consumes common bounded successor metadata. A season-two candidate remains manual even with common autoplay restored as true: no negotiation after a six-second hold, then D-pad Play creates a new item/source/session with zero negotiated resume, after the old Stop. Metadata/report responses and session/settings/cache are RAM fixtures, not live acknowledgement or preference persistence. Actual text-layout overflow exposed truncated playing/Finished episode identity at 720p despite complete semantics; two-line headings and compact vertical spacing fix it. Failed compile/type and native layout checks are preserved under `artifacts/multiplatform/tv-common-player/`. This is the player surface, not a complete live TV Home/sign-in journey. No common/Apple API changed, so existing genuine header inputs are retained and verified rather than re-exported.

## Common episode identity and actual native end/next facts, 2026-11-10

Three new phone Media3 cases now reach actual EOS from a 37-second resume point in synthetic 40-second MP4. The common model, not a test-injected end state, records completion, removes the finished resume entry and queries two successor summaries with `StartItemId`/`Limit=2`. Actual UI manual/opt-in next creates a separate item/source/session at zero, after the old Stop. Foreground cancellation/explicit Cancel are exercised without live services. Negotiation/report/settings/cache responses remain fixtures; this is not real Jellyfin watched-state acknowledgement or general episode/cross-season coverage.

They also exposed series-only playing/end headings. Common `MediaItem.playbackTitle` now retains actual known series, season/episode/range and episode name; TV, phone and SwiftUI source consume it without changing ordinary browse `title`. The real current header (4,156 lines, SHA-256 `e74425896909828dc8a022a9d1c2b0c444ac510c7c6b96e320f9a0e78391da83`) exports `NSString *playbackTitle` with Swift name `playbackTitle`. That is genuine selector evidence, not a Swift import/type check or linked framework/app. See `artifacts/multiplatform/phone-episodes/` and [failure validation](FAILURE_VALIDATION.md).

## Shared Android player replacement lifetime, 2026-11-10

A new actual phone recovery fixture exposed `IllegalStateException: Session ID must be unique. ID=` when a fast compatible-stream negotiation replaced the playback in one Compose frame. `remember(newPlayback)` constructs the new binding before the old `DisposableEffect` is disposed. `AndroidPlaybackSession` used to register Media3's default-ID `MediaSession` in its constructor, overlapping the old active session. Registration now occurs idempotently in `prepare()`, when the binding's effect becomes active after previous disposal; `close()` releases it and is idempotent. Both Android clients share this fix. A targeted Robolectric lifetime regression reproduces the pre-fix crash and passes after it, as does the real phone flow. TV's compatible action now calls common `retryPlayback` rather than duplicating close/copy/play policy.

The native fixture uses a controllable PC-only video HTTP 403 **after** a real paused seek/subtitle reload, then invokes the actual compatible action. It checks retained time/source, common `PlaybackInfo` flags, wrong-first/reordered source rejection, actual resumed picture and old Stop → new Start ordering. Service negotiation/report responses remain MockEngine and both fixture streams are H.264/AAC MP4: this does not validate live Jellyfin transcoding, discontinuous/transcoded timeline offsets, arbitrary codecs, TV-specific retry interaction or Apple AVPlayer. Product uncertain POST replay stays disabled. See [failure validation](FAILURE_VALIDATION.md) for matching artifacts.

## TV transport and paused-subtitle finding, 2026-11-10

Local playback commands belong to Media3: pause/resume/seek the current native player, then report actual time and pause state to Jellyfin using `/Sessions/Playing`, `/Sessions/Playing/Progress` and `/Sessions/Playing/Stopped`. Jellyfin's session remote-control endpoints are not a substitute for the TV's own local transport. Seek discontinuities now enter the existing bounded progress sender even while paused.

The full Compose/native-surface track-dialog test exposed blank captions on paused re-selection at a **nonzero** position; the older engine-only test could pass at the start of the fixture. Source inspection found that Media3 1.6.1 [`SubtitleExtractor.parseAndWriteToOutput`](https://github.com/androidx/media/blob/1.6.1/libraries/extractor/src/main/java/androidx/media3/extractor/text/SubtitleExtractor.java) filtered newly parsed cues by their **start** time. The [1.8.0 implementation](https://github.com/androidx/media/blob/1.8.0/libraries/extractor/src/main/java/androidx/media3/extractor/text/SubtitleExtractor.java) uses the cue's **end** time, retaining a caption that spans the seek position.

Starfish now pins all Media3 dependencies to **1.8.0**. Upgrading alone and adjacent seeks alone were insufficient in the actual paused/native-surface test. An explicit paused text-selection change reparses/prepares the same media item once at the exact current position, preserving pause intent and track parameters; combined with the parser fix, the dialog Off/re-enable test passes. No temporary Play, new Jellyfin session, new backend or subtitle service is used. The reprepare costs buffer/source work on this explicit user action; latency and physical-TV behavior are still measurement gates. Earlier references below to a 1.6 adjacent-seek workaround are historical, not the current implementation. See [feature ledger](FEATURE_LEDGER.md) and [handoff](HANDOFF.md) for final suite evidence and remaining limits.

## Available interfaces

| Service | Relevant API surface | Authentication and use |
|---|---|---|
| Jellyfin | User login, items, resume, next-up, images, playback negotiation, session reporting, media tracks | User access token; use installed OpenAPI and user policy. `POST /Items/{itemId}/PlaybackInfo` accepts device/playback context. Streaming is negotiated, never guessed from a file path. |
| Jellyseerr / Seerr | `/api/v1` search, discovery, movie/TV details, requests, users, service settings | Cookie session or `X-Api-Key`. Preserve requesting user permissions and approval rules. Seerr is the merged successor; legacy Jellyseerr needs separate capability detection. |
| Radarr | `/api/v3/movie`, `/queue`, `/history`, `/command`, `/health`, `/diskspace`, profiles and root folders under the v3 prefix | Server-side API key. Resolve movie/download IDs, read import status and owner diagnostics. Let Seerr own normal new requests. |
| Sonarr | v3 series, episode, episodefile, queue, history, command and health routes | Server-side API key. Series/season/episode availability needs separate treatment; a series-level flag is insufficient. API v3 also applies to Sonarr v4. |
| Prowlarr | v1 API for indexers, search, applications and health | Server-side API key. Keep indexer setup and diagnostics in the owner area; normal discovery should use the catalog, not raw release search. |
| qBittorrent | `/api/v2/auth/login`, `/app/version`, `/app/webapiVersion`, `/sync/maindata`, `/torrents/info` | Session cookie, correct Origin/Referer requirements. Map download hash to arr queue/history. Version-detect pause/resume versus stop/start controls before any mutations. |
| Bazarr | Movie/episode subtitle workflows; movie subtitle download route uses `PATCH` and media/language parameters | API-key authenticated server calls. Installed schema is required before shipping. Movie IDs are Radarr IDs, not Jellyfin IDs. |

Official evidence:

- [Jellyfin playback controller](https://github.com/jellyfin/jellyfin/blob/master/Jellyfin.Api/Controllers/MediaInfoController.cs) and [API portal](https://api.jellyfin.org/) (portal returned 403 to this research tool; controller was readable).
- [Seerr OpenAPI](https://github.com/seerr-team/seerr/blob/develop/seerr-api.yml) and [official merger announcement](https://docs.seerr.dev/blog/seerr-release/).
- [Radarr OpenAPI](https://github.com/Radarr/Radarr/blob/develop/src/Radarr.Api.V3/openapi.json), [Radarr docs](https://radarr.video/docs/api/).
- [Sonarr OpenAPI](https://github.com/Sonarr/Sonarr/blob/develop/src/Sonarr.Api.V3/openapi.json), [Sonarr docs](https://sonarr.tv/docs/api/).
- [Prowlarr API docs](https://prowlarr.com/docs/api/) and [official repository](https://github.com/Prowlarr/Prowlarr). Interactive docs did not expose the full schema to the research tool; exact operations remain to be extracted.
- [qBittorrent 5.x WebUI API](https://github.com/qbittorrent/qBittorrent/wiki/WebUI-API-%28qBittorrent-5.0%29).
- [Bazarr subtitle controller](https://github.com/morpheus65535/bazarr/blob/master/bazarr/api/movies/movies_subtitles.py), [Bazarr service integration](https://wiki.bazarr.media/Getting-Started/How-Bazarr-Connects-to-Sonarr-and-Radarr/).

## Installed Jellyfin video/subtitle delivery, 2026-11-03

Checked against Jellyfin **10.11.9**, its tagged [media-info helper](https://github.com/jellyfin/jellyfin/blob/v10.11.9/Jellyfin.Api/Helpers/MediaInfoHelper.cs) and [subtitle controller](https://github.com/jellyfin/jellyfin/blob/v10.11.9/Jellyfin.Api/Controllers/SubtitleController.cs):

- `POST /Items/{itemId}/PlaybackInfo` returns per-source `MediaStreams`, `DefaultSubtitleStreamIndex` and subtitle `DeliveryMethod`/`DeliveryUrl`, as well as negotiated video information. Stream indices are not list positions. Sahara's external subtitle is index **0**, before its video/audio streams.
- Jellyfin serves external text through `GET /Videos/{itemId}/{mediaSourceId}/Subtitles/{index}/{startPositionTicks}/Stream.{format}`. Follow the negotiated route, selected source and output format; do not guess filesystem paths or assume the original codec equals the delivered format.
- Sahara returned an English `subrip` stream with `DeliveryMethod=External`, an SRT URL and viewer default index 0. A token-free URL plus `X-Emby-Token` returned HTTP 200, `application/x-subrip`, 85,212 bytes. The AVD rendered captions while Jellyfin reported **DirectPlay** video. Off/re-enable preserved the paused position and viewing session.
- The installed server uses camel-case **`ApiKey`** in delivery query strings. Starfish now removes credential query parameters case-insensitively, uses header authentication and rejects foreign-origin/base-escaping subtitle URLs without blocking otherwise playable video. URLs/headers are not SQLite metadata.
- **Server policy caveat:** a separate request to the same known subtitle route with no token/header also returned HTTP 200 on this installation. The tagged read controller does not declare the provider-management authorization policy. Starfish still uses viewer-authenticated playback negotiation and request headers; it does not attempt anonymous fallback or claim the server enforces authorization on every subtitle GET. No server policy was changed.
- Jellyfin also offers remote subtitle provider search/download endpoints, guarded by `SubtitleManagement`. Those APIs are not implemented in Starfish yet, and provider availability/permission must be verified before offering acquisition. A track delivered by Jellyfin does not establish which automation originally obtained its file. No new subtitle service or worker modification is required for this delivery slice.

Evidence: `artifacts/emulator/jellyfin-subtitle-contract.json`, `subtitles-final-clean.png`, `subtitles-final-picker.png`, `subtitles-final-off-checked.png` and `subtitles-selection-evidence.json`. These are local/emulator evidence, not physical-device, audible audio or universal format proof.

## Client transport and Media3 failure evidence, 2026-11-03

- Ktor OkHttp engine **3.1.3** applies its own default `retryOnConnectionFailure(true)` after copying a preconfigured client. Setting false only on the supplied OkHttp client is insufficient. A real dropped-ack test initially observed two request POSTs. Starfish explicitly disables connection retries in both configurations; reconciliation is read-only and the regression requires exactly one POST. Source: the published `ktor-client-okhttp-jvm:3.1.3` source archive, `OkHttpConfig.kt` and `OkHttpEngine.createOkHttpClient`.
- Media3 **1.6.1** can disable a failed text renderer without calling fatal `onPlayerError`; see tagged [`ExoPlayerImplInternal.maybeThrowRendererStreamError`](https://github.com/androidx/media/blob/1.6.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/ExoPlayerImplInternal.java). Real AVD HTTP 403 subtitle tests confirmed this. Starfish also observes matching subtitle load failures, preserves position/play intent and warns during its single no-sidecar fallback.
- A resolving data source now sanitizes and scopes **every** request, not just `PlaybackInfo` URLs. Native HLS fixtures inject credential query parameters into variant/segment URLs and verify none reach HTTP. Foreign origins, configured-base escapes, encoded separators/traversal and redirects are tested separately.
- Paused caption re-selection could leave cues blank even while the track was selected. A guarded Media3 1.6 adjacent-seek refresh ends at the exact paused position without playing. Native tests assert both cue restoration and position equality; physical-device timing/performance remains unmeasured.

See [failure validation](FAILURE_VALIDATION.md) for fixture versus existing-service versus controlled-process-crash evidence.

## What Starfish needs to supply

These are proposed integration responsibilities inferred from the service boundaries, not claims that every upstream feature is absent.

| Gap | User impact | Proposed solution / validation |
|---|---|---|
| No common identity across the stack | Duplicate search cards or wrong title status | Persist provider IDs and correlation tables; reconcile episodes and multiple editions. Test remakes and duplicate library items. |
| No single request-to-play state | Download shows 100% but Play fails | Merge request, queue/history, import and Jellyfin scan evidence. Require a visible, playable Jellyfin item before ready. Preserve stale/unknown status when services fail. |
| No shared end-user login across all services | Multiple passwords or accidental admin access | Jellyfin user session plus explicit Seerr user mapping; server-side permission enforcement, ownership checks, request quotas, pairing and session revocation. Never expose service API keys. |
| Codec support differs across devices | Buffering, failed playback, excessive Pi load | Native capability profiles and measured direct-play matrix. Prefer compatible acquisition profiles and text subtitles; test fallback paths. |
| Subtitle download and playback tracks are separate | Requested language never appears in player | Jellyfin delivers actual tracks. Follow authorized provider capabilities where available, then confirm fresh Jellyfin item/source tracks. Respect existing file-acquisition automation; handle provider quota, missing language and timing mismatch without requiring a separate delivery service. |
| Cross-catalog bookmarks and recommendations | Separate lists for requested and available titles | Starfish-owned per-user list and initial deterministic recommendations; richer personalization is later work. |
| No single consistent event stream | Progress freezes or becomes incorrect after restart | Adapter polling plus verified webhook events, deduplicated transitions, backoff, periodic reconciliation and resumable client events. |
| Pi/NVMe resource limits | Disk fills or background work disrupts watching | Free-space thresholds and owner alerts, job concurrency limits, storage/path validation, transactional queue state. Never delete media automatically to satisfy a request. |
| Reachability and mobile background behavior | Works at home but not remotely; missed alerts | Configure HTTPS/VPN, validate client-reachable media URLs, handle iOS/Android lifecycle and push delivery. |
| Service/version incompatibility | New upstream fields break the app | Pin compatible installed versions; generate clients from matching schemas, use contract fixtures, feature detection and explicit unsupported states. |

The Pi constraint is material: Jellyfin's [hardware selection guidance](https://jellyfin.org/docs/general/administration/hardware-selection/) cautions against many SBCs, and its [acceleration documentation](https://jellyfin.org/docs/general/post-install/transcoding/hardware-acceleration/) describes the deprecation of Raspberry Pi acceleration support. This does not establish whether your existing Pi library plays well on your devices. That requires real direct-play tests; no claim of seamless 4K transcoding is justified yet.

## Still required before real integration

Inventory actual URLs/versions and configured credentials, request approval policy, users, Pi model/RAM, free NVMe capacity, bind mounts and permissions, existing Bazarr/subtitle providers, target phone/TV models, network access and representative media formats. Inspect existing configuration before changing anything. Extract the schemas from the downloaded source and compare them against installed-service versions before connecting adapters. The present table identifies the client-relevant surface; it is not a complete enumeration of every administrative endpoint.
