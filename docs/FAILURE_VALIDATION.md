# Offline, timeout and lifecycle validation

Checked 2026-11-03 against the active Kotlin/Android TV client. See the [state-machine inventory](STATE_MACHINES.md) for ownership and open design risks. These results distinguish fixtures, actual emulator process behavior and unimplemented guarantees.

## Method and safety

- The Pi was **not** shut down, disconnected, restarted or reconfigured. Existing subtitle automation and media services were not changed.
- API failures use MockWebServer on this PC with the application's real Ktor/OkHttp transport. SQLite, cancellation and `LibraryModel` are exercised, not just prebuilt UI states. A narrow `SessionPersistence` test implementation avoids touching real credentials in JVM tests.
- Native media faults use an original synthetic H.264/AAC fixture generated locally by FFmpeg. The fixture HTTP server binds only loopback, is reachable from the existing `finesse-tv` AVD through a temporary ADB reverse mapping, and is stopped after testing. It is test tooling, not a product backend or Pi deployment.
- Full-app background/force-stop/crash tests use the actual installed APK and existing encrypted viewer session. No viewing action or request POST was sent to the Pi. Only Finesse was deliberately crashed, not the emulator. ADB identity was checked before every flow.
- Screenshots, fresh UI hierarchy, redacted logs and device/app evidence were retained under ignored `artifacts/`. A passing fixture is not proof of physical-TV, audible audio, A/V synchronization, HDR or performance.

## Current results

**47 shared JVM tests + 62 native JVM/Robolectric tests + 6 real AVD Media3 tests pass.** APK assembly, instrumentation APK assembly and Android lint pass. The latest reporting slice adds ten deterministic queue tests and two real-transport/model tests; it does not add physical-device or crash-safe progress evidence. Local logs:

- `artifacts/gradle-playback-reports-full.log`
- `artifacts/player-integration-playback-reports.log`
- `artifacts/feedback-playback-reports.log`
- `artifacts/gradle-reverify.log` (prior review)
- `artifacts/player-integration/instrumentation.log`
- `artifacts/player-integration/network-evidence.json`
- `artifacts/emulator/recovery-lifecycle-evidence.json`
- `artifacts/emulator/recovery-controlled-crash-logcat.txt`

### API/data failures

| Scenario | Checked outcome | Evidence |
|---|---|---|
| Cold start while server returns 503, no saved rows | Ends loading, retains signed-in identity, exposes retry; does not say the actual library is empty. Restored service + Retry loads normally. | `LibraryRecoveryTest.coldOfflineFailureRetainsSignInAndCanRetryWithoutAnEmptyLibraryClaim`; `TvScreensTest.offlineWithoutSavedRowsDoesNotClaimTheLibraryIsEmpty` |
| Server connection refused | No permanent spinner or forced logout; stored viewer remains. | `actualConnectionRefusalDoesNotClearTheStoredViewer` |
| Warm/recreated model with server offline | Previously saved rows load from SQLite, remain browsable, retain their original checked timestamp and receive stale/error labeling. | `recreatedModelShowsSavedRowsAndOriginalTimestampWhenTheServerIsOffline`; `offlineWithSavedRowsKeepsBrowsingAndShowsTheOriginalObservationTime` |
| API accepts connection but does not send headers in time | Real 15-second Ktor request timeout ends loading, preserves saved rows/time and does not log out the viewer. | `apiTimeoutKeepsSavedRowsAndEndsLoadingWithoutLoggingOut` |
| Resume/favorites fail but main library succeeds | Prior affected rows and complete observation time retained; partial refresh is explained, not written as a newly complete snapshot. | `partialRefreshKeepsResumeFavoritesAndTheirPreviousObservationTime` |
| Jellyfin returns HTTP 401 | Session and displayed private rows are removed; sign-in explanation appears. Not treated as ordinary offline cache. | `expiredViewerSignsOutInsteadOfTreatingUnauthorizedDataAsOfflineCache` |
| Search changes while prior response is delayed | Cancelled/older query cannot overwrite new results or clear the new query. | `cancelledSearchCannotOverwriteTheNewerQuery` |
| Sign out during an in-flight refresh | Late response cannot resurrect the prior viewer's rows or playback; busy clears. | `logoutDuringAnInFlightRefreshCannotResurrectRowsOrClearTheNextOwnersState` |
| Close/dispose during optional Seerr sign-in | Late authentication response is not persisted; recreated model returns to idle sign-in, with no automatic retry. | `closingDuringOptionalSeerrLoginDoesNotPersistAPartialOrLateSession` |
| Request acknowledged on server but reply connection is dropped | Exactly **one** POST; read-only reconciliation finds the accepted request. The first real-transport test exposed two POSTs because Ktor re-enabled retries on the preconfigured client. Both transport and engine now explicitly disable automatic connection retries. | `transportDoesNotRepostAfterTheServerDropsARequestAcknowledgement` plus shared request reconciliation tests |
| Selected journey loaded from cache, then Seerr detail fails | Keep cached bytes/percent/original time, label stale, hide actionable Jellyfin IDs. Do not overwrite the rich cached observation with the less-detailed list row. | `cachedJourneyProgressSurvivesARefreshFailure` |
| SQLite purge fails | No uncaught coroutine crash or permanently busy Settings. Error does not claim a successful purge; live access remains independent. | `cachePurgeFailureIsReportedWithoutCrashingOrStayingBusy` |
| Seerr unavailable while local library search works | Local search stays usable; catalog failure is separate. | Existing `seerrOutageKeepsAuthorizedLocalSearchUsable` UI coverage and shared service tests |
| Downloader/manager unavailable | Retain original confirmed transfer facts, hide stale rate/ETA; empty queue is not no torrent, import is not Play. | `RequestTrackingTest`, native stale-transfer and no-premature-Play tests |
| Episode page / next episode unavailable | Keep loaded episodes/cursor, expose Retry; do not invent a next-episode Play action. | Existing episode-page, next-episode and `followingEpisode` tests |

