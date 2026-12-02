# Direct clients and phone-assisted TV setup

**Latest user decision, 2026-11-10:** use the existing Jellyfin, Seerr, Prowlarr, Radarr and qBittorrent servers directly. Do not build or require a Starfish backend proxy. Build and validate on this PC and the Android TV emulator first. A companion mobile app should make TV setup quick, with scanning instead of remote typing.

This supersedes the optional-proxy decision of 2026-11-06. Keep the project name **Starfish**, Kotlin clients, Media3 and client-local SQLite. Phone-assisted setup is the next client capability, not permission to introduce another permanently deployed service.

## What exists versus what is proposed

- **Built:** native Android TV alpha, direct shared Kotlin API clients, encrypted profile-scoped connection storage and bounded local SQLite metadata cache. New sign-in uses direct Jellyfin plus optional Seerr. Radarr/Prowlarr/qBittorrent can be configured in Settings.
- **Not built:** native Android phone/iOS app, device discovery, QR pairing, secure connection transfer, pairing revocation UI or automatic preference synchronization. A browser phone preview is not the companion app.
- **Legacy only:** `services/proxy/`, its enrollment helpers and saved proxy-session compatibility. No new proxy enrollment is advertised by the TV UI. Previously saved proxy sessions are not silently converted, discarded or claimed to be direct. Settings identifies them and explains sign-out/direct reconnection. No server/container is stopped or removed without a separate explicit deployment action.
- The earlier Node experiment in `services/starfish/` is also historical; do not revive it.

See [feature ledger](FEATURE_LEDGER.md), [implementation status](IMPLEMENTATION_STATUS.md) and [handoff](HANDOFF.md) for implementation and validation boundaries.

## Service authority and permissions

| Data / responsibility | Authority |
|---|---|
| Viewer identity, library access, sources, subtitles, playback negotiation | Jellyfin |
| Resume/watch progress and library favorites (current My List) across devices | Jellyfin, after successful authenticated report/write and fresh read |
| Catalog, request ownership, approval, quotas and submission | Seerr, using its supported Jellyfin login and verified matching identity |
| Movie selection, queue, history and import | Radarr |
| Configured indexer access | Prowlarr |
| Exact-hash transfer bytes and state | qBittorrent |
| Unified presentation, correlation, focus/navigation and local cache | Each Starfish client |

Do not submit the same request separately to Seerr, Radarr and the downloader. Owner API keys do not grant a viewer permission to bypass Seerr. Optional tracking-service failure must not block ordinary Jellyfin playback. Missing observations remain unknown; 100% downloaded is not Ready.

Jellyfin delivers both video and subtitles. Follow negotiated selected-source metadata and viewer-authenticated delivery URLs. Do not read the Pi filesystem or add a subtitle delivery service. Missing-track acquisition remains a separate, permission-checked capability.

## SQLite does not prevent pairing or provide synchronization

Each installation keeps its own SQLite database. Do **not** share a SQLite file over LAN, copy a live database between devices, or expose it as a network database.

- Metadata cache and observed request evidence are disposable, scoped by service origin and profile, with original freshness times. Devices fetch authoritative observations independently.
- Credentials are in each platform's secure storage, **not** SQLite, screenshots, diagnostic logs, exported files or QR codes.
- Watch progress and library favorites use Jellyfin's existing APIs. Concurrent/offline progress conflict handling is not yet solved by Starfish; an unacknowledged report is not a successful sync.
- Autoplay, language preferences, cross-catalog bookmarks and app-only history do not magically synchronize. Define explicit export/pairing scope or use a verified existing backend capability before claiming they do. Current autoplay is local per profile.
- Clearing the cache on one device does not sign out the other or delete backend state. The phone must not become necessary for TV playback after pairing.

### Existing local storage bounds

`apps/tv/.../MetadataCache.kt` uses Android SQLite directly: at most 64 entries, 2 MiB payload total, 256 KiB per entry and 24-hour retention, plus SQLite bookkeeping. Writes replace snapshots transactionally; age/LRU eviction and profile/server leases reject late writes after purge/logout/connection changes. SQLite I/O runs off the UI thread. Home retains at most 200 explicitly paged summaries in memory. Artwork uses a separate 64 MiB Coil disk cache. Passwords/tokens/connection keys are excluded from metadata.

