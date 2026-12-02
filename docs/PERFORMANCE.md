# Performance policy

Speed is an implementation requirement, not a marketing claim. Optimize the observed bottleneck. Code must remain readable; add a layer only when it removes repeated work, isolates a real platform boundary or makes an invariant testable.

## Code review rule

Every function must earn its place by implementing behavior, removing repeated work, enforcing an invariant or isolating a platform/service boundary. Keep the data flow visible. Remove unused paths and pass-through abstractions; comments explain a non-obvious reason rather than narrating the code. Prefer a bounded, understandable operation over a framework for hypothetical scale. Document the real limits and measure before adding complexity.

For every fetch, identify its consumer, trigger, freshness, cancellation and upper bound. For every state shown, identify its authority and evidence. For every recovery button, identify the permitted command and the observation that confirms its result. Streaming-service familiarity guides the interaction; it does not substitute for measurements or imply knowledge of Netflix's internal implementation.

## Fetch and display

- Draw the shell immediately. Render permitted cached screen data before revalidation; show freshness/errors without tearing down the screen.
- Reuse connections and one client. Bound concurrency; deduplicate concurrent loads for the same identity. Cancel obsolete search/details work using structured coroutines.
- Fetch summary projections and bounded pages. Get detail/tracks when entering detail/playback, not for every poster. Debounce typed searches and discard older responses.
- Fetch on meaningful screen/session/foreground events, with freshness thresholds. Focus movement alone must not refetch rows. No periodic whole-library reload.
- Prioritize visible artwork, then at most a small adjacent window. Request Jellyfin images at actual display dimensions. Bound memory/disk caches and invalidate on user/server change. Never decode full-size posters on the UI thread.
- Keep progress updates isolated to their visible component; do not rebuild/recompose the catalog for every playback tick. Use stable item keys and immutable screen values.
- Initial policy targets (tune with measurements): library/episode page 40 items; successor lookup two summaries; up to 3 independent home requests; home metadata freshness 60 seconds; search debounce 300 ms; no background request polling while the UI is stopped. Active request monitoring will use events plus bounded reconciliation, with backoff on failures.

## Client-local cache policy

The user approved better caching and purge behavior, not a larger frontend or a new backend. Use [client-only architecture](CLIENT_ARCHITECTURE.md). The TV client now uses bounded SQLite metadata caching; encrypted sessions and small per-profile preferences remain separate. Its implemented limits and unverified measurement boundaries are in [implementation status](IMPLEMENTATION_STATUS.md).

- Key metadata, pages and observations by backend origin, authorized profile and stable media/query/scope identity. Never reuse another profile's private data.
- Cache compact summary projections. Load detail, source/track metadata and playback negotiation on entry or explicit action, not per poster.
- Display retained metadata promptly with its freshness; refresh stale visible scopes, deduplicate concurrent reads and ignore obsolete responses. A failed refresh retains useful stale data, not a false empty state.
- Replace successfully refreshed page membership transactionally; do not append indefinitely or treat one page as a complete library. Remove confirmed deletions, but do not delete cached data merely because a backend read failed.
- Every persistent cache needs age and entry/byte bounds plus eviction. Keep only a small active working set in memory, not a second whole-library catalog. Define concrete caps with the implementation and validate them in tests.
- Keep artwork in its own bounded disk/memory cache. Request suitable dimensions and use backend artwork revisions/tags for invalidation.
- Purge profile/server cache on explicit removal or logout, cancel its in-flight work, and prevent late replies from restoring purged data. A clear-cache action must not delete bookmarks/preferences or change backend media/watch state.
- Keep durable user choices separate from evictable metadata. Credentials remain in platform secure storage, never plaintext SQLite. Cached availability does not authorize Play or mutations; revalidate through existing services.
- No whole-library preloading, unbounded history or hidden-screen background polling. Keep database I/O, decoding and cleanup off the main thread.

## Playback and rendering

The [heavy-4K source comparison](TV_4K_REVIEW.md) inspects released Jellyfin Android TV's default player and Starfish's exact Media3 defaults. Current status: native hardware-capable foundation, **no sustained heavy-4K performance certification**. Bounded Android runtime analytics and conservative decoder-derived capability restrictions are now implemented in the local candidate (see handoff); output negotiation, installed-server acceptance and sustained target-device measurements remain open. Do not copy large-buffer constants as a presumed optimization. TV Details → Measurements shows an on-demand, per-playback snapshot; counters freeze at close and no production logs/frame history/URLs are retained. Completed-load bytes exclude in-flight data and cannot establish network throughput; decoder names cannot establish hardware/HDR output. Rebuffers exclude initial load, seeks, pauses and suppression; skipped buffers are distinct from dropped buffers.

