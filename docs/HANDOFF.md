# Session handoff

The user stopped this session and explicitly requested a commit and push. Do not continue features until they resume. Read this before the canonical product/UI/flow/build specifications.

## User intent and operating rules

- One native app for movies, shows, subtitles, playback, request progress and recovery. Android TV first; Kotlin shared logic, Compose for TV, Media3. Phone/iOS follow.
- Existing Jellyfin, Seerr, Radarr/Sonarr, Prowlarr and downloader services are the backend. No new Finesse backend, gateway or WebView product. Historical `services/finesse/` is not a native dependency and must not be expanded/deployed.
- Jellyfin is the normal identity. Seerr uses its supported Jellyfin login. Other services have configurable native authentication. Credentials belong in encrypted profile storage, never SQLite metadata or source.
- The user wants autonomous setup/build/install/testing. Do not repeatedly ask them to run available commands, install routine tools or repeat known server addresses. Ask only for genuinely missing credentials/decisions.
- All development/builds/artifacts stay on this PC. Existing media services are on `192.168.1.20`: Jellyfin 8096, Seerr 5055, Radarr 7878, Prowlarr 9696, qBittorrent 8080.
- Read `~/.codex/AGENTS.md` and `~/.agents/homelab.md` before homelab work. SSH: `ssh -F /dev/null -o BatchMode=yes -o ConnectTimeout=10 user@192.168.1.20`.
- Capture screenshots, UI hierarchy, redacted logs and device/app state before deliberately restarting the AVD. Do not blindly kill it. The user explicitly requested this.
- User supplied service credentials in chat. Do not put them here, in reports or Git. The emulator app already has encrypted authenticated sessions and verified service connections.

## Implemented in this working slice

- Removed native `FinesseService.kt` and the Node-service dependency. Added direct `Seerr.kt`, catalog/request models and conservative `LibraryAvailability.kt`.
- Direct Seerr cookie login verifies the same Jellyfin user. Discovery, search, detail, explicit season requests, owned request pages, duplicate checks and lost-ack reconciliation are implemented. No global cookie jar or cross-origin credential forwarding.
- Added `BackendClients.kt` and `RequestTracking.kt`: configured Radarr API access, Prowlarr connection validation and qBittorrent username/password-backed sessions. Connections are stored inside Keystore-encrypted `SessionStore`; secrets are excluded from SQLite.
- Detailed **movie** journey: verified Seerr request -> Radarr movie identity -> bounded queue/history -> exact torrent hash -> real qBittorrent percentage, wanted bytes, remaining bytes, rate, estimated ETA and connected seeds -> Radarr imported-file report -> fresh authorized Jellyfin provider/source verification. 100% never enables Play by itself.
- Prowlarr release provenance currently comes from Radarr's attributed grab history. The Prowlarr connection is validated, but a full per-query Prowlarr diagnostics/recovery client is not delivered. Do not claim complete direct Prowlarr orchestration.
- Selected journey refreshes every 10 seconds while resumed; request-list refresh is every 30 seconds. The selected request no longer depends on every unrelated request synopsis fetching successfully. Unavailable metadata uses honest fallback labels.
- Last confirmed transfer data survives failures with stale labeling; old speed/ETA are not presented as live. Cache leases reject late writes after logout/purge/connection changes.
- SQLite metadata: 64 entries, 2 MiB payload total, 256 KiB per entry, 24-hour retention, LRU/transactional replacement, origin/profile partitioning including downstream origins. No passwords/tokens/preferences. Home is explicitly paged and capped at 200 in-memory items. Artwork has a separate 64 MiB Coil cache.
- Native Settings has Seerr reconnect, encrypted service connection forms, cache purge and optional capability-based setup guidance with official GitHub/docs links. Missing tracking configuration is not claimed to mean a service is absent. The user's custom setup guide/details remain pending.
- Native input fixes: white focus instead of default purple, no keyboard on initial field focus, explicit remote input handling, vertical focus exit from single-line fields. Catalog action precedes long synopsis so it remains visible.
- IMDb-only Jellyfin libraries can now match a Seerr title; conflicting TMDB/IMDb identities still block readiness. This was necessary for the live library.

## Actual live validation

Android TV AVD `finesse-tv`, API 31, x86, `tv_1080p`, 1920x1080 at density 320. ADB serial during testing: `emulator-5554`. Always recheck identity; do not target the physical Sony TV.

- Installed/launched the real APK and signed into the existing Jellyfin/Seerr account. Library/artwork loaded.
- Searched **The Social Network** in the native app: local library result plus five Seerr results. Fixed real Seerr HTTP 400 search behavior: use percent-encoded spaces (`%20`), not form-style `+`. Added regression test.
- Existing **Sahara** (H.264/AAC MP4) played in Media3. Jellyfin reported advancing `DirectPlay`, unpaused, seekable playback. Opened an actual video-frame capture. Stopped playback and restored original resume position, watched state and play count through `/UserItems/{itemId}/UserData`.
- Requested **Steal This Film (2006)** from the native app using Seerr's supported `tmdb:15324` search. Official filmmaker page permits sharing: `https://www.stealthisfilm.com/Part1/`. Do not claim a specific CC license version without further evidence.
- Seerr request **33**, owned by viewer **1**, reached Radarr movie **32** (TMDB **15324**). Default HD-1080p rejected the DVD release. Changed **only this new test movie** to the existing SD profile (ID 2) and issued one `MoviesSearch`. Global Seerr/Radarr defaults remained unchanged.
- Radarr selected `Steal.This.Film.2006.DVDRip.XviD-VH-PROD` through **Knaben (Prowlarr)** and handed it to qBittorrent. Matched hash: `b64485dcb5b057c26194f57dcf8cd7fa50d68703` (public content identity, not a credential).
- Observed real transfer progress at about 6%, 52% and 84%, then completion. Final size **374,269,879 bytes / 356.9 MiB**, zero remaining, qBittorrent `stalledUP` (complete and seeding without active upload, not a failed download).
- Radarr imported the file. The native app then confirmed the authorized Jellyfin source and showed **Ready to watch**, **100%**, **0 B remaining of 356.9 MiB**, and **Play now**. The newly acquired documentary itself has not been played in the emulator yet; do not conflate its readiness with the Sahara playback proof.
- Radarr 6.2.1 history uses **`movieIds`**, not `movieId`; the latter silently returned unrelated rows. Corrected the adapter and added a regression assertion. History dictionaries may contain null values; decoder now handles them.
- Installed versions observed: Seerr 3.3.0, Radarr 6.2.1.10461, Prowlarr 2.4.0.5397, qBittorrent 5.1.0, Jellyfin 10.11.9.

