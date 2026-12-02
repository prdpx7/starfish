# Starfish for iPhone / iPad — native alpha

**Full identity rename (2026-11-14):** the product, Swift sources/project/scheme, bundle ID and static framework are now `Starfish`, `dev.starfish.ios` and `StarfishCore`. Existing commands below use the new names. The dated Mac checkpoint is pre-rename evidence; a native build/test of these renamed modules has not been rerun. Fresh Linux checks compile all three Apple main/test KLIB targets, execute 25 Foundation-only tests and validate project membership/11 driver tests/Swift syntax—not Swift/KMP imports or app linking. The new bundle is a separate app and does not migrate prior protected state; see [identity boundaries](../../docs/BRANDING.md).

This is a native SwiftUI / AVFoundation client of `StarfishCore`, not an independent Swift service implementation or a web view.

**2026-11-13 verified checkpoint:** real static frameworks and all 13 Swift app files compile/link for ARM64 simulator and unsigned iPhoneOS on macOS 15.7.2 / Xcode 16.4. **92 common JVM tests, 94 native iOS Kotlin tests, six app-hosted Swift SQLite/Keychain tests and 11 Python driver tests pass.** The simulator app was launched. Local ad-hoc simulator signing needs no Apple account; physical-iPhone signing/installation has not occurred. This Mac currently has no development signing identity/provisioning profile and no connected iPhone was found. Native playback, external subtitles, full visual/accessibility/iPad acceptance and release readiness remain separate gates.

Evidence: `artifacts/apple-native/20261113-210037/` and [KMP delivery](../../docs/KMP_DELIVERY.md). The dated Mac checkpoint supersedes older missing-native-build statements in the historical Linux sections below; the Linux full-app driver remains unexecuted.

## Ownership and platform boundaries

- `AppStore` owns the common Kotlin `LibraryOwner` / Lifecycle `LibraryModel`, its state observation and the long-lived Darwin client. Kotlin owns authorization, library/search/favorites, acquisition/readiness, episode continuation, cancellation, recovery negotiation and report ordering.
- `Starfish/Views/` provides native touch presentation: direct connection, Home, Discover, My List, title/episodes, Requests/journey, service settings, local autoplay and storage controls. Secrets are transient form state; signing out is not a server-library reset.
- `AppleSessions` and `AppleSettings` use device-local, non-synchronizing Keychain items. Apple-only Kotlin bases bridge object results into the common throwing contracts because Swift cannot implement Objective-C throwing requirements returning nullable objects or primitive `Bool`. Secure-store errors are not treated as a missing connection or autoplay off. Common `SessionCodec` bounds encoded sessions; the pre-decode UTF-8 data-size check also consumes its exported `maxEncodedBytes`, not a separate Swift policy constant. Common `MetadataPolicy` owns profile identity and cache budgets.
- `AppleMetadata` uses protected, evictable SQLite metadata with lease invalidation, per-viewer/service scope, expiry, LRU and total/entry bounds. No SQLite file is synchronized to another device. Jellyfin remains the source of acknowledged progress and library favorites.
- `ApplePlayback` adapts actual AVPlayer facts to the common model and reporter: start, pause/seek/progress, completion, foreground/interruption handling, retry and next episode. These Apple API interactions are written but **not runtime-tested**.

### Header-authenticated media

Jellyfin tokens stay in headers. This source does not use unsupported `AVURLAssetHTTPHeaderFieldsKey`, credential query parameters, filesystem reads or an external subtitle service. AVFoundation's resource-loader custom schemes do not solve authenticated HLS segment loading (Apple developer discussions [113063](https://developer.apple.com/forums/thread/113063), [671139](https://developer.apple.com/forums/thread/671139), [83560](https://developer.apple.com/forums/thread/83560)).

`AuthenticatedMedia` therefore creates a **per-player loopback-only transport** on `127.0.0.1`, protected by an ephemeral random capability. It is not a deployed backend or a second authoritative service. It validates every upstream address through common `MediaAccess`, refuses redirects, disables shared HTTP credentials/cookies/cache, forwards ranges and rewrites HLS child/key/track URIs. Requests/playlist data and output have bounds. Progressive requests have a movie-length resource deadline rather than a two-minute segment deadline. Stop releases the listener, requests and session. Real AVPlayer range/chunk/HLS behavior, loopback isolation/cancellation and long-form resource use still require Apple runtime acceptance.

