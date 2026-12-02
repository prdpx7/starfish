# Android TV emulator screen review · 2026-11-16

This is an emulator review, not a physical-TV or release sign-off. No Sony operation or server configuration change was made. The live emulator app retained its encrypted Jellyfin/Seerr session and Radarr connection across in-place APK installs. The Ramayana request remained approved but without a confirmed transfer or playable file.

## Native render and remote coverage

| Emulator display | Live Pi-backed app | Local fixture coverage |
| --- | --- | --- |
| 1920×1080, 320 dpi | Home, Discover (popular, search, empty/error/retry), exact Ramayana catalog result and requested detail, My List empty, Requests, request journey and release inspection, Settings, library title detail, D-pad/Back/IME | Player transport, audio/subtitle menus, loading, seek/error states; connection and request-state unit renders |
| 1280×720, 320 dpi | Home, Discover catalog focus, My List, Requests, Ramayana journey and detail, Settings | Player transport and menus; sign-in, recovery, catalog, transfer/import and settings-state unit renders |
| 1024×768, 320 dpi (narrow 4:3) | Home, Requests, Settings; D-pad right across the horizontally scrollable navigation | Narrow navigation focus unit render |
| 2560×1440, 320 dpi | Home, library title detail, Discover, Requests | — |
| 3840×2160, 320 dpi and 640 dpi | Discover at both densities; 640 dpi keeps ten-foot-sized controls | — |

Captures: `artifacts/sony-starfish/ramayana-acceptance/screen-audit-1080p/`, `screen-audit-720p/`, `screen-audit-narrow/`, `screen-audit-1440p/`, `screen-audit-4k-discover.png`, `screen-audit-4k-scaled-discover.png`. Player and state fixtures: `artifacts/native/` and `artifacts/player-integration/`. Synthetic transfer percentages/audio tracks in fixtures are **not** live Ramayana evidence.

## Issues found and changes

- Catalog posters were tall enough to hide the distinguishing title/year during search, especially on 720p. Catalog results now use a focusable poster-and-label card, adapt the caption on short displays, and scroll the entire card into view on focus. The exact Ramayana result and its year are visible when focused at both 720p and 1080p.
- Empty-library search no longer inserts an unused heading and empty row above Seerr results. A genuinely empty catalog offers an explicit refresh rather than asserting that all sources have no matches when library search failed.
- The two-line Ramayana journey/detail heading had overlapping lines at 720p; large request and catalog headings now use explicit line heights.
- On a narrow display the Settings tab was cut off; the navigation row now scrolls horizontally to reveal the D-pad-focused destination. It was reached and opened on the 1024×768 emulator.
- Entering a search field by D-pad could automatically open the TV keyboard. The unexpected IME is hidden after focus settles; Center still opens it on demand, and Back then Down reaches the next control. Verified on the live emulator and in a keyboard-controller test.

## Checks and remaining boundaries

- Shared JVM tests, TV unit tests and TV lint passed. Native player fixtures passed **16/16 at 1080p and 16/16 at 720p**, with the local test server observing media and HLS requests. `npm run feedback` passed with the bundled Chromium; generated browser desktop/phone/TV captures were inspected, but browser TV mode is not Android TV.
- Authenticated live setup/sign-in, a fresh selectable profile, actual bilingual playback, a real qBittorrent transfer/import and physical decoder/audio/HDR validation were **not** available to re-run as part of this screen review. These paths have fixture/earlier evidence only; do not turn that into a live acceptance claim or repeat the Ramayana request. The existing intermittent Pi API cold-read/Seerr HTTP 500 issue still has a visible retry and is not resolved by these UI changes.
- A 3840×2160 emulator with a fixed 320 dpi exposes a very large logical canvas, so controls look small; at scaled 640 dpi the TV-sized layout is legible. This is a density-dependent layout boundary, not proof of 4K hardware quality. Target-device checks are still needed at the release checkpoint.