No backend service was upgraded/restarted, no Pi build/deployment occurred, and existing subtitle automation was not changed. The one requested documentary and its per-movie SD choice remain in the user's system. Do not delete them or restore HD-1080p automatically, which could trigger an unwanted upgrade download.

## Known unfinished points / next work

1. **Seerr completed status:** after import this server returns request status 5. `Seerr.status()` currently treats anything other than approved status 2 as unknown. Jellyfin still correctly establishes Ready, but the first timeline step says Waiting / Status unavailable. Add completed-status mapping and a meaningful regression test first. Last capture exposes this issue; do not describe the whole timeline as polished.
2. Validate the acquired documentary's actual playback and subtitles. Subtitle availability was not checked before stopping. Existing track selection works; subtitle acquisition/external delivery and a unified subtitle journey are not implemented.
3. Movie recovery still lacks complete in-app rejected-release/profile-choice handling. The test title's SD adjustment was made through authorized Radarr API administration, not a delivered native quality-choice UI. Surface that ordinary recovery in Finesse without bypassing Seerr policy.
4. Full Sonarr/episode/partial-season acquisition and tracking are not implemented. Sonarr/Bazarr were not installed on this Pi when inspected. Do not fabricate TV/subtitle readiness or install services silently.
5. More in-app per-query indexer diagnostics, explicit retry/recovery, broader favorites/catalog paging, local bookmarks/history, pairing, notifications, production signing and phone/iOS remain.
6. Physical-TV codec/HDR/audio/remote/lifecycle testing and measured performance remain. An emulator/Robolectric render is not physical-device evidence or proof of optimal performance.

## Builds, tests and artifacts

Toolchain: JDK 21 `/usr/lib/jvm/java-21-openjdk-amd64`; SDK `~/Android/Sdk`; ignored `local.properties` points there. Default system Java is newer, so set `JAVA_HOME` explicitly.

Latest successful full command:

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=~/Android/Sdk ./gradlew :shared:jvmTest :apps:tv:testDebugUnitTest :apps:tv:assembleDebug :apps:tv:lintDebug --no-daemon
```

**36 shared tests + 28 native tests, zero failures/errors; APK assembly and lint passed.** Latest log: `artifacts/gradle-tracking-tests.log`. Tests cover origin/credential isolation, owned identity/hash matching, cookie renewal, no false Ready at 100%, stale time retention, IMDb identity, metadata partial failures, cache isolation/bounds and native input/remaining-bytes/stale-rate UI.

Actual native images were opened, including `artifacts/emulator/documentary-journey-complete.png`, live search, Sahara playback and native fixture transfer/stale screens. Changed native captures are under `artifacts/native/`. Browser `npm run feedback` passed earlier in this session; preview was generated, not hand-edited. Native changes after that are covered by native tests, not browser proof.

**Current APK:** `apps/tv/build/outputs/apk/debug/tv-debug.apk`, installed in the AVD. The feedback APK copy / generated native report may still predate the latest tracking build; regenerate/copy them before presenting download links. Native-report/serve screenshot lists need the new transfer captures added if publishing them.

The AVD disconnected twice; startup logs included invalid color-buffer errors and graceful shutdown messages, not a proven crash cause. It was restarted after retaining available evidence. Latest launch uses `-gpu swiftshader -feature -Vulkan -no-snapshot-load -no-snapshot-save -no-audio`; log `artifacts/emulator/avd-software-startup.log`. Confirm current process/device state instead of assuming it is still running. Do not infer physical decoder performance from this renderer.

Temporary automation helpers under `/tmp/finesse-*.py` are development-only, not product runtime. Pointer-coordinate field filling proved unreliable when the TV IME panned the layout. Directional focus plus checking the exact input label/privacy role worked. Incorrect-form diagnostics were removed; never retain API keys exposed by a mistargeted automation field in reports.

## Git / shutdown

Use author/committer `prdpx7 <10064324+prdpx7@users.noreply.github.com>`. SSH origin: `git@github.com:prdpx7/finesse.git`, branch `master`. `core.hooksPath=.githooks`. Verified Gitleaks 8.30.1 was installed at `~/.local/bin/gitleaks`; the mandatory local pre-commit hook must pass, never bypass it or add a CI scanner.

Never commit credentials, SDK/local configuration, build outputs, downloaded tools/research or diagnostic logs. Native encrypted app sessions should survive a normal app update/restart. Private temporary validation sessions should be revoked/removed when closing; do not record their secrets here. `git log` and origin state are authoritative for the requested final commit/push.
