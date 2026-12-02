# Ramayana: TV-only request-flow acceptance

User instruction (revised): **first** search/request/track/download through the Android TV emulator against the actual Pi APIs **without touching the Sony**; then return to physical acceptance. Track every screen. A backend-only request is not acceptance. Target is the animated **Ramayana: The Legend of Prince Rama (1993)** with **both Hindi and English audio**. No new Starfish backend. Never report completion from request approval, transfer 100% or a filename alone.

## Identity and authorized preparation

- Verified identity: IMDb `tt0259534`, TMDB `84092`. Installed catalog/Skyhook shows 1997 (later Hindi release); official film site and IMDb distinguish the 1993 premiere. Do not accidentally select the 2026 film, 2010 Epic, or similarly named titles.
- Existing wrong file: Jellyfin `407620e7d76e16ec4afc71826f1ae579`, under the single `Ramayana - The Legend of Prince Rama (1993)` library directory. Only one unlabelled AAC audio track; no Radarr record.
- User explicitly authorized removal. Revalidated exact item/provider/path and no active playback. Jellyfin DELETE returned 204; filesystem confirmed the exact file absent. Evidence: `artifacts/sony-starfish/ramayana-acceptance/{inventory,removed-file-preflight,remove-result}.json`.
- Seerr automatically changed media record 39 to unavailable/deleted status 7 with null Jellyfin ID and no requests. A guarded attempt to reset old availability stopped on that changed state; **no Seerr media deletion was performed**.
- Added Radarr custom format 4, **Audio: Hindi AND English**: two required Language specifications, IDs 26 and 1. Added opt-in profile 8, **Hindi + English (both required)**, based on existing HD 720p/1080p quality definitions with minimum score 100 and that format worth 100. Original profiles and negative-format scores were checked unchanged. No global default changed; no Prowlarr change or download started during preparation. Evidence: `policy-result.json`, `profiles-before.json`.
- Release language parsing is a selection filter, not proof of real streams. Imported audio tracks still require verification.

## Product gap being closed

TV catalog requests previously could not choose a per-request acquisition profile. Added Seerr-authorized profile loading and selection in TV title details. Default requests remain unchanged. Advanced selection requires matching Jellyfin/Seerr identity and ADMIN/REQUEST_ADVANCED permission, and the selected server/profile is revalidated before exactly one request POST. Removed profiles or lost permission must block selected-profile submission, not silently fall back. No API key is passed to this UI; Seerr owns approval and the eventual Radarr request.

## Screen-by-screen execution log

Update each row with evidence and actual outcome; pending rows are not passes.

