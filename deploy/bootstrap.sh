#!/usr/bin/env bash
# Set up the Starfish media stack with one command: start the containers and configure
# Jellyfin, Seerr and (by default) Radarr, Prowlarr and qBittorrent through their APIs.
# Safe to re-run. Generated passwords and API keys go to CONFIG_DIR/credentials.env (mode 600).
set -euo pipefail

usage() {
  cat <<'EOF'
Usage: deploy/bootstrap.sh [options]

  --no-arr        Only Jellyfin and Seerr (skip Radarr, Prowlarr and qBittorrent)
  --lan-ip IP     Address the TV uses to reach this machine (default: detected)
  --user NAME     Admin username for the services (default: admin)
  --dir DIR       Folder for .env, config and data (default: this script's folder)

Set STARFISH_PASSWORD to choose the admin password; otherwise one is generated.
EOF
}

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DIR=$SCRIPT_DIR
ARR=1
LAN_IP_ARG=${LAN_IP:-}
USER_NAME=${STARFISH_USER:-}

while [ $# -gt 0 ]; do
  case $1 in
    --no-arr) ARR=0 ;;
    --lan-ip) LAN_IP_ARG=${2:?--lan-ip needs a value}; shift ;;
    --user) USER_NAME=${2:?--user needs a value}; shift ;;
    --dir) DIR=${2:?--dir needs a value}; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
  esac
  shift
done

docker info >/dev/null 2>&1 || { echo "Docker is not running or this user cannot use it." >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "Docker Compose v2 is required." >&2; exit 1; }
command -v python3 >/dev/null || { echo "python3 is required." >&2; exit 1; }

mkdir -p "$DIR"
DIR=$(cd "$DIR" && pwd)
ENV_FILE=$DIR/.env

env_get() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1; }
env_set() {
  if grep -q "^$1=" "$ENV_FILE"; then
    sed -i "s|^$1=.*|$1=$2|" "$ENV_FILE"
  else
    echo "$1=$2" >>"$ENV_FILE"
  fi
}

detect_lan_ip() {
  ip -4 route get 1.1.1.1 2>/dev/null | awk '{for (i = 1; i < NF; i++) if ($i == "src") { print $(i + 1); exit }}'
}

detect_tz() {
  if [ -f /etc/timezone ]; then
    cat /etc/timezone
  else
    readlink /etc/localtime 2>/dev/null | sed 's|.*/zoneinfo/||'
  fi
}

if [ ! -f "$ENV_FILE" ]; then
  cp "$SCRIPT_DIR/.env.example" "$ENV_FILE"
  env_set PUID "$(id -u)"
  env_set PGID "$(id -g)"
  env_set TZ "$(detect_tz || true)"
  env_set CONFIG_DIR "$DIR/config"
  env_set DATA_DIR "$DIR/data"
  echo "Created $ENV_FILE"
fi
[ -n "$(env_get TZ)" ] || env_set TZ Etc/UTC

LAN_IP=${LAN_IP_ARG:-$(env_get LAN_IP)}
LAN_IP=${LAN_IP:-$(detect_lan_ip)}
[ -n "$LAN_IP" ] || { echo "Could not detect the LAN IP. Pass --lan-ip." >&2; exit 1; }
env_set LAN_IP "$LAN_IP"

# Relative paths in .env are relative to DIR, the compose project directory.
abs_path() { case $1 in /*) echo "$1" ;; *) echo "$DIR/${1#./}" ;; esac; }
CONFIG_DIR=$(abs_path "$(env_get CONFIG_DIR)")
DATA_DIR=$(abs_path "$(env_get DATA_DIR)")
PUID=$(env_get PUID)
PGID=$(env_get PGID)

# Create every mounted folder first. Otherwise Docker creates them owned by root and
# Jellyfin crash-loops with "Access to the path '/config/log' is denied".
for d in jellyfin jellyfin-cache seerr radarr prowlarr qbittorrent; do mkdir -p "$CONFIG_DIR/$d"; done
mkdir -p "$DATA_DIR/media/movies" "$DATA_DIR/downloads"
if [ "$(id -u)" = 0 ]; then
  chown -R "$PUID:$PGID" "$CONFIG_DIR" "$DATA_DIR"
fi
# Seerr always runs as UID 1000 inside its container.
if [ "$(stat -c %u "$CONFIG_DIR/seerr")" != 1000 ]; then
  docker run --rm --user 0 --entrypoint chown -v "$CONFIG_DIR/seerr:/app/config" \
    ghcr.io/seerr-team/seerr:latest -R 1000:1000 /app/config
fi

COMPOSE=(docker compose -p starfish --project-directory "$DIR" -f "$SCRIPT_DIR/compose.yaml" --env-file "$ENV_FILE")
if [ "$ARR" = 1 ]; then COMPOSE+=(--profile arr); fi

echo "Starting containers"
"${COMPOSE[@]}" up -d

HELPER_ARGS=(--config-dir "$CONFIG_DIR" --lan-ip "$LAN_IP" --user "$USER_NAME")
if [ "$ARR" = 1 ]; then HELPER_ARGS+=(--arr); fi
python3 "$SCRIPT_DIR/bootstrap.py" "${HELPER_ARGS[@]}"
