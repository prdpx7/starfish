# API inventory and integration gaps

Research date: 2026-11-01. This is an initial integration audit using official documentation and upstream files available through web browsing. Full Git clones initially failed under workspace restrictions. After network access was enabled, all eight source checkouts downloaded successfully. See `upstream-lock.json` for exact commits. The legacy Jellyseerr URL resolved to Seerr; historical Jellyseerr compatibility remains unverified. This initial audit preceded installed-service inspection. Later authorized live checks and the completed movie request-to-emulator-playback test are recorded in [implementation status](IMPLEMENTATION_STATUS.md) and [the session handoff](HANDOFF.md); do not treat the initial unknowns below as current verification results. “Latest default branch” is research material, not a claim about the latest stable release or compatibility with the Pi.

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
- The installed server uses camel-case **`ApiKey`** in delivery query strings. Finesse now removes credential query parameters case-insensitively, uses header authentication and rejects foreign-origin/base-escaping subtitle URLs without blocking otherwise playable video. URLs/headers are not SQLite metadata.
- **Server policy caveat:** a separate request to the same known subtitle route with no token/header also returned HTTP 200 on this installation. The tagged read controller does not declare the provider-management authorization policy. Finesse still uses viewer-authenticated playback negotiation and request headers; it does not attempt anonymous fallback or claim the server enforces authorization on every subtitle GET. No server policy was changed.
- Jellyfin also offers remote subtitle provider search/download endpoints, guarded by `SubtitleManagement`. Those APIs are not implemented in Finesse yet, and provider availability/permission must be verified before offering acquisition. A track delivered by Jellyfin does not establish which automation originally obtained its file. No new subtitle service or worker modification is required for this delivery slice.

Evidence: `artifacts/emulator/jellyfin-subtitle-contract.json`, `subtitles-final-clean.png`, `subtitles-final-picker.png`, `subtitles-final-off-checked.png` and `subtitles-selection-evidence.json`. These are local/emulator evidence, not physical-device, audible audio or universal format proof.

## Client transport and Media3 failure evidence, 2026-11-03

- Ktor OkHttp engine **3.1.3** applies its own default `retryOnConnectionFailure(true)` after copying a preconfigured client. Setting false only on the supplied OkHttp client is insufficient. A real dropped-ack test initially observed two request POSTs. Finesse explicitly disables connection retries in both configurations; reconciliation is read-only and the regression requires exactly one POST. Source: the published `ktor-client-okhttp-jvm:3.1.3` source archive, `OkHttpConfig.kt` and `OkHttpEngine.createOkHttpClient`.
- Media3 **1.6.1** can disable a failed text renderer without calling fatal `onPlayerError`; see tagged [`ExoPlayerImplInternal.maybeThrowRendererStreamError`](https://github.com/androidx/media/blob/1.6.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/ExoPlayerImplInternal.java). Real AVD HTTP 403 subtitle tests confirmed this. Finesse also observes matching subtitle load failures, preserves position/play intent and warns during its single no-sidecar fallback.
- A resolving data source now sanitizes and scopes **every** request, not just `PlaybackInfo` URLs. Native HLS fixtures inject credential query parameters into variant/segment URLs and verify none reach HTTP. Foreign origins, configured-base escapes, encoded separators/traversal and redirects are tested separately.
- Paused caption re-selection could leave cues blank even while the track was selected. A guarded Media3 1.6 adjacent-seek refresh ends at the exact paused position without playing. Native tests assert both cue restoration and position equality; physical-device timing/performance remains unmeasured.

See [failure validation](FAILURE_VALIDATION.md) for fixture versus existing-service versus controlled-process-crash evidence.

## What Finesse needs to supply

These are proposed integration responsibilities inferred from the service boundaries, not claims that every upstream feature is absent.

| Gap | User impact | Proposed solution / validation |
|---|---|---|
| No common identity across the stack | Duplicate search cards or wrong title status | Persist provider IDs and correlation tables; reconcile episodes and multiple editions. Test remakes and duplicate library items. |
| No single request-to-play state | Download shows 100% but Play fails | Merge request, queue/history, import and Jellyfin scan evidence. Require a visible, playable Jellyfin item before ready. Preserve stale/unknown status when services fail. |
| No shared end-user login across all services | Multiple passwords or accidental admin access | Jellyfin user session plus explicit Seerr user mapping; server-side permission enforcement, ownership checks, request quotas, pairing and session revocation. Never expose service API keys. |
| Codec support differs across devices | Buffering, failed playback, excessive Pi load | Native capability profiles and measured direct-play matrix. Prefer compatible acquisition profiles and text subtitles; test fallback paths. |
| Subtitle download and playback tracks are separate | Requested language never appears in player | Jellyfin delivers actual tracks. Follow authorized provider capabilities where available, then confirm fresh Jellyfin item/source tracks. Respect existing file-acquisition automation; handle provider quota, missing language and timing mismatch without requiring a separate delivery service. |
| Cross-catalog bookmarks and recommendations | Separate lists for requested and available titles | Finesse-owned per-user list and initial deterministic recommendations; richer personalization is later work. |
| No single consistent event stream | Progress freezes or becomes incorrect after restart | Adapter polling plus verified webhook events, deduplicated transitions, backoff, periodic reconciliation and resumable client events. |
| Pi/NVMe resource limits | Disk fills or background work disrupts watching | Free-space thresholds and owner alerts, job concurrency limits, storage/path validation, transactional queue state. Never delete media automatically to satisfy a request. |
| Reachability and mobile background behavior | Works at home but not remotely; missed alerts | Configure HTTPS/VPN, validate client-reachable media URLs, handle iOS/Android lifecycle and push delivery. |
| Service/version incompatibility | New upstream fields break the app | Pin compatible installed versions; generate clients from matching schemas, use contract fixtures, feature detection and explicit unsupported states. |

The Pi constraint is material: Jellyfin's [hardware selection guidance](https://jellyfin.org/docs/general/administration/hardware-selection/) cautions against many SBCs, and its [acceleration documentation](https://jellyfin.org/docs/general/post-install/transcoding/hardware-acceleration/) describes the deprecation of Raspberry Pi acceleration support. This does not establish whether your existing Pi library plays well on your devices. That requires real direct-play tests; no claim of seamless 4K transcoding is justified yet.

## Still required before real integration

Inventory actual URLs/versions and configured credentials, request approval policy, users, Pi model/RAM, free NVMe capacity, bind mounts and permissions, existing Bazarr/subtitle providers, target phone/TV models, network access and representative media formats. Inspect existing configuration before changing anything. Extract the schemas from the downloaded source and compare them against installed-service versions before connecting adapters. The present table identifies the client-relevant surface; it is not a complete enumeration of every administrative endpoint.
