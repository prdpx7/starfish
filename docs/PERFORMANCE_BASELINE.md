# Local Android TV performance baseline

Measured on 2026-11-06. This is a debug emulator baseline for repeatable local comparisons, not a release performance gate or physical-TV result.

## Results

Both accepted passes used the same APK. Each has ten startup samples, ten foreground samples and one 122-event scrolling workload.

| Measurement | Pass A | Pass B |
|---|---|---|
| Process-cold activity startup median / p95 | 486 / 531 ms | 496.5 / 529 ms |
| Foreground return median / p95 | 46 / 47 ms | 45.5 / 61 ms |
| Scroll frame histogram p50 / p95 / p99 | 7 / 17 / 18 ms | 8 / 17 / 18 ms |
| Janky frames / rendered frames | 3 / 674 (0.45%) | 3 / 676 (0.44%) |
| Total PSS after scrolling | 94.3 MiB | 101.6 MiB |
| Java / native heap PSS | 10.1 / 30.9 MiB | 10.1 / 38.4 MiB |
| Scroll metadata / artwork HTTP requests | 0 / 30 | 0 / 30 |

Startup medians differed by about 2.2%; both passes recorded 0.44% janky frames and the same 17 ms frame p95. These are repeatability observations, not before/after improvements. Memory varied by 7.3 MiB; a pair of snapshots cannot distinguish normal allocator/GC timing from sustained growth.

The Android “High input latency” counter was 704 and 755, respectively. These counts are not measured per-key latency samples and must not be converted into input latency percentiles. The separate traces are retained for investigating input scheduling; actual input-to-focus timing still needs instrumentation. The SwiftShader environment and injected keys do not establish physical-remote responsiveness.

Each pass made 39 metadata and 35 artwork requests in total. The scrolling phase made no metadata requests and fetched 30 newly encountered artwork URLs, totaling 21,390 response-body bytes. Both ended on the expected library row without a refresh error; screenshots were opened and inspected.

Raw accepted evidence is in `artifacts/benchmark/final-a/` and `artifacts/benchmark/final-b/`: `results.json`, `gfxinfo.txt`, `meminfo.txt`, `requests.json`, startup outputs, screenshots, XML and `scroll-trace.atrace`. These ignored local artifacts contain synthetic fixture data. APK SHA-256: `496f83735090dd929f70d21a65dd581e064ff4dd9e56ad00b4fd871c82b82796`. Harness SHA-256 at measurement: `e65ef350190281c579b11cf08260976a3c524de82155aa62d53476e161287ed6`.

Earlier smoke/diagnostic runs are excluded. Screenshot inspection exposed partial refreshes; diagnostic logs identified unexpected HTTP stream closure. Persistent HTTP/1.1 fixture connections resolved this, and the accepted runs contain all 39 expected metadata responses with no unexpected routes. No app retry-policy change was made.

## Method

`scripts/benchmark-tv.py` refuses devices other than an emulator named `finesse-tv`. It installs the separate `dev.starfish.tv.benchmark` application and its test APK, resets only that disposable package, and seeds an encrypted synthetic viewer through instrumentation. The normal Starfish package, credentials and cache are not modified. The harness stops its app, removes its ADB reverse mapping and closes the fixture server on exit; it leaves the AVD running.

The benchmark variant inherits debug configuration: unminified, debuggable, debug-signed, without a baseline profile. The fixture contains 40 movies, eight resume items, 12 favorites and small synthetic 320×180 PNG artwork. HTTP stays on PC loopback through ADB reverse, without injected delay or Pi access. This is deliberately a lightweight, reproducible corpus; it does not represent a large production image library.

Each pass resets fixture data, performs three unmeasured process starts, then measures ten process-cold launches with warm disk/metadata/artwork caches and ten foreground returns. `am start -W` TotalTime records activity startup, not time to useful cached/live content. Foreground WaitTime records ActivityManager completion, not input-to-focus latency or activity recreation. Ten samples do not establish a stable tail estimate; nearest-rank p95 is the maximum here.

The scrolling workload sends 122 D-pad events, moving through Continue watching and Recently added, with 120 ms requested pauses between events. Events are injected from one device shell, with no selection or playback. `gfxinfo` is reset immediately before this workload. Its histogram and jank counters cover the full workload. Detailed `framestats` cover only Android's recent-frame ring buffer and must not substitute for the full-run distribution. A separate short pass captures an `atrace` trace so tracing overhead is excluded from the measured workload.

The harness saves APK identity, Git revision and tracked-diff digest, host/AVD configuration, individual startup observations, full frame histogram, recent frame samples, memory PSS, request paths/body-byte counts, screenshots, UI hierarchies and trace. Requests/body bytes are fixture-server observations, not complete network-wire bytes. Snapshot memory does not prove a leak-free plateau or measure GC/allocation rates.

## Reproduce

Start the existing `finesse-tv` AVD without clearing its data. These measurements use API 31 x86, 1920×1080, density 320, four virtual CPU cores and SwiftShader with Vulkan disabled. The host is an AMD Ryzen 9 9950X. Keep renderer, build, corpus and competing host load equivalent for comparisons.

Build the isolated app and instrumentation:

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :apps:tv:assembleBenchmark :apps:tv:assembleBenchmarkAndroidTest -PtestBuildType=benchmark
```

Run a pass with a new output directory:

```sh
python3 scripts/benchmark-tv.py --output artifacts/benchmark/comparison-1
```

The output directory must not already exist. The script requires a booted AVD and does not restart it. Use `--serial` if its emulator serial differs. Inspect both screenshots and the raw evidence before accepting results; fixture refresh errors and unexpected HTTP routes reject a run.

## Remaining measurement coverage

Release/profileable builds, Macrobenchmark/Baseline Profiles, first useful cached/live content, measured input-to-focus latency, sustained heap/GC/allocation work, real artwork corpora, media startup/seek/rebuffer/decoder selection, network fault profiles and physical-TV measurements remain open. No improvement claim can be made without equivalent before/after runs.
