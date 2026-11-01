# Finesse session handoff

Updated 2026-11-01. Read this checkpoint, then the product/UI/flow/build specifications linked from `AGENTS.md`. This records implementation state; it does not replace those requirements or declare the full app finished.

## User decisions and working rules

- Android TV is the first outcome. Native Kotlin Multiplatform shared code, Compose for TV and Media3; Android phone and iOS follow. Do not ship the browser mock in a WebView.
- One Netflix-like viewing app over the existing Pi/NVMe services. Daily discovery, requests, progress, playback, subtitles and recovery should stay inside Finesse.
- Keep functions purposeful, data flow readable, requests bounded, connections reused and main-thread work small. Remove repeated work rather than adding speculative frameworks. Never claim optimal performance without device measurements.
- The user authorized building and normal Git work, including committing and pushing current progress. Do not ask for that permission again. They explicitly prefer the existing SSH origin; do not start an OAuth login just to push.
- Commit author and committer must be `prdpx7 <10064324+prdpx7@users.noreply.github.com>`, never Codex. The initial session history was corrected to this identity.
- Use `git` for Git operations and `gh` for GitHub API/PR operations. Gitleaks is a local pre-commit hook only; do not add it as a GitHub Action or CI scan step. Gitleaks must pass; never bypass `.githooks/pre-commit`. `git config core.hooksPath .githooks` is already configured locally.
- Never commit runtime configuration, credentials, signing keys, downloaded server checkouts, diagnostic logs or build output. `artifacts/`, `upstream/`, `.gradle/`, `local.properties`, environment files and signing material are ignored. Do not print private service keys or process environments.
- Render actual native layouts, inspect the images and fix routine mistakes yourself. Browser screenshots do not verify an Android TV app. Fixture renders/input tests do not verify hardware decoding, remote latency or frame pacing.

## Current code and artifacts

| Area | Files / behavior |
|---|---|
| Shared client | `shared/src/commonMain/kotlin/dev/finesse/core/`: typed Jellyfin/Seerr contracts, episode identities, successor policy, device playback negotiation and reporting |
| Native TV | `apps/tv/src/main/kotlin/dev/finesse/tv/`: connection, Home/library, discovery, favorites, requests/journey, series paging, player, end prompt and encrypted sessions |
| Pi service | `services/finesse/server.mjs`: viewer authentication/ownership, discovery/requests, movie observations/recovery, encrypted SQLite sessions and stage history |
| Library identity | `services/finesse/library.mjs`: bounded candidate lookup, provider verification and authorized source resolution; `http.mjs` owns HTTP errors/transport |
| Acquisition evidence | `services/finesse/acquisition.mjs`: source mapping, command/query coverage, queue/import classification; movie and episode query selectors share the evidence rules |
| Browser reference | `src/`, generated `preview.html`; acquisition and video are explicitly simulated there |
| Native feedback | `scripts/native-feedback.sh`, `scripts/native-report.mjs`, `apps/tv/src/test/.../TvScreensTest.kt` |
| Artifact serving | `scripts/serve.mjs`, strict allowlist; `/downloads/finesse-tv-debug.apk` and `/native-review` |

Current LAN endpoints (revalidate before use):

- Preview and native review: `http://192.168.1.20:4173`, `/native-review`.
- APK: `http://192.168.1.20:4173/downloads/finesse-tv-debug.apk`.
- Finesse service: `http://192.168.1.20:4180`; Jellyfin: `http://192.168.1.20:8096`.
- Existing Seerr/Radarr/Prowlarr: ports 5055/7878/9696. qBittorrent listens on 8080. Sonarr (8989) and Bazarr (6767) are not running in the inspected stack.
- The last TV endpoint, `192.168.1.30:5555`, was unreachable. No ADB device was connected. A question for its current debugging address was sent; no endpoint was supplied before this checkpoint.

Runtime SQLite/session keys are under `~/.local/share/finesse-service`, outside Git. Existing service configuration is in the user's private homelab directories, also outside this repository. Movie-manager and source-manager credentials are injected into the Finesse process environment; never dump that environment. Radarr uses a Docker-internal Prowlarr address, so `PROWLARR_INDEXER_URL` maps that identity separately from the reachable `PROWLARR_URL`.

## Important fixes in this checkpoint

The installed Jellyfin is 10.11.9. Its `/Items` API does **not** support `AnyProviderIdEquals`; unknown query parameters can be ignored. The former readiness code relied on that filter without checking the returned identity and was unsafe. Do not restore it.

