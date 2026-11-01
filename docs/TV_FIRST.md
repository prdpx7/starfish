# Android TV first; Kotlin Multiplatform foundation

Decision: 2026-11-01. The first outcome is an installable Android TV app. Mobile clients follow; their scaffolding must not delay usable TV playback.

Finesse is the client. The Pi's existing Jellyfin/Seerr/arr services are the backend; do not introduce a separate Finesse server. See [client-only architecture](CLIENT_ARCHITECTURE.md) for migration boundaries, direct integration and local SQLite caching. All source/build/test work stays on the development machine; only existing-service network calls go to `192.168.1.20`.

Use KMP common code for typed catalog/episode identities, direct service API contracts, repository logic, request normalization, caching policy and tests. Keep Android classes, Compose TV focus, Media3, secure storage and lifecycle behavior in platform code. Reuse a long-lived HTTP client and structured coroutine scopes; do not create clients per card or request. Prefer explicit constructor dependencies over a dependency injection framework until complexity justifies one.

TV UI uses Compose for TV components and remote-aware navigation. Android playback starts with Media3; negotiate device capabilities with Jellyfin instead of assuming support. Shared code exposes playback intent/descriptor and session facts, not a fake cross-platform player that hides platform errors. KMP does not imply that every screen or media engine must be shared.

First vertical slice: launcher-visible TV app → connect/sign in → real library → title → negotiated stream → play/pause/seek/tracks → persist resume → Back with restored focus. Then add discovery/request journeys and permitted recovery. Pairing, series and subtitle acquisition follow the same documented state contracts. The prototype may inform layout, but it is not shipped inside a WebView.

Google supports KMP for Android/iOS business logic: [KMP guidance](https://developer.android.com/kotlin/multiplatform). TV-specific components and focus support: [Compose for TV](https://developer.android.com/training/tv/playback/compose). Playback candidate: [Media3 ExoPlayer](https://developer.android.com/media/media3/exoplayer). Versions are pinned when the project is built, not guessed from old snippets.

## Series playback implementation

`SeriesScreen.kt` renders a compact artwork/title header, season selector and lazy episode rows. `SeriesDetails` in `LibraryModel.kt` owns the selected season, accumulated episode summaries, server total, next offset and error/loading state. Changing focus does not fetch. Choosing a different season cancels its predecessor; replies are applied only to the matching series/season. Page failures keep loaded rows and offer Retry episodes. `FinesseContent` keeps detail saveable state while the player is shown, including the series list position and last focused episode.

| Fetch | Trigger | Bound / authority |
|---|---|---|
| `GET /Shows/{id}/Seasons` | Open/retry series detail | One metadata list; images and user data disabled; Jellyfin profile authorization |
| `GET /Shows/{id}/Episodes?SeasonId=…&StartIndex=…` | Choose season; approach final visible rows; explicit More/Retry | 40 summaries; no playback-source negotiation; server total and consumed response count drive paging |
| `GET /Shows/{id}/Episodes?StartItemId=…` | Enter an episode playback session; retry a failed successor lookup | Two summaries: current + next candidate; verify identity, series and ordinal sequence |
| `POST /Items/{id}/PlaybackInfo` | Explicit Play or eligible countdown completion | New item/source/play session; no next-video preloading |

The shared `followingEpisode` policy rejects wrong identities, missing numbering, gaps, virtual/offline items and mismatched series. Combined episodes use `IndexNumberEnd`. A following season can be offered for explicit Play but cannot auto-start: file ordering alone cannot prove that the preceding season is complete. Media3's actual `STATE_ENDED` triggers the first continuation implementation; it does not infer credits from a percentage. See [Media3 player events](https://developer.android.com/media/media3/exoplayer/listening-to-player-events).

Autoplay defaults off and is stored per Jellyfin server/user on the TV. When enabled, a five-second countdown runs only while the player UI is resumed, can be cancelled, and attempts playback once. Failed negotiation requires a manual retry. Starting another episode gets fresh playback negotiation and retains the completed episode's identity. Completion clears the local resume point; an unfinished replay keeps Jellyfin's position even when the watched flag is set. Jellyfin remains the cross-device playback authority; offline reconciliation and preference sync remain release work.

MediaSession and audio focus integrate foreground playback with Android transport controls. Pauses and errors do not keep the screen awake. Back first hides visible controls, then exits; native track dialogs own their Back dismissal. Session calls are serialized, redundant heartbeat calls are skipped while one is active, and pause/control updates are retained. Playback failures never become automatic restart loops.

The native render suite covers the season list, page error and successor/lookup-error panels, including focused row contrast and D-pad activation. These fixtures do not prove decoder behavior, real-server continuation, lifecycle countdown timing or physical-remote performance. Release verification must cover those explicitly. The desired near-credits prompt still needs trustworthy markers; missing-episode acquisition still needs the Sonarr/Seerr handoff.
