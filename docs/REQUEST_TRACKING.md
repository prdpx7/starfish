# Request tracking and interface review

Supporting source evidence. The canonical screen/component requirements are in [UI specification](UI_SPEC.md); navigation and state contracts are in [Flows and states](FLOWS_AND_STATES.md). Follow those documents if a brief summary here omits a case.

The product has two levels: a calm browsing experience and an inspectable request journey. A title has one clear status and a useful next action. Diagnostics expand inside Finesse; users do not need to open service dashboards.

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

## Current implementation boundary

This delivery implements the visual workflow, state model, sample evidence, local request history, scenario selector and simulated recovery actions. It does not poll the Pi or submit real search/download/import commands. Initial cards show an active download and a no-results case. New requests traverse the happy path using preview controls. Fixture evidence is explicitly labeled; no diagnostic is represented as an observation from the user's actual servers.

Live integration next needs versioned adapters, per-user permission enforcement, server-owned credentials, persistent request/provider/hash mapping, webhook/poll reconciliation and actual error messages. Retry must issue a permitted command for the failed stage and then wait for a fresh observation; it must not simply declare success. Request cancellation and destructive file deletion are not exposed by this mock.

## Review loop

`npm run feedback` checks state semantics, rebuilds the standalone artifact, runs Chromium through the critical flows, and captures seven screenshots. `npm run feedback:watch` repeats the same pipeline on source changes, serializes concurrent edits and retains previous captures. Reports are at `/review` on the preview server. Tests fail on exceptions, broken artwork, horizontal page overflow and incorrect request/playback transitions.

The agent must inspect the screenshots, correct visual problems, and rerun before handing back UI changes. This is a repeatable render-and-review loop, not an automated aesthetic score or a guarantee that browser checks cover native apps. Initial inspection led to smaller TV navigation focus boxes, stronger mobile hero contrast, more readable timeline text and recovery buttons immediately below the status explanation.

Interaction references: [Netflix My List](https://help.netflix.com/en/node/10523), [Netflix autoplay behavior](https://help.netflix.com/en/node/114059), [Radarr search/import explanations](https://wiki.servarr.com/radarr/faq). Finesse keeps its own identity and adds acquisition visibility that a subscription streaming catalog does not need.
