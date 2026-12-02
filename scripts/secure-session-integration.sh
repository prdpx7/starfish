#!/bin/bash
# Real AES/GCM/Keystore in a self-instrumenting library APK. Its UID/package
# cannot read a TV/phone viewer's preferences or keys. No live services or UI.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt2"
folder=artifacts/secure-session-integration
apk=shared/build/outputs/apk/androidTest/debug/shared-debug-androidTest.apk
for pair in "${TV_SERIAL:-emulator-5554}:finesse-tv" "${PHONE_SERIAL:-emulator-5556}:finesse-phone"; do
    test "$("$adb" -s "${pair%%:*}" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" = "${pair#*:}" || {
        echo 'Refusing secure-store fixtures on a different device.' >&2; exit 1;
    }
done
mkdir -p "$folder"
./gradlew :shared:assembleDebugAndroidTest --no-daemon > "$folder/build.log" 2>&1
"$aapt" dump badging "$apk" > "$folder/apk-badging.log"
"$aapt" dump xmltree --file AndroidManifest.xml "$apk" > "$folder/manifest.log"
python3 - "$folder" <<'PY'
from pathlib import Path
import re,sys
folder=Path(sys.argv[1])
badging=(folder/'apk-badging.log').read_text()
assert badging.startswith("package: name='dev.starfish.core.test'")
assert "targetSdkVersion:'35'" in badging
manifest=(folder/'manifest.log').read_text()
assert re.search(r'android:targetPackage[^\n]*="dev\.starfish\.core\.test"',manifest)
assert 'sharedUserId' not in manifest
print('Verified self-targeted test package, no shared UID; never targets a viewer APK.')
PY
sha256sum "$apk" > "$folder/test-apk.sha256"
for pair in "${TV_SERIAL:-emulator-5554}:tv" "${PHONE_SERIAL:-emulator-5556}:phone"; do
    serial="${pair%%:*}"
    label="${pair#*:}"
    mkdir -p "$folder/$label"
    "$adb" -s "$serial" shell pm list packages -U dev.starfish > "$folder/$label/packages-before.log"
    timeout 120 "$adb" -s "$serial" install -r "$apk" > "$folder/$label/install.log"
    "$adb" -s "$serial" shell pm list packages -U dev.starfish > "$folder/$label/packages-after.log"
    "$adb" -s "$serial" shell am instrument -w -r -e disableAnalytics true \
        -e class dev.starfish.platform.SessionStoreIntegrationTest \
        dev.starfish.core.test/androidx.test.runner.AndroidJUnitRunner | tee "$folder/$label/instrumentation.log"
    grep -q 'OK (7 tests)' "$folder/$label/instrumentation.log"
done
