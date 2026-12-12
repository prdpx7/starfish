#!/usr/bin/env bash
# Download three Creative Commons (CC BY) Blender open movies into the Jellyfin library so
# a new server has something to play. About 1.7 GB in total. Safe to re-run: finished files
# are skipped and partial downloads resume.
#
#   deploy/seed-demo.sh [--dir DIR]    # DIR is the same folder you gave bootstrap.sh
set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DIR=$SCRIPT_DIR
if [ "${1:-}" = --dir ]; then DIR=${2:?--dir needs a value}; fi
DIR=$(cd "$DIR" && pwd)

DATA_DIR=$(sed -n 's/^DATA_DIR=//p' "$DIR/.env" | tail -n 1)
case $DATA_DIR in /*) ;; *) DATA_DIR=$DIR/${DATA_DIR#./} ;; esac
MOVIES=$DATA_DIR/media/movies
[ -d "$MOVIES" ] || { echo "No library at $MOVIES. Run bootstrap.sh first." >&2; exit 1; }

fetch() { # title, url
  local ext=${2##*.}
  local dest="$MOVIES/$1/$1.$ext"
  if [ -f "$dest" ]; then
    echo "Already have $1"
    return
  fi
  mkdir -p "$MOVIES/$1"
  echo "Downloading $1"
  curl -fL --progress-bar --retry 3 -C - -o "$dest.part" "$2"
  mv "$dest.part" "$dest"
}

fetch "Elephants Dream (2006)" https://download.blender.org/ED/elephantsdream-720-h264-st-aac.mov
fetch "Tears of Steel (2012)" https://download.blender.org/demo/movies/ToS/tears_of_steel_720p.mov
fetch "Sintel (2010)" https://download.blender.org/durian/movies/Sintel.2010.1080p.mkv

# Jellyfin's file watcher does not always notice new files, so ask it to scan.
CONFIG_DIR=$(sed -n 's/^CONFIG_DIR=//p' "$DIR/.env" | tail -n 1)
case $CONFIG_DIR in /*) ;; *) CONFIG_DIR=$DIR/${CONFIG_DIR#./} ;; esac
python3 - "$CONFIG_DIR/credentials.env" <<'PY'
import json, sys, urllib.request
creds = dict(l.rstrip("\n").split("=", 1) for l in open(sys.argv[1]) if "=" in l and not l.startswith("#"))
client = 'MediaBrowser Client="Starfish bootstrap", Device="bootstrap", DeviceId="starfish-bootstrap", Version="1"'
def post(path, body=None, auth=client):
    req = urllib.request.Request("http://localhost:8096" + path, json.dumps(body).encode() if body else b"",
                                 {"Authorization": auth, "Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=60) as resp:
        return resp.read()
token = json.loads(post("/Users/AuthenticateByName",
                        {"Username": creds["STARFISH_USER"], "Pw": creds["STARFISH_PASSWORD"]}))["AccessToken"]
post("/Library/Refresh", auth=f'{client}, Token="{token}"')
PY
echo "Done. Jellyfin is scanning $MOVIES; the movies appear in a minute or two."