Its production Foundation-only `RelayRequest` parser now requires the exact `127.0.0.1:<listener port>` Host and capability route, canonical unpadded base64url/valid UTF-8, one complete header and at most one bounded, ordered byte range. It rejects bodies, pipelining, ambiguous duplicates and malformed/control-bearing headers, with 16 KiB header and 12 KiB target bounds. `AuthenticatedMedia` uses that parser and still calls **common `MediaAccess`** before creating an upstream request; decoding is not authorization. Sixteen real parser tests execute on Linux alongside the nine HLS tests. This does **not** execute `Network`, URLSession/AVPlayer interaction or the Swift/KMP bridge. Before-fix failures and current checks are in `artifacts/multiplatform/apple-media-protocol/`.

**External subtitle sidecars are not implemented in the Apple alpha.** The UI explicitly discloses that gap. Native embedded/HLS track handling is intended, not verified. Do not infer media-format compatibility or release readiness from the conservative Kotlin device profile.

## Reproducible project

`Starfish.xcodeproj` and its shared `Starfish` scheme are checked in. They include the app and an app-hosted `StarfishTests` storage target. To regenerate after adding/removing Swift files:

```sh
python3 apps/ios/project.py
python3 apps/ios/project.py --check
```

This checks source membership/generated references, not Swift types, bridge labels or Xcode configuration validity. `Configuration/Config.xcconfig` is the single app identity/version/minimum-OS/compiler-settings source for Xcode and the Linux driver; generated project references and the native test-host identity derive from it. The project has no embedded keys, developer account/team or signing material. Native dependency is the static `StarfishCore` framework; SQLite is the system library. The Xcode pre-build phase uses Kotlin's `:shared:embedAndSignAppleFrameworkForXcode` integration.

On the Xcode host, use JDK 21 and a build-local `DEVELOPER_DIR` pointing to Xcode 16.4; there is no need to upgrade macOS or change global `xcode-select`. Build the simulator with local ad-hoc signing so Keychain works:

```sh
xcodebuild -project apps/ios/Starfish.xcodeproj -scheme Starfish \
  -configuration Debug -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath "$PWD/artifacts/apple-xcode" \
  CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- DEVELOPMENT_TEAM= build
```

Select an isolated installed simulator (`xcrun simctl list devices available`) and run the same command with `-destination 'platform=iOS Simulator,id=<UDID>'` and `test` instead of `build`. All six storage tests pass: replacement/timestamps, viewer/lease isolation, eviction/expiry, isolated Keychain round-trip and malformed session/autoplay failures through the common protocols. `CODE_SIGNING_ALLOWED=NO` is sufficient to compile/link but fails simulator Keychain access (-34018); it is not a usable runtime configuration for these tests. Avoid running test suites over the user's interactive simulator session.

The checkpoint used exact cached Gradle 8.11.1 after the pinned wrapper download timed out. The local evidence records the framework command/environment and subsequent Xcode reuse with `OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED=YES`; only skip the Xcode Kotlin phase after freshly building the matching framework/SDK/configuration. Gradle/Kotlin pins and wrapper checksums are unchanged. Ordinary Xcode builds use the checked-in wrapper once its distribution is available.

Server addresses must include `http://` or `https://` and any required port. A missing scheme now fails locally before sending credentials or saving a connection, rather than appearing as an unreachable library. Device signing/distribution remains separate; free Personal-Team signing still requires an Apple Account, provisioning and a compatible connected iPhone.

