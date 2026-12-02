# Sony cold-start, search and Odyssey acceptance — 2026-11-16

User explicitly authorized a clean install, physical-TV operation, Odyssey playback, restarting from the beginning, recording issues and fixing them. This is an execution log, not release certification. Evidence directory: `artifacts/sony-starfish/fresh-install-20261116-182440/`. Credentials are in the user-requested ignored, untracked, mode-600 `.env`; never include their values in evidence.

## Issues and disposition

| ID | Observation | Fix / current evidence |
|---|---|---|
| S-01 | Initial agent input appended username to the server field; sign-in had not actually submitted. | Automation issue: focus alone did not establish the IME input connection. Explicitly activate each field, wait, then inject text. Corrected sign-in reached actual Home. No claim that the initial attempt succeeded. |
| S-02 | User questioned missing persistent login after reinstall. | Clean uninstall intentionally deleted app data. In-place update plus force-stop/cold relaunch retained real signed-in Home: `corrected-cold-relaunch.png`. Persistent login works for this check; logout remains under Settings. |
| S-03 | First Odyssey playback negotiation failed HTTP 400. | New UHD condition used unsupported wire enum `GreaterThan`. Replaced with supported `GreaterThanEqual` and width 1921; added boundary and server-enum tests. Physical negotiation subsequently succeeded. Previous emulator software-only profiles did not exercise this UHD branch. |
| S-04 | Search displayed a text-only Odyssey pill. | Reused the authenticated poster/title/year card, navigation focus tracking and row state from browsing. Both connected and Jellyfin-only local search use it. Physical `search-artwork-focused.png` shows actual poster and focus. Clarified empty catalog copy when local matches exist. |
| S-05 | Unsupported DTS audio triggered full 4K HEVC → H.264 video conversion and repeated buffering. | Normal HLS profile previously advertised only H.264. Added HEVC when actual decoder capability exists; explicit compatible retry stays H.264/AAC. Before: server video conversion at 7.8 fps. After: `IsVideoDirect=true`, HEVC 3840×2160 retained, audio AAC conversion only. `video-copy-server.json`. Server remux throughput is not displayed-video frame rate. |
| S-06 | Raw HTTP exception body/URL/validation internals filled the title screen. | Handle HTTP response exceptions before their IllegalStateException superclass; display bounded HTTP status/retry copy. Regression checks no private response marker/path reaches UI. Built and unit-tested. |
| S-07 | Subtitles jumped toward screen centre whenever full transport appeared. | Removing chrome-height-driven caption repositioning. Keep normal native bottom placement and temporarily hide caption view behind transport controls; do not disable track or discard cues. Back hides controls and restores paused captions. Native regression/physical review pending. |

## Emulator-first continuation (Sony paused at user's latest request)

The user now requires real Pi API integration and request/download/progress testing **on the Android TV emulator first, without touching Sony**. See `docs/RAMAYANA_TV_FLOW.md` and its per-screen emulator captures. Sony physical work is paused; emulator-only results below do not certify Sony visual/playback or actual two-track readiness.

| ID | Observation | Fix / status |
|---|---|---|
| S-08 | Title detail and profile reads sometimes failed with Seerr HTTP/1 EOF; direct sequential live instrumentation succeeded. | Real emulator reproduced it. Bounded Android-client retry on GET IOException only (2 tries, short delay); POST retries remain forbidden. `ServiceReadRetryTest` verifies dropped GET and exactly one failed POST. Read after cold launch still needed manual Check again once; not resolved universally. |
| S-09 | User Sony photo `IMG_7545.heic` showed long-title detail pushing primary/retry actions below visible TV area. | Bounded/moved artwork after title/actions; emulator 1080p screenshot `ramayana-acceptance/emulator-04-detail-after-retry.png` shows full title and actions. Sony has not received this newer build. |
| S-10 | Raw exception URL leaked in audio-profile load error; nested LazyRow D-pad skipped profile choices. | Safe generic error text + blocks submitting after picker failure; explicit first-option focus path verified via emulator D-pad to selected Hindi + English profile. Do not display raw exception messages. |

## Physical evidence so far

- Fresh candidate `41970f4d…` installed after removing Starfish; Finesse already absent. Installed base APK was pulled and byte-compared. No old protected credentials migrated. Later fixes use in-place updates.
- Cold relaunch after update reached signed-in Home. First cold screenshot captured Android's screensaver, not an app failure; woke the display and repeated before accepting evidence.
- Search → real library Odyssey detail → Resume works after S-03. Library metadata reports 2026/172 minutes; content identity beyond server metadata is not independently certified.
- Source reported by Jellyfin: HEVC Main 10, level 150, 3840×2160, ~23.976 fps, HDR10, DTS-HD MA and alternate EAC3 audio.
- After S-05, server confirms video copied, audio converted. Actual client snapshot: MediaTek `OMX.MTK.VIDEO.DECODER.HEVC`, Android AAC decoder, 3560 ms prepare-to-first-frame, 2295 rendered / 0 dropped / 0 skipped buffers, 0 rebuffers, 0 audio underruns. `sony-measurements-initial.txt/png`.
- This initial sample is not a 10–15 minute steady-state result, not a proof of physical HDR output, audible audio or A/V sync, and not a blanket claim that arbitrary 4K works.

## Historical checklist (partly completed; current Sony work paused)

Subsequent physical pause/seek/resume, exit cleanup, sustained preliminary sample and logout/relogin were recorded in `docs/HANDOFF.md`; some unchecked boxes below are historical, not proof these checks were never attempted. A separate subtitle cue-loss-after-seek remains open. Resume physical acceptance only after the user's emulator-first instruction is satisfied or superseded.


- [ ] Final subtitle/transport native regression and physical visual review.
- [ ] Pause, +10/-10 seek, resume and measured frame/rebuffer outcomes on final build.
- [ ] Subtitle/audio picker state and return focus.
- [ ] Back to title/search with poster/query/focus retained.
- [ ] Stop/session/transcode cleanup observation.
- [ ] Sustained playback sample on final build, with explicit duration and counters.
- [ ] Logout → cold launch signed out → sign-in again (requested logout discussion; do not confuse app close with logout).
- [ ] Final build hash, source/tests and handoff reconciliation.
