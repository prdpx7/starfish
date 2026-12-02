# Request tracking and interface review

Supporting source evidence. The canonical screen/component requirements are in [UI specification](UI_SPEC.md); navigation and state contracts are in [Flows and states](FLOWS_AND_STATES.md). Follow those documents if a brief summary here omits a case.

The product has two levels: a calm browsing experience and an inspectable request journey. A title has one clear status and a useful next action. Diagnostics expand inside Starfish; users do not need to open service dashboards.

## Service responsibility

Seerr accepts the request and applies approval rules. Radarr (movies) or Sonarr (episodes) initiates search and evaluates release quality/language. Prowlarr provides configured indexer access. The library manager submits an accepted release to qBittorrent, monitors the download and imports the completed file. Jellyfin scans the result. These stages are logical checkpoints, not a claim that every installation uses one identical HTTP chain.

The downloaded Radarr source confirms `QueueResource` exposes `DownloadId`, `TrackedDownloadStatus`, `TrackedDownloadState`, `StatusMessages`, `ErrorMessage`, `Indexer` and `OutputPath`. `ReleaseResource` exposes `Approved`, `Rejected` and `Rejections`. Those fields support correlation and specific explanations; an empty queue alone cannot prove that a search found no releases. Sources: `upstream/radarr/src/Radarr.Api.V3/Queue/QueueResource.cs` and `upstream/radarr/src/Radarr.Api.V3/Indexers/ReleaseResource.cs`. Source revisions are pinned in `upstream-lock.json`.

## Distinct outcomes

| Observation | User status | Recovery |
|---|---|---|
| Approval required | Waiting for approval | Owner approval; never bypass approval rules |
| Search running | Finding a release | Wait; display observation freshness |
| Search completed, healthy indexers, zero releases | No torrent found yet | Search again; preserve monitoring |
| Releases returned but all rejected | No suitable release | Show actual rejection reasons; do not silently lower quality |
| Indexer errors or timeouts | Search temporarily unavailable | Retry search; do not claim title does not exist |
| Download progressing | On its way | Show actual bytes, speed and optional ETA; pause if authorized |
| No peers transferring data | Download stalled | Preserve progress; retry/resume, then inspect sources if still stalled |
| Download paused | Download paused | Resume |
| File downloaded, import pending | Adding to your library | Wait for library manager |
| Import error | Download finished; import needs attention | Explain path/permission/quality error; retry import after cause is resolved |
| Imported but not scanned | Almost ready | Wait for Jellyfin; scan if permitted |
| Jellyfin item playable | Ready to watch | Play |
| Stale/unavailable observations | Status unavailable | Preserve last-known data, check again |

`deriveAcquisition` accepts normalized observations and deliberately requires positive search evidence for “not found.” Download completion does not enable playback. Stale evidence does not establish current readiness. The fixture state machine and reducer have independent tests.

## Browser reference boundary

This delivery implements the visual workflow, state model, sample evidence, local request history, scenario selector and simulated recovery actions. It does not poll the Pi or submit real search/download/import commands. Initial cards show an active download and a no-results case. New requests traverse the happy path using preview controls. Fixture evidence is explicitly labeled; no diagnostic is represented as an observation from the user's actual servers.

Live integration next needs versioned adapters, per-user permission enforcement, server-owned credentials, persistent request/provider/hash mapping, webhook/poll reconciliation and actual error messages. Retry must issue a permitted command for the failed stage and then wait for a fresh observation; it must not simply declare success. Request cancellation and destructive file deletion are not exposed by this mock.

## Current direct client and historical extra-service evidence

The Android TV app uses direct Kotlin Jellyfin/Seerr clients, optional encrypted service connections and local SQLite metadata caching. Movie tracking reads Radarr queue/history (`movieIds` filter on the installed 6.2.1 API), then qBittorrent by exact hash. It preserves stale transfer times/rates honestly and requires a fresh authorized Jellyfin source before Ready. Seerr completed request status 5 confirms the request lifecycle, not playback or current transfer progress; completed requests retain their owned journey and duplicate protection. A real authorized documentary reached native emulator playback after import. Full search/recovery, Sonarr and subtitle acquisition remain unfinished. No extra Starfish server is required. See [client architecture](CLIENT_ARCHITECTURE.md) and [current implementation evidence](IMPLEMENTATION_STATUS.md).

The following describes the superseded Node experiment, retained as evidence rather than current native behavior: the Android TV app and Pi service previously provided authenticated discovery, explicit-scope Seerr requests, owned-request observations and scoped recovery. `services/starfish/acquisition.mjs` classifies search and transfer evidence; `server.mjs` performs bounded service reads and validates mutations. The browser scenario controls remain fixtures and never drive those service commands.

A standard movie search must match Radarr's `MoviesSearch.body.movieIds` to the request's verified TMDB identity. A recent completed command is correlated to Prowlarr `indexerQuery` history by provider ID and its time window. All automatic-search sources must be mapped, covered and successful with known result counts before zero hits becomes `not_found`. Duplicate Radarr entries for one Prowlarr source count once. Missing pages, stale commands, overlapping windows, title-only queries and unmapped sources remain unconfirmed. Returned hits alone do not prove quality rejection or download selection.

Source checks: `upstream/radarr/src/NzbDrone.Core/IndexerSearch/MoviesSearchCommand.cs`, Prowlarr's `HistoryService.Handle(IndexerQueryEvent)` and search-controller exception handling. The latter can return an empty response after errors; empty responses alone are therefore insufficient. Query URLs/credentials never enter client evidence. Real configured source mapping was checked read-only; actual acquisition commands were tested only against loopback fixtures.

`POST /v1/requests/:id/search` revalidates ownership, approval, standard movie scope, provider identity, file absence and queue absence. Concurrent calls share one scoped command; UI acknowledgment says queued and waits for fresh observations. No arbitrary manager IDs, global searches, quality changes or file deletion are exposed. Transfer completion remains import pending. Unavailable telemetry retains explicitly stale last-confirmed progress; confirmed absence clears it. See [implementation status](IMPLEMENTATION_STATUS.md) for remaining adapters and hardware verification.

## Review loop

`npm run feedback` checks state semantics, rebuilds the standalone artifact, runs Chromium through the critical flows, and captures seven screenshots. `npm run feedback:watch` repeats the same pipeline on source changes, serializes concurrent edits and retains previous captures. Reports are at `/review` on the preview server. Tests fail on exceptions, broken artwork, horizontal page overflow and incorrect request/playback transitions.

The agent must inspect the screenshots, correct visual problems, and rerun before handing back UI changes. This is a repeatable render-and-review loop, not an automated aesthetic score or a guarantee that browser checks cover native apps. Initial inspection led to smaller TV navigation focus boxes, stronger mobile hero contrast, more readable timeline text and recovery buttons immediately below the status explanation.

Interaction references: [Netflix My List](https://help.netflix.com/en/node/10523), [Netflix autoplay behavior](https://help.netflix.com/en/node/114059), [Radarr search/import explanations](https://wiki.servarr.com/radarr/faq). Starfish keeps its own identity and adds acquisition visibility that a subscription streaming catalog does not need.
