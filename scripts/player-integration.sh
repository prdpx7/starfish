#!/bin/bash
# Native codec/failure validation on the existing AVD. No Pi services or media are touched.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
serial="${ANDROID_SERIAL:-emulator-5554}"
if [ "$("$adb" -s "$serial" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" != finesse-tv ]; then
    echo 'Refusing to run fixture instrumentation on a different device.' >&2
    exit 1
fi
folder=artifacts/player-integration
mkdir -p "$folder"
video_input=(-f lavfi -i testsrc2=s=320x180:r=15)
video_filters=()
# Optional local photo becomes fixture video, not production artwork or a live viewing claim.
if [ -n "${PLAYER_REVIEW_IMAGE:-}" ]; then
    video_input=(-loop 1 -framerate 15 -i "$PLAYER_REVIEW_IMAGE")
    video_filters=(-vf 'scale=1280:720:force_original_aspect_ratio=increase,crop=1280:720')
fi
ffmpeg -nostdin -y -loglevel error "${video_input[@]}" \
    -f lavfi -i sine=frequency=440:sample_rate=44100 -t 40 "${video_filters[@]}" -c:v libx264 -preset ultrafast \
    -pix_fmt yuv420p -g 30 -c:a aac -b:a 48k -movflags +faststart "$folder/video.mp4"
ffmpeg -nostdin -y -loglevel error -i "$folder/video.mp4" -c copy -hls_time 2 -hls_list_size 0 \
    -hls_segment_filename "$folder/segment%03d.ts" "$folder/variant.m3u8"
# Exercise Media3's nested playlist/segment resolver, not just the top-level stream URL.
python3 - <<'PY'
from pathlib import Path
p = Path('artifacts/player-integration')
(p/'master.m3u8').write_text('#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=200000\nvariant.m3u8?ApiKey=fixture\n')
f = p/'variant.m3u8'
f.write_text('\n'.join(line+'?ApiKey=fixture' if line.endswith('.ts') else line for line in f.read_text().splitlines())+'\n')
(p/'port').unlink(missing_ok=True)
PY
python3 tests/player-fixture.py "$folder" > "$folder/server.log" 2>&1 &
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
"$adb" -s "$serial" shell am instrument -w -r -e fixtureOrigin "http://127.0.0.1:$port" \
    -e class dev.starfish.tv.PlaybackIntegrationTest,dev.starfish.tv.PlayerRemoteIntegrationTest \
    dev.starfish.tv.test/androidx.test.runner.AndroidJUnitRunner | tee "$folder/instrumentation.log"
grep -q 'OK (16 tests)' "$folder/instrumentation.log"
"$adb" -s "$serial" pull /sdcard/Android/data/dev.starfish.tv/files/player-ux "$folder/"
python3 - "$port" <<'PY'
import json, sys, urllib.request
from pathlib import Path
opener=urllib.request.build_opener(urllib.request.ProxyHandler({}))
with opener.open('http://127.0.0.1:'+sys.argv[1]+'/health', timeout=5) as response:
    stats=json.load(response)
assert stats['mediaRequests'] > 0 and stats['forbiddenSubtitles'] > 0 and stats['hlsSegments'] > 0
assert stats['badAuthentication'] == 0 and stats['credentialQueryRequests'] == 0, stats
Path('artifacts/player-integration/network-evidence.json').write_text(json.dumps(stats, indent=2))
print('Native fixture network assertions passed:', stats)
PY
# Export only named fixture PNGs to the allowlisted review gallery, never logs or device data.
render_size="$("$adb" -s "$serial" shell wm size | tr -d '\r' | awk 'END {print $NF}')"
case "$render_size" in
    1920x1080) label=1080p ;;
    1280x720) label=720p ;;
    *) exit 0 ;;
esac
mkdir -p artifacts/native
for pair in paused-remote:paused hls-seek-focused:seek subtitles-picker:subtitles audio-picker:audio loading-unseekable:loading; do
    cp "$folder/player-ux/${pair%%:*}.png" "artifacts/native/player-${pair##*:}-$label-tv.png"
done
