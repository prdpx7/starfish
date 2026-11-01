# Finesse Pi service

Node 24+; no third-party runtime packages. The service authenticates to Jellyfin and Seerr as the actual viewer, keeps Seerr's cookie on the Pi, and returns an opaque Finesse session token. SQLite stores encrypted session payloads and request-stage history. The encryption key and database live under `~/.local/share/finesse-service` by default; keep that directory private and back it up together if retaining sessions matters.

```sh
JELLYFIN_URL=http://127.0.0.1:8096 \
SEERR_URL=http://127.0.0.1:5055 \
FINESSE_HOST=0.0.0.0 \
node services/finesse/server.mjs
```

The default port is 4180. The Android TV connection form takes the client-reachable service URL alongside the Jellyfin address. Use HTTPS/VPN outside a trusted LAN. HTTP does not encrypt credentials or sessions. No credentials are embedded in the APK.

Optional acquisition observation configuration: `RADARR_URL`, `RADARR_API_KEY`, `QBITTORRENT_URL`. Supply secrets through private runtime environment/configuration, never the repository. Do not set the downloader endpoint to an untrusted host. Cookie-authenticated qBittorrent configuration is not implemented yet; the current adapter can read a permitted local endpoint and otherwise retains Radarr's observation with an explanation.

Implemented routes:

- `GET /health`: non-sensitive liveness.
- `POST /v1/sessions`: Jellyfin token plus viewer credentials; verifies matching Seerr/Jellyfin identities. No administrator API-key impersonation.
- `GET /v1/discover`, `GET /v1/search?q=`: Seerr discovery/search under viewer permissions.
- `GET /v1/catalog/:type/:id`: title details and explicit season choices.
- `POST /v1/requests`: movie or explicit season scope; Seerr enforces approval/policy. Concurrent identical submissions are deduplicated within a short window; Seerr remains authoritative for durable duplicate prevention.
- `GET /v1/requests`, `GET /v1/requests/:id`: only the signed-in viewer's requests, with bounded observation work and recorded state history.
- `POST /v1/requests/:id/retry`: only a failed Seerr request owned by the viewer. It does not blindly restart an import or delete any existing files.
- `DELETE /v1/sessions/current`: revoke Finesse and Seerr sessions.

Known boundaries: no Sonarr episode correlation, Prowlarr per-search success telemetry, Bazarr job adapter, or authorized qBittorrent mutation yet. An empty queue remains “searching / outcome unconfirmed”; it is never converted into “no torrent found.” Seerr's status is not treated as proof of playback readiness. Media must appear for the authorized Jellyfin user with source information, and the client still negotiates playback on Play.

Tests: `node --test services/finesse/tests/server.test.mjs`. Fixtures prove identity/ownership handling, duplicate command prevention, encrypted persistence, logout and conservative status derivation. These tests do not submit real media requests.
