# Finesse product principles

Status: canonical product intent. Read with [UI specification](UI_SPEC.md), [flows and states](FLOWS_AND_STATES.md) and [build plan](BUILD_PLAN.md). Documented 2026-11-01.

## 1. What we are building

Finesse is the one app a household opens to find something, get it into their own library, and watch it. It runs on Android phones, iPhone/iPad and Android TV. The backend is the user's existing Pi, existing media services and internal NVMe. The app connects those capabilities into one understandable experience.

The user's stated references are Netflix's familiar viewing experience and the care, restraint and coherence associated with excellent Apple product design. Translate those references into concrete decisions: fewer decisions per screen, artwork that carries the browsing experience, clear visual hierarchy, dependable interactions and precise handling of failures. Do not treat references as a request to reproduce a logo or imitate a person's writing style.

**Delivery order: Android TV first, using Kotlin Multiplatform for shared logic.** Phone and iOS follow after a usable TV release. The TV app must work with a remote throughout; the shared-code strategy must not dilute that requirement.

The promise is: **Choose a story. We handle the journey. You stay in Finesse.**

This promise includes discovery, library browsing, requests, meaningful progress, playback, subtitles, resume, next episode and ordinary recovery. The product must make failures understandable without making every viewer understand the server stack.

## 2. Principles with observable consequences

| Principle | What the implementation must do | What fails the principle |
|---|---|---|
| Start with the story | Artwork, title and Play/Resume dominate viewing screens | Ports, service names, torrent hashes or CPU charts dominate Home |
| One obvious next step | Each state has one primary action and a few quiet secondary actions | Five equally prominent buttons or a primary button that cannot work |
| Familiar browsing | Stable navigation, cinematic hero, horizontal rows, title details, My List | A new interaction pattern for each screen |
| Honest availability | Differentiate library content, requestable titles, acquisition progress and unknown status | Showing Play because bytes reached 100% |
| Calm failure handling | Explain what happened, preserved work and the next useful action | “Error occurred,” infinite spinner, or misleading reassurance |
| Explain on demand | Plain summary first; service timeline, evidence and history one level deeper | Raw logs as the main screen or hiding all diagnostic information |
| Keep the user's place | Preserve row position, focus, query, selected season and playback progress | Returning from a detail page resets the whole browse experience |
| Be consistent across devices | Same terminology, identity and state meaning; platform-appropriate controls | A phone layout stretched onto a TV |
| Respect the Pi | Prefer direct playback, bounded caching/polling and observed capability | Promising arbitrary 4K transcoding or constant aggressive rescanning |
| Make every state deliberate | Design loading, empty, partial, offline, error and retry states | Only building the successful screenshot |

## 3. People and permissions

**Viewer:** discovers and plays permitted content, saves to My List, submits requests allowed by policy, tracks their requests, selects tracks and adjusts personal preferences.

**Owner:** has the same viewing experience plus in-app setup, connection checks, approval management and diagnostic/recovery capabilities. Owner tools are a secondary area under Settings. They are not permanent clutter on Home.

**Restricted profile (planned):** respects the user's existing Jellyfin/media restrictions and request permissions. No restricted title may leak through search results, artwork, notifications or request histories. Profile identity must map to real authorization, not just a different avatar.

A single household does not justify using an administrator identity for every action. Permission enforcement belongs on the backend as well as in the UI.

## 4. Terminology

| Use in normal UI | Meaning |
|---|---|
| Home | Personal viewing entry point |
| Discover | Library plus requestable catalog search/browsing |
| My List | Personal bookmarks; saving does not acquire content |
| Requests | Titles coming into the Pi library, with statuses and recovery |
| View journey | Open request status, service checkpoints, evidence and history |
| Play / Resume | Start confirmed playable content / continue actual progress |
| Request movie / Request season… | Ask the existing acquisition stack to obtain selected media |
| Library | Imported items discoverable through Jellyfin |
| Download | Transfer onto the Pi in the acquisition flow |
| Saved offline | Future device-local media, if separately implemented; not a synonym for Pi download |

Use correct service names in setup and diagnostics: Jellyfin, Jellyseerr/Seerr, Prowlarr, Radarr, Sonarr, qBittorrent and Bazarr. Legacy installations may retain Jellyseerr; do not relabel the user's installed version as Seerr without detection.

## 5. Service ownership

- Jellyfin is authoritative for user access, library items, negotiated playback, available tracks and playback progress.
- Jellyseerr/Seerr owns request policy, approval and request submission.
- Radarr handles movie acquisition/import; Sonarr handles series/episode acquisition/import.
- Prowlarr supplies configured indexer access. The library manager evaluates release acceptability.
- qBittorrent transfers the selected download onto the Pi.
- Bazarr handles subtitle acquisition where configured. Jellyfin must then expose a usable subtitle track to playback.
- Finesse owns the unified experience, correlation, normalized status, cross-catalog bookmarks, preferences and delivery of understandable updates.

Finesse must not independently create the same media request in Seerr, Radarr and qBittorrent. Submitting once and observing the resulting workflow avoids duplicate downloads and inconsistent permissions.

## 6. Scope and implementation truth

**Present now:** browser-based phone/desktop/TV preview, sample catalog, photographic art, navigation, title details, local My List/preferences, simulated player, sample request journeys and a render/check loop.

**Not present yet:** installed Android/iOS/TV binaries, a production Finesse backend, real service polling, real request commands, real video playback, real account/profile enforcement, cross-device sync, notifications or native media capability validation.

All current service evidence is fixture data. All proposed API routes and app routes are plans unless explicitly marked implemented. Initial recommendation rows are editorial fixtures, not a personalized algorithm. The “Top 10” style badge in the current hero is a mock-only decoration; production must only show a ranking backed by a defined dataset or replace it with truthful editorial wording.

The current preview is a design iteration, not the full acceptance standard. Examples of known gaps: navigation preservation is incomplete, episode resume is keyed too coarsely, TV pairing is absent, some controls need larger touch targets, and loading/offline states are not all implemented. The build plan records these rather than treating the existing code as finished behavior.

## 7. Definition of a successful experience

A viewer can search for a title, understand whether it can play now, request missing media, leave and return without losing context, understand a delay, recover where authorized, and play the imported item without opening a service dashboard. Series work at episode level. Preferred subtitles are handled explicitly. Failures do not erase progress or fabricate success.

Acceptance is based on observed behavior on real target devices and services. Visual references and mock tests are necessary early steps; they do not substitute for native playback, authorization or integration testing.
