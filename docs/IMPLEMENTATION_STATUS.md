# Implementation status: Android TV alpha

Updated 2026-11-01. This records implemented boundaries, not completion of the canonical product specification.

## Architecture

Finesse is the native Kotlin client. The existing Pi media services are the backend. There is no required Finesse server. All edits, tests, builds and artifacts are produced on the development machine, not the Pi. Read [client-only architecture](CLIENT_ARCHITECTURE.md).

The older Node experiment remains under `services/finesse/` as historical code/evidence. Native dependencies on it have been removed. Do not expand or deploy it.

## Built

- Kotlin Multiplatform shared domain/API code and a native Android TV launcher app using Compose for TV and Media3. Android phone and iOS applications are not implemented yet.
- Direct Jellyfin viewer login, Home/library, resume, search, Jellyfin favorites as My List, movie detail, seasons and 40-item episode pages. Series paging retains loaded rows through errors and restores season/list/focus context across playback.
- Direct Seerr viewer-cookie login through its Jellyfin authentication endpoint. Login and request reads verify the matching Jellyfin identity. Cookies are sent only to the configured Seerr base; Jellyfin tokens are not sent to Seerr. Redirects are disabled, and there is no global cookie jar or administrator-key impersonation.
- Seerr discovery/search, detail, explicit season selection, request submission, owned-request status and 20-item request paging. Concurrent submissions are serialized and a lost acknowledgment is reconciled through existing Seerr request identity without automatically repeating the POST. Seerr remains authoritative for permissions/approval and durable duplicate policy.
- Optional Seerr URL at initial connection plus an in-app Settings connection/reconnection form. Seerr failure does not block Jellyfin-only viewing; expiry clears the Seerr connection without replacing the Jellyfin token. An old encrypted session retains Jellyfin login but must connect Seerr once because obsolete service session fields are ignored.
- Authorized library readiness checks in Kotlin: at most 40 name-discovered candidates, verified provider identity, fresh authorized item read and actual selected source. Wrong/conflicting providers, ambiguous/truncated candidates, absent sources and mismatched 4K editions stay unconfirmed. No reliance on Jellyfin's unsupported `AnyProviderIdEquals` parameter. Selected movie source identity is preserved and revalidated into playback negotiation.
- Native Media3 direct/compatible playback plumbing, transport/seek/track controls, session start/progress/stop, resume, foreground MediaSession/audio focus and resource cleanup. Real-device compatibility and performance remain unverified.
- Next-episode lookup uses two summaries and rejects gaps/identity conflicts. Continuation is offered at actual playback end. Autoplay is per-profile, off by default, cancellable for five seconds and requires confirmation across seasons. No invented 90% completion rule.
- Keystore-encrypted sessions. Seerr passwords are never persisted. Client-local SQLite metadata caching replaces the old library JSON cache; per-profile autoplay remains separate from evictable metadata.
- SQLite cache bounds: 64 entries, 2 MiB payload, 256 KiB per entry and 24-hour retention, plus SQLite overhead. Keys isolate origins/profiles; generation leases reject late writes after logout/purge. Refresh replaces snapshots, eviction is LRU, stale timestamps are retained, partial reads do not renew old Home snapshots, and cache failure does not block backend fetching. See [cache policy](PERFORMANCE.md#client-local-cache-policy).
- Bounded Home memory (200 explicitly paged items, then search), one visible request page, summary-only caching, independent local/catalog search failures and resumed-screen request refresh every 30 seconds. Detail/source negotiation is not performed for every poster. Artwork has a separate 64 MiB disk cache, bounded memory, requested sizes and image-tag invalidation.

## Honest current limits

- Movie tracking now reads configured Radarr queue/history and exact-hash qBittorrent observations: percentage, remaining bytes, speed, ETA and import evidence. Readiness still requires a fresh authorized Jellyfin source. Stale transfer values retain their original times and hide old rate/ETA. Prowlarr provenance comes from Radarr grab history; full per-query diagnostics and in-app quality/rejected-release recovery remain unfinished. Optional owner connections are encrypted and never bypass Seerr request permissions.
- Series library identity does not establish readiness of every requested episode. Partial-series acquisition/progress and missing-season requests from an already-present series require more work. Native episode playback already uses Jellyfin episode identities.
- My List is Jellyfin favorites, not cross-catalog bookmarks. Favorites beyond the initial page, wider catalog paging, durable local request-event history and preference synchronization remain outstanding.
- Subtitle selection uses actual player tracks. Bazarr acquisition and authenticated external subtitle delivery are not implemented; the existing Pi subtitle automation has not been altered.
- Settings now verifies optional Radarr/Prowlarr/qBittorrent connections and provides capability-based setup guidance. TV pairing, complete diagnostics/recovery, a user-specific setup guide, notifications, deeper offline reconciliation, production signing/distribution and physical-device/performance testing remain release work.
- Fixture renders are separate from live evidence. The movie journey has been checked against a real acquisition through import and authorized Jellyfin readiness. Sonarr and subtitle acquisition are not delivered. One known issue remains: Seerr completed request status 5 renders as unknown in the first journey step, even though independent Jellyfin validation correctly establishes Ready.

## Local build and install

JDK 21 and Android SDK Platform 35 / Build-Tools 35.0.0 are installed on the development PC. SDK path: `~/Android/Sdk`; ignored `local.properties` points there. No ARM/qemu build adapter is needed on this x86_64 host.

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :shared:jvmTest :apps:tv:testDebugUnitTest :apps:tv:assembleDebug :apps:tv:lintDebug
```

The APK is `apps/tv/build/outputs/apk/debug/tv-debug.apk`; the feedback copy is `artifacts/downloads/finesse-tv-debug.apk`. `scripts/native-feedback.sh` builds/copies it; set `NATIVE_SCREENSHOTS=1` for native render tests and the generated report. The script no longer requires the superseded server's tests.

Install with the development machine's `~/Android/Sdk/platform-tools/adb`, after verifying the TV identity and authorization. No TV installation or hardware decoding test is established by a successful build. Use HTTPS/VPN outside a trusted LAN; HTTP credentials/cookies are unencrypted.

## Validation evidence

Current test result XML under `shared/build/test-results/jvmTest/` and `apps/tv/build/test-results/testDebugUnitTest/` is authoritative. Kotlin fixtures cover direct Seerr origin/cookie/identity handling, owned request pages, conservative status, bounded/reused title metadata, explicit season scope, duplicate/lost-ack reconciliation and authorized Jellyfin provider/source matching. SQLite tests cover replacement, empty refresh, profile/server isolation, late writers, retention and bounds. Compose tests exercise native layouts, focus/input and relevant failure states, including Settings at 720p and 1080p.

`npm run feedback` still validates the unchanged browser reference and regenerates `preview.html`. That is separate from native Android rendering. Screenshots must be opened and reviewed, not merely generated.

Latest full validation passed 36 shared and 28 native tests, APK assembly and lint. A local Android TV API 31 emulator authenticated with Jellyfin/Seerr, searched real titles and played Sahara via verified DirectPlay; its original viewing state was restored. The user-authorized Steal This Film request completed Seerr -> Radarr -> Prowlarr-attributed grab -> qBittorrent -> import -> authorized Jellyfin readiness. Only that new movie's quality profile was changed to an existing SD profile; global defaults were untouched. The acquired documentary itself still needs playback/subtitle verification. No service was upgraded/restarted and no Pi build/deployment occurred. See [the handoff](HANDOFF.md) for exact identities, evidence, limitations and resumption steps.