The replacement resolves Seerr's mapped item ID where available, otherwise searches at most 40 candidates by name and verifies provider IDs. Names are candidate discovery only. It fetches the matching item again under the actual viewer's token, checks type/provider identity and selects an actual source. Wrong/absent/conflicting providers, wrong media type and ambiguous matches cannot establish ready. The installed OpenAPI was inspected at `/api-docs/openapi.json`; the temporary copy is `/tmp/finesse-jellyfin-installed-openapi.json`.

Ready requests carry `jellyfinSourceId`. The shared playback API accepts an explicit source ID, negotiates it and rejects its disappearance instead of silently choosing another edition. The TV request path and compatible-stream retry preserve the selected source. Catalog actions wait for the detailed library check; an unconfirmed result offers Check library again rather than a duplicate request action.

## Work in progress: Sonarr adapter is NOT live

`services/finesse/series.mjs` is saved as unfinished groundwork at the user's request to commit current progress. It is **not imported/instantiated by the running server**, has no exposed HTTP routes and no native episode-acquisition screen yet. Do not list Sonarr integration as delivered merely because this module and fixtures exist.

It contains provider/scope checks, season episode reads, queue paging, per-episode classification, partial summary, and a scoped search method. `series.test.mjs` exercises partial availability, import pending at 100%, scope/provider rejection, and strict episode query evidence. These are fixtures, not installed-service verification or complete mutation/ownership coverage.

Continue in this order:

1. Add Sonarr URL/key configuration and instantiate the adapter using the existing server's `ownedRequest`, memoization and library lookup boundaries. Refactor `observedMovieSearch` into shared manager-specific telemetry I/O for `episodeSearchEvidence`; invalidate `sonarr:commands` after command acknowledgment.
2. Add authenticated owned-request episode-page/search routes. Enforce approval, explicit requested seasons, standard/4K manager separation, provider identity, monitoring, file absence, queue absence/completeness and a fresh authorized library check before mutation. Never accept arbitrary global series/episode IDs as authorization.
3. Deduplicate logical searches across overlapping requests/viewers, not only one user/request cache key. Test concurrent submissions and lost acknowledgments. Handle an upstream missing episode as a specific error.
4. Persist episode snapshots/progress with user, request, media/provider identity and season/page scope. On transient outages preserve clearly stale percentages, disable commands and Play, and retain observation time. Do not let old snapshots survive a changed request identity. The current movie transfer table cannot be reused as one percentage for an entire season.
5. Wire typed KMP episode-page/status models and native per-season/per-episode request drilldown with loading, retained data on errors, retry, pagination, Back/focus restoration and Play only for the matched authorized episode. Parent progress uses counts; do not average season-pack percentages as independent episode transfers.
6. Review large-season bounds and metadata/numbering differences. `LibraryLookup.season` currently caps at 20 pages of 100 summaries and reports incomplete coverage. It requests provider IDs/source counts, no artwork/user data. Missing episode provider IDs and DVD/aired-order differences must stay unconfirmed rather than playing the wrong episode. Cover truncated queues, future/unmonitored episodes, combined files, shared packs, partial scopes and stale data.
7. Only enable/deploy against actual configured Sonarr after comparing its installed schema/version and path/download policy. Do not upgrade the user's running servers or automatically request arbitrary test media.

## Work still required for the actual product

- Bazarr integration is researched, **not implemented/deployed**. Its movie/episode subtitle PATCH endpoints enqueue work but return 204 without a reliable job ID; do not label that completion or correlate jobs by title alone. Inspect `upstream/bazarr/bazarr/api/{movies,episodes}/*subtitles.py`, `api/system/jobs.py` and `subtitles/mass_download/`. Enabled languages come from `GET /api/system/languages`.
- Subtitle requests must start from an authorized Jellyfin item/source, verify the corresponding Radarr/Sonarr file/edition (and path mapping), keep broad keys on the Pi, distinguish accepted/searching/provider-error/no-match, and confirm a usable Jellyfin track. A movie/episode source match by title alone is unacceptable.
- External sidecar subtitle delivery is not yet wired into direct Media3 playback. Bazarr downloading a file alone will not make it selectable in a directly played container. Add supported external subtitle configurations with authenticated same-origin delivery, refresh/renegotiate at the preserved position, and retain video playback/fallback choices.
- qBittorrent cookie authentication and authorized pause/resume are unfinished. Existing fallback retains manager observations if downloader access is unavailable.
- TV pairing, Sonarr/Bazarr owner setup, cause-specific import/scan repair, cross-catalog bookmarks, notifications, synchronized preferences, Jellyfin Next Up-backed recommendations, credits markers and offline/reconnect polish remain outstanding.
- Series playback currently offers next at actual `STATE_ENDED`, optional per-profile autoplay (off by default), a cancellable five-second foreground countdown and explicit confirmation across seasons. No arbitrary 90% watched/credits rule. Physical lifecycle/decoder testing is still required.
- Review initial cached-loading behavior, stale-session/revocation handling, favorites/request pagination and metadata cache restoration before release. Existing alpha boundaries are not reasons to weaken the canonical requirements.
- Real-device installation, D-pad/back/track dialogs, codec/HDR/audio matrix, decoder selection, startup/jank/network measurements, production signing and update distribution are unverified. Do not call this complete or optimal.

