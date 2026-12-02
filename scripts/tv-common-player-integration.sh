#!/bin/bash
# Actual TV PlayerScreen + common KMP state. PC media, RAM service/session/cache/settings only.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
serial="${ANDROID_SERIAL:-emulator-5554}"
if [ "$("$adb" -s "$serial" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" != finesse-tv ]; then
    echo 'Refusing to run TV common-player fixtures on a different device.' >&2
    exit 1
fi
folder=artifacts/tv-common-player-integration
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
    kill -0 "$server_pid"
    sleep 0.1
done
port="$(python3 -c "from pathlib import Path; print(int(Path('$folder/port').read_text()))")"
"$adb" -s "$serial" reverse "tcp:$port" "tcp:$port" >/dev/null
./gradlew :apps:tv:assembleDebug :apps:tv:assembleDebugAndroidTest --no-daemon > "$folder/build.log" 2>&1
"$adb" -s "$serial" install -r apps/tv/build/outputs/apk/debug/tv-debug.apk
"$adb" -s "$serial" install -r apps/tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk
"$adb" -s "$serial" shell am instrument -w -r -e fixturePort "$port" \
    -e class dev.starfish.tv.CommonPlayerIntegrationTest \
    dev.starfish.tv.test/androidx.test.runner.AndroidJUnitRunner | tee "$folder/instrumentation.log"
# Pull only this fixture's named output, even if an assertion failed, for honest visual diagnostics.
"$adb" -s "$serial" pull /sdcard/Android/data/dev.starfish.tv/files/tv-common-player "$folder/"
python3 - "$port" <<'PY'
import json, sys, urllib.request
from pathlib import Path
folder = Path('artifacts/tv-common-player-integration')
log = (folder/'instrumentation.log').read_text()
codes = [int(line.split(': ', 1)[1]) for line in log.splitlines() if line.startswith('INSTRUMENTATION_STATUS_CODE: ')]
assert 'OK (3 tests)' in log and codes.count(0) == 3 and all(code >= 0 for code in codes), log
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
with opener.open('http://127.0.0.1:'+sys.argv[1]+'/health', timeout=5) as response:
    stats = json.load(response)
assert stats['mediaRequests'] > 0 and stats['recoverableVideoFailures'] > 0, stats
assert stats['badAuthentication'] == stats['credentialQueryRequests'] == 0, stats
assert stats['forbiddenSubtitles'] == stats['hlsSegments'] == 0, stats
(folder/'network-evidence.json').write_text(json.dumps(stats, indent=2)+'\n')
print('Actual TV/common player assertions passed:', stats)
PY
# Publish only this fixed set of synthetic PNGs, never reports/logs or device preferences.
render_size="$("$adb" -s "$serial" shell wm size | tr -d '\r' | awk 'END {print $NF}')"
case "$render_size" in
    1920x1080) label=1080p ;;
    1280x720) label=720p ;;
    *) exit 0 ;;
esac
mkdir -p artifacts/native
for name in compatible-focused compatible-playing season-playing season-confirmation season-next; do
    cp "$folder/tv-common-player/$name.png" "artifacts/native/player-common-$name-$label-tv.png"
done
