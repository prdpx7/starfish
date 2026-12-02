# Starfish proxy (Go) — legacy

**Superseded 2026-11-10:** the user chose direct existing servers and future phone-assisted TV setup, with no Starfish backend proxy. Do not extend or require this component. Historical deployment has not been removed; saved-session compatibility remains. New TV sign-in no longer offers proxy enrollment. See [current architecture](../../docs/CLIENT_ARCHITECTURE.md). Commands and implementation notes below document the earlier slice, not a deployment instruction.

First backend slice for the user-selected optional proxy architecture, 2026-11-06. Standard library only; Go 1.24+. Existing direct service configuration remains available in the native app.

The owner links an existing Jellyfin viewer to the matching Seerr account once. The backend stores their tokens/cookie encrypted with AES-256-GCM in a private directory. It does not persist the sign-in password or require an administrator API key. A generated private connection URL enrolls clients without asking them for a username or password. Possession of that URL grants access to the linked account; provision a suitable existing viewer.

## API contract

- `GET /health`: public liveness only.
- `GET /connect/<private-secret>`: protocol/version, linked viewer, opaque proxy token, Jellyfin and Seerr base paths and an opaque Seerr cookie for compatibility. Response is not cacheable. It never returns upstream credentials.
- `/jellyfin/<existing Jellyfin API path>`: authenticate with `X-Emby-Token: <proxy-token>` or `Authorization: Bearer <proxy-token>`.
- `/seerr/api/v1/<existing Seerr API path>`: authenticate with the opaque `connect.sid` cookie from bootstrap, or a proxy token header.

Both proxy paths preserve existing API request/response formats. The backend strips incoming credentials and inserts only the linked viewer's credentials for the selected service. Seerr receives its viewer cookie, never the Jellyfin token. Requests still follow Seerr's permissions and approval rules. Individual client logout must discard local credentials; it cannot revoke the backend's shared upstream sessions. Sign-in and shared logout endpoints are blocked through the proxy.

Responses stream with Go's reverse proxy, including byte ranges, cancellation and backpressure. There is no full-video buffer or new media/transcoding service. Redirects, foreign configurable destinations from requests, traversal paths and credential query forwarding are rejected/removed. No access-log middleware records private connection URLs or tokens. Run behind trusted LAN/VPN or an HTTPS reverse proxy; both URL enrollment and API credentials need encrypted transport outside the trusted LAN.

## Build and test

From this directory:

```sh
 go test -race ./...
```

```sh
 go vet ./...
```

```sh
 go build -trimpath -o ../../artifacts/starfish-proxy-linux-amd64 .
```

For the Pi, cross-compile on the development PC:

```sh
CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -trimpath -o ../../artifacts/starfish-proxy-linux-arm64 .
```

## Owner configuration

`setup` takes service/public URLs as flags, then reads a JSON object with `username` and `password` from standard input. Supply this through a private credential manager or an interactive wrapper; do not put passwords in shell arguments/history or commit them. Successful setup prints the private connection URL once, so capture it somewhere private. Setup refuses an existing state key rather than silently replacing a live configuration. Save `state.key` and `state.enc` together if backing up this service.

Example setup command, with credential JSON provided on standard input:

```sh
./artifacts/starfish-proxy-linux-amd64 setup -data /private/starfish-proxy -jellyfin http://192.168.1.20:8096 -seerr http://192.168.1.20:5055 -public-url http://YOUR_PROXY_HOST:4180
```

Start the configured proxy:

```sh
./artifacts/starfish-proxy-linux-amd64 serve -data /private/starfish-proxy -listen 127.0.0.1:4180
```

Bind an explicitly chosen LAN address for direct LAN clients, or retain loopback behind an HTTPS reverse proxy. This repo does not include credentials. The current private deployment is documented in [proxy deployment](../../docs/PROXY_DEPLOYMENT.md).

## Current boundaries

- The earlier TV app supported private-URL enrollment and advanced direct setup, verified on the AVD and configured on the Sony TV. Current new sign-in is direct-only; existing proxy sessions retain compatibility. Enrollment verifies both service identities and stores only opaque proxy credentials in platform-encrypted session storage. The enrollment URL is not saved in instance state or metadata caches. Logout clears local access without logging the shared server account out.
- One linked viewer per proxy instance in this first slice. Per-device revocation, owner configuration UI, multiple profiles, credential relinking/rotation remain work. `scripts/deploy-proxy.py` builds on the PC and installs the first Pi instance as a restricted Docker container.
- Jellyfin and Seerr only. Radarr/Prowlarr/qBittorrent remain existing direct client capabilities; proxy adapters for those and future services are not implemented. No acquisition/import progress is invented from Seerr status.
- Existing relative Jellyfin source/subtitle URLs work with the `/jellyfin` base-aware native resolver. Absolute URLs advertising a different upstream origin remain rejected by the client; broad live format/HLS/WebSocket compatibility still requires integration testing.
- This is a new small proxy. The older Node experiment in `services/starfish/` remains historical and is not deployed by this implementation.
