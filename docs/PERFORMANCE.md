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

## Playback and rendering

- Prefer hardware-accelerated UI and device-supported hardware decoding. Inspect codec support and actual decoder selection; a software fallback can consume more resources and is never assumed equivalent.
- Negotiate direct play/remux/transcode from actual source/track/device facts. Do not move an avoidable subtitle burn-in cost onto the Pi. Unsupported formats get an explicit fallback/error.
- No networking, disk reads, JSON parsing or bitmap work on the main thread. Lazy rows/grids retain stable focus and avoid expensive per-frame allocation.
- Stop obsolete requests, polling, sessions and player resources on lifecycle transitions. Do not keep hidden players or duplicate HTTP clients alive.

## Measurement and gates

Capture release/profileable builds on the actual TV: cold/warm startup, time to first useful cached/live content, input-to-focus latency, frame-time/jank distribution during rapid D-pad scrolling, heap/GC, request counts/bytes, artwork decode work, playback startup/seek/rebuffer and decoder choice. Use Android tracing/profiling, Macrobenchmark/Baseline Profiles and frame instrumentation where supported. Establish repeatable corpora and network conditions before comparing changes.

At 60 Hz, a frame has about 16.7 ms. That is a scheduling budget, not an achieved benchmark. No stalls should be accepted solely because averages look good; inspect tail latency and dropped frames. Publish measured results with device/build/content/network context. Emulator tests cannot establish real hardware decoder or TV performance.

The Bun installation article motivates reducing repeated work, allocation/copying and unnecessary I/O, and choosing representations from profiling. It does not prove that package-manager bottlenecks or optimizations apply to Android playback. Do not buffer entire videos or rewrite working code in native code on that analogy alone. Reference: [Behind the Scenes of Bun Install](https://bun.com/blog/behind-the-scenes-of-bun-install).
