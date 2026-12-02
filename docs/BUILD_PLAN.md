# Starfish build plan and agent execution guide

Current architecture decision (2026-11-10): existing servers directly, no Starfish backend proxy. Build and validate the TV subsystem in the emulator first, then a native mobile companion with secure QR configuration transfer. Historical proxy work is not the chosen direction and has not been undeployed. See [connection architecture](CLIENT_ARCHITECTURE.md) and [feature ledger](FEATURE_LEDGER.md).

Canonical implementation sequence. The user asked for the interface/mock first, then the real app and integrations. Do not skip native playback validation just because the mock looks finished. Read [product principles](PRODUCT_GUIDE.md), [UI specification](UI_SPEC.md) and [flows/states](FLOWS_AND_STATES.md).

## Current playback-measurement checkpoint

Local Android diagnostics and conservative decoder-derived negotiation are implemented; see [handoff](HANDOFF.md) and [4K review](TV_4K_REVIEW.md). Candidate evidence is `artifacts/tv-playback-performance/`: 218 matching unit results, 43 native AVD executions, Android build/lint, Apple KLIBs and browser feedback. The new build has not replaced the Sony/download APK. Next acceptance is installed-server negotiation and an agreed physical-TV 4K measurement window, not blind buffer tuning. Audio/output policy and sustained playback remain open.

## Current architecture override

**2026-11-16 TV quality review:** [the released Jellyfin Android TV comparison](JELLYFIN_TV_COMPARISON.md) supplies source-backed UI/UX/engineering gaps and a proposed sequence: complete the core viewing journey, correct negotiation/reporting fidelity, enrich library navigation, then progressive player depth and assisted setup. It does not replace the product specification, claim those features shipped, authorize physical-TV interruption or require a backend/framework rewrite. The first bounded viewing-quality implementation now passes 38 final-APK native executions across 1080p/720p, including the formerly failing compact layout. Role-specific artwork, library detail, pause controls, optional chapters and typed method reporting are built; remaining comparison gaps are not declared delivered. See [handoff](HANDOFF.md) and `artifacts/tv-quality/`.

