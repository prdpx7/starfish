#!/usr/bin/env bash
# Records which library code the TV app really runs and writes it as a baseline profile, so the TV compiles it
# ahead of time instead of interpreting it while the JIT warms up.
#
# Needs the Android TV emulator (API 31, AVD finesse-tv) signed in to a server whose first "Continue watching"
# title plays directly. Usage: scripts/baseline-profile/record.sh [serial]
set -euo pipefail
cd "$(dirname "$0")/../.."
serial=${1:-emulator-5554}
adb=("${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb" -s "$serial")
out=apps/tv/src/main/baselineProfiles/recorded.txt
key() { for k in "$@"; do "${adb[@]}" shell input keyevent "$k"; sleep 0.5; done; }

# Same code as release, without R8, so the recorded names match the library sources.
./gradlew -q :apps:tv:assembleProfiling
"${adb[@]}" install -r apps/tv/build/outputs/apk/profiling/tv-profiling.apk >/dev/null
# Interpreted and JIT only: ahead-of-time code is never recorded as hot.
"${adb[@]}" shell cmd package compile -m verify -f dev.starfish.tv >/dev/null

for run in 1 2 3; do
  "${adb[@]}" shell am force-stop dev.starfish.tv
  "${adb[@]}" shell am start -W -n dev.starfish.tv/.MainActivity >/dev/null; sleep 7
  key 20 20 22 22 22 20 22 22 21 21 19 19          # browse the rows
  sleep 1; key 20 20 23; sleep 3                    # open the first Continue watching title
  key 23; sleep 12                                  # play it
  key 22; sleep 1; key 22 22 22; sleep 4            # controls, seek forward
  key 4; sleep 1; key 4; sleep 2; key 4; sleep 2    # leave the player and the title
  key 19 19 19 19 22; sleep 0.5; key 23; sleep 2; key 20; sleep 1   # search
  key 19 22 22 22; key 23; sleep 2; key 4; sleep 1  # settings
done

"${adb[@]}" shell cmd package dump-profiles dev.starfish.tv >/dev/null
tmp=$(mktemp)
"${adb[@]}" pull /data/misc/profman/dev.starfish.tv-primary.prof.txt "$tmp" >/dev/null
{
  echo "# Recorded by scripts/baseline-profile/record.sh on the Android TV emulator: start, browse the rows, open"
  echo "# a title, play and seek it, search, settings. The app's own code is covered by ../baseline-prof.txt."
  echo "# Rules for code that R8 removes or renames are ignored by the build."
  uv run --no-project --python 3.13 python -I scripts/baseline-profile/convert.py "$tmp" -
} > "$out"
rm -f "$tmp"
"${adb[@]}" shell am force-stop dev.starfish.tv
echo "Wrote $(grep -vc '^#' "$out") rules to $out"