- Prefer hardware-accelerated UI and device-supported hardware decoding. Inspect codec support and actual decoder selection; a software fallback can consume more resources and is never assumed equivalent.
- Negotiate direct play/remux/transcode from actual source/track/device facts. Do not move an avoidable subtitle burn-in cost onto the Pi. Unsupported formats get an explicit fallback/error.
- No networking, disk reads, JSON parsing or bitmap work on the main thread. Lazy rows/grids retain stable focus and avoid expensive per-frame allocation.
- Stop obsolete requests, polling, sessions and player resources on lifecycle transitions. Do not keep hidden players or duplicate HTTP clients alive.

## Bounded playback reporting

Implemented on 2026-11-03 in `PlaybackReports.kt`, used by `LibraryModel.report` and the native player (S07 / F02, F08, F10 / N18).

- One coroutine sends one HTTP request at a time. A conflated wake signal does not allocate a new job per pause, resume or heartbeat.
- Keep at most four pending session records, plus the in-flight request. Each record retains Start, one latest progress value and optional Stop. Playing URLs/headers remain memory-only.
- Coalesce pause/resume and periodic progress into the same latest-value slot. Arrival order wins, not maximum position: an intentional rewind must survive.
- Stop supersedes unsent progress and follows any in-flight request. It retains the exact final position; a newer session cannot overtake it.
- On rapid player replacement, close a previously started session using its last observed position if no explicit Stop arrived. At capacity, discard the oldest entirely unsent intermediate session, including its Start/Stop together. Preserve the Stop for any already-dispatched Start; do not invent successful delivery for skipped sessions.
- Ignore progress/Stop before actual playback Start, duplicate Start/Stop and callbacks from a replaced player. Logout discards queued work and cancels the sender; ViewModel disposal cancels it through structured concurrency. A request already received by the server cannot be undone by cancellation.
- Reporting failures do not interrupt video and are not automatically retried. This is **not a durable outbox**: crashes, logout, skipped sessions and failed acknowledgements can lose unsynchronized progress. Jellyfin remains authoritative; durable checkpoints and cross-device conflict handling remain follow-up work.

Deterministic stress tests cover 10,000 pause/resume updates and 1,000 rapid title changes. Real Ktor/OkHttp tests exercise a blocked report, 2,000 coalesced updates, the exact final Stop and viewer changes. These establish ordering/bounds under those scenarios, not measured TV latency or crash durability. See [failure validation](FAILURE_VALIDATION.md).

## Measurement and gates

A repeatable debug AVD startup/scroll/memory baseline now exists. See [local benchmark method and results](PERFORMANCE_BASELINE.md) and `scripts/benchmark-tv.py`. It uses an isolated package and synthetic loopback data; release builds, useful-content timing, input-to-focus latency and playback performance remain separate work.

Follow the [PC/AVD-first workflow](TV_FIRST.md#pcavd-first-development-and-validation). Build the measurement harness, investigate bottlenecks and compare changes locally first; do not block continuity, native UX or performance development on physical-TV access. Record PC/AVD configuration, build type, content and network conditions, and compare equivalent runs. Emulator results establish local behavior and regressions, not achieved physical-TV latency, decoder support or frame pacing. Hardware-specific validation remains a release checkpoint.

Capture release/profileable builds on the actual TV: cold/warm startup, time to first useful cached/live content, input-to-focus latency, frame-time/jank distribution during rapid D-pad scrolling, heap/GC, request counts/bytes, artwork decode work, playback startup/seek/rebuffer and decoder choice. Use Android tracing/profiling, Macrobenchmark/Baseline Profiles and frame instrumentation where supported. Establish repeatable corpora and network conditions before comparing changes.

At 60 Hz, a frame has about 16.7 ms. That is a scheduling budget, not an achieved benchmark. No stalls should be accepted solely because averages look good; inspect tail latency and dropped frames. Publish measured results with device/build/content/network context. Emulator tests cannot establish real hardware decoder or TV performance.

The Bun installation article motivates reducing repeated work, allocation/copying and unnecessary I/O, and choosing representations from profiling. It does not prove that package-manager bottlenecks or optimizations apply to Android playback. Do not buffer entire videos or rewrite working code in native code on that analogy alone. Reference: [Behind the Scenes of Bun Install](https://bun.com/blog/behind-the-scenes-of-bun-install).
