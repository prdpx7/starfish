# Finesse: instructions for every agent

These instructions apply throughout this repository, regardless of agent/model. The current user's instructions take precedence. Use the same product intent, visual standards and validation process for every model; do not substitute a simpler design because of model choice.

Read [the session handoff](docs/HANDOFF.md) first when resuming work; it records current runtime/build details and unfinished integration boundaries. The latest user decision is [optional proxy plus direct configuration](docs/CLIENT_ARCHITECTURE.md): a Go backend supplies one private connection URL for simple setup; advanced users can configure individual services. Jellyfin and Seerr are the first proxy integrations. Preserve Kotlin clients and local SQLite state.

## Read before changing the product

1. [Product principles](docs/PRODUCT_GUIDE.md): what we are building and why.
2. [UI specification](docs/UI_SPEC.md): visual tokens, every component and screen.
3. [Navigation and state specification](docs/FLOWS_AND_STATES.md): paths, actions, acquisition states and recovery.
4. [Build plan](docs/BUILD_PLAN.md): current implementation, ordered work and acceptance gates.
5. For integration tasks, read [API audit](docs/API_AUDIT.md) and [request tracking evidence](docs/REQUEST_TRACKING.md).

The first four documents are the canonical product specification. The API audit supplies evidence, not visual design instructions. Existing code and screenshots are implementation references; neither overrides an explicit requirement in the specification. If the implementation differs, record the gap and follow the specification for the work at hand. Do not silently claim planned features already exist.

## Delivery and engineering decisions

- Ship Android TV first. Use Kotlin Multiplatform for shared domain/data and direct existing-service API integration, Compose for TV for the interface, Media3 for playback and client-local SQLite for suitable persistent state. Phone and iOS follow. The user now authorizes the optional Go proxy in `services/proxy/`. All editing/builds/tests and Pi cross-compilation happen on this development machine; deployment targets must be explicit. Read [TV-first architecture](docs/TV_FIRST.md).
- Keep functions readable and purposeful. Prefer explicit data flow and measured optimizations. Avoid speculative layers, pass-through wrappers, unused code and comments that repeat the code. Document non-obvious invariants and tradeoffs.
- Treat latency, frame pacing, allocations, network/disk work and decoder behavior as first-class requirements. Follow [performance policy](docs/PERFORMANCE.md). Never call an app optimal without device measurements.
- Use commit author and committer `prdpx7 <10064324+prdpx7@users.noreply.github.com>`. Verify the repository identity before committing; do not set either identity to Codex.
- Gitleaks belongs in the local pre-commit hook only. Do not add a Gitleaks GitHub Action or CI scan step. Before each commit, run the installed Gitleaks hook. Configure `git config core.hooksPath .githooks` after cloning. Missing scanner or findings block the commit; do not bypass the hook. Use `gh` for GitHub operations and `git` for Git operations. Do not commit tokens, credentials, signing material, local configuration or diagnostic logs.

## Product rules

- Finesse is one viewing app for Android phones, iOS/iPadOS and Android TV. Existing services and media remain on the user's Pi/internal NVMe.
- Use the familiarity of Netflix browsing: artwork-led home, continue watching, compact rows, a clear Play/Resume action, strong title details, and consistent Back behavior. Keep Finesse's identity.
- The user should not need Seerr, Radarr, Sonarr, Prowlarr, qBittorrent, Bazarr or Jellyfin admin interfaces to complete everyday viewing and recovery tasks.
- Show a simple request status first. Put service evidence and history in the expandable request journey. Do not convert Home into an infrastructure dashboard.
- A download at 100% is not ready to play. An empty queue does not mean no torrent was found. A request is not a successful download. Missing observations mean unknown, not failure.
- Keep sample/live state unambiguous. Never invent live progress, speed, ETA, popularity, quality, subtitle availability or diagnostic evidence.
- Jellyfin supplies viewer identity; use the same credentials for Seerr's supported Jellyfin sign-in. Additional services use their own configurable auth. Never embed keys in the APK or put credentials in plaintext SQLite; protect user-supplied service secrets in platform secure storage, scoped to the profile. Do not confuse owner-level service access with viewer permissions or bypass Seerr's request policy. Saving to My List does not request or download anything.
- Jellyfin delivers both video and subtitles. Consume its negotiated source/track metadata and subtitle endpoints with viewer authentication. Do not add a separate subtitle delivery service or read the Pi filesystem; missing-track acquisition is a separate capability, not a reason to duplicate existing automation.
- Develop and test on this PC and the existing Android TV AVD first. Do not make physical-TV access a prerequisite for continued implementation, UX review, fault testing or local performance work. Follow the [PC/AVD-first workflow](docs/TV_FIRST.md#pcavd-first-development-and-validation).
- Native playback and hardware-specific performance must be validated on actual target devices at a release checkpoint. Label emulator evidence honestly; it does not prove TV decoder, HDR, audible audio, A/V sync or performance. Do not assume the Pi can transcode arbitrary formats.

## How to perform a UI task

1. Identify its screen/component/flow IDs in the specification and read the relevant state rules.
2. Inspect the current implementation and tests. State internally what is present, simulated and missing.
3. Implement the smallest coherent user journey, including loading, empty, failure, retry, Back and focus behavior where relevant. Keep existing working paths intact.
4. Use the visual tokens and platform rules in `docs/UI_SPEC.md`; do not invent a new palette or navigation pattern for one screen.
5. Add meaningful tests for changed behavior; avoid tests that merely repeat markup or constant values.
6. Run the relevant checks and render the changed screens. For this prototype, use `npm run feedback` and the workflow in `docs/BUILD_PLAN.md`.
7. Open the resulting screenshots with an image-viewing tool. Inspect them at desktop, phone and TV sizes. Also interact with the flow. Fix clipping, awkward spacing, poor contrast, incorrect state labels, inaccessible controls and focus problems; then rerun affected checks.
8. Update affected specifications when an intentional product decision changes. Regenerate `preview.html` after source/UI changes; never hand-edit the generated preview.
9. Report what changed, what was tested, and remaining limitations. Do not make the user the first visual tester or ask them to identify routine mistakes.

An automated screenshot is not visual review. A passing test suite is not proof of good design. A browser TV mode is not an Android TV app. File watching runs checks and captures; it does not autonomously judge aesthetics or repair code.

## Implementation boundaries

The repository contains the browser reference (`src/`), an Android TV alpha (`apps/tv/`), KMP shared code (`shared/`) and a superseded experimental service (`services/finesse/`). Do not revive that historical service implicitly. The new optional Go proxy is in `services/proxy/`; direct API integrations remain available. Read [implementation status](docs/IMPLEMENTATION_STATUS.md) before assuming a feature is live or verified. Native builds do not establish actual TV playback or performance. `Activity` is the browser's internal page name; the user-facing label is **Requests**.

`upstream/` contains research checkouts. Do not edit them to implement Finesse or run/update the user's servers just because source is available. Research default branches are not production compatibility guarantees. Use `docs/upstream-lock.json` to identify inspected revisions.

Prefer normal autonomous implementation decisions within the user's requested scope. These documents do not add an approval gate for routine edits, testing or design fixes. Ask only for genuinely missing decisions that cannot be resolved from the specification or existing environment, and continue independent work where possible.
