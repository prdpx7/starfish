# Starfish navigation, workflows and state rules

Current setup direction (2026-11-10): direct existing-service clients, no Starfish backend proxy. Native mobile-assisted QR setup is planned; current TV sign-in is direct Jellyfin with optional Seerr. Separate local SQLite databases do not synchronize themselves. See [connection architecture](CLIENT_ARCHITECTURE.md).

Canonical behavior specification. Read [product principles](PRODUCT_GUIDE.md) and [UI specification](UI_SPEC.md) first. The latest [client-only architecture decision](CLIENT_ARCHITECTURE.md) supersedes references here to a Starfish backend, server-owned integration routes and backend bookmark/notification storage. Preserve the user journeys and permission rules through direct existing-service APIs and client-local SQLite. The native client now accesses Jellyfin/Seerr directly, with optional encrypted Radarr/Prowlarr/qBittorrent configuration and movie transfer/import tracking. Fine-grained search diagnostics, authorized recovery, Sonarr and subtitle acquisition remain outstanding; see [implementation status](IMPLEMENTATION_STATUS.md). Routes below describe intended app destinations, not working HTTP endpoints unless explicitly marked current.

## 1. Navigation map and route inventory

```text
Launch
├─ No authorized session → Connect/sign in (S09) or TV pair (S10)
└─ Authorized session → Home (S01)
   ├─ Search / Discover (S02)
   │  └─ Title (S04)
   │     ├─ Available item → Player (S07)
   │     ├─ Missing item → Request chooser → Request journey (S06)
   │     ├─ Existing request → Request journey (S06)
   │     ├─ Series → Season → Episode → Player or request
   │     └─ My List toggle → Same title screen
   ├─ My List (S03) → Title (S04)
   ├─ Requests (S05) → Journey (S06) → Recovery / Player / Title
   └─ Profile/preferences (S08)
      ├─ Owner connections/diagnostics (S09)
      └─ Notifications (S11) → Title / Journey / specific episode
```

| Proposed app destination | Screen | Required state and return behavior | Current implementation |
|---|---|---|---|
| `/home` | S01 | Profile, row offsets/focus, home cache | `page='Home'`; root `/` serves SPA |
| `/discover?q=&type=&availability=` | S02 | Query, active filters, scroll, pagination | `page='Discover'`; in-memory query/filter; no URL routing |
| `/my-list` | S03 | Current user list, sort/filter/scroll | `page='My List'`; local sample list |
| `/titles/:mediaType/:providerId` | S04 | Stable media identity, originating screen and focus | `showDetail(id)` opens one HTML dialog using fixture IDs |
| `/titles/:mediaType/:providerId/seasons/:seasonNumber` | S04 | Selected season and episode focus | Fixture season 1 only; no real season routing |
| `/requests` | S05 | Filter, scroll, authorized request set | Internal `page='Activity'`, label Requests |
| `/requests/:requestId` | S06 | Request scope, current observation, history, origin | `journey(id)` uses fixture title ID; not a real request ID |
| `/watch/:jellyfinItemId` | S07 | Authorized item, source/track selection, play session | `player(id)` is a simulation |
| `/settings` | S08 | Authorized profile preferences | Internal `page='Settings'` |
| `/settings/connections` | S09 | Owner authorization | Planned |
| `/pair` | S10 | Short-lived pairing transaction | Planned |
| `/notifications` | S11 | Current authorized user's events | Planned |
| `/` and `/?mode=tv` | Preview shell | Mock entry and TV preview | Implemented HTTP routes/query |
| `/review` | Developer review report | Render/check report, not app navigation | Implemented redirect to `/artifacts/review.html` |

Real native deep links must resolve these destinations through an authenticated route layer; do not assume path names alone implement routing. Browser Back/history/deep-link refresh support is still a prototype gap. Invalid, missing or unauthorized identities show a safe unavailable screen with Back/Home, not a crash or leaked metadata.

### Back, focus and context

