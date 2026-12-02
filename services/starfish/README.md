# Superseded experimental Starfish Pi service

The user selected a client-only architecture: native Kotlin clients with local SQLite state, integrating the existing Pi media services. **Do not revive this historical Node service implicitly.** The user has since authorized a new optional Go proxy in [`services/proxy`](../proxy/README.md), initially for Jellyfin and Seerr. Preserve useful fixtures/evidence while migrating the current client dependencies to direct APIs. The implementation below is historical; see [client-only architecture](../../docs/CLIENT_ARCHITECTURE.md).

Node 24+; no third-party runtime packages. The service authenticates to Jellyfin and Seerr as the actual viewer, keeps Seerr's cookie on the Pi, and returns an opaque Starfish session token. SQLite stores encrypted session payloads and request-stage history. The encryption key and database live under `~/.local/share/starfish-service` by default; keep that directory private and back it up together if retaining sessions matters.

```sh
JELLYFIN_URL=http://127.0.0.1:8096 \
SEERR_URL=http://127.0.0.1:5055 \
STARFISH_HOST=0.0.0.0 \
node services/starfish/server.mjs
```

The default port is 4180. The Android TV connection form takes the client-reachable service URL alongside the Jellyfin address. Use HTTPS/VPN outside a trusted LAN. HTTP does not encrypt credentials or sessions. No credentials are embedded in the APK.

Optional acquisition observation configuration: `RADARR_URL`, `RADARR_API_KEY`, `PROWLARR_URL`, `PROWLARR_API_KEY`, `QBITTORRENT_URL`. Supply secrets through private runtime environment/configuration, never the repository. Do not set the downloader endpoint to an untrusted host. Cookie-authenticated qBittorrent configuration is not implemented yet; the current adapter can read a permitted local endpoint and otherwise retains Radarr's observation with an explanation.

Implemented routes:

- `GET /health`: non-sensitive liveness.
- `POST /v1/sessions`: Jellyfin token plus viewer credentials; verifies matching Seerr/Jellyfin identities. No administrator API-key impersonation.
- `GET /v1/discover`, `GET /v1/search?q=`: Seerr discovery/search under viewer permissions.
- `GET /v1/catalog/:type/:id`: title details and explicit season choices.
- `POST /v1/requests`: movie or explicit season scope; Seerr enforces approval/policy. Concurrent identical submissions are deduplicated within a short window; Seerr remains authoritative for durable duplicate prevention.
- `GET /v1/requests`, `GET /v1/requests/:id`: only the signed-in viewer's requests, with bounded observation work and recorded state history.
- `POST /v1/requests/:id/retry`: only a failed Seerr request owned by the viewer. It does not blindly restart an import or delete any existing files.
- `POST /v1/requests/:id/search`: only an owned approved standard movie request, with matching provider identity, no imported file and no tracked transfer. Concurrent submissions reuse one Radarr command. Acknowledgment means queued, not downloaded.
- `DELETE /v1/sessions/current`: revoke Starfish and Seerr sessions.

Movie search evidence matches provider IDs and Radarr command timing to Prowlarr query history. No-results requires a recent successfully completed command and successful known result counts from every mapped automatic-search source. Duplicate definitions count once; failed, missing, truncated, stale or ambiguous observations never prove absence. History reads are bounded to three pages of 200 entries and fetched only after a completed command needs corroboration. Set `PROWLARR_URL` to the endpoint reachable from Starfish. If Radarr uses a different Docker-internal origin/path for the same Prowlarr, set `PROWLARR_INDEXER_URL` to that exact base for identity mapping. This does not change the fetch destination.

Known boundaries: no Sonarr episode correlation, Bazarr job adapter, or authorized qBittorrent mutation yet. Seerr status is not proof of playback readiness. Media must appear for the authorized Jellyfin user with source information, and the client still negotiates playback on Play. Standard Radarr never mutates a 4K request; a matching UHD source is required to call it ready. Last-confirmed transfer percentage survives outages/restarts and is explicitly marked stale; a confirmed empty queue clears it so it cannot migrate to a new search.

Tests: `node --test services/starfish/tests/*.test.mjs`. Fixtures prove identity/ownership handling, duplicate command prevention, encrypted persistence, logout and conservative status derivation. These tests do not submit real media requests.