## Build and validation

Standard JDK 21 / SDK 35 environment:

```sh
./gradlew :shared:jvmTest :apps:tv:testDebugUnitTest :apps:tv:assembleDebug :apps:tv:lintDebug
node --test services/finesse/tests/*.test.mjs
```

On this ARM64 Pi the local development adapters are outside Git:

```sh
FINESSE_TEST_JAVA=/tmp/finesse-android/x86/usr/lib/jvm/java-21-openjdk-amd64/bin/java \
JAVA_HOME=/tmp/finesse-tools/extracted/usr/lib/jvm/java-21-openjdk-arm64 \
./gradlew :shared:jvmTest :apps:tv:testDebugUnitTest :apps:tv:assembleDebug :apps:tv:lintDebug \
  --no-daemon -Pandroid.aapt2FromMavenOverride=/tmp/finesse-android/aapt2
```

Check these paths exist first; `/tmp` is not durable across reboots. A regular x86 Linux runner uses the normal SDK/JVM. On the Pi, official x86 aapt2 is run through qemu; API 34 native Robolectric rendering also needs the x86 JVM/graphics runtime. API 35 native rendering failed on this host, while API 34 works with Conscrypt disabled. Do not replace these with the obsolete ARM distro aapt2. Re-extracting the JDK packages overwrites repaired configuration/certificate symlinks. Local SDK configuration is in ignored `local.properties`.

Native captures are in `artifacts/native`. The tests use actual Android view drawing because Compose `captureToImage` forced-redraw timed out under qemu. TV activation tests use focused D-pad key events, not touch-click simulation. The first test spends minutes in cold qemu/JVM startup: poll its existing Gradle session/process; do not restart a live run just because no output arrived.

After successful checks, inspect changed PNGs with an image tool, copy the APK to `artifacts/downloads/finesse-tv-debug.apk`, verify its signature and regenerate `node scripts/native-report.mjs`. Do not hand-edit generated reports. Verify served APK bytes match the generated hash. `scripts/native-feedback.sh` automates the build/copy steps; `NATIVE_SCREENSHOTS=1` includes rendering. The browser watcher does not automatically review or repair native UI.

Latest result counts are in `shared/build/test-results/jvmTest/TEST-*.xml` and `apps/tv/build/test-results/testDebugUnitTest/TEST-dev.finesse.tv.TvScreensTest.xml`; service tests print their totals. Use current results, not this prose, as authority. Test reports/captures are ignored and must be regenerated on a fresh clone.

## Processes and Git

The checkpoint is pushed on **`master`**, tracking **`origin/master`**. Use the actual current branch/HEAD; do not assume `main`. The SSH key files the user generated/moved were not staged or committed.

Committing/pushing does not deploy the service or republish ignored build artifacts. At this checkpoint the latest source passes shared/native checks, but the running Finesse process and served APK may still be from the preceding checkpoint. Verify process start time and the artifact hash, then restart/copy only after the checks above. Do not equate a pushed commit with an updated running app.

Owned preview/service PIDs are recorded in ignored `artifacts/preview-server.pid` and `artifacts/finesse-service.pid`; the browser watcher has its own PID file. Verify `/proc/<pid>/cmdline` before restarting one of them. Do not kill arbitrary Node/Java or homelab server processes. To preserve runtime-only credentials while restarting the owned service, read its environment directly into the replacement subprocess environment without printing/saving it. Keep stdout/stderr in ignored artifacts. Never use `env`/`cat /proc/.../environ` in tool output.

Origin is `git@github.com:prdpx7/finesse.git`. SSH access was verified with the user's loaded agent; `git ls-remote origin` returned no refs before the initial push. The parent Codex process inherited an old agent socket. The working socket at this checkpoint is `/tmp/ssh-72VAgqRl15pL/agent.430910`; it is ephemeral. Revalidate the current user's live agent sockets if it changes, or restart the session with the updated environment. Do not read/copy private keys, force-push or start a new OAuth flow for this already configured SSH push.

GitHub's Ed25519 host key was verified against the official fingerprint and added to the user's `known_hosts`; do not disable host verification. `gh` API login is separate and was not established; Git-over-SSH does not require it. The cancelled browser/device login has no role in this repository and its one-time code is not recorded here.