- Back closes the topmost menu/track picker, then dialog/detail/player, then returns to its originating screen. It does not always jump to Home.
- Preserve origin screen, search query, filter, scroll offset, row/item identity and selected season. Restore focus to the opener or nearest remaining item if the opener was removed.
- A network update must not replace the entire focused screen or close an open picker. Update relevant data without stealing focus.
- Opening a detail from a request or notification still remembers that origin.
- Native app background/foreground must retain intended navigation and revalidate authorization/freshness.
- Web modal focus remains contained; native equivalent follows platform modal/accessibility behavior. Escape/Back is not a destructive cancel command.

## 2. End-to-end flows

### F01 — Launch, connect and enter

1. Show an immediate stable shell while checking the local user session.
2. With a valid session, restore the authorized last viewing context or Home and refresh data.
3. Target: phone/tablet opens connection/sign-in; TV offers phone pairing with a manual fallback. Current TV alpha only has direct manual sign-in; do not display a nonfunctional pairing action. Production cannot silently use the sample profile.
4. Validate server reachability and credentials separately. Wrong credentials, unreachable Pi and unsupported version have different explanations.
5. Map authorized identity to Jellyfin and request permissions before exposing data or enabling requests.
6. On success, continue the original deep link if present; otherwise Home.
7. If offline with a previous session, show only permitted cached metadata with freshness labels. Cached data is not authorization to play or mutate inaccessible services.
8. If protected storage cannot be opened, preserve its bytes and keep viewing/sign-in closed. Show Retry saved connection before offering Remove saved connection; do not show a replacement credential form as if no session existed.
9. Removal requires a native confirmation naming its exact scope: the device's saved sign-in/service credentials, not media, requests, server accounts or server-side credential revocation. Back/Keep connection cancels without a write; TV defaults to Keep and restores focus to the removal opener.
10. After confirmed removal, verify that platform storage returns no session before enabling fresh sign-in. A failed/unverified removal retains removal intent: Retry removal must not restore the old viewer, even if its credentials become readable again. TV focuses Sign in again on the verified outcome before mounting text fields, preventing an unexpected keyboard from obscuring the result. Phone shows the outcome above its sign-in fields. Preferences/device identity are not an app-data reset.

Protected session serialization uses the common `SessionCodec.maxEncodedBytes` budget (65,536 UTF-8 bytes for the whole encoded session). Reject an oversized replacement before creating a key or writing credentials. Invalid UTF-8, oversized legacy plaintext and cryptographic read failures preserve saved bytes and enter protected-storage recovery, never an empty-account/sign-in state.

Current removal intent is model-local, not a durable sign-out tombstone across process death. Underlying Keychain/Keystore availability or invalid-key faults remain separate from recovering a malformed session envelope. Apple confirmation is source-only until actual platform acceptance; see [failure validation](FAILURE_VALIDATION.md).

Acceptance: no multi-service credential prompts in daily viewing; no bypass of identity/permissions; Cancel/Back works; secrets are not rendered or logged. Planned, not implemented in the mock.

### F02 — Browse, inspect and play an available movie

1. Select a card on Home/Discover/My List.
2. Open detail with the same title identity, actual availability and the correct origin context.
3. Offer Resume when valid unfinished progress exists, otherwise Play. Do not manufacture progress for a new title.
4. Negotiate with Jellyfin using actual client capabilities, permitted media sources and selected tracks.
5. Start the native player and report session start only when playback actually starts.
6. Persist actual position during playback and on pause/background/stop using Jellyfin's expected session protocol.
7. On Back, exit cleanly, report stop, release resources and restore detail or the originating browse item.

Title-detail refresh retains its summary while loading. Failure offers Retry details without resetting the browsing origin. Back cancels the read, late results cannot reopen it, and a delayed response must not overwrite newer local playback/favorite changes. Optional chapters load independently of first picture and only belong to the active playback lifetime. Unknown conversion method remains unknown; protocol reporting must not infer Transcode from a presentation string or a Direct Stream capability flag alone.

