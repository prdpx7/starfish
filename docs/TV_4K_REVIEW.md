# Heavy 4K playback: Jellyfin source comparison

2026-11-16. Requested by the user; read-only source review, not a playback benchmark. Starfish's newly installed TV build is `65d7199f1abcdc07b0d190d2273cc72179add62dabd763d0945ce768353fca31`. No performance-setting change or heavy-video playback was performed during this review. The user has the physical remote.

## Implementation follow-up (local candidate, not installed)

The user subsequently authorized implementing measurements and tighter capability policy. See [handoff](HANDOFF.md#playback-measurements-and-conservative-capability-policy--2026-11-16) for current code, evidence and exact APK. `PlaybackDiagnostics.kt` now records bounded in-memory session observations; TV Details → Measurements provides a snapshot with D-pad scrolling and fixed close action. `DeviceProfile.kt` uses single-decoder size/profile/level/bit-depth/HDR restrictions and conditional UHD frame rates; queries run at negotiation, not Home startup. Server condition names/semantics were checked against Jellyfin **10.11.9** source (`artifacts/tv-playback-performance/ConditionProcessor.cs` and adjacent files), not tested against a live negotiation corpus.

218 matching unit results and 43 native AVD executions pass. Real decoder/seek callbacks are observed on a **720p/15fps software-decoded fixture**, not sustained 4K. Buffers, bitrate ceilings, Media3 and decoder fallback are unchanged. Audio output, full tier/profile policy, actual selected output mode, server decisions, hardware performance and human HDR/audio/A-V-sync confirmation remain open. Candidate is not on Sony; the following comparison records the original **installed-build audit**, not an assertion that diagnostics are still absent from local source.

## Verdict

**Starfish has a plausible native playback foundation, but sustained heavy-4K performance is unverified.** It is not defensible to call it performant or to declare it incapable of 4K without measurements. Our capability negotiation and observability are materially less complete than Jellyfin Android TV's. The recent visual improvements do not prove decoder throughput.

Reference is released Jellyfin Android TV **v0.20.0**, commit `45c52925661ff51427cea46ebabcd3de656276cc`, in `artifacts/research/jellyfin-androidtv/`. Review concentrates on the **default player**, not the disabled-by-default rewrite. Media3 1.8.0 source used to verify Starfish defaults is saved under `artifacts/research/media3-1.8.0/`. Neither upstream checkout was modified or deployed.

## What actually decodes the video

Both clients use this general pipeline:

`Jellyfin-negotiated stream → HTTP / extractor → Media3 sample queues → Android MediaCodec decoder → native video surface → display`

Hardware decoding, when actually selected and supported, runs on the device's codec hardware. Compose draws UI over the video; it does not decode a movie into a series of UI bitmaps. Starfish uses Media3 `PlayerView`, whose default surface is **SurfaceView**; the released Jellyfin default player also embeds PlayerView without overriding that default. Do not diagnose our Compose UI as inherently forcing CPU decoding or a TextureView copy path.

Jellyfin does not implement a magic, universally faster 4K decoder. Its advantage is the negotiation, output handling, recovery and compatibility work around the engine.

## Source-backed differences

| Concern | Released Jellyfin implementation | Starfish at initial installed-build audit | Consequence |
|---|---|---|---|
| Decoder construction | `VideoManager.java` configures `DefaultRenderersFactory`, enables decoder-initialization fallback, and enables available extension renderers; preference can prefer extensions. | `PlaybackPlayer.kt` uses default `ExoPlayer.Builder`; no explicit decoder fallback policy or extension package. | Initialization recovery is less complete. Enabling fallback alone is not a throughput optimization: the next decoder can be slower/software. |
| HEVC / 10-bit / HDR | `MediaCodecQuery`, `HevcCodecCapabilities` and `deviceProfile.kt` inspect profile/level, Main10, specific Dolby Vision/HDR10/HDR10+ capabilities and build conditional server profiles. Known Fire TV/Shield defects have explicit handling. | `DeviceProfile.kt` checks MIME presence and maximum dimensions, capped at 3840×2160. No equivalent profile/level/bit-depth/HDR restrictions. | Saying “HEVC decoder exists” is insufficient for a particular heavy 4K file. We can over-advertise capability. Maximum dimensions are not proof of sustained frame rate. |
| Software codec policy | Query can exclude software-only decoders on Android Q+, but `softwareCodecsEnabled` defaults **true** in this release. | Decoder inventory includes every non-encoder; it is not hardware-only. | Neither app's MIME inventory alone proves hardware use. Do not claim Jellyfin always forbids software decoding. Log/observe the actual selected decoder. |
| Bitrate policy | Configurable maximum; preference default is **100Mbps**. | Fixed **200Mbps** in the device profile and normal negotiation; explicit compatible retry uses 20Mbps. | These are advertised policy ceilings, not speed measurements. Our 200Mbps number does not establish that the TV, network or source can sustain it. |
| Buffering | Auto uses Media3 defaults. Large specifies min/max/start/rebuffer **50s/120s/2.5s/5s**; Extra Large **80s/240s/5s/10s**. These branches do not explicitly increase target buffer bytes or prioritize time over size. | Defaults from Media3 **1.8.0**: min/max **50s/50s**, start **1s**, rebuffer **2s**, automatically calculated byte target, time-over-size priority false. | More nominal seconds do not guarantee more seconds actually retained. Byte thresholds, memory, container and bitrate still matter. Copying Extra Large blindly is not a 4K fix. |
| Audio | Output-aware passthrough checks for AC3/EAC3/DTS/TrueHD, downmix policy, audio-offload request and renderer-capability-change invalidation. | MIME-based audio list, default audio attributes/focus; compatible profile H.264/AAC with maximum two audio channels. | Video may be decodable while the audio route causes conversion or playback failure. Diagnose audio independently rather than forcing video re-encode. |
| Subtitles | Negotiated formats, PGS preference, optional libass integration and burn-in handling. | External SRT/VTT/ASS/SSA mapping and local subtitle fallback; complete image-subtitle/burn-in renegotiation remains unfinished. | A subtitle choice can force server work even when the video codec is supported. Buffer changes cannot repair a server incapable of realtime 4K burn-in. |
| Display cadence | Optional resolution/refresh-rate mode selection using source dimensions/rate; avoids resolution downgrade; resets preferred mode on teardown. It defaults **disabled**. | No equivalent explicit TV setting/integration. Media3's own internal surface behaviour remains separate. | Decoder throughput, output cadence and judder are different problems. Do not enable invasive display switching without validation. |
| Engine versions | Release dependency catalog pins Media3 **1.11.1**. | Media3 **1.8.0**, previously chosen for paused subtitle behaviour. | There is an upgrade gap worth evaluating against release notes and our regression corpus; a higher version is not measured proof of better 4K playback. |
| Measurement | Source implements rich playback and compatibility handling; this review did not benchmark upstream. | No production capture of first-frame latency, selected decoder, sustained dropped frames or rebuffer time. Existing analytics attachment handles subtitle failure, not a performance session report. | We currently cannot give a sound “4K is smooth” answer or attribute a stall reliably. |

### Why buffer size is not the whole answer

At **100Mbps**, encoded payload alone is approximately **12.5MB/s**: ten seconds is about **125MB**, before decoder/output buffers, audio and UI memory. These are arithmetic examples, not measured Starfish memory use.

Media3 1.8.0 `DefaultLoadControl.shouldContinueLoading()` checks allocated bytes as well as buffered duration. Its default does not prioritize reaching the time threshold over the byte threshold. The nominal 50-second duration therefore does not mean that every 100Mbps stream receives 625MB of buffered payload, nor is the byte target a strict cap on the app's total memory.

A larger buffer can mask short network interruptions. It cannot make an unsupported Main10 profile hardware-decodable, fix a sustained bandwidth deficit, or make the Pi transcode faster than realtime. Total file size alone is also not a decoding workload description: codec/profile/level, resolution, frame rate, bit depth, HDR type, bitrate peaks, audio and subtitles all matter.

## What our existing evidence does and does not establish

- Earlier Sony fixtures showed a MediaTek AVC component (`OMX.MTK.VIDEO.DECODER.AVC`) and Android AAC in codec logs. Those were low-resolution synthetic tests, **not heavy 4K HEVC hardware validation**.
- Earlier real Sony “Steal This Film” playback was server-transcoded H.264/AAC with pause/seek/resume position evidence. It does not establish 4K decode throughput, native HDR, direct play, audible multichannel audio or A/V sync.
- `docs/PERFORMANCE_BASELINE.md` records a **2026-11-06 debug emulator UI** baseline on a different APK. Its frame/memory/startup figures are not current Sony or 4K video results. UI `gfxinfo` alone cannot certify decoded-video smoothness.
- Final 38 native UI/media fixture executions validate behaviour at 720p/1080p display configurations. Display screenshot dimensions do not establish source decode resolution or physical 4K output. The Sony's existing 1920×1080 UI override is not, by itself, proof that a native video surface cannot output 4K; measure the actual video and display mode.
- The newly installed Starfish retained sign-in and displayed its real Home. Installation/UI proof is separate from performance proof.

## Engineering sequence (steps 1 and part of 2 now implemented locally)

1. **Observe before tuning.** Add bounded in-memory session statistics from Media3 analytics: selected video/audio decoder, input format, first-frame latency, rendered/dropped/skipped frames with correctly separated reasons, rebuffer count/duration, seek-to-first-frame and loaded bytes. Reset on each playback lifetime; remove listeners on disposal. Avoid per-frame JSON/log writes and never include tokens or playback URLs. Keep these in on-demand Details, not Home.
2. **Tighten device/format negotiation.** Model profile/level/bit-depth/HDR and audio output facts, not MIME support alone. Validate supported size/frame-rate combinations where available, represent uncertainty and preserve source/track identity through fallback. Do not blindly copy a device blacklist or force a Pi transcode.
3. **Choose decoder fallback deliberately.** Test initialization failure recovery and expose which decoder actually runs. A software fallback must not be marketed as equivalent to hardware 4K. Keep current working Media3 paths until there is evidence for a change.
4. **Measure a small authorized corpus on Sony when available.** Use identical files and audio/subtitle choices in both clients: 4K HEVC Main10 SDR/HDR where supported, representative 24/60fps and high-bitrate peaks; include one source within known device limits and one unsupported/edge case. Record exact format, app/build, firmware, output mode and network. Measure startup, repeated seeks, at least 10–15 minutes steady playback, dropped-frame behaviour, rebuffer time, memory trend/GC and server conversion evidence. Audible audio/HDR/A-V sync need human confirmation.
5. **Tune only the demonstrated bottleneck.** Buffer/byte budgets for intermittent supply; network path for sustained deficit; codec/profile negotiation for decoder problems; audio/subtitle handling for unnecessary server conversion; display matching for cadence. Compare equivalent before/after runs. Never claim 4K optimization merely because a buffer constant changed.

No product code was changed during the initial audit; the later authorized implementation is documented above. No unrequested 4K playback was started. Do not interrupt the user's current TV inspection to run the matrix.

## Exact source references

- [Default Jellyfin player construction and buffer branches](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/ui/playback/VideoManager.java#L200-L273)
- [Device profiles and stream conditions](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/util/profile/deviceProfile.kt)
- [Android codec query and software filtering](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/util/profile/codec/MediaCodecQuery.kt)
- [HEVC/Main10/HDR capabilities](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/util/profile/codec/HevcCodecCapabilities.kt)
- [Known hardware defects](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/util/profile/KnownDefects.kt)
- [Audio output capabilities](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/util/profile/codec/audioPassthrough.kt)
- [Display-mode selection](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/ui/playback/PlaybackController.java#L292-L373)
- [Preference defaults](https://github.com/jellyfin/jellyfin-androidtv/blob/45c52925661ff51427cea46ebabcd3de656276cc/app/src/main/java/org/jellyfin/androidtv/preference/UserPreferences.kt)
- [Media3 1.8.0 load control](https://github.com/androidx/media/blob/1.8.0/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/DefaultLoadControl.java)
- [Media3 1.8.0 decoder-fallback semantics](https://github.com/androidx/media/blob/1.8.0/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/DefaultRenderersFactory.java#L191-L203)
- [Media3 1.8.0 PlayerView surface](https://github.com/androidx/media/blob/1.8.0/libraries/ui/src/main/java/androidx/media3/ui/PlayerView.java)

Local Starfish sources: `shared/src/androidMain/kotlin/dev/starfish/platform/{DeviceProfile,PlaybackPlayer,AndroidPlaybackSession}.kt`, `shared/src/commonMain/kotlin/dev/starfish/core/Jellyfin.kt`, `apps/tv/src/main/kotlin/dev/starfish/tv/PlayerTransport.kt`, `shared/build.gradle.kts`.
