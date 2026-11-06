# Finesse connection architecture

User decision, 2026-11-06. This supersedes the earlier requirement to prohibit a Finesse backend. The project name remains **Finesse**.

## Two connection modes

- **Simple mode:** enter one private Finesse connection URL. The owner configures existing service addresses and links an existing viewer on the backend. The TV does not ask for service URLs, usernames or passwords. The URL enrolls a client with opaque proxy credentials; it is itself a credential.
- **Advanced mode:** individual service addresses and authentication remain configurable. Existing direct Kotlin service clients remain useful and keep their API contracts.

The first backend implementation is [the Go proxy](../services/proxy/README.md) in `services/proxy/`, initially integrating Jellyfin and Seerr. It preserves their API paths and payload formats under `/jellyfin` and `/seerr`, so domain adapters do not need a separate parallel API implementation. Jellyfin remains authoritative for identity/library/playback/subtitles, and Seerr for requests, approval and policy. The proxy uses the linked viewer's own sessions, not an administrator key impersonating viewers.

Owner configuration for Radarr, Prowlarr, qBittorrent and other supported services belongs in the eventual common configuration model. These services are optional. Their current direct client features remain implemented; corresponding Go proxy adapters are not implemented yet. Do not claim generic forwarding is a completed permissions-aware adapter for every downstream service.

## Implemented boundary

The Go backend now implements viewer linking/identity verification, encrypted token/cookie storage, private URL bootstrap and streaming Jellyfin/Seerr proxy routes. It has no third-party Go dependencies. Individual logout cannot revoke the shared linked viewer sessions; clients discard their own proxy access locally. Per-device tokens/revocation and multiple linked profiles remain follow-up work.

**The TV app now has One URL and Configure services modes.** URL enrollment verifies Jellyfin and Seerr identities before persisting an encrypted proxy session. Advanced direct setup remains available. The private URL is never a saved cache key. Existing encrypted native sessions and direct integrations are preserved. The old Node service remains historical, with no automatic revival or deployment.

All editing, tests and builds remain on this development PC, including cross-compiling the Pi binary. The user authorized deployment to the Pi alongside the existing services. The proxy is now running there as a restricted Docker container; see [deployment details](PROXY_DEPLOYMENT.md). Existing Pi services and their media/settings remain intact.

The previous client-only decision below is retained as history and current direct-client implementation evidence. Its prohibitions on a backend and deployment no longer apply to the new user-authorized optional proxy. Its requirements for viewer permissions, secure storage, bounded caching and honest observations still apply.

---

# Historical client-only decision

User decision, 2026-11-01. This supersedes earlier plans to require a separate Finesse backend.

## Product boundary

Finesse is the native client, starting with Android TV. The existing services on the user's Raspberry Pi are the backend: Jellyfin, Seerr and the surrounding Radarr/Prowlarr/qBittorrent ecosystem. Other existing services can be integrated where configured. Do not build, deploy or require another Finesse server, gateway or orchestration layer.

- Kotlin Multiplatform owns shared API clients, domain logic and integration across existing services.
- Compose for TV and Media3 own the first native interface and playback. Android phone and iOS clients follow.
- SQLite on the client stores local metadata/cache, bookmarks, preferences and observation history where needed. It is not a new backend database. Existing credentials remain protected by platform secure storage, not plaintext SQLite.
- Jellyfin remains authoritative for authorized library access, tracks, playback negotiation and watched/resume state. User clarification, 2026-11-03: Jellyfin delivers both video and subtitles. Consume the selected source's delivery metadata with viewer authentication; do not add a separate subtitle delivery service or read the Pi filesystem.
- Seerr remains authoritative for catalog/request access, approval and normal request submission. Do not independently submit the same request to Seerr, Radarr and the downloader.
- Integrate existing service APIs directly. Do not assume Seerr exposes every download/search diagnostic. Inspect the installed APIs and explain specific missing capabilities rather than introducing a server implicitly.
- Jellyfin is the viewer identity and the app uses the same credentials for Seerr's supported Jellyfin sign-in. No separate Finesse account or routinely separate Seerr login. Jellyfin/Seerr sign-in passwords are not persisted.
- Additional services have their own API-key/session authentication. The user explicitly wants these configurable once through service connection settings, using small direct Kotlin API clients. Store user-supplied secrets encrypted and profile-scoped, outside the SQLite metadata cache. Never embed credentials in the APK, log them, borrow another viewer's identity or treat owner-level keys as viewer-scoped access. Normal acquisition still goes through Seerr policy; diagnostics do not authorize bypassing it. Radarr/Prowlarr/qBittorrent connection forms and movie tracking are implemented; full search diagnostics, recovery, Sonarr and missing-subtitle acquisition remain unfinished.
- Cached state is not fresh authorization. Unknown acquisition progress remains unknown; transfer completion alone never enables Play.

## Development and network boundary

All source editing, tests, builds and artifact generation happen on the current development machine, not the Pi. Existing backend HTTP calls go to `192.168.1.20`. Do not use that address as the development machine's preview/APK address.