Errors: item deleted, access revoked, source unreachable, unsupported format, decoder failure and network interruption need distinct recoverable paths where known. No indefinite spinner or silent forced restart. Mock covers interaction simulation only.

### F03 — Search and inspect unavailable content

1. Focus search through Discover or the header search action.
2. Debounce input and cancel/ignore obsolete queries; never show results for an older query under newer text.
3. Search both authorized library and requestable catalog; deduplicate by provider identity plus media type.
4. Keep library results usable when catalog search fails, and mark that failure separately.
5. Open missing content with Request or an existing-request status. Back returns to the same query/filter/scroll position.
6. If no matches, explain the search outcome and offer changing the query/filter; do not conclude no torrent exists.

Catalog search and release search are different. A title can exist in Discover while no acceptable torrent is available.

### F04 — Save and remove a bookmark

1. Use My List from a detail/card action.
2. Update only this user's bookmark state. Use an idempotent operation.
3. Show the selected/check state and a short status announcement without stealing focus.
4. If persistence fails, restore prior state and offer retry.
5. Removing the current card restores focus to a nearby card or the empty-state action.

Acceptance: no Seerr/Radarr/qBittorrent write occurs; availability changes do not remove the bookmark; data remains private to the profile. Current mock persistence is local to one browser.

### F05 — Request a missing movie or series scope

1. Detail checks for an existing authorized request and current availability.
2. Movie: clearly identify the title. Series: explicitly select supported seasons/episodes; show which are already available/requested.
3. Explain approval requirements and the configured quality policy if it affects the decision. Do not expose tracker choices as a mandatory viewer task.
4. Submit directly to Seerr as the authorized viewer. Prevent duplicate client submissions and reconcile uncertain acknowledgments through Seerr's existing request identity/policy; do not invent unsupported idempotency-key semantics.
5. While submitting, prevent duplicate taps and show a busy action. If submission times out, reconcile by key/request identity before retrying.
6. On acknowledgment, show Request received or Waiting for approval. Do not advance to downloading without evidence.
7. Open the journey or allow the viewer to return to browsing. The request remains visible in Requests.
8. If denied, disallowed, duplicate, invalid or unavailable, show the actual reason and permitted next action.

Mock simplification: a series request means season 1. Production requires the chooser above; copying that shortcut into live integration is a defect.

### F06 — Follow request to ready

1. Seerr records the request and required approval.
2. After approval, Radarr/Sonarr adds or monitors the item under existing policy and starts search where applicable.
3. Prowlarr/indexers return releases or explicit search errors. Radarr/Sonarr evaluates quality, language and release rules.
4. The library manager submits an acceptable release to qBittorrent and records its download identity/hash.
5. Observe actual transfer state, bytes, rate and ETA if meaningful. Preserve progress during pause/stall/disconnection.
6. After transfer completion, wait for Radarr/Sonarr file validation and import. Report import errors distinctly.
7. After import, wait for Jellyfin to scan and expose the authorized playable item/source.
8. Mark Ready only after that evidence. Offer Play and deliver a ready event through configured notification channels.
9. Keep subtitle acquisition as a separate track/readiness dimension; do not silently block all video for a missing preferred subtitle.

The six UI checkpoints group the steps as request, library manager, search/selection, download, import and Jellyfin. They are logical evidence checkpoints, not guaranteed one-to-one HTTP calls. Partial/parallel jobs must not be flattened into false certainty.

### F07 — Investigate and recover a problem

1. Request card shows a clear status, preserved progress and View journey.
2. Journey opens with the current explanation and relevant next action above the timeline.
3. Evidence names source service, observed time and concrete sanitized facts. If cause is inferred, label it as an inference rather than a confirmed error.
4. User chooses an authorized cause-specific action. Show acknowledgment/busy state, not instant success.
5. The client issues only a supported, authorized command to the responsible existing service and waits for fresh observations. Repeated taps do not create repeated downloads. Do not add a Starfish server or embed broad service keys to enable this path.
6. Record the attempted recovery and outcome in history, preserving prior failures.
7. If the underlying cause persists, retain the issue and give a useful explanation. Escalate to in-app owner diagnostics when the viewer cannot fix permissions, indexer credentials or storage configuration.
8. Back returns to the same request filter/card without clearing the request.