For Linux final cross-linking, first supply a **local, legitimately obtained Xcode archive/SDK**. The repository now deliberately pins **Kotlin 2.2.20** for all Kotlin plugins/native compilers through `gradle.properties`; xcross reads that same property and supports verified downloads for it. AGP 8.10.1 supplies the compatible Android D8/R8 toolchain; isolated and production-path Android/KLIB validation passed. The isolated patched bootstrap is now installed through the unmodified, pinned xcross installer and recognized by its released CLI; Gradle's compiler is unchanged. This resolves selection and bootstrap installation, not SDK availability or proven cross-link compatibility. Set `KONAN_DATA_DIR="$PWD/artifacts/multiplatform/xcross-konan"` on xcross commands so its patched compiler/bootstrap never replaces Gradle's standard compiler cache. No Apple password or unofficial SDK mirror is required or appropriate. Existing successful Apple KLIB compilation is not a framework. `xcross compose build --framework` currently stops at SDK resolution. Its released Swift-host detector has now been tested and **does not discover this app**; do not treat bare `xcross compose build` as an app build recipe. A stock Apple simulator cannot run on Linux. Do not convert these limitations into a blanket claim that Apple source cannot compile here.

## Explicit Linux app build path — SDK-gated, not yet executed

The unmodified xcross **2.0.9** detector classifies this repository as `frameworkOnly`, discovers zero Swift sources and uses fallback identity `com.example.starfish`. It only searches `iosApp/`, and a temporary symlink to the **same real sources** still fails because its import whitelist excludes this app's `AVKit`, `Network`, `Security` and `SQLite3`. Do not strip native integrations, add a fake app, patch the research checkout or claim framework output is the app.

`build.py` instead compiles **all actual `Starfish/**/*.swift` sources**, not the Foundation-only SwiftPM subset. It uses the real local Apple SDK, Darwin Swift resources/Clang headers/compiler-rt and the linked static `StarfishCore`. Native Linux `swiftc`/`clang` and `ld64.lld` must be on PATH. Flags follow the pinned release's Swift runner while preserving this app's **16.0** minimum, Swift 5 mode/targeted concurrency, static Objective-C/C++ and SQLite linkage. No SDK is downloaded or fabricated, and no signing/deployment occurs.

**Future commands, not successful build evidence:** after installing a legitimate local archive through xcross and resolving its artifact bundle, first build the framework, then use explicit SDK/toolchain paths:

```sh
export KONAN_DATA_DIR="$PWD/artifacts/multiplatform/xcross-konan"
xcross compose build --framework
APPLE_DATA=/path/to/xcross-darwin.artifactbundle/Developer
python3 apps/ios/build.py \
  --framework build/xcross-ios/StarfishCore.framework \
  --sdk "$APPLE_DATA/Platforms/iPhoneOS.platform/Developer/SDKs/iPhoneOS.sdk" \
  --toolchain "$APPLE_DATA/Toolchains/XcodeDefault.xctoolchain" \
  --output "$PWD/artifacts/apple-linux"
```

An extracted legitimate `Xcode.app/Contents/Developer` can provide the same data paths. An SDK leaf alone is insufficient without Darwin Swift resource data; the script validates structure, **not provenance**, so legitimate acquisition remains the caller's responsibility. For a release build, use matching xcross `--configuration release` and driver `--release` in a fresh output directory.

`--typecheck-only` may use the real current header-only framework to check Swift imports/types once the SDK/resources exist, without waiting for a framework binary. It does not invoke the linker or emit an app. Default linking refuses header-only, missing or non-static core input. A successful future link must produce an arm64 iOS Mach-O executable with the configured deployment target before publishing the `.app`, resolved Info plist and privacy manifest. Existing output apps are never overwritten; choose a fresh output directory. Compiler logs/command/receipt stay outside the app. An unsigned bundle is not install/runtime or release acceptance. **Neither type checking nor linking has run yet.** SDK-layout, compiler/linker and native API compatibility remain unverified.

Host-only tests are separate from native storage or playback tests:

```sh
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s apps/ios/BuildTests -v
```

Eleven tests cover full-source command selection, debug/release/type-check separation, SDK/linker arguments, plist/config expansion, rejected unlinked/host inputs, failure preservation and Mach-O parser bounds/platform checks. Parser byte fixtures are not Apple executable evidence; no substitute SDK/modules are created. The real current header-only framework also fails the actual link preflight without creating output. Evidence: `artifacts/multiplatform/apple-host-build/`.

## Current generated core interface