Pi SSH is `user@192.168.1.20`. Before accessing the homelab, read the user's global instructions and `~/.agents/homelab.md`. SSH can inspect existing services/configuration when necessary; it is not a reason to move builds, install services or deploy Finesse there. Never print or commit private configuration or credentials.

Read-only check during this session: SSH reached `raspberrypi`; Jellyfin, Seerr, Radarr and Prowlarr containers were running, and the native qBittorrent user service was active. Sonarr and Bazarr were not in the running container list. Running processes are not proof of an end-to-end successful acquisition or playback.

## Current implementation boundary

The repository still contains the earlier experimental Node service in `services/finesse/`. It is historical implementation/research, not the chosen product architecture. Do not extend or deploy it. Its native client dependencies have been removed; useful evidence/fixtures remain for later integration work.

The TV app now accesses Jellyfin and Seerr directly. `shared/.../Seerr.kt` implements viewer-cookie login, matching Jellyfin identity, discovery, detail, explicitly scoped requests, owned-request pages and logout. `FinesseService.kt` and the service token/URL fields are removed. Existing encrypted sessions retain Jellyfin login; the obsolete service credentials are ignored, so Seerr needs connecting once in Settings. Optional Seerr failure does not prevent Jellyfin login/playback.

`LibraryAvailability.kt` performs bounded candidate discovery and verifies provider identity again under the viewer's Jellyfin token. It does not use `AnyProviderIdEquals`. Ambiguous/truncated candidates, missing sources and mismatching UHD editions remain unconfirmed. A series identity does not make every episode ready. Movie request Play retains and revalidates the selected source before negotiation.

Seerr approval/completion/availability is not detailed downloader evidence. Optional Radarr reads now correlate movie identity, bounded queue/history and exact torrent hashes; qBittorrent supplies actual percentage, remaining bytes, rate, ETA and connected seeds. Import remains distinct from fresh authorized Jellyfin readiness. Completed Seerr requests retain their owned journey and cannot trigger an automatic duplicate POST. Prowlarr provenance currently comes from Radarr history, not full per-query Prowlarr diagnostics. Fine-grained recovery and series acquisition remain unfinished. Jellyfin external text subtitle delivery is implemented with header authentication, base/origin guards and Media3 sidecars; missing-track provider workflows and broader format validation remain unfinished.

## Bounded local storage

`apps/tv/.../MetadataCache.kt` uses Android SQLite directly, without a database framework. This is a platform implementation for the TV client, not shared iOS SQLite support yet.

- Metadata payload: at most 64 entries, 2 MiB total, 256 KiB per entry, and 24 hours retention. SQLite bookkeeping/file overhead is additional. Successful refresh replaces a snapshot transactionally; empty results clear old membership. LRU eviction runs on writes and age expiry on reads/writes.
- Keys include Jellyfin origin/profile and Seerr origin/profile. A lease prevents old requests from writing after logout, connection change or clear-cache. SQLite I/O is on the I/O dispatcher; invalidation itself does not touch disk.
- Cache only the first 40-item Home projection, up to 16 resume summaries, one favorites page, 20-item discovery/search projections and individual 20-item request pages. Home's explicit pagination retains at most 200 items in memory and then points to search. Request paging replaces the visible page rather than accumulating an entire history.
- Cached observations retain their observation time on outages. A partial Home refresh does not renew an old snapshot's timestamp. Catalog and local-library search fail independently. Request polling is visible/resumed-only, every 30 seconds for the page and 10 seconds for a selected journey, with one active load at a time; repeated title metadata uses a separate maximum-64-entry, five-minute in-memory cache.
- Artwork remains in Coil's separate 64 MiB disk cache and bounded memory cache, using suitable dimensions and backend image tags.
- Clear metadata cache does not delete backend favorites, watch history or preferences. Logout purges the metadata scope and cancels its active work. Cache read/write failure does not block a live backend fetch.
- Sessions, including the viewer's Seerr cookie, remain Keystore-encrypted. User-supplied downstream API keys and the downloader's login are encrypted in that profile's session so it can reauthenticate; they are never SQLite metadata. Autoplay remains a small per-profile preference, separate from evictable metadata.

## Next implementation slice

1. The authorized Steal This Film request has reached import and real emulator playback. Its SD AVI/MPEG-4 source used a server-transcoded H.264/AAC HLS stream; no subtitles were exposed. Sahara now has verified Jellyfin-delivered English SRT rendering, Off/re-enable and seek while video remains DirectPlay. Continue missing-subtitle/provider, format and recovery coverage without changing service policy silently.
2. Complete physical-TV installation, D-pad/Back/keyboard, representative codec/audio/subtitle validation and measured startup/cache/jank behavior. Emulator evidence is not that hardware proof.
3. Integrate deeper transfer/recovery and partial-series acquisition only where the existing APIs and viewer/owner permission model support it. Preserve useful historical evidence tests without restoring the extra server dependency.
4. Add remaining local bookmarks/history and broader favorites/catalog pagination deliberately. Cross-device state remains governed by verified existing backend capabilities; local SQLite alone does not synchronize devices.
