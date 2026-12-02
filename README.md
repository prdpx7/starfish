# Starfish

Named for Tolkien’s golden flower: a warm, personal home for stories. The product, native app identities and shared framework now use Starfish. See [identity and rename boundaries](docs/BRANDING.md) before updating existing installations.

A single home for discovering, requesting and watching your own media. Intended clients: Android, iOS and Android TV. Backend: the existing Jellyfin / Jellyseerr or Seerr / Prowlarr / Radarr / Sonarr / qBittorrent / Bazarr stack on your Pi and internal NVMe.

## Android TV alpha

The first native app is Kotlin Multiplatform + Compose for TV + Media3. Starfish is the client; the existing Pi services are the backend. Use bounded local SQLite state, not another Starfish server. See [client-only architecture and migration boundaries](docs/CLIENT_ARCHITECTURE.md) and [implementation status and build/install instructions](docs/IMPLEMENTATION_STATUS.md). The APK is a development build; hardware playback/performance validation remains required.

## Try the mock

Open **[preview.html](preview.html)** directly in a browser. It is self-contained, requires no install or server, and uses locally cached photography with fictional sample titles. Add `?mode=tv` to its URL for TV mode, or use the TV preview button.

Alternatively, with Node 22+:

```sh
npm start
# http://localhost:4173
```

No npm packages are required. For another device on your LAN, use `HOST=0.0.0.0 npm start` on a trusted network and open the host's LAN address. This server serves the browser reference and explicitly allowed native review images/APK; it does not expose upstream source, documentation, runtime logs or credentials.

Try Discover → Somewhere Wild → Request season 1 → View journey → Try a different outcome → Ready to watch → Play now. Use Requests → View journey to inspect no-results, rejected releases, indexer outages, stalled downloads and import failures. Recovery actions change sample state. Save titles to My List, search genres, change subtitle preferences, seek and reopen the mock player. TV preview accepts arrow keys, Enter and Escape. Preferences and progress persist locally where browser storage is available. Reset demo is in the profile/preferences screen.

**Browser scope:** working interaction prototype. The separate native TV alpha is described above. Playback, requests, recommendations and server state are simulated. No connection to the Pi, actual downloads, push notifications or real cross-device sync yet. The implementation plan records production behavior beyond the mock.

## Development

```sh
node scripts/build.mjs       # regenerate standalone preview after source changes
npm test                     # pure state tests
npm run test:browser          # real Chromium interaction checks and screenshots
python3 scripts/fetch-upstream.py
```

Browser checks require `/usr/bin/chromium` or `CHROMIUM=/path/to/chromium`, with permission for Chromium's local sockets. They use CDP pipes and need no Playwright install. Screenshots go to `artifacts/`.

The source download script shallow-clones current default branches into ignored `upstream/` and records commit SHA, commit time and retrieval time in `docs/upstream-lock.json`. It does not install, build or run the upstream servers. Run it again to fetch newer default-branch heads; modified checkouts are left untouched. These are research checkouts, not stable-version deployment recommendations.

## Product instructions and plans

**Every agent starts with [AGENTS.md](AGENTS.md).** The canonical specification is indexed in [docs/README.md](docs/README.md).

- [Product principles](docs/PRODUCT_GUIDE.md): what we want to build and the rules behind the experience.
- [UI specification](docs/UI_SPEC.md): visual tokens, every component, screen and platform layout.
- [Flows and states](docs/FLOWS_AND_STATES.md): paths, actions, errors, recovery and request state semantics.
- [Build plan](docs/BUILD_PLAN.md): implementation sequence, current code map and acceptance/review gates.
- [API audit](docs/API_AUDIT.md) and [source revisions](docs/upstream-lock.json): integration evidence.

## Render feedback loop

```sh
npm run feedback          # state tests, build, Chromium interaction checks, screenshots
npm run feedback:watch    # rerun automatically after source/artwork/test changes
```

The watcher writes `artifacts/feedback.json` and `artifacts/review.html`, retaining the prior screenshots in `artifacts/previous/`. While the preview server is running, open `/review` to inspect the report. Screenshots cover desktop, phone, TV, requests, and failure details. Tests cover five viewport widths (320–1920px), runtime errors, image loading, navigation, request outcomes, retries, import gating, player resume and episode changes. Automation detects functional/layout failures; visual quality still requires screenshot inspection. The current redesign has been visually inspected and corrected.

The browser Requests interface uses simulated evidence, speeds, counts, timestamps and recovery actions. `deriveAcquisition` is its fixture normalization function. The native TV app now accesses Jellyfin and Seerr directly. Its bounded SQLite metadata cache, encrypted viewer sessions and honest request-status boundaries are documented in [implementation status](docs/IMPLEMENTATION_STATUS.md). Detailed direct arr/downloader integration and configurable service-specific auth are still outstanding; the superseded Node service is not required.

## Validation and upstream sources

Eight state tests and Chromium checks passed with seven rendered screenshots. Network restrictions have been lifted; all eight upstream checkouts were downloaded successfully with commit IDs recorded in `docs/upstream-lock.json`. The legacy Jellyseerr GitHub URL currently resolves to the same source commit as Seerr; it is not a separate historical Jellyseerr compatibility checkout.

See [request tracking design](docs/REQUEST_TRACKING.md) and [photo references](docs/ASSETS.md).

The running feedback watcher renders the standalone build in Chromium and separately checks that the HTTP server serves byte-identical source files and artwork. Chromium on this host currently stalls on HTTP navigation before the document commits; live-URL browser automation remains unresolved. This does not affect the standalone render tests or the successful HTTP source/content checks. Screenshots are explicitly labeled with their render target in the report.