A retry does not lower quality, bypass approval, delete files, remove a torrent or alter seeding policy unless a separately authorized, clearly described action explicitly does that.

### F08 — Series continuation and next episode

1. Detail identifies actual season/episode order and availability, including specials where supported.
2. Each episode has its own Jellyfin item ID, progress and selected source. Never store one progress percentage for an entire series.
3. Play/Resume the selected available episode; request only the missing scope when appropriate.
4. Near completion, show the available next episode and a cancellable countdown only if autoplay is enabled.
5. If autoplay is disabled, show an explicit next action. If next episode is absent, offer its request/status instead of starting a nonexistent source.
6. Starting the next episode creates its own session and progress; retain the previous episode's state.
7. Honor completion and next-up behavior consistent with Jellyfin. Do not invent a fixed “watched at 90%” rule without agreeing and documenting it.

Common completion/report callbacks belong only to the **current playback instance**. Matching item/source/session descriptor values do not make a disposed player's delayed end event current; such an event must not mark its replacement played, erase resume or emit a Stop. Common-model regression tests cover this lifetime distinction. This does not imply all native delayed-event/interruption paths have runtime acceptance.

Player/completion headings use common `MediaItem.playbackTitle` to retain known series, season/episode/range and episode name; the series-only browse title is not sufficient to identify the episode being watched. Native countdowns run only while active/resumed: leaving the foreground cancels the running timer, returning starts a fresh five seconds, and explicit Cancel suppresses autoplay for that playback even after another foreground return. No episode negotiation may occur while stopped or merely because autoplay is off. Starting the next available episode must preserve the first episode's completed state and send its Stop before the next item's independent Start/source/session.

