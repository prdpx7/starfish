#!/bin/bash
# Isolated malformed-session recovery through real native UI/windows. No live service calls,
# viewer-session reads, Keystore changes, app-data resets or physical-device operations.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
tv="${TV_SERIAL:-emulator-5554}"
phone="${PHONE_SERIAL:-emulator-5556}"
for pair in "$tv:finesse-tv" "$phone:finesse-phone"; do
    if [ "$("$adb" -s "${pair%%:*}" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" != "${pair#*:}" ]; then
        echo 'Refusing recovery fixtures on a different device.' >&2; exit 1
    fi
done
folder=artifacts/connection-recovery
mkdir -p "$folder"
original_size="$("$adb" -s "$tv" shell wm size | tr -d '\r')"
restore_size() {
    if [[ "$original_size" == *'Override size:'* ]]; then
        "$adb" -s "$tv" shell wm size "${original_size##* }" >/dev/null
    else
        "$adb" -s "$tv" shell wm size reset >/dev/null
    fi
}
trap restore_size EXIT
./gradlew :apps:tv:assembleDebug :apps:tv:assembleDebugAndroidTest \
    :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest --no-daemon > "$folder/build.log" 2>&1
for pair in "$tv:tv" "$phone:android"; do
    "$adb" -s "${pair%%:*}" install -r "apps/${pair#*:}/build/outputs/apk/debug/${pair#*:}-debug.apk"
    "$adb" -s "${pair%%:*}" install -r "apps/${pair#*:}/build/outputs/apk/androidTest/debug/${pair#*:}-debug-androidTest.apk"
done
run_fixture() {
    local serial="$1" package="$2" label="$3"
    local captures="/sdcard/Android/data/$package/files/connection-recovery"
    "$adb" -s "$serial" shell rm -rf "$captures"
    rm -rf "$folder/$label/connection-recovery"
    mkdir -p "$folder/$label"
    "$adb" -s "$serial" shell am instrument -w -r -e class "$package.ConnectionRecoveryIntegrationTest" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$folder/$label/instrumentation.log"
    # Pull captures even after a failed assertion so the failing window can be inspected.
    "$adb" -s "$serial" pull "$captures" "$folder/$label/" || true
    grep -q 'OK (1 test)' "$folder/$label/instrumentation.log"
}
"$adb" -s "$tv" shell wm size 1920x1080 >/dev/null
run_fixture "$tv" dev.starfish.tv tv-1080p
"$adb" -s "$tv" shell wm size 1280x720 >/dev/null
run_fixture "$tv" dev.starfish.tv tv-720p
run_fixture "$phone" dev.starfish.mobile phone
