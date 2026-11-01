# Android TV first; Kotlin Multiplatform foundation

Decision: 2026-11-01. The first outcome is an installable Android TV app. Mobile clients follow; their scaffolding must not delay usable TV playback.

Use KMP common code for typed catalog/episode identities, API contracts, repository logic, request normalization, caching policy and tests. Keep Android classes, Compose TV focus, Media3, secure storage and lifecycle behavior in platform code. Reuse a long-lived HTTP client and structured coroutine scopes; do not create clients per card or request. Prefer explicit constructor dependencies over a dependency injection framework until complexity justifies one.

TV UI uses Compose for TV components and remote-aware navigation. Android playback starts with Media3; negotiate device capabilities with Jellyfin instead of assuming support. Shared code exposes playback intent/descriptor and session facts, not a fake cross-platform player that hides platform errors. KMP does not imply that every screen or media engine must be shared.

First vertical slice: launcher-visible TV app → connect/sign in → real library → title → negotiated stream → play/pause/seek/tracks → persist resume → Back with restored focus. Then add discovery/request journeys and permitted recovery. Pairing, series and subtitle acquisition follow the same documented state contracts. The prototype may inform layout, but it is not shipped inside a WebView.

Google supports KMP for Android/iOS business logic: [KMP guidance](https://developer.android.com/kotlin/multiplatform). TV-specific components and focus support: [Compose for TV](https://developer.android.com/training/tv/playback/compose). Playback candidate: [Media3 ExoPlayer](https://developer.android.com/media/media3/exoplayer). Versions are pinned when the project is built, not guessed from old snippets.
