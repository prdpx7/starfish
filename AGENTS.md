# Starfish: instructions for coding agents

Read [CONTRIBUTING.md](CONTRIBUTING.md) first. Its layout, build, design and security rules apply to every change.

- Starfish is a client only. Talk directly to the user's Jellyfin, Seerr, Radarr, Prowlarr and qBittorrent. Do not add a Starfish server or proxy.
- Ship Android TV first: Kotlin Multiplatform core in `shared/`, Compose for TV and Media3 in `apps/tv/`.
- Reuse `Design.kt` components and `StarfishTheme.kt` colours. Player overlays must never cover, dim or pause the video.
- Test on the Android TV emulator. Install with `adb -s <serial>` so builds never land on a real TV by accident. Do not operate a physical TV or anyone's servers unless the task says so.
- Run `./gradlew :shared:jvmTest :apps:tv:testDebugUnitTest :apps:tv:lintDebug` before finishing. Render the screens you changed and look at them.
- Never commit secrets, private server addresses, logs or local notes. Run the Gitleaks pre-commit hook; never bypass it.
- Report what changed, what was tested and what was not. Label emulator results as emulator results.
