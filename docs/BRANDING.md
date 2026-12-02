# Starfish identity and rename boundaries

The user chose **Starfish**, inspired by Tolkien’s golden flower and the warm, personal, nostalgic feeling of *Cinema Paradiso*. Use **Starfish** in prose and launcher labels, **starfish** for the existing lowercase wordmark, and **E** for the existing monogram. The full rename established the identity without changing architecture. A subsequent user-approved palette decision is described below.

## Approved cinema-yellow palette

After comparing red, muted gold, vermilion, saffron and IMDb/Letterboxd-inspired studies, the user chose **IMDb-inspired vivid yellow on neutral charcoal**. Use `#F5C518` for the Starfish wordmark and watch progress, `#161616` for the canvas, light Play buttons and off-white text. Do not add a beige/brown wash, recolor artwork or copy IMDb's boxed logo or Letterboxd's multicolor mark. [UI_SPEC.md](UI_SPEC.md#2-design-tokens) owns the complete role palette.

Transfer meters use neutral `#DDDDDD`; success/readiness stays green, attention stays amber and errors stay soft red, with explicit labels. Brand yellow is not a warning or a promise that a download is ready. Platform-native player controls retain their native presentation where no custom seek surface is owned by Starfish.

## Source and application identities

| Surface | Identity |
|---|---|
| Gradle root / iOS product and scheme | `Starfish` |
| Android TV | `dev.starfish.tv` |
| Android phone | `dev.starfish.mobile` |
| Shared Android library / isolated instrumentation | `dev.starfish.core` / `dev.starfish.core.test` |
| iOS bundle / native tests | `dev.starfish.ios` / `dev.starfish.ios.tests` |
| Kotlin packages | `dev.starfish.core`, `dev.starfish.platform`, platform UI packages |
| Static Apple framework / Swift import | `StarfishCore` |
| Xcode project / app and test source folders | `apps/ios/Starfish.xcodeproj`, `Starfish/`, `StarfishTests/` |
| Browser sample-state key | `starfish-demo` |
| Android Keystore alias / Apple Keychain service | `starfish.session` / `dev.starfish.ios` |
| Native debug download | `/downloads/starfish-tv-debug.apk` |

Client metadata sent to Jellyfin also identifies Starfish. Kotlin serialization fields, service authentication boundaries, viewer authorization, acquisition policy and direct-service architecture are unchanged. Historical experimental service sources are still historical; renaming their local paths does not revive or deploy them.

## Installation and persistence

Changing Android application IDs and the iOS bundle ID makes Starfish a **separate application identity**, not an in-place update of the previous app. Existing installations, credentials, databases and platform keys must not be deleted, reset or copied to the new identity. Starfish requires sign-in and starts its own device-local state; no cross-UID KeyStore or cross-bundle Keychain migration is claimed. Browser sample state likewise starts in its new namespace. Existing Jellyfin watch progress and favorites remain server-owned and are available after successful sign-in and fresh reads.

Any future migration needs an explicitly designed, authenticated transfer; renaming files or SQLite paths cannot transfer access to platform-protected secrets.

## Deliberately unchanged external and archival identifiers

- The GitHub repository URL and this checkout’s parent directory are not renamed by a source edit. Commands must use the actual existing remote, not an invented new URL.
- Existing AVD machine names remain in device-safety guards so scripts still identify the intended emulator without wiping or recreating it. They are development fixture identities, not application branding.
- The legacy proxy envelope’s authenticated-encryption additional data remains byte-for-byte compatible with its stored format. It is not a new product backend or a reason to change the running service.
- Ignored logs, APKs, framework/header archives, source manifests and measured baselines are not rewritten or relabeled. The dated session-handoff history retains its original names and paths. Older documentation using the current product spelling does not establish fresh acceptance of a renamed binary.

The pre-rename Mac build remains evidence of that source checkpoint. Renamed Swift/KMP modules, Xcode source membership and signing identities need their own build validation; Linux syntax/project checks are not a new native iOS build. Do not retry Mac access, run over the user’s interactive simulator or claim new Apple runtime acceptance as part of this source-only rename.
