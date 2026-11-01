# Implementation status: Android TV alpha

Updated 2026-11-01. This document reports the implementation; the canonical specifications remain the target behavior.

## Built

- Kotlin Multiplatform `shared` module with Android and JVM targets, typed Jellyfin/session/catalog/request models, bounded API requests and conservative acquisition normalization.
- Android TV launcher app in `apps/tv`, Compose for TV navigation/cards, Jellyfin connection form, Home, local-library search, My List using Jellyfin favorites, movie/series details and episode selection.
- Media3 direct/compatible stream negotiation, native playback controls, seek/audio/subtitle access, session reporting and resume updates. Playback is actual media plumbing, not the browser mock's simulation; real-device compatibility/performance remains unverified.
- Series detail with season selection, 40-item episode pages, loading/error retention, explicit page retry, lazy continuation near the list end, and saved list/focus context across playback. No fixed first-100-episodes truncation.
- End-of-playback next-episode prompt, per-profile local autoplay preference (default off), cancellable five-second countdown for consecutive episodes, and explicit confirmation across season boundaries. Missing/ambiguous/offline/virtual successors do not auto-play. A failed successor lookup offers retry and Browse series.
- MediaSession transport integration, audio focus, screen wake only during playback, Back-to-dismiss controls, ordered session reports and per-episode local progress/completion updates. Hardware interaction remains to be verified.
- Encrypted session storage backed by Android Keystore. HTTP clients and artwork transport reuse connections, reject redirects, and restrict media authorization to the configured origin.
- Cached home metadata, bounded/paged library reads, cancellation/debounce, lazy artwork, and scoped request refresh while the Requests UI is resumed. No per-card detail fetch or focus-triggered row reload. Artwork uses image tags for cache invalidation, known-missing images cause no image request, and the compact series header requests a smaller image.
- Node 24 Pi service with Seerr viewer authentication, catalog discovery/search, explicit season requests, owned-request status, Radarr/qBittorrent observation where configured, stage history, encrypted SQLite sessions and logout. Library readiness verifies provider identity under the viewer’s authorization; the actual selected source ID is retained into playback. Catalog acquisition controls wait for the detailed library check. Standard movie searches correlate Radarr commands with bounded Prowlarr query history; owned approved requests can trigger a scoped search again. Missing telemetry stays unknown. Last-confirmed transfer progress survives outages and service restarts with an explicit stale label.
- Default Gitleaks staged hook plus history scan in CI, Android/KMP build checks, service tests and native render-test source.

## Run and install

The local debug APK is generated at `apps/tv/build/outputs/apk/debug/tv-debug.apk` and copied to `artifacts/downloads/finesse-tv-debug.apk`. The preview server exposes only that named APK at `/downloads/finesse-tv-debug.apk`. Build outputs are ignored by Git.

Install on a developer-enabled TV using `adb install -r <apk>`. Android 8/API 26 or newer is required by this alpha. The TV was not reachable over ADB during this session, so installation and physical remote/decoder testing have not been claimed.

Connect using the client-reachable Jellyfin address and viewer credentials. Add the Finesse service address to enable catalog acquisition features. On this Pi the service runs on port 4180; a remote client must use the Pi address, not `127.0.0.1`. No endpoint credentials are embedded in the APK. HTTPS/VPN is required outside a trusted LAN; HTTP is unencrypted.

Standard build with JDK 21 and Android SDK 35:

```sh
./gradlew :shared:jvmTest :apps:tv:assembleDebug :apps:tv:lintDebug
node --test services/finesse/tests/*.test.mjs
./gradlew :apps:tv:testDebugUnitTest
```

Native screenshots use Robolectric/API 34 and real Compose layouts with fixture state; they are distinct from hardware playback/performance tests. `scripts/native-feedback.sh` builds/checks and copies the APK. Set `NATIVE_SCREENSHOTS=1` to include native render tests.

On this ARM64 Pi, Google's Linux resource compiler is run through a local x86 build adapter. Pass `AAPT2_PATH` to the feedback script (or `-Pandroid.aapt2FromMavenOverride=...` to Gradle). For native rendering, this host also needs a compatible x86 JVM/runtime because Robolectric does not ship Linux ARM64 graphics binaries; `FINESSE_TEST_JAVA` selects that local test JVM. These development tools stay outside Git and are not packaged into the app. A regular x86 Linux CI runner uses the normal SDK/JVM.

## Verified in this workspace

- Debug APK assembly and signing verification passed.
- Fifteen KMP tests passed, including bounded season episode queries, two-item successor reads, identity/order gaps, combined episodes and replay resume positions.
- Twelve native Compose render/semantics/input tests passed (Robolectric API 34, 960×540). Coverage includes connection, Home, request recovery, stale transfer progress, season selection, retained episode-page failure, and next-episode/outage/negotiation-failure controls. D-pad activation exercises Play, Cancel, Retry and Browse series; focus and captures are reviewed in the feedback loop.
- Android lint passed with no errors; dependency/update and platform-style warnings remain for release work.
- Service ownership, conservative state derivation, duplicate prevention, encrypted persistence and logout fixture test passed.
- The running service liveness endpoint responds; anonymous request access returns 401. No authenticated real-content acquisition/playback test or physical TV benchmark has been claimed.

## Outstanding work before a real release

- Validate installation, D-pad/focus/back behavior, playback, HDR/audio formats, codec selection, jank, input latency and networking on the actual TV.
- Expand native coverage to the remaining screens and exercise actual TV D-pad/back, track dialogs and decoding. Fixture render/input tests do not validate a complete real-device playback session or autoplay timing across device lifecycle transitions.
- Verify per-source Prowlarr telemetry against an authorized real search. Fixture coverage includes incomplete/failed/stale/overlapping queries and duplicate source definitions. Title-only queries and unmapped sources deliberately cannot establish no-results. Standard Radarr is not used to mutate 4K requests; 4K readiness requires matching UHD source metadata.
- Complete Sonarr episode correlation, Bazarr subtitle acquisition, authenticated qBittorrent integration and permitted cause-specific recovery. Retry is scoped to failed Seerr requests; Search again validates ownership, approval, provider identity and absence of an existing file/transfer before issuing one movie search.
- Add TV pairing, broader/synchronized preferences, Jellyfin Next Up-backed series resume recommendations, cross-catalog bookmarks, notifications and offline/reconnect polish. Current autoplay starts at the actual end; credits-marker-based early continuation and seamless missing-episode request linkage remain outstanding.
- My List currently represents Jellyfin library favorites; missing catalog bookmarks are not yet implemented.
- Native requests contain observed logical checkpoints; earlier checkpoints are not marked green merely by inference. Fixture/simulation controls remain confined to the browser prototype/tests.
- Ship a production signing/update/distribution path and profile/release benchmarks before claiming production readiness or “most optimal” performance.

GitHub CLI is installed but its API login is not established. Git SSH access is available using the user’s loaded agent; it does not require another OAuth login. Revalidate remote refs for push/CI status. See [session handoff](HANDOFF.md) for exact environment details and the unfinished, unconnected Sonarr adapter.