A real **Kotlin 2.2.20** header now exports from the current iosArm64 KLIB using xcross's isolated patched compiler and `-Xomit-framework-binary`. The 4,156-line result is under `artifacts/multiplatform/bootstrap/header-only/StarfishCore.framework/Headers/StarfishCore.h`. The current header also confirms common `MediaItem.playbackTitle` as Swift `playbackTitle`, used by playing/completion headings to identify actual episodes rather than just their series. Its SHA-256 is `e74425896909828dc8a022a9d1c2b0c444ac510c7c6b96e320f9a0e78391da83`; Android native fixtures exercise common episode selection/completion, not this Swift binding. The directory intentionally has **no framework binary**. This is not the old K1 declaration preview, a Swift/Clang import, a linked framework or an app build. No SDK paths/headers were fabricated: the command preserves the compiler's unresolved dependency names, runs in airplane mode and does not enable its internal SDK server. See the delivery ledger for provenance, commands and limits.

The subsequent shared lifetime fix uses reference identity for completion, preventing an equal disposed playback descriptor from completing its replacement. Five new common model tests pass on JVM; common test sources also compile to KLIBs for **all three Apple targets** with standard Kotlin 2.2.20. That is compilation of portable test code, **not native Apple test execution** or Swift/KMP app typing/linking. The core was genuinely re-exported after its IR changed; the header remains the same 4,156 lines/hash and still has no binary. Current artifact audit: `artifacts/multiplatform/episode-recovery/`. No Swift source changed, so the existing Foundation/host/syntax/project evidence remains matching rather than being relabeled a fresh iOS build.

Historical current-header review corrected `AppleSessions` to implement the actual `SessionPersistence.clear_()` requirement and verified the shared `SessionCodec.maxEncodedBytes` scalar. The later Xcode checkpoint above now compiles the full actual bridge and executes protocol-typed storage tests; no Swift-local size or recovery policy is introduced.

## Checks that actually run on Linux

With a local Swift toolchain on `PATH`:

```sh
swift test --package-path apps/ios
find apps/ios/Starfish apps/ios/StarfishTests -name '*.swift' -print0 \
  | xargs -0 swiftc -frontend -parse
```

SwiftPM compiles and executes the **real production** `HLSPlaylist.swift` and `RelayRequest.swift` with Foundation; it does not provide fake SwiftUI/AVFoundation/Keychain or a pretend `StarfishCore` module. **25 XCTest cases** pass: nine cover playlist URL mapping/rejection, variants/segments/keys/tracks, base resolution, quoted metadata/Unicode, malformed/variable URIs and input/output bounds; sixteen cover relay request framing, exact authority/capability, canonical encoding/UTF-8, header/target boundary sizes and single bounded ranges. Authorization itself remains common Kotlin and is tested there. The second command is syntax-only and does not resolve imports or types. Neither command builds the app.

## Protected-connection recovery source

SwiftUI consumes the common KMP confirmation/removal commands and pending-removal state, rather than implementing a second storage-recovery policy. Unreadable storage is not a missing account: credential fields stay hidden until verified removal, Back/Keep cancels, and a failed removal retries deletion rather than restoring the previous viewer. This is local connection removal, not server-side credential revocation or a reset of identity/preferences. Shared tests and Android window/persistence fixtures cover the policy. The Swift alert/Keychain code now compiles, and six real Apple storage tests pass; native alert interaction and the full recovery journey remain unverified. In-model removal intent is not a crash-durable tombstone.

## Required acceptance before calling this delivered

1. Framework/full Swift/app linking now passes for ARM64 simulator and unsigned iPhoneOS; retain this gate on changes.
2. Six storage/Keychain/lease tests now pass, including malformed-data injection; add locked/unavailable-store and broader recovery/lifecycle acceptance.
3. Run direct service/credential-routing and real AVPlayer fixture tests: range/HLS, pause/seek/tracks, lifecycle, retry, completion and canceled autoplay.
4. Implement/authenticate external subtitles and review iPhone/iPad portrait/landscape, Dynamic Type, VoiceOver, safe areas and native control overlays with screenshots and interaction.
5. Audit HTTP/local-network/ATS and privacy declarations against the final binary; current user-configurable LAN HTTP policy is alpha-wide and not a release security claim. Add production icon, signing and distribution.
6. Keep QR pairing, crash-safe unsent progress and actual device media/performance gates distinct. No Pi or live viewer state is changed by this source work.
