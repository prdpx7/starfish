# Contributing to Starfish

Thanks for helping. This guide covers the project layout, how to build and test, and the few rules that keep the app consistent.

## Project layout

```
shared/          Kotlin Multiplatform core: Jellyfin, Seerr, Radarr, Prowlarr and qBittorrent clients,
                 LibraryModel (all app state), request tracking, playback reporting, session storage
apps/tv/         Android TV app: Compose for TV + Media3 (the main client)
apps/android/    Android phone app (early alpha)
apps/ios/        SwiftUI app using the shared core as the StarfishCore framework (early alpha)
scripts/         Emulator integration runs, TV benchmark, logo generator (scripts/brand)
tests/           Android instrumented-test fixtures and the local player fixture server
```

Starfish has no backend. Every client talks directly to the user's own services. Do not add a server, proxy or cloud dependency.

## Setup

- JDK 21 and the Android SDK (API 35). Put `sdk.dir=/path/to/Android/Sdk` in `local.properties`.
- Enable the pre-commit secret scan once after cloning. It needs [Gitleaks](https://github.com/gitleaks/gitleaks) installed:

  ```sh
  git config core.hooksPath .githooks
  ```

## Build and test

```sh
./gradlew :shared:jvmTest                 # shared logic (MockEngine API tests)
./gradlew :apps:tv:testDebugUnitTest      # TV screens, focus and Back behaviour (Robolectric)
./gradlew :apps:tv:lintDebug
./gradlew :apps:tv:assembleDebug          # apps/tv/build/outputs/apk/debug/tv-debug.apk
./gradlew :apps:android:testDebugUnitTest :apps:android:assembleDebug
```

CI runs the same checks on every push and pull request.

Try your change on the Android TV emulator (1080p, API 31 or newer) before opening a PR. Install with `adb -s <serial> install -r ...` so it only goes to the device you mean. The `scripts/*-integration.sh` runs use fixture data only. They expect AVDs named `finesse-tv` and `finesse-phone`.

### Release signing

Release builds read the signing key from the environment, so no key material is ever committed:

```sh
export STARFISH_KEYSTORE=/path/to/release.jks
export STARFISH_KEYSTORE_PASSWORD=... STARFISH_KEY_ALIAS=... STARFISH_KEY_PASSWORD=...
./gradlew :apps:tv:assembleRelease
```

Without these variables the release APK is signed with the local debug key.

## Design rules

The TV app follows an Apple TV–like design language. The building blocks are in `apps/tv/.../Design.kt` and the colours in `StarfishTheme.kt`. Reuse them; don't add a new palette or button style for one screen.

- **Focus is always visible.** A focused control turns white and scales up slightly. Every screen needs a sensible first focus, and Back always goes to the previous screen.
- **Never get in the way of the movie.** Player menus are small corner panels. They don't dim or pause the video, and a choice applies right away with no OK step.
- **Plain words.** Say "Downloading, 2h left" rather than "qBittorrent: stalledDL". Service details belong in the expandable request journey.
- **Be honest about state.** A download at 100% is not ready to watch. An empty queue does not mean nothing was found. A missing observation means "unknown", not "failed". Never invent progress, speed or ETA.
- **Viewer first.** Everyday watching and requesting must not need Seerr, Radarr or Jellyfin admin pages. Owner-only tools stay in Settings → Owner tools.

## Code

- Keep logic in `shared/` and screens in the app modules. State flows from `LibraryModel`. Screens render it and send actions back.
- Prefer small, readable functions. Skip layers that only pass calls through, and comments that repeat the code.
- Add tests for behaviour you change: API contracts in `shared/src/commonTest`, screen behaviour in `apps/tv/src/test`.
- Measure before calling something fast. Playback, HDR and audio must be checked on a real TV, not only on the emulator.

## Performance budgets

TVs have slow CPUs and GPUs, so the app does no work it doesn't need. CI enforces these:

- **Nothing composes at rest, and a focus move composes once.** `FrameBudgetTest` counts every composable run frame by frame. Animate in the draw layer (`graphicsLayer { }` lambdas, `rememberLift` and `Modifier.lifted` in `Design.kt`), never by reading an animated value during composition. Use `Modifier.pressable` for new focusable controls; TV Material's surfaces recompose on every frame of their focus animation.
- **The player draws nothing over the film while its controls are hidden.**
- **The armeabi-v7a release APK stays under 4.5 MB.**

After a big change to what runs at startup or during playback, re-record the baseline profile on the Android TV emulator with `scripts/baseline-profile/record.sh`. Media3, Ktor, OkHttp and kotlinx.serialization ship no profile of their own, so without it the TV interprets them while the JIT warms up.

## Security and privacy

- Never commit credentials, server addresses from your own network, keystores, logs or `.env` files. The Gitleaks hook blocks most mistakes; don't bypass it.
- User passwords and API keys are stored only in encrypted platform storage on the device. Never write them to plain SQLite, logs or crash messages.
- Jellyfin tokens go in headers, not URLs.

## Pull requests

Keep each PR focused on one change. Describe what changed, how you tested it (emulator, real TV, unit tests) and what you didn't test. Include before/after screenshots for UI changes.
