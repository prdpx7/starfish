# Live Starfish TV test — started 2026-11-15, updated 2026-11-16

## Authorized clean Sony install; Odyssey verification awaiting sign-in — 2026-11-16

User explicitly authorized touching Sony, uninstalling old Finesse/Starfish, installing the new build and verifying Odyssey playback. Confirmed BRAVIA 4K VH22 at `192.168.1.30:5555`. Finesse was already absent; uninstalled `dev.starfish.tv` (including its saved sign-in and owner connections), then freshly installed candidate `41970f4dcd53a068d08a2bdec11afabe41f107228ad14c01f149e9f43aaaf477`. Pulled installed base APK and compared byte-for-byte; only `dev.starfish.tv` remains among Finesse/Starfish/Starfish identities, with no instrumentation installed. Launched app and inspected fresh setup screenshot. Evidence: `artifacts/sony-starfish/fresh-install-20261116-182440/`.

Prefilled verified numeric Jellyfin/Seerr LAN endpoints and previously known username; password entry is focused. The previously supplied password is not available in current context/environment, and no protected old app state was extracted or restored. **No sign-in attempt or Odyssey playback yet.** Await user sign-in on TV, then continue the explicitly authorized Odyssey playback/diagnostic verification; authorization is no longer blocked by the earlier leave-the-TV-alone instruction. Do not claim hardware/4K/actual output from installation. Published download still retains the older APK; installed Sony now has the candidate. No server configuration or service lifecycle changes.

## What held this up

The newly renamed `dev.starfish.tv` is a separate installation. It initially had no Jellyfin/Seerr login or owner tracking connections. The agent incorrectly spent time on hardware/fixture validation instead of stating that authentication was the blocker and proceeding with the requested real-service test. Those fixture results are not live end-to-end acceptance.

The user has now explicitly authorised physical-TV operation, Pi SSH inspection and real Jellyfin/Seerr/qBittorrent integration testing, and supplied a login. Credentials must not be written here, in source, screenshots or diagnostic reports. Use the existing services, without introducing or deploying a backend, restarting services or copying old protected app state.

## Actual environment and progress

- Sony BRAVIA 4K VH22, Android 12/API 31, connected directly over network ADB at `192.168.1.30:5555`.
- Initial tests used the palette-era Starfish debug APK and left Finesse untouched. Subsequently, at the user's explicit request, the circular-control TV quality APK (`65d7199f1abcdc07b0d190d2273cc72179add62dabd763d0945ce768353fca31`) was installed in place on Sony; signed-in Home was inspected. Legacy Finesse and the test package were uninstalled. Evidence: `artifacts/sony-starfish/controls-install-20261116-172751/`. The user's latest removal request supersedes the earlier preserve-old-app instruction; no old protected credentials were read or migrated.
- Pi SSH works as the existing development user. Jellyfin, Seerr, Radarr and Prowlarr containers are running; qBittorrent's user service is active. Container uptime alone is not integration proof.
- Confirmed setup defect: `jellyfin.local` and `seerr.local` API probes succeed on the PC, but the TV resolves both through an appended `.domain.name` search suffix to an external IP, not the Pi. Do not send credentials to these TV-resolved addresses. The physical app uses the verified numeric endpoints `http://192.168.1.20:8096` and `http://192.168.1.20:5055`. No credentials were sent to the misresolved hosts; no router/TV DNS settings were changed.
- Real sign-in/library succeeded. Physical playback of “Steal This Film” rendered actual video and server positions confirmed pause, +10-second seek, -10-second seek and resume. Server evidence was H.264/AAC transcoding, not direct play.
- The installed app's opted-in read-only Seerr diagnostic passed one test and Requests subsequently loaded without a speculative parser fix. Radarr/Prowlarr/qBittorrent connection validation and saving succeeded through Starfish Settings.
- Physical control is paused after unexpected navigation indicated another active remote/controller. Do not interrupt playback to continue this checklist. No new live-server operations were performed to update this document.

## Required live evidence

- [x] App signs into Jellyfin; its Seerr-connected session reads actual requests. Matching viewer identity was also checked separately through the supported Seerr authentication path.
- [x] Actual library/artwork/details display on Sony. Cross-device resume correctness remains a separate check.
- [x] Real movie starts; injected-key pause, forward/rewind, resume and return from playback are observed.
- [ ] Live subtitle/audio changes and human audio/HDR/A/V-sync acceptance. A subtitle menu reached during competing control is not a controlled pass.
- [x] Seerr request reads pass in the installed app; Requests UI recovered.
- [ ] Complete controlled discovery → request → journey UI flow in the current physical session.
- [x] Radarr, Prowlarr and qBittorrent connections were securely configured, validated and saved in Starfish.
- [ ] Current transfer/import/readiness backend correlation: the read-only attempt failed without producing a correlation result. No new acquisition lifecycle is established by this session.
- [ ] Formal per-connection persistence assertions after relaunch. Connection-screen relaunch captures exist, not a complete assertion report.
- [ ] Acknowledged Stop and server-session/transcode cleanup. After exit the observed session still had a paused NowPlaying item; neither successful cleanup nor a proven resource leak follows.
- [x] Temporary fixture test server/reverse resources were cleaned up.

## Evidence retained

- `artifacts/sony-starfish/20261115-141034/`: initial device/login and 13 physical fixture cases; fixtures are separate from real media acceptance.
- `artifacts/sony-starfish/20261116-120325/live-playback-server-evidence.json`: paused 274.571s → forward 284.573s → rewind 274.573s → resumed 276.573s; after exit 279.41s/paused. The accompanying video/detail/return captures were opened.
- Same directory: `live-seerr-diagnostic.log` (`OK (1 test)`), `requests-retry.png`, `radarr-saved.png`, `prowlarr-saved.png`, `qbit-saved-or-error.png`, `connections-after-cold-relaunch.png` and controller-interference captures. Despite the qBittorrent filename, the saved-state capture was reviewed and its successful validation recorded in the session.
- No successful `live-backend-correlation.json` exists. Mistaken navigation captures are not request-journey proof. Earlier historical acquired-documentary evidence elsewhere in the repository does not close this current physical-session checklist.

Do not mark a live check passed from a PC API probe, a mock, a fixture screenshot or a container being up. Label physical injected-key checks separately from human remote/audio/HDR/A/V-sync acceptance. Record concrete failures and missing observations, not a blanket success.