The browser mock uses a series-level progress entry and simulated episodes. The native TV app uses actual Jellyfin episode IDs, season-scoped paging and per-episode progress. Its first next-episode implementation prompts at the actual end, supports cancellable opt-in autoplay for a consecutive episode, and asks for confirmation across seasons. Near-credits prompting, real-device lifecycle verification and direct missing-episode acquisition linkage remain outstanding. See [TV implementation details](TV_FIRST.md#series-playback-implementation).

### F09 — Audio and subtitle selection

1. Read actual tracks from the selected Jellyfin media source.
2. Apply the user's preference only if a matching supported track exists; otherwise disclose the chosen fallback.
3. Offer available tracks with language, forced/SDH and codec information only where useful. Include subtitle Off.
4. On change, apply through the player/renegotiation path and preserve position. Save preference separately from the title-specific track choice.
5. Jellyfin delivers both video and subtitles. Read its negotiated subtitle delivery URLs and authenticate using the current viewer. Do not require a separate subtitle service or fetch media files directly from the Pi filesystem.
6. If the desired subtitle is missing, explain that Jellyfin has not exposed it. A future acquisition action may use Jellyfin's supported provider APIs only when configured and permitted for that viewer. Confirm the exact item/episode/source and fresh Jellyfin tracks before reporting success; do not compete with existing subtitle automation.
7. Provider quota, no match, sync mismatch and unsupported subtitle formats have distinct outcomes. Continue video with a clear fallback option where possible.

Text subtitle selection may avoid Pi burn-in transcoding; never promise that every ASS/PGS track can be rendered directly on every client. The mock changes labels/preferences only. The native client now consumes Jellyfin's external SRT/WebVTT/ASS/SSA delivery metadata, applies the source's viewer-specific default index and offers Media3 track selection plus Off. SRT rendering, Off/re-enable and position-preserving changes were tested in the AVD using Sahara while video stayed DirectPlay. Missing tracks are explained without blocking video. Separate global preference editing, advanced forced-track presentation, image-subtitle renegotiation and provider acquisition remain unfinished.

### F10 — Network loss, stale state and resume

1. Distinguish device offline, Pi unreachable and one downstream service failing.
2. Keep permitted cached metadata visible with its age. Do not label previously playable media “deleted” solely because a request failed.
3. Preserve query, list, request context and last-known progress. Disable actions that require an unavailable service with a clear explanation.
4. Player handles transient interruptions according to the media engine and bounded retry policy; do not fabricate play progress while buffering.
5. On reconnect, revalidate identity and reconcile current service state before changing availability or reenabling a destructive action.
6. Conflicting observations use documented authority/freshness rules. Do not let a delayed old response move a ready request backwards.

Current native validation: offline/refused/timeout responses retain permitted cached rows and original timestamps; an empty failed fetch says unavailable, not empty. Foreground non-player return refreshes under the existing successful-load throttle. Requests retains its page across ordinary background return. Actual force-stop and a controlled app crash retain encrypted sign-in but cold-relaunch Home, not the exact prior destination. In-memory playback reporting now coalesces pause/resume and heartbeats with ordered Start/Stop and a finite pending-session cap; see the [reporting policy](PERFORMANCE.md#bounded-playback-reporting). There is still no durable local playback journal/report outbox, so unsent progress is not crash-safe. See [failure validation](FAILURE_VALIDATION.md) and the [state-machine inventory](STATE_MACHINES.md). These are implementation limits, not weaker target requirements.

### F11 — Notification and deep-link entry

1. Receive a deduplicated authorized event with a stable title/request/episode identity.
2. If the app is closed, opening it restores authentication then resolves the destination.
3. Ready event opens the playable title/episode; issue event opens its journey.
4. If access changed or the item disappeared, show a safe unavailable destination with Back/Home.
5. Denied push permission does not prevent in-app request access. No promise of background notification until actual delivery is configured.

### F12 — Owner setup and diagnostics

1. Verify owner authorization and read existing configuration before changing it.
2. Connect Jellyfin first, then request services and optional subtitle integration.
3. Test reachability, credentials, versions and permissions independently; display scoped results.
4. Confirm root folders, download categories, bind mounts/path mappings, free space and import permissions on the Pi/NVMe.
5. Verify a client-reachable media URL from phone and TV, not merely a server-to-server URL.
6. Keep user-supplied service credentials in encrypted, profile-scoped platform storage, not plaintext SQLite. Never embed keys in the APK; mask diagnostics and allow revocation.
7. For repairs, explain the exact intended action and consequence; preserve existing media and service policy.
8. Return to the original request/viewing task after setup or repair.

### F13 — Preview and development review

1. Open `/` or `/?mode=tv`; clearly identify sample mode.
2. Fixture requests can be advanced or switched via Try a different outcome. Every diagnostic/rate/timestamp remains sample data.
3. Reset demo clears only sample browser state and restores fixtures.
4. Build regeneration updates `preview.html`; direct edits to that file are discarded.
5. `/review` is developer evidence, not a normal viewer destination. Report which artifact was rendered, which tests passed and whether screenshots were inspected.

## 3. Acquisition state matrix

Current state names are from `src/model.js`. “Planned” rows must be implemented deliberately before live integration rather than mapped silently into a generic failure.

| State | Required evidence | Display / primary action | Forbidden inference or mutation |
|---|---|---|---|
| `requested` | Request acknowledged by Seerr | Request received / View journey | Do not claim search started |
| `approval` | Approval policy says pending | Waiting for approval / View journey; owner approval where allowed | Never auto-approve as a retry |
| `search_queued` — native | Correlated queued Radarr command | Search queued / View journey | Acknowledgment does not prove execution |
| `selecting` — native | Completed correlated search with successful known hit counts from all mapped sources | Releases found / View journey | Hits do not establish acceptance or rejection |
| `search_error` — native | Correlated command failed | Search needs attention / Scoped search again when permitted | Preserve the request; do not restart transfers blindly |
| `searching` | Search command/query in progress | Finding a release / View journey | Empty current results are not completed no-results |
| `not_found` | Completed search, relevant indexers healthy, zero releases | No torrent found yet / Search again | Do not infer from empty queue, timeout or partial source failure |
| `rejected` | Releases returned, all candidates rejected with reasons | No suitable release / Review reasons, permitted search retry | Do not blame Prowlarr for Radarr quality decisions or lower policy silently |
| `indexer_error` | Relevant source errors/timeouts/auth failures | Search temporarily unavailable / Retry search or owner diagnostics | Do not say the movie has no torrent |
| `downloading` | Correlated active download | On its way / View journey; Pause if permitted | No fake speed, percentage or ETA |
| `stalled` | Explicit stalled state or bounded observed lack of transfer with context | Download has stalled / Resume/recheck only when appropriate | Do not delete existing data or claim zero peers forever |
| `paused` | Correlated paused/stopped download state | Download paused / Resume | Paused is not failed |
| `preparing` | Transfer complete, import not confirmed | Adding to your library / View journey | Do not enable Play yet |
| `import_failed` | Specific validation/import error | Download finished; import needs attention / Diagnostics or Retry import | Do not redownload if the existing file may be usable |
| `scanning` | Import confirmed, Jellyfin item/source not yet ready | Almost ready / View journey | Do not assume filesystem presence proves playback |
| `ready` | Fresh authorized Jellyfin item with usable playback evidence | Ready to watch / Play | Do not use Seerr availability or download 100% as the sole authority |
| `unknown` | Missing/stale/conflicting observations | Status unavailable / Check again | Do not replace last-known progress with zero or present old evidence as current |
| `failed` | Unclassified failure with preserved source context | Needs attention / Inspect then targeted retry | Generic fallback must not hide available specific reasons |
| Denied — planned | Explicit request denial | Request not approved / View decision | No retry bypassing owner policy |
| Cancelled — planned | Confirmed cancellation | Request cancelled / Request again if allowed | Cancelling a request does not imply deleting downloaded media |
| Not yet released — planned | Reliable release/availability metadata | Not available yet / Monitor or request if supported | No fabricated release date or ETA |
| Storage blocked — planned | Explicit low-space/quota/write failure | Not enough space / Owner storage diagnostics | No automatic deletion of library content |
| Partial series — planned aggregate | Episode-level mixed states | Some episodes ready / Choose episode | Never mark the entire requested season ready because one file arrived |

### Transition and data rules

- Actual observations drive live state. The mock's advance button is not a production scheduler.
- Retries retain request identity, media scope, history and useful bytes; they operate on the failed stage.
- Concurrent/old events are ordered by source identity, revision/event ID and freshness where available. Reconcile after restarts.
- Use `{mediaType, providerId}` and mapped internal IDs. A title string is not a reliable join key. Model episodes and multiple editions separately.
- Keep request acceptance, approval, release search, torrent transfer, import, library visibility and subtitles as distinct facts. A normalized display stage summarizes them; it must not erase the underlying evidence.
- Record source, observed time, last-successful observation, raw safe status code, correlation IDs and retryability. Redact secrets before retaining/displaying raw error context.
- Percent is bytes received divided by known total, clamped to 0–100. Unknown total means no determinate percent. ETA is optional and disappears when not meaningful.
- Unrelated service outages do not invalidate a fresh confirmed playable Jellyfin item. Conversely, stale readiness must be labeled/revalidated rather than promised as current.
- Keep user-visible errors durable on the relevant screen. A disappearing toast alone is insufficient for a failed request or playback.

## 4. Production readiness path

A request's minimum successful chain is: authorized request acknowledgment → approval if needed → monitored media identity → accepted release/download identity → transfer completion → successful import → Jellyfin scan/item identity → authorized playback negotiation. Validate each edge with evidence in integration tests. A mock that walks six labels is not evidence that this chain works.