| Screen / action | Expected evidence | Current result |
|---|---|---|
| Home / cold launch | Saved sign-in and real library; removed wrong movie absent | **Emulator pass:** temporary real session saved encrypted; `emulator-01-home-live.png`. Sony not retested. |
| Discover / type target | Artwork-led catalog result, stable query, distinguish movie identity/year | **Emulator observed:** four Ramayana results; selected target, not 2026 remake. Intermittent read EOF and IME initial `q` need retry/correction. `emulator-03-search-correct.png`. |
| Catalog details | Correct title/provider metadata, missing-library state, Request movie | **Emulator pass after retry:** 1997 provider year, title identity TMDB 84092, Request visible. Moved action above artwork to fix user-photographed Sony clipping. `emulator-04-detail-after-retry.png`. |
| Audio / quality profile loading | Loading/permission/error states; server-provided options | **Emulator observed:** first read EOF; second attempt loaded profiles. Raw IOException URL leaked in error; code fixed but new build has not been re-rendered. `emulator-05-profiles-retry.png`. |
| Profile selection | Visible Hindi + English (both required); default not silently used | **Emulator pass:** D-pad first-row focus repaired; traversed to profile 8, selected; `emulator-06-dual-audio-focus.png`, `emulator-07-dual-audio-selected.png`. |
| Request submission | Exactly one UI action, Seerr approval/receipt, matching request identity/profile | **Emulator submitted once:** selected profile 8 on target, Seerr approved/saved; `emulator-08-request-focused.png`, `emulator-09-request-outcome.png`. Radarr movie 34 / TMDB 84092 / profile 8 / monitored true / no file corroborates. |
| Requests / journey | Request stays visible; observations tagged by source and freshness | **Emulator observed:** request in Requests, Radarr connected via in-app encrypted setup, manager confirmed monitoring. `emulator-14-requests-tracked.png`, `emulator-15-journey-radarr.png`. Top summary incorrectly said detailed tracking unavailable despite Radarr connection; code wording corrected, not re-rendered. |
| Search/acquisition failure or retry | Real indexer/search evidence, actionable failure, no invented progress | **Backend diagnostic, not app acceptance:** Radarr MoviesSearch completed, 85 candidate releases, zero approved, all score 0 against required min 100. Only two matched target identity (YTS 720/1080; both rejected for missing required dual-language score). 81 other results were different/unknown films. Two additional exact-title dual-audio searches in configured Prowlarr returned zero. The app now offers on-demand **Inspect release matches**: read-only Radarr results show 2 mapped to this movie, 0 approved, without claiming indexers are complete or inventing progress. `emulator-22-release-assessment-settled.png`. |
| Downloading | Real qBittorrent bytes/rate/ETA via authorized owner connections | **Blocked: no eligible release grabbed; Radarr queue empty.** No real transfer to display. Do not invent bytes/ETA. |
| Transfer complete / import | Not called ready until import and viewer-visible source verified | Not reached. |
| Ready title / playback | Correct imported content, actual Hindi and English streams | Not reached; no replacement file. |
| Audio picker / language switch | Both selectable audio tracks, playback position/state retained | Not reached. |
| Back / cold relaunch | Request journey persists; no duplicate request | **Emulator observed:** in-place APK update + force-stop/relaunch retained sign-in and original request; no second POST. First journey read after cold launch showed Status unavailable; Check again recovered Seerr+Radarr status, no torrent. `emulator-16-cold-requests.png`, `emulator-17-cold-journey.png`, `emulator-18-cold-journey-retry.png`. |

## Remaining boundaries

The actual in-app request was submitted on the emulator; no torrent was grabbed or downloaded because no indexed release met the dual-audio policy. Read-only inspection of the Pi found one separate manual LAMA MP4 with only one unlabelled AAC stereo audio track, not the requested two tracks. No file was imported/restored or its audio relabelled. Official publisher information confirms the theatrical remaster had English/Hindi dubs but no verified available dual-audio digital release was established. A real bilingual source is required; do not weaken the saved profile to fabricate completion. Do not lower the dual-language requirement to obtain a passing result. Missing suitable releases must remain a truthful blocked request state. Do not expose secrets in screenshots, logs, tracked files or command arguments. Credentials live only in user-requested ignored mode-600 `.env` and the apps' encrypted stores.

## 2026-12-02: app-driven completion on the emulator

| Step | Screen / action | Outcome | Evidence |
| --- | --- | --- | --- |
| 1 | Journey → Find other releases | Prowlarr returned 11 matching torrents; language words shown as unverified | `emulator-30`, `emulator-31` |
| 2 | Choose OrangeFlash 720p → Download this release | Confirm step required; qBittorrent added hash `76f1299e…`, category `radarr`, tag `starfish-radarr-34` | `emulator-32`, `emulator-33` |
| 3 | Download progress → complete | Journey tracked the tagged transfer to 100% | `emulator-33` |
| 4 | Import check (first build) | Correctly refused: Radarr download-ID preview cannot map a single-file torrent | `emulator-34` |
| 5 | Import check (folder preview) | Radarr: Hindi + English from file media info, score 100 ≥ 100; app issued ManualImport; Radarr imported (hardlink) | `emulator-35` |
| 6 | Jellyfin availability | Item `4bd22492…` with audio hin/eng/hin; journey Ready to watch | `emulator-36` |
| 7 | Play now | Playback started (server transcode on emulator) | `emulator-37` |
| 8 | Audio menu → Hindi | All three source tracks listed; switch renegotiated (`-map 0:2` → `-map 0:1`), position kept | `emulator-38`–`emulator-40` |

Not yet: Sony install and audible check, persistent language preference.