## Intended phone-to-TV journey — design, not shipped

1. Configure and verify existing services in the Starfish mobile app using the phone keyboard. Jellyfin-only viewing works without owner-service setup.
2. TV offers **Set up with phone** and a quiet **Use remote instead** fallback. Discovery may reduce address entry, but manual connection remains available on networks that block discovery.
3. TV creates a short-lived pairing transaction and displays a QR and expiry. Phone scans it while reachable on the same local network. No Starfish account, cloud relay or permanent Pi component is required.
4. Phone shows the target TV, viewer and exact selected services; TV asks for approval. Owner-only credentials are an explicit separate transfer, never default sharing with every viewer.
5. Transfer only a small versioned configuration envelope over an authenticated encrypted device-to-device channel. TV validates every address, authenticates directly, verifies Jellyfin/Seerr identity and checks optional services independently.
6. Save accepted connections atomically to TV secure storage, invalidate only affected cache scopes and enter the authorized library. A failed/expired/cancelled transaction must preserve the previous working profile. Do not show a blanket Connected state after only one endpoint succeeds.
7. Close the temporary channel, invalidate the single-use pairing capability and erase transient plaintext/passwords. The TV then talks directly to existing servers; the phone can disconnect.

### Security and implementation gates

These are requirements for the implementation, not claims an audited protocol exists today:

- Use established platform TLS/cryptography, not custom encryption or unauthenticated plain HTTP. The QR pins the TV's ephemeral certificate/public-key identity and carries an unpredictable single-use pairing capability (at least 128 bits), **not service credentials**. The phone must reject certificate substitution; do not implement trust-all TLS.
- A temporary listener inside the TV app is a device-pairing transport, not a media proxy/backend. Open it only while the foreground pairing screen is active, with a two-minute expiry, bounded payload (64 KiB), bounded attempts and explicit local approval. Close it on success, cancellation, backgrounding and process death. Avoid router port forwarding and broad subnet scans.
- Display no secrets in the TV hierarchy, QR, notification, clipboard or diagnostic evidence. QR possession alone must not silently authorize owner configuration changes. Bind protocol version, transaction, target and approval to the authenticated channel; reject replay, second use and stale late replies.
- Prefer fresh per-device service sessions. Jellyfin Quick Connect may authorize Jellyfin login, but does **not** automatically authenticate Seerr, configure Radarr/Prowlarr/qBittorrent or synchronize SQLite. Verify installed support before offering it. Seerr still needs its supported Jellyfin-auth path; any required password stays transient and is never persisted.
- Revalidate the viewer and allowed scope on the receiving device. Never import an administrator identity as a shortcut. Reject malformed/oversized payloads, unsupported versions and credential-bearing or unsafe URLs before persistence; check actual TV reachability rather than trusting phone-only checks.
- Test wrong TV, identity mismatch, denied approval, expiry, replay, network loss, wrong credentials, partial service failure, cancellation/Back, interrupted save, process death, changed configuration, profile removal and revocation. Test phone camera/deep-link handling on a real mobile implementation; sending fixture data to the emulator is not proof of a phone app.

## Development boundary and next slices

All editing, builds, tests and artifacts stay on this development PC. Use the existing `finesse-tv` AVD and local fixture/fault tooling. Do not operate the physical TV, deploy a replacement server or disrupt Pi services as a prerequisite.

1. Fix and exercise the complete TV playback interaction contract, not just whether video starts.
2. Build a usable Android phone client from the shared direct clients, secure storage and per-device cache; implement the scoped setup journey above with real QR scanning and receiver tests on the TV AVD.
3. Add safe connection editing/removal/revocation and explicit synchronization semantics for app-only settings. Expand request recovery and series/subtitle acquisition only against verified existing APIs.
4. Validate physical TV decoder, remote/CEC, HDR, audible audio/A/V sync and performance at the release checkpoint. Emulator screenshots/tests cannot establish these properties.