**Approved palette:** vivid cinema yellow (`#F5C518`) on neutral charcoal (`#161616`), with light primary actions and focus, neutral transfer meters and separate readiness/attention/error roles. Follow [UI tokens](UI_SPEC.md#2-design-tokens) and [branding boundaries](BRANDING.md); browser studies are proposals, not native runtime evidence.

**2026-11-14 identity update:** Starfish is the product and source/module/app identity, not just a display label. [Branding boundaries](BRANDING.md) describe the new application IDs, separate-install behavior and retained evidence identifiers. The dated Mac results below precede the namespace rename and do not validate a new Starfish framework/app link.

**2026-11-13 native build update:** ARM64 simulator and unsigned iPhoneOS frameworks/full Swift app now compile/link on macOS 15.7.2 / Xcode 16.4. Fresh 92 JVM common, 94 native iOS Kotlin and six Swift SQLite/Keychain tests pass. Apple storage witnesses and missing-scheme address validation were corrected from actual failures. Older missing-SDK/native-build statements below are historical; the Linux full-app driver remains unexecuted. AVPlayer/live-service/sidecar/UI breadth, device signing and physical performance remain separate gates. The user has canceled further screenshot work; see [handoff](HANDOFF.md).

The user has also expanded active delivery to **Android TV, Android phone and iOS/iPadOS**, sharing actual KMP state/recovery, with macOS supplied later. `apps/android/` now builds; `apps/ios/` now contains native SwiftUI/platform-adapter sources, a deterministic Xcode project and source-only Apple storage tests. Apple KLIB compilation and production Swift HLS-transform tests run on Linux; they do not establish a linked or runnable iOS app. [KMP delivery](KMP_DELIVERY.md) and [Apple build instructions](../apps/ios/README.md) supersede the older phone/iOS deferral below. Framework/app linking still needs legitimate SDK input. Kotlin 2.2.20 selection and the isolated patched bootstrap installation are now verified; current Objective-C header export also succeeds without producing a framework binary. Released xcross discovery was confirmed not to recognize this SwiftUI host; `apps/ios/build.py` now supplies an explicit full-source Linux host stage with shared Xcode settings. Its 11 host driver tests pass, but actual SDK-dependent imports/compilation/linking remain unexecuted. Native Apple API/visual acceptance remains unverified. Confirmed local protected-connection recovery now lives in the shared model and passes native Android window/persistence fixtures (TV at both sizes and phone); SwiftUI consumes the same commands as source. This is not hardware-key repair or crash-durable removal intent.

The latest secure-session checkpoint closes an actual shared-policy gap: Android now uses common `SessionCodec` before key generation/write and strict UTF-8/common decoding on restore. One exported 65,536-byte budget is consumed by Android and Apple source. Two new common tests and seven actual Keystore/AES-GCM tests per TV/phone AVD pass in a separate self-instrumenting UID, never the saved viewer namespace. Full validation passes **159 JVM/Robolectric tests**, metadata/three KLIBs, debug/test APKs, lint and unsigned releases; player/recovery 27 plus crypto 14 give **41 AVD case executions** (`artifacts/multiplatform/secure-session/`). This is not live sign-in, process-death/hardware-key faults or Apple runtime. The refreshed genuine 4,155-line header confirms the exported budget; Swift syntax/host tests still are not Swift/KMP type-checking or linking.

A subsequent verification-only slice connects the production store to common `LibraryModel` across **actual isolated-process death**: four new reader acceptance cases restore a committed encrypted session or confirm fully verified local sign-out remains absent on the TV/phone AVDs. Four held checkpoints are intentionally killed and are not JUnit passes; two cleanup cases and a real skipped negative control are excluded. Five host parser tests protect the driver's evidence interpretation. The prior 159 JVM/27 player-recovery checkpoint remains matching unchanged production APKs, not rerun; 14 crypto cases rerun plus four readers yield 45 combined accepted AVD cases (`artifacts/multiplatform/session-process/`). This is not power-loss/pending-removal crash durability, live sign-in, hardware faults or Apple runtime.

Latest native compatible-retry checkpoint fixes a real shared Android crash: fast playback replacement constructed a second default-ID MediaSession before old Compose-effect disposal. Shared `AndroidPlaybackSession` now registers on activation/release lifecycle; a failing-before/passing-after JVM regression and the real phone error → compatible action verify it. TV delegates retry directly to common KMP policy. Fresh serialized validation passes **160 JVM/Robolectric / 46 accepted AVD cases**, all Android debug/test/release/lint tasks and three Apple KLIBs (`artifacts/multiplatform/phone-compatible/`). Retained source/latest time, report order and actual picture are verified with mocked negotiation and synthetic MP4, **not live transcoding/timestamp-offset or Apple acceptance**. The Apple SDK/type/link gate is unchanged.

Previous phone episode checkpoint extends real phone Media3 fixtures to six: actual EOS → common completion and bounded next lookup → manual/opt-in next, plus background and persistent explicit cancellation. Two initial failures exposed series-only player headings; all three native sources now consume common `MediaItem.playbackTitle`, covered by two new common tests and a genuine refreshed **4,156-line header** (not Swift typing). Full validation passes **162 JVM/Robolectric / 49 matching AVD cases**, debug/test/release/lint and three KLIBs (`artifacts/multiplatform/phone-episodes/`). All native cases ran serially; a capture-only refinement then reran the six phone cases, preserving the other 43 against unchanged product APK hashes. Final window/picture captures were opened; service metadata/reports/settings remain fixtures. Missing/cross-season/fault corpora, near-credits prompts, live acknowledgement and Apple native build/runtime remain separate.

Previous TV/common-player checkpoint adds two actual PlayerScreen/common-model/D-pad cases per TV size: never-started source refusal → compatible retry with retained resume/source, and actual EOS → cross-season confirmation even with common autoplay enabled. Native text-layout checks exposed playing/Finished identity truncation at 720p; two-line headings and compact vertical spacing fix it. Validation is **162 JVM/Robolectric / 53 accepted AVD cases** (`artifacts/multiplatform/tv-common-player/`), with an explicitly preserved initial old-fixture pause-sampling failure and resumed TV/native stages. The exact paused comparison now follows an acknowledged 7-second seek, not a moving pre-ack clock; no tolerance or production media policy was weakened. Recovery's three cases remain matched to the same product APKs; the other 50 pass on resume. All debug/test/release/lint and three KLIB gates pass. Common/Apple source/header inputs are unchanged and verified; iOS still has no actual full-source Swift/KMP type-check or linked framework/app.

Current shared episode recovery/lifetime checkpoint: five new common model tests cover missing/gap/unavailable candidates, failed successor lookup/retry, failed next-video negotiation/manual retry, cancellation with an attempted late reply and stale EOS. The last exposed structural equality completing an equal replacement from a disposed callback; one common reference-identity guard fixes it, without platform/domain duplication. Full validation is **167 JVM/Robolectric / 53 serially rerun AVD cases**, all Android debug/test/lint/unsigned releases and three Apple main KLIBs (`artifacts/multiplatform/episode-recovery/`). Common **test** KLIBs now also compile for all three Apple targets, not execute/link. Fresh core header export has identical 4,156-line declarations/no binary. Swift sources/25 Foundation/11 host checks remain matching retained evidence, not a native Apple build. Native captures were opened; no UI changed; report/download/preview refreshed. New domain tests do not establish broad native missing/gap/fault/live/runtime acceptance. The R1–R6 audit still fails the full iOS Swift/KMP type/link requirement; legitimate SDK/Darwin resources remain needed.

The user's [client-only architecture decision](CLIENT_ARCHITECTURE.md) supersedes the separate Starfish service and server-route proposals below. The Pi's existing Jellyfin/Seerr/arr services are the backend. Implement direct integrations in Kotlin and bounded client SQLite state. All edits, builds, tests and artifact generation happen on the development machine, not the Pi. Server-specific phases and routes below are historical planning, not authorization to add a Starfish backend.

Current slice: direct viewer-scoped Seerr integration replaced `StarfishService`; bounded SQLite caching, encrypted downstream connections and direct movie transfer/import tracking are implemented. A real authorized movie request reached import, Jellyfin readiness and emulator playback. Completed Seerr status 5 is recognized without implying playback readiness or submitting duplicates. Jellyfin-delivered external text subtitles now reach Media3; SRT, Off/re-enable and seek were checked in the AVD with DirectPlay video. Missing-track/provider acquisition and broader subtitle compatibility remain separate gates. See [implementation status](IMPLEMENTATION_STATUS.md) for verified tests and the remaining search/recovery, series, subtitle and physical-device gates. The [state-machine audit](STATE_MACHINES.md) maps current ownership/transitions; the [failure matrix](FAILURE_VALIDATION.md) records offline, timeout, cancellation, subtitle faults and controlled process-death checks without claiming crash-safe unsent progress or full destination restoration.

## 1. Current repository map

| Path | Responsibility | Agent instruction |
|---|---|---|
| `AGENTS.md` | Repository-wide entry instructions | Read first; keep concise and link canonical specs |
| `index.html` | Preview document shell, root app/dialog/toast | Preserve semantic landmarks and viewport setup |
| `src/app.js` | Rendering, navigation, dialog/player/journey handlers | Current monolith; split by screens/components when justified without changing behavior accidentally |
| `src/model.js` | Sample catalog, persistence, request transitions, observation normalization | Keep pure domain behavior testable; never connect fixture transitions directly to real commands |
| `src/style.css` | Current responsive styles and redesign overrides | Refactor into consistent tokens/components deliberately; do not keep stacking contradictory overrides |
| `public/*.jpg` | Locally cached sample photography | Preserve fallback/crops; consult asset references |
| `public/*.svg` | Original placeholder artwork | Development assets; not official movie posters |
| `scripts/build.mjs` | Generates self-contained `preview.html` | Update when source/assets/module layout changes; verify offline completeness |
| `preview.html` | Generated standalone mock | Never hand-edit; regenerate from source |
| `scripts/serve.mjs` | LAN/local preview and allowlisted review artifacts | Keep private source, secrets and upstream trees unserved |
| `scripts/feedback.mjs` | Build/test/capture report and file watcher | Serializes runs, preserves previous screenshots; does not judge aesthetics |
| `tests/model.test.mjs` | Domain/request tests | Add behavior cases for state changes |
| `tests/browser.mjs` | Chromium interactions, viewport/image checks, screenshots | Extend for changed flows; record actual render target |
| `tests/server.test.mjs` | HTTP source/artwork parity and private-route checks | Requires a running server; use `PREVIEW_ORIGIN` |
| `artifacts/` | Generated screenshots, reports, local logs/PIDs | Ignored outputs; no production credentials; not source of product truth |
| `scripts/fetch-upstream.py` | Research source downloads | Records exact revisions; does not install/run server code |
| `upstream/` | Jellyfin/Seerr/arr/qBittorrent/Bazarr research checkouts | Ignored; inspect APIs, do not implement Starfish by editing these |
| `docs/upstream-lock.json` | Downloaded revisions/results | Use to distinguish researched head from deployed versions |
| `docs/API_AUDIT.md` | API evidence and unresolved integration gaps | Recheck against actual installed versions before live integration |
| `docs/REQUEST_TRACKING.md` | Source-backed request tracking rationale | Canonical UI/state details are in the newer specs |
| `docs/ASSETS.md` | Sample image sources | Keep attribution/provenance accurate |
| `docs/README.md` | Specification index | Update when adding canonical documents |

### Current function-to-feature map

| Feature | Current implementation entry points |
|---|---|
| Home/rows/cards | `home`, `section`, `card` in `src/app.js` |
| Discover/My List | `browse`, `results`, search input handler |
| App shell/navigation | `render`, `navigate`, global key/click handlers |
| Title detail | `showDetail`, `openDialog`, dialog close handler |
| Requests | `activity`, `requestAction` |
| Journey and evidence | `journey`, scenario/recovery/pause handlers |
| Simulated player | `player`, `playToggle`, `updateTime`, `nextEpisode` |
| Preferences/local persistence | `settings`, `persist`, `loadState` |
| Request domain | `requestTitle`, `setRequestStage`, `advanceRequest`, `deriveAcquisition`, `isReady` in `src/model.js` |

These names are implementation references, not required architecture for native apps. Document route IDs and stable domain contracts survive refactoring.

## 2. Proposed production architecture

- Android TV ships first with Compose for TV and Media3. Kotlin Multiplatform shares domain models, repositories, networking, acquisition normalization and platform-neutral tests. See [TV-first decision](TV_FIRST.md).
- A native Android mobile companion should simplify TV setup after the TV playback-quality slice. Full phone viewing and iOS follow. They consume the KMP shared module. Mobile UI sharing with Compose Multiplatform is evaluated later; iOS playback remains a platform adapter.
- Player candidates: Android Media3 and iOS AVPlayer. Prove required codec/container/subtitle coverage first; use an alternate player engine only after an explicit capability comparison.
- No separate Starfish backend. Kotlin clients integrate directly with the existing Pi service APIs. Client-local SQLite holds bounded metadata/cache and suitable personal state, with migration and eviction policies; secure storage holds credentials.
- Existing services remain authoritative in their areas. Native clients stream through negotiated Jellyfin URLs using user-scoped access. No service secrets are embedded in the APK. User-configured service auth belongs in encrypted, profile-scoped platform storage, not the SQLite metadata cache.
- Metadata/artwork caching, notifications and optional remote access may involve external providers/platform infrastructure. “Backend on Pi” does not mean internet catalog/push services are magically offline.

Android TV and shared KMP modules exist, alongside a superseded experimental service. Read [implementation status](IMPLEMENTATION_STATUS.md) for verified boundaries. The service paths in this earlier layout are historical, not the target architecture:

```text
apps/tv/                  Implemented alpha: Compose for TV and Media3
shared/                   Implemented KMP Android/JVM domain/data code
apps/android/             Later Android phone UI
apps/ios/                 iOS/iPadOS UI and playback
services/starfish/          Implemented initial Pi API, auth and observation service
services/starfish/adapters/ jellyfin, seerr, radarr, sonarr, prowlarr, qbittorrent, bazarr
contracts/                Versioned schemas and compatibility fixtures
```

Do not create empty scaffolds solely to make this tree look complete. Pick toolchain versions from current official documentation when implementing, and record the choices. The current mock remains independently runnable during native work.

## 3. Ordered delivery phases

### Phase 0 — Specification and baseline

1. Maintain this canonical specification set and the `AGENTS.md` read path.
2. Inventory implemented versus planned behavior; retain sample/live labels.
3. Keep preview running and establish screenshots for phone, desktop and TV.
4. Record source revisions and known validation limitations.

Exit: a new agent can find the relevant screen, component, flow, code and acceptance criteria without asking the user to repeat intent. Current documentation task completes this phase; it does not mark later phases complete.

### Phase 1 — TV-first interaction and KMP foundation

1. Build the KMP core and a runnable native TV shell using the reviewed mock as a reference. Keep the browser preview usable; finishing all phone/browser states must not block native TV delivery.
2. Complete browse/detail/My List/Requests paths from F02–F07, including proper return context and browser navigation semantics where used.
3. Add explicit season/episode selection and per-episode mock progress; remove the series-level progress shortcut.
4. Cover loading, empty, partial, stale/offline and access-denied screens using deterministic fixtures.
5. Expand request outcomes to approval denial, cancellation, not-yet-released, storage blocked and partial seasons.
6. Make TV focus stable across rows, dialogs, disclosures, track pickers and Back; enlarge undersized touch targets and diagnostic text.
7. Add missing rendered states to browser checks. Inspect screenshots and fix layout/accessibility issues.
8. Keep Reset demo and scenario controls visibly isolated to fixture mode.

Exit: every implemented screen has its relevant failure/empty path, every visible action behaves consistently, and visual review passes the matrix below. The current preview is a substantial starting point, not completion of all eight steps.

### Phase 2 — Inventory the real Pi and compatibility

1. Read actual service versions, configured endpoints, users, request policy and current health without modifying them.
2. Record Pi model/RAM, NVMe free space, library/download mounts and path mappings.
3. Inventory target Android/iOS/TV devices, network access and representative media codecs/containers/tracks.
4. Compare installed service schemas to researched source. Pin compatible client contracts.
5. Establish how credentials are supplied to the Starfish service without exposing their values in logs/chat or clients.
6. Verify service-to-service and client-to-Jellyfin reachability independently, including intended remote/VPN access if in scope.
7. Record unresolved compatibility gaps and the direct-play test corpus.

Exit: a read-only compatibility/connection record with verified versions and unknowns; no unrequested server upgrades or media moves.

### Phase 3 — Backend foundation and read-only library

1. Create the Pi service, configuration validation, health checks and secret boundaries.
2. Add SQLite migrations/backups and data ownership rules for users, preferences, bookmarks and provider mappings.
3. Implement session authentication/revocation and map Jellyfin users to Seerr permissions. Test two users with different permissions.
4. Generate/implement version-compatible Jellyfin read adapters for library, images, details, resume and next-up.
5. Create normalized title/episode contracts with provider IDs, authorization, availability and freshness.
6. Implement bounded caching, timeout/backoff and partial-service errors.
7. Replace one mock path at a time behind an explicit data-source boundary. Never silently fall back to fictional titles after a real API failure.

Exit: authorized real library browsing and resume metadata work with isolated user permissions. Real acquisition/playback may remain disabled until their gates pass.

### Phase 4 — Native playback proof

1. Build the Android TV client and KMP shared module first, sufficient for authentication, title choice and real Media3 playback. Mobile implementations are deferred until the TV release gate.
2. Implement Jellyfin playback negotiation using genuine device capabilities and selected tracks.
3. Implement session start/progress/stop, seeking, pause, background/foreground and resource cleanup.
4. Test representative H.264/H.265, MP4/MKV, supported audio formats, HDR/SDR and SRT/ASS/PGS cases from the real library.
5. Record direct play versus remux versus transcode for every device/case. Measure startup, seek recovery, network/CPU impact and concurrent playback where needed.
6. Test remote media keys, track switching and audio focus/OS interruptions.
7. Choose the final engine/fallback/acquisition profile strategy based on observed results, not framework preference.

Exit: a documented device/media matrix demonstrating reliable representative playback. Unsupported cases have an explicit user path. No claim that the Pi supports arbitrary transcoding.

### Phase 5 — One real movie request to playback

1. Implement authorized idempotent Seerr request submission and duplicate reconciliation.
2. Store request/media/user identity and correlate Radarr history/queue/download IDs.
3. Read Prowlarr/source status and actual search evidence; distinguish no releases, rejection and source errors.
4. Observe correlated qBittorrent transfer state; normalize bytes, rate and optional ETA across installed API versions.
5. Observe Radarr import/validation and Jellyfin scan availability; gate Play on the latter.
6. Persist meaningful events and reconciliation checkpoints so service restarts do not lose history or create duplicate work.
7. Implement permitted retry/pause/resume/import actions with command acknowledgment and post-command observation.
8. Test success, approval, no results, all rejected, outage, pause/stall, storage failure, failed import, scan delay and stale data.

Exit: an authorized test movie can be requested and played entirely through Starfish with evidence for each handoff. Only use the user's explicitly authorized test content; this document is not a blanket request to download arbitrary titles.

### Phase 6 — Series, subtitles and continuity

1. Add Sonarr series/season/episode identity and mixed-availability aggregation.
2. Preserve distinct episode progress, request scope, next-up and autoplay behavior.
3. Consume Jellyfin-delivered subtitle tracks alongside video. Add missing-language/provider handling through verified, viewer-authorized Jellyfin capabilities, without requiring another subtitle service or duplicating existing automation.
4. Test missing tracks, fallback audio, subtitle provider errors and position preservation during changes.
5. Use Jellyfin for acknowledged playback progress and library favorites across devices. App-only preferences/bookmarks need explicit device-transfer or a verified existing service capability; do not add a Starfish backend or pretend SQLite synchronizes itself.
6. Verify cross-device handoff and conflict handling, including interrupted/offline sessions.

Exit: season requests, partial availability, next episode and subtitle flows work on actual clients without false readiness or wrong-episode progress.

### Phase 7 — Owner tools, pairing and notifications

1. Implement owner connection/setup screens with per-service checks and clear consequences.
2. Implement short-lived TV pairing and revocation; never expose admin keys on screen.
3. Add scoped diagnostic and repair paths, retaining evidence and authorization.
4. Add deduplicated in-app events and configured platform push delivery; handle denied permissions and stale deep links.
5. Complete foreground/background and reconnect reconciliation.

Exit: daily viewing and supported recovery remain inside Starfish; unavailable or unsupported administrative repairs are explained accurately rather than hidden behind dead links.

### Phase 8 — Reliability, accessibility and distribution

1. Complete screen reader, font scaling, contrast, touch-target and remote-focus audits on native devices.
2. Verify real 720p/1080p TV layouts and safe areas; validate phone/tablet orientation and app lifecycle.
3. Test backend restart, downstream downtime, full disk, duplicate events, expired sessions, revoked permissions and backup restoration.
4. Establish measured performance budgets from target hardware and fail regressions against them. Do not publish invented benchmark numbers.
5. Produce the installable signed Android TV build first. The user has expanded the current work to Android phone and iOS as well; see [three-client KMP delivery](KMP_DELIVERY.md). macOS/Xcode is the supported Apple workflow, not a universal compilation prerequisite: all three Apple KLIB targets now compile on Linux. Kotlin 2.2.20 / AGP 8.10.1 alignment is now tested and adopted through one version pin, with debug and unsigned release assemblies and native fixture reruns. Community framework/app cross-building still needs legitimate SDK input and actual linking verification; isolated bootstrap installation and a genuine current header-only export now pass, without proving Swift imports or linking; signing, distribution and actual iOS runtime evidence remain distinct gates.
6. Document installation/update/recovery, supported versions and known limitations.
7. Re-run critical end-to-end journeys against the release build and actual Pi.

Exit: installable tested clients with documented compatibility, recovery and migration behavior. A mock screenshot, browser APK wrapper or successful compile alone does not satisfy this gate.

## 4. Superseded Starfish backend contract outline — historical only

| Contract | Required meaning |
|---|---|
| `POST /v1/sessions`, `DELETE /v1/sessions/current` | User login and revocation; scoped client session |
| `GET /v1/home`, `GET /v1/search` | Authorized deduplicated cards with source freshness/partial failure |
| `GET /v1/titles/{key}` | Stable media identity, episodes, availability and allowed actions |
| `PUT/DELETE /v1/me/watchlist/{key}` | Idempotent per-user bookmark |
| `POST /v1/requests` | Explicit scope, policy validation and idempotency key |
| `GET /v1/requests`, `GET /v1/requests/{id}` | Authorized normalized status, evidence and history |
| `POST /v1/requests/{id}/actions` | Enumerated allowed command with acknowledgment; not arbitrary upstream proxy |
| `GET /v1/events` | Resumable updates with cursor and full-resync path |
| `POST /v1/playback` | Device/track-aware negotiation and scoped descriptor |
| `POST /v1/subtitle-jobs` | Authorized language request for a mapped media item |

Finalize schemas, error codes, pagination, cancellation, versioning and command idempotency before implementing these routes. They are not present in the preview server. Do not give the user a link to them as if they work today.

## 5. Render, test and feedback workflow

### Routine commands

```sh
npm test                         # pure request/domain cases
npm run build                    # rebuild standalone preview
npm run test:browser              # Chromium interaction + screenshots
npm run feedback                 # syntax, state, build, browser checks + report
npm run feedback:watch           # repeat on source/artwork/test/script changes
HOST=0.0.0.0 npm start            # LAN preview on port 4173
PREVIEW_ORIGIN=http://127.0.0.1:4173 npm run feedback
```

With `PREVIEW_ORIGIN`, the feedback pipeline additionally checks the running server's source/artwork bytes, content types and private-route exclusions. Use `CHROMIUM=/path/to/chromium` if needed. `PREVIEW_URL` requests a browser render of that URL instead of the standalone build; never claim that path passed unless it actually did.

Earlier host runs stalled Chromium HTTP preview navigation. The reference feedback loop still renders `preview.html` and separately verifies HTTP source/artwork/APK parity and private-path exclusions; its report labels that target. The 2026-11-10 native review gallery was additionally exercised through actual HTTP Playwright navigation at desktop/phone/TV sizes. That gallery result does not turn the standalone reference-app test into a live-URL SPA test. Keep those evidence surfaces distinct; do not relabel HTTP smoke checks as full browser coverage.

The watcher writes:

- `artifacts/feedback.json`: run time, commands, outcomes and render target.
- `artifacts/review.html`: check output and screenshot gallery; served via `/review`.
- `artifacts/*.png`: current captures.
- `artifacts/previous/*.png`: preceding captures, not automatically approved visual baselines.

Local background process IDs/logs may be under `artifacts/`. Inspect before starting another server/watcher. Stop/restart only the task's own matching process; do not kill unrelated Node/Chromium processes or change other Pi services.

### Manual visual review loop for the agent

1. Run the checks and note which target was rendered.
2. Open screenshots with an image-viewing tool; generating files is not enough.
3. Inspect actual rendered layout, readability, hierarchy, artwork crops, state/action consistency and focus.
4. Exercise keyboard/remote and touch-sized interactions; screenshot inspection alone cannot verify behavior.
5. Fix issues and rerun the affected tests/captures. Confirm the latest report is a new successful run, not a stale screenshot from before failure.
6. Inspect changed screenshots again. Update the review notes/known gaps honestly.
7. Only then report the UI work ready for user review. The user should not need to discover routine implementation mistakes.

### Screen and state acceptance matrix

| Area | Required review cases | Current automated coverage |
|---|---|---|
| Home | Desktop/phone/TV, empty rows, long title, artwork fallback, focus | Main sample Home screenshots; five-width overflow checks |
| Discover | Results, no results, filters, source failure, slow/stale query, return context | Sample search/result filtering and page overflow; remaining cases need expansion |
| My List | Empty/populated, add/remove, persistence, return focus, user isolation | Sample state tests; full native/user coverage planned |
| Detail | Available/missing/requested/partial series, long metadata, episode picker, Back | Sample request/detail paths; native/partial states planned |
| Requests | Active, empty, attention, ready, filter counts | Sample cards and desktop/mobile captures |
| Journey | No-results, rejection, outage, paused/stalled, import failure, stale, ready, retry | Eight scenario checks plus no-results/mobile failure captures |
| Player | Resume, seek, pause, tracks, next-up, error, interruptions, codec cases | Native Media3 fixture/AVD coverage and historical direct-server playback exist; current remote-control evidence and outstanding gates are in the [feature ledger](FEATURE_LEDGER.md). Browser simulation is separate. |
| Settings/setup | Preference persistence, access restriction, pairing/expiry | Sample settings layout; identity/setup/pairing planned |
| Accessibility | Screen reader labels, large text, contrast, focus order, hit areas | Some semantic/focus support; full audit still required |
| Network | Root/assets available, source parity, private paths rejected, offline/reconnect | HTTP checks pass; live-URL Chromium navigation remains unresolved |

## 6. Definition of done for an individual task

A task is complete when its specified behavior is implemented within the declared scope, affected user paths and failure states are handled, appropriate checks pass, rendered changes are inspected, generated artifacts are current, and material gaps are documented. It is not complete merely because the code runs, a screenshot exists or the model is running out of time.

When scope is documentation only, finish the documents, check references and internal consistency, and report that the instructions are ready. Do not expand that task into unrequested server deployments or acquisition commands.
