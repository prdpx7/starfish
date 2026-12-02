# Starfish product principles

**Product name: Starfish.** The user chose Tolkien’s golden flower and the warm, personal, nostalgic feeling of *Cinema Paradiso*. Following the full identity rename, the user approved vivid IMDb-inspired cinema yellow on neutral charcoal, with light primary actions and separate semantic status colors. This palette decision does not change the service architecture or feature scope. See [branding and installation boundaries](BRANDING.md) and [visual tokens](UI_SPEC.md#2-design-tokens).

Current architecture decision (2026-11-10): use existing servers directly, not a Starfish backend proxy. Build/test on the TV emulator first. Plan a native mobile companion with secure scanned setup; per-device SQLite remains local, with existing services authoritative for shared state. See [connection architecture](CLIENT_ARCHITECTURE.md) and [feature ledger](FEATURE_LEDGER.md).

Status: canonical product intent. Read with [UI specification](UI_SPEC.md), [flows and states](FLOWS_AND_STATES.md) and [build plan](BUILD_PLAN.md). Documented 2026-11-01.

## 1. What we are building

Starfish is the one app a household opens to find something, get it into their own library, and watch it. It runs on Android phones, iPhone/iPad and Android TV. The backend is the user's existing Pi, existing media services and internal NVMe. The app connects those capabilities into one understandable experience.

The user's stated references are Netflix's familiar viewing experience and the care, restraint and coherence associated with excellent Apple product design. Translate those references into concrete decisions: fewer decisions per screen, artwork that carries the browsing experience, clear visual hierarchy, dependable interactions and precise handling of failures. Do not treat references as a request to reproduce a logo or imitate a person's writing style.

**Delivery order: Android TV first, using Kotlin Multiplatform for shared logic.** Build TV playback quality first; a mobile companion should then remove remote typing from setup. Full phone viewing and iOS remain subsequent work. The TV app must work with a remote throughout; the shared-code strategy must not dilute that requirement.

**Architecture decision:** Starfish is the client, not another backend. Integrate the existing Pi services directly from Kotlin and use bounded client-local SQLite state. All development/builds stay on the current development machine. See [client-only architecture](CLIENT_ARCHITECTURE.md), which supersedes the earlier separate-service plan.

The promise is: **Choose a story. We handle the journey. You stay in Starfish.**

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

A single household does not justify using an administrator identity for every action. Existing service authorization remains authoritative; client controls and caches must preserve those boundaries.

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
- Jellyfin delivers both video and subtitles to Starfish. Use its negotiated media source and authenticated subtitle endpoints. Existing automation may obtain subtitle files, but Starfish does not require a separate subtitle service or access the Pi filesystem. Missing-track acquisition is distinct from delivery and must use verified, viewer-authorized capabilities.
- The Starfish client owns the unified experience, correlation, normalized presentation, local bookmarks/preferences and understandable updates. Local SQLite is not a replacement backend, and optional cross-device features must use verified existing capabilities.

Starfish must not independently create the same media request in Seerr, Radarr and qBittorrent. Submitting once and observing the resulting workflow avoids duplicate downloads and inconsistent permissions.

## 6. Scope and implementation truth

**Present now:** browser reference plus an Android TV alpha, shared KMP code and a superseded experimental Node service. The TV app now accesses Jellyfin and Seerr directly and uses bounded client-local SQLite metadata caching; the experimental service is not required. Optional encrypted Radarr/Prowlarr/qBittorrent connections and direct movie transfer/import tracking are implemented. Full per-query diagnostics, in-app recovery, Sonarr tracking and subtitle acquisition remain outstanding. See [implementation status](IMPLEMENTATION_STATUS.md) for built features, build instructions and unverified/device-dependent behavior. Some native paths use real service contracts, but successful fixture tests do not prove end-to-end compatibility with every installed service.

The browser's titles, recommendations, diagnostic scenarios and hero ranking remain fixtures. They must never silently replace real failures in the native app. Production still needs physical-device validation, complete acquisition/subtitle/recovery coverage, pairing, notifications and distribution work.

## 7. Definition of a successful experience

A viewer can search for a title, understand whether it can play now, request missing media, leave and return without losing context, understand a delay, recover where authorized, and play the imported item without opening a service dashboard. Series work at episode level. Preferred subtitles are handled explicitly. Failures do not erase progress or fabricate success.

Acceptance is based on observed behavior on real target devices and services. Visual references and mock tests are necessary early steps; they do not substitute for native playback, authorization or integration testing.
