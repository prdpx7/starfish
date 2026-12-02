#!/bin/bash
# Actual phone Media3/touch validation. Metadata/report contracts are mocked in the test;
# authenticated media comes from this PC only. Saved app sessions are never read or edited.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
serial="${ANDROID_SERIAL:-emulator-5556}"
if [ "$("$adb" -s "$serial" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" != finesse-phone ]; then
    echo 'Refusing to run phone fixtures on a different device.' >&2; exit 1
fi
folder=artifacts/phone-player-integration
mkdir -p "$folder"
ffmpeg -nostdin -y -loglevel error -f lavfi -i testsrc2=s=320x180:r=15 \
    -f lavfi -i sine=frequency=440:sample_rate=44100 -t 40 -c:v libx264 -preset ultrafast \
    -pix_fmt yuv420p -g 30 -c:a aac -b:a 48k -movflags +faststart "$folder/video.mp4"
rm -f "$folder/port"
python3 tests/player-fixture.py "$folder" --trace > "$folder/server.log" 2>&1 &
server_pid=$!
port=''
cleanup() {
    if [ -n "$port" ]; then "$adb" -s "$serial" reverse --remove "tcp:$port" >/dev/null 2>&1 || true; fi
    kill "$server_pid" 2>/dev/null || true
    wait "$server_pid" 2>/dev/null || true
}
trap cleanup EXIT
for _ in {1..50}; do
    if [ -s "$folder/port" ]; then break; fi
    kill -0 "$server_pid"; sleep 0.1
done
port="$(python3 -c "from pathlib import Path; print(int(Path('$folder/port').read_text()))")"
"$adb" -s "$serial" reverse "tcp:$port" "tcp:$port" >/dev/null
./gradlew :apps:android:assembleDebug :apps:android:assembleDebugAndroidTest --no-daemon > "$folder/build.log" 2>&1
"$adb" -s "$serial" install -r apps/android/build/outputs/apk/debug/android-debug.apk
"$adb" -s "$serial" install -r apps/android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk
"$adb" -s "$serial" shell rm -rf /sdcard/Android/data/dev.starfish.mobile/files/mobile-player
rm -rf "$folder/mobile-player"
"$adb" -s "$serial" shell am instrument -w -r -e fixtureOrigin "http://127.0.0.1:$port" \
    -e class dev.starfish.mobile.MobilePlaybackIntegrationTest \
    dev.starfish.mobile.test/androidx.test.runner.AndroidJUnitRunner | tee "$folder/instrumentation.log"
python3 - "$folder/instrumentation.log" <<'PY'
import re, sys
from pathlib import Path
log = Path(sys.argv[1]).read_text()
codes = [int(code) for code in re.findall(r'^INSTRUMENTATION_STATUS_CODE: (-?\d+)\s*$', log, re.M)]
assert 'OK (7 tests)' in log and codes.count(0) == 7 and not any(code < 0 for code in codes), log
PY
"$adb" -s "$serial" pull /sdcard/Android/data/dev.starfish.mobile/files/mobile-player "$folder/"
python3 - "$port" <<'PY'
import json, sys, urllib.request
from pathlib import Path
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
with opener.open('http://127.0.0.1:'+sys.argv[1]+'/health', timeout=5) as response:
    stats = json.load(response)
assert stats['mediaRequests'] > 0
assert stats['badAuthentication'] == 0 and stats['credentialQueryRequests'] == 0, stats
assert stats['recoverableVideoFailures'] > 0, stats
Path('artifacts/phone-player-integration/network-evidence.json').write_text(json.dumps(stats, indent=2))
print('Phone authenticated-media fixture checks passed:', stats)
PY
