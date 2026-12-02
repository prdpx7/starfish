#!/usr/bin/env bash
# Native browsing only: synthetic catalog/artwork, RAM stores, no service mutations.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
out="artifacts/browse-integration/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$out"
for pair in emulator-5554:finesse-tv emulator-5556:finesse-phone; do
    serial="${pair%%:*}"; expected="${pair#*:}"
    actual=$("$adb" -s "$serial" emu avd name | tr -d '\r' | head -n 1)
    [ "$actual" = "$expected" ] || { echo "Refusing browse fixtures on $serial ($actual)."; exit 1; }
done
trap '"$adb" -s emulator-5554 shell wm size 1920x1080 >/dev/null' EXIT
./gradlew :apps:tv:assembleDebug :apps:tv:assembleDebugAndroidTest \
    :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest --no-parallel --no-daemon > "$out/build.log" 2>&1
for app in tv android; do
    serial=emulator-5554
    [ "$app" != android ] || serial=emulator-5556
    "$adb" -s "$serial" install -r "apps/$app/build/outputs/apk/debug/$app-debug.apk" > "$out/$app-install.log"
    "$adb" -s "$serial" install -r "apps/$app/build/outputs/apk/androidTest/debug/$app-debug-androidTest.apk" >> "$out/$app-install.log"
done
run() {
    local serial="$1" package="$2" expected="$3" label="$4"
    mkdir -p "$out/$label"
    set +e
    "$adb" -s "$serial" shell am instrument -w -r -e class "$package.BrowseIntegrationTest" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$out/$label/instrumentation.log" 2>&1
    local code=$?
    "$adb" -s "$serial" pull "/sdcard/Android/data/$package/files/browse-ux" "$out/$label/" > "$out/$label/captures.log" 2>&1
    set -e
    [ "$code" -eq 0 ] && grep -q "OK ($expected test" "$out/$label/instrumentation.log" &&
        [ "$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0' "$out/$label/instrumentation.log")" -eq "$expected" ] &&
        ! grep -q '^INSTRUMENTATION_STATUS_CODE: -' "$out/$label/instrumentation.log" || {
            echo "Browse fixture failed: $out/$label/instrumentation.log"; return 1;
        }
    echo "$label: $expected native cases passed ($out/$label)"
}
"$adb" -s emulator-5554 shell wm size 1920x1080
run emulator-5554 dev.starfish.tv 2 tv-1080p
"$adb" -s emulator-5554 shell wm size 1280x720
run emulator-5554 dev.starfish.tv 2 tv-720p
run emulator-5556 dev.starfish.mobile 1 phone
sha256sum apps/{tv,android}/build/outputs/apk/{debug/*-debug.apk,androidTest/debug/*-debug-androidTest.apk} > "$out/apks.sha256"
echo "Native browse fixtures complete: $out"
