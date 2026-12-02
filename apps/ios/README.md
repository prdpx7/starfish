# Starfish for iPhone and iPad (alpha)

A native SwiftUI and AVFoundation client that uses the shared Kotlin core as the static `StarfishCore` framework.

**Status:** it builds and links for the iOS simulator and unsigned iPhoneOS (Xcode 16.4). Keychain and SQLite storage tests pass. Playback on a real device, external subtitles and full accessibility review are not done yet.

## Build (macOS)

Use JDK 21 and Xcode 16.4. The Xcode build phase builds `StarfishCore` through Gradle (`:shared:embedAndSignAppleFrameworkForXcode`).

```sh
xcodebuild -project apps/ios/Starfish.xcodeproj -scheme Starfish \
  -configuration Debug -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- DEVELOPMENT_TEAM= build
```

To run the storage tests, use `-destination 'platform=iOS Simulator,id=<UDID>'` and `test` instead of `build`. Ad-hoc signing (`CODE_SIGN_IDENTITY=-`) is needed for Keychain access in the simulator.

After adding or removing Swift files, regenerate and check the project:

```sh
python3 apps/ios/project.py
python3 apps/ios/project.py --check
```

## Checks that run on Linux

```sh
swift test --package-path apps/ios                                # HLS playlist and relay request parsers
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s apps/ios/BuildTests -v
```

## Notes

- `Configuration/Config.xcconfig` is the single source for app identity, version and minimum OS (iOS 16).
- Jellyfin tokens stay in headers. AVPlayer can't send custom headers for HLS segments, so `AuthenticatedMedia` runs a per-player relay on `127.0.0.1`, protected by a random capability. It checks every upstream URL through the shared `MediaAccess` rules.
- Server addresses must include `http://` or `https://` and the port.
