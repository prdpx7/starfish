#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
if [ -n "${AAPT2_PATH:-}" ]; then
    set -- "-Pandroid.aapt2FromMavenOverride=$AAPT2_PATH"
fi
./gradlew :shared:jvmTest :apps:tv:assembleDebug :apps:tv:lintDebug "$@"
if [ "${NATIVE_SCREENSHOTS:-0}" = 1 ]; then
    ./gradlew :apps:tv:testDebugUnitTest "$@"
fi
mkdir -p artifacts/downloads
cp apps/tv/build/outputs/apk/debug/tv-debug.apk artifacts/downloads/starfish-tv-debug.apk
sha256sum artifacts/downloads/starfish-tv-debug.apk
if [ "${NATIVE_SCREENSHOTS:-0}" = 1 ]; then
    node scripts/native-report.mjs
fi