### Bounded playback reporting

[Reporting policy and overload behavior](PERFORMANCE.md#bounded-playback-reporting). These tests exercise the shipping sender and real model/transport without contacting the Pi:

| Scenario | Checked outcome | Evidence |
|---|---|---|
| 10,000 pause/resume updates while Start is blocked | One pending progress value; the latest intentional rewind/pause survives, not the largest position. | `PlaybackReportsTest.tenThousandPauseResumeEventsKeepOnlyTheLatestIncludingAnIntentionalRewind` |
| Slow in-flight progress, then Stop | Unsent progress is superseded; Stop follows the in-flight request at its exact final position; late progress is ignored. | `stopSupersedesQueuedProgressButWaitsForTheSingleInFlightRequest` |
| 1,000 rapid title changes while Start or Stop is blocked | Preserve the dispatched session's Stop. With Start in flight, retain only the newest three unsent sessions; with Stop in flight and its record removed, retain four. Entirely unsent intermediate lifecycles are skipped, not falsely acknowledged. | `rapidTitleChangesRetainTheDispatchedSessionsStopAndOnlyThreeUnsentSuccessors`; `aBlockedStopAllowsAtMostFourEntirelyUnsentSuccessors` |
| Duplicate callbacks, preparation without actual playback, replacement without explicit Stop | No phantom session, duplicate Start/Stop or reopening of a stopped playback; replacement closes the old session at its last observed position. | Other `PlaybackReportsTest` cases |
| Report failure, logout/close and owner disposal | No automatic replay or blocked subsequent reporting; cancellation stops the sender without waiting for network completion. | Other `PlaybackReportsTest` cases |
| Actual Ktor/OkHttp Start blocked while 2,000 updates and final close arrive | Exactly Start then Stop, authenticated to the fixture viewer, with final position **1,234 ms**, original source/session identity and correct local resume projection. | `LibraryRecoveryTest.slowPlaybackReportingCoalescesRealTransportEventsAndSendsTheExactFinalStop` |
| Sign out with queued progress/Stop, then sign in as another viewer | Pending old reports discarded; old-player callbacks cannot use the new viewer's credentials; a newly negotiated playback reports under the new viewer. The already-received old Start cannot be undone. | `logoutDiscardsQueuedPlaybackReportsAndOldCallbacksCannotUseTheNextViewersSession` |

The bound is one in-flight HTTP request plus at most four pending session records. No per-event job chain or durable journal exists. Failed acknowledgements, overflow-skipped lifecycles and process death can still lose unsynchronized progress. These are correctness/stress tests, not TV-performance benchmarks.

### Real Media3 / media transport failures

All six tests below run the shipping player/data-source helpers on the existing API 31 AVD, not Robolectric:

| Scenario | Checked outcome |
|---|---|
| Direct MP4 with external SRT; Off and explicit re-selection while paused | Actual text-renderer cues clear and reappear, at the **exact same paused position** without playing. Media3 1.6 needed a guarded adjacent-seek cue refresh; a same-position seek alone was optimized away. |
| HLS master → variant → segments plus external SRT | Video advances and captions reach the text renderer. Credential query parameters deliberately embedded in nested manifests are removed before HTTP; viewer header remains present. |
| Selected subtitle endpoint returns 403 | A single fallback strips sidecars, preserves a 5,000 ms paused position/play intent, and video then advances when explicitly played. Media3 can silently disable text instead of delivering a fatal player error; matching load errors are now handled too. |
| Subtitle Off while an unused subtitle route fails | No subtitle fallback or fatal video error; video advances. |
| Video endpoint returns 403 | Surfaces video failure, never misclassified as a subtitle-only recovery. |
| Video endpoint stalls beyond the configured fixture read timeout | Actual interrupted/timeout I/O cause surfaces as a video network error, without subtitle fallback. Media3/OkHttp may map it to network-failed rather than the more specific timeout code, so the test checks the cause, not just the numeric label. |

The successful run observed 40 media requests, 20 HLS segment requests, one deliberately forbidden selected-subtitle request, **zero bad viewer headers and zero credential-bearing query requests**. These counts belong to the synthetic test, not to the live Pi library.

Separate real-HTTP data-source tests reject foreign origins, service-base escapes and encoded traversal **before any HTTP request**, and refuse redirects without forwarding viewer headers. Shared tests cover selected edition, actual subtitle index zero, negotiated output format, default/Off, unsupported tracks and credential stripping.

### Actual app close, resume and controlled crash

The installed APK was opened through its real `MainActivity`:

1. Used remote navigation to Requests. Backgrounded to Android TV Home, then foregrounded Finesse. **Requests remained selected**, with its rows and stale/checked evidence intact.
2. Captured state, force-stopped only `dev.finesse.tv`, verified the process was absent, then relaunched. A new process returned to a usable, signed-in Home screen.
3. Captured state again, invoked a controlled `am crash dev.finesse.tv`, and verified `FATAL EXCEPTION` / `shell-induced crash` in redacted logs. Relaunch created another process and returned to signed-in Home.
4. Compared encrypted-session file bytes before/after. They were unchanged. No password re-entry or configuration replacement was required.
5. Stopped only the app after validation to stop polling. The AVD remains running.

Captures: `recovery-requests-before-background`, `recovery-app-backgrounded`, `recovery-requests-resumed`, `recovery-after-force-stop`, `recovery-before-controlled-crash`, `recovery-after-controlled-crash` under `artifacts/emulator/`. Images and hierarchy were opened/inspected; logs/private JSON are not served by the preview.

**Important distinction:** ordinary background return preserved the selected page. Force-stop/cold relaunch returned to Home, **not** the previous Requests/detail/player destination. The controlled crash proves recovery from that injected process crash, not that arbitrary/OOM/native-code crashes are all covered.

## Remaining failures/gates, not passed scenarios

- **Crash-safe/offline playback progress:** no bounded durable local playback journal or report outbox exists. Memory-only position changes and unsent reports can be lost. Jellyfin's last acknowledged progress is not a guarantee that the final seconds survive a crash or an offline stop. No Pi viewing state was mutated to pretend this guarantee was tested.
- **Exact screen restoration:** detail/request/source identities and pending operation intents do not form a durable navigation destination. Saveable Compose fields alone do not establish complete process-death restoration.
- **Durable delivery after bounded reporting:** the in-memory backlog is now bounded/coalesced and tested above. No persistent outbox, acknowledgement journal, offline reconciliation or crash-safe final progress is implemented. Do not promote queue-ordering tests into those guarantees.
- **Disk-full/Keystore invalidation/failed credential removal:** secure save checks commit; secure clear does not surface a failed preference commit. Corrupt-key behavior returns to sign-in, but dedicated platform fault injection remains.
- **In-flight accepted mutation + process death:** Seerr owns accepted requests, fresh duplicate checks exist and no submission is automatically replayed on boot. There is no durable client uncertain-submission journal or explicit recovery screen for every timing window. Never promise distributed exactly-once execution from a client mutex.
- **Arbitrary failure combinations:** DNS/TLS/proxy failures, loss after many playback minutes, long suspend, OS eviction/OOM, storage faults during process death, and every cross-profile/interleaving combination are not exhaustively device-verified. The matrix makes these gaps explicit instead of labeling everything passed.
- Physical-TV remote/decoder/audio/HDR/lifecycle and measured startup/jank/network/energy behavior remain separate acceptance gates. No broad subtitle-format compatibility claim follows from SRT tests.

## Reproduce

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME="$HOME/Android/Sdk" \
  ./gradlew :shared:jvmTest :apps:tv:testDebugUnitTest :apps:tv:assembleDebug \
  :apps:tv:assembleDebugAndroidTest :apps:tv:lintDebug --no-daemon

JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 scripts/player-integration.sh
```

The integration script checks the device is the existing `finesse-tv` AVD, installs the APK/test APK, runs six native tests, checks redacted fixture network evidence, and removes its own ADB reverse mapping/server. It does not restart the emulator, clear app data, authenticate to the Pi, or touch Pi services. It requires the local Android SDK, Python 3 and FFmpeg. Full-app controlled-crash testing is deliberately separate from this repeatable fixture script.
