# TangoWiz Android

## Release validation

Every phone, watch and watchface release runs `:app:validateRecognitionRelease`
before APK packaging, including direct Gradle builds and `build_apk.sh`. The gate
runs the full release JVM suite and recompiles the current production C++ matcher
and Java recovery policy for native A/B replay. It requires the recent-normal
recovery gains for Un amor and El mate amargo, checks other transitions, preserves
previously strong matches, and rejects recovery on two unmatched controls.

Run the gate directly with `./gradlew :app:validateRecognitionRelease`. It always
reruns; a cached or historical report is not accepted. Missing or changed
fixtures, a lost recovery gain, worker errors, or a strong-match regression fail
the build. Debug builds do not require the private native corpus.

The unmatched recordings are behavior controls, not independently labeled
negative examples. A new detection there is a review case: verify the recording
and version the fixture expectations if it is a real improvement, rather than
calling it a false positive or silently weakening the gate.

The owner-only fixture configuration is
`~/.config/tangowiz/recognition-release-fixtures.json`, or the path selected by
`TANGOWIZ_RELEASE_FIXTURES`. Its version-1 fields are `fixture_manifest`,
`fixture_manifest_sha256`, `catalog_path`, `progress_tools`, and `java_home`.
The private manifest pins all six physical-phone embedding files, frozen legacy
native sources, the historical model provenance, and catalog checksum. No
microphone recordings or private fixture files belong in this repository.
Provision the existing private corpus on a release machine before building;
the gate fails rather than downloading or publishing private data automatically.
Host requirements are Linux x86-64, Python 3 with NumPy, g++, JDK 17, and the
configured progress tools with a systemd user session.

Each native run is registered in the private progress dashboard and executed in
a durable user service with at most two physical host cores. Reports under
`build/reports/recognition-release/` include fresh source and fixture signatures.
Sources changing during a run invalidate the result. The corpus is a pinned
historical algorithm regression, not a physical-phone timing or broad accuracy
benchmark. Changed Android APKs still need the separate emulator release checks
before distribution.

## Application

Current source defaults to **Adaptive** recognition over **−6% through +5% in half-percent steps** (23 points including normal). Normal speed runs continuously; an accepted alternate speed also runs continuously. Consecutive search batches rotate over the remaining points, with extra checks near normal. Searches start every two seconds while the live match is weak; a busy worker is rechecked every half-second, without queuing old snapshots. **More options → Recognition algorithm** selects Adaptive or Legacy and the adaptive interval. Legacy retains its configurable narrow speed list and 30-second fallback interval. Explicit choices persist across launches.

Candidates below 6% displayed confidence are excluded before DJ ranking and from live results and new history. Clean History also hides older entries below 6%. DJ shares the top toolbar with the application icon. See [recognition-change-log.txt](recognition-change-log.txt) for earlier default changes and validation.

Install the small APK from [Releases](https://github.com/mstsirkin/tangowiz-android/releases/latest). On first launch, a dedicated setup screen checks the resource manifest and shows the download size before you download the model and catalog. Recognition controls appear only after resources are fully verified. Setup shows download/verification progress, retry and app-update actions; completion opens recognition without starting the microphone. Setup displays the current ZIP size before downloading. Recognition then works offline, without an account or server. Later launches go directly to recognition when valid resources are installed. Download notifications reopen setup/progress; Update opens setup separately, and Back leaves an existing working library usable.

The overflow menu opens the separate setup screen for **Update**, and contains **Automatic update checks**. Automatic checks are off by default; turning them on allows a small manifest check when opening the app, at most once a day. A check never starts a large download. Manual Update works regardless of that toggle. Previously requested interrupted downloads resume after reopening the app. Missing or incompatible resource formats offer an app update; ordinary network failures offer retry and preserve installed resources.

Resources use the numbered format URL `https://github.com/mstsirkin/tangowiz-android/releases/download/resources-v2/manifest.json`. Four fixed HTTP ranges download one SHA-keyed archive with durable range checkpoints and aggregate progress. Servers that ignore ranges fall back to a single resumable stream. The archive SHA256 and each recognized file’s ZIP CRC32, size and SHA256 are checked, along with the native catalog structure and TFLite shapes. Unrecognized optional members are skipped. The app then atomically switches to the verified local files. Failed downloads or validation retain the previous working bundle. Resource updates pause identification and release the old engine safely; tap Resume afterward. Android data-sync timeouts preserve download checkpoints.

The phone keeps only the active bundle after validated activation and release of the old engine handles; the downloaded ZIP is then deleted. Old ZIPs and matching versioned manifests remain on GitHub for rollback by redownload; there is no offline phone backup by default.

The application source repository does not contain the recognition catalog, model, collection, training data, or data-generation pipelines. They are not needed to build the APK. Kotlin UI, native CPU recognition, pinned TensorFlow Lite dependencies and build tooling are here; resource releases are published separately. The current snapshot contains 49,500 references and 17,618,697 fingerprint windows.

Build with Java 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1 and the bundled Gradle wrapper:

```
export ANDROID_HOME=/path/to/android-sdk
./build_apk.sh
```

Gradle downloads the pinned TensorFlow Lite dependencies. Generated large local asset files are explicitly excluded from APK packaging, even if present in a developer checkout. The build aligns/signs with a local Android development key; keep the same key to install upgrades and never publish its private file. No resource extraction from an older APK is required.

**More options → Advanced → Phone capture mode** selects **Default** or **Camcorder** for the phone microphone. Default is selected initially and directly requests Android's DEFAULT source; unsupported UNPROCESSED fallback is no longer used. Both choices retain 8 kHz mono PCM and WAV saving. Saving a changed mode restarts active phone listening. Watch capture is independent. Session debug events include requested mode, capture source and available device-format, routed-device and active-microphone details. Mode quality depends on the phone; emulator checks verify functionality, not physical microphone quality.

The main screen uses icons for play/pause, saved microphone audio, timing debug, diagnostics share and the overflow menu. The notification uses the same ▶ and Ⅱ icons to start and stop listening. Stopping ends capture, audio saving, inference and the wake lock. Swipe the notification away to stop listening and hide the controls. Starting in the app brings the notification back. When a new catalog finishes installing, active listening resumes after the switch. A pause or dismissal before or during the switch keeps listening stopped. Android 14 and later support swiping away the active foreground notification from the unlocked notification shade. Android can reclaim the paused service under memory pressure. Microphone and notification permissions are required for identification. Audio, fingerprints, history and timing remain local until manual share.

Phone 0.5.10 uses one experimental score-only sigmoid for live percentages on the phone and watch: `100/(1+exp(-(a*score+b)))`, with defaults `a=20.334478026462197`, `b=-8.811640746438202`. It does not depend on listening duration. The curve is naturally bounded; integer display truncates rather than rounding to certainty. This is a provisional display estimate, not a validated probability. History rows retain their original percentages. Raw scores, saved history values, candidate ranking, and recognition thresholds remain unchanged. The continuous baseline speed stream is supplemented by bounded background speed checks. The compact PQ reconstructed reranker is not bit-identical to the server float-vector reranker. Physical phone performance must be measured separately from emulator tests.

The neural adaptation is GPL-3.0, the scanner MIT, and TensorFlow Lite has its dependency notices. App source is GPL-3.0; separate dependency and data licenses remain as documented in the notices.

Sustained baseline matches predict the end of their indexed recording. Three consistent observations over at least ten seconds, each using a full 30-second sequence with raw score at least 0.60, arm an automatic matching reset. At the predicted end, identification starts with fresh evidence while capture and audio saving continue. A confident rival or stale prediction cancels the reset. The prediction uses the indexed reference frame boundary, which can differ from the end of audible music. Speed-refinement snapshots are cleared at a reset and cannot straddle that boundary; short refinement snapshots do not arm predictions. Session diagnostics record automatic resets in `transitions.jsonl`. These thresholds are experimental and the scores are not calibrated probabilities.

Candidate copies are combined using verified recording groups, precomputed in format 2 and checked from reference-to-reference fingerprints for legacy format 1, never merely because titles match. Complementary orchestra, title, singer and date credits are combined. Equivalent accents/case, corroborated title credit suffixes and compatible year/date precision do not create false conflicts; genuinely different labels are shown together with `?`. Consecutive history detections follow recording-group/source aliases within the same session, while later repeats remain separate. Append-only history and per-session raw match results remain available in diagnostic exports.

Version 0.4 accepts installed bundles and interrupted downloads from resource formats 1 and 2. New update checks prefer `resources-v2/manifest.json`; existing format 1 resources remain usable offline without migration or a forced download. The private storage directory retains its historical name for compatibility. Imports verify that a format 1 manifest contains `TWIDX001` and a format 2 manifest contains `TWIDX002` before activation. Internal duplicate-group keys are runtime details, not persisted history fields; history retains source IDs and combined metadata.

**Export debug info** is in the overflow menu. It opens a separate screen immediately, scans the saved sessions, and shows file count, total bytes and byte progress while preparing one ZIP. Recognition can continue. When ready, use the standard share icon or the download/save icon; Save ZIP opens Android’s folder/filename picker and provides a retrieval path independent of the sharing chooser. Completed exports can be reopened after Activity/process recreation. Interrupted work shows a retry message; export cancellation or failure does not delete recordings or logs.

The current guesses show one row per unambiguous orchestra, using its strongest recording score. Compatible credits fill blanks; differing song, singer or date claims remain alternatives marked `?`. This is presentation only: native recording groups, raw match logs, and history identity stay anchored to the strongest recording. Different songs by one orchestra remain separate history entries. History stores compact contributor IDs/scores beside combined metadata; full per-source credits remain in raw match diagnostics. Unknown or conflicting orchestra labels and modern `La Juan D’Arienzo` are kept separate. Long cards and history rows are bounded; tap a row to read all labels. An uncertainty marker stays visible before truncated alternatives, and full labels remain accessible.

**Clear older history and recordings** is in the overflow menu, with a confirmation before deletion. It removes completed sessions’ audio, fingerprints, result/timing logs and history entries, while retaining the active recognition session in full, including earlier files from that session when recording/debugging was toggled. Capture and recognition continue. Session protection ends only after capture and queued writes close. Cleanup runs off the UI thread and reports freed space or incomplete deletion. Existing exported ZIPs, the model/catalog and settings are retained. An active export must finish before cleanup can proceed.

The optional Wear OS companion, Tile and actual system watch face are described in [WATCH.md](WATCH.md). Recognition stays on the phone. Watch microphone selection and controls are synchronized through the Wear OS Data Layer, with explicit acknowledgements and bounded live audio buffers.

Phone 0.5.2 immediately pushes transitions into the existing strong result state to the watch, bypassing its normal update interval and marking the persistent DataItem urgent. Watch 0.5.1 and face 0.5.0 remain compatible. Confidence values and thresholds are unchanged; Wear OS still controls ambient/complication redraws.

Phone 0.5.3 requests a 4 MiB TCP receive buffer before each library-download connection connects, preserving larger existing buffers. It keeps four independent HTTP/1.1 range streams. Android can cap the request; a capped or unsupported request uses a fresh socket with automatic receive sizing, avoiding a small fixed-buffer limit. Effective buffer decisions appear under `TangoDownload` in Android logs. This is a throughput tuning request, not a measured phone-speed guarantee. TLS certificate/hostname checks, resource hashes, saved checkpoints and installed libraries remain in place.

Downloader tuning points: `DownloadSocketFactory.REQUESTED_RECEIVE_BYTES` (currently 4 MiB; constructor value 0 means automatic), four parallel ranges, 256 KiB application reads, durable checkpoints every 4 MiB, 20-second connection timeout and 30-second read timeout. Changing socket memory does not change the recognition model, catalog or matching scores. Tests cover pre-connect configuration, OS caps, cancellation/retry, range redirects, saved-checkpoint recovery and actual HTTPS range downloads on Android. Physical-phone throughput still needs measurement.

Phone 0.5.4 adds separate **Pause** and **Cancel download** controls. Pause stops transfers and saves received bytes for Resume. Cancel waits for all writers to stop, then removes temporary archives, checkpoints, pending offers and extraction staging; the installed library stays available. A blocked body read has a 45-second watchdog (the existing 30-second read timeout can fire sooner). Each failed range reconnects independently from its saved position while healthy streams continue; five consecutive attempts without progress stop with a retry action.

**Check app update** checks published phone APK releases, including the current prerelease phone series, and offers a download button only for a newer version. The button opens the APK URL using Android’s default browser/link handler; no browser package is forced. This check is independent of the library download.

Recognition results offer **Listen** when the installed catalog has a public
recording link. The button opens the artist's page, Bandcamp, YouTube or
another public player in the browser. **ES** opens the original lyrics.
**EN** opens a Google-translated view for supported lyric webpages. Document
links such as PDFs show **ES** alone. The optional resource files store URLs
bound to the installed catalog checksum.


Phone/watch 0.5.5 add manual recognition reset with a two-second look-back. On the phone, tap ↺ beside Pause/Resume. On the watch, tap the current orchestra in controls or the full-screen display. Reset starts a fresh matching session seeded with the latest 16,000 captured mono 8 kHz samples, discarding older matching state and pending speed results. The resident model/index, saved history and microphone selection are retained. Diagnostic/audio logs begin a new session including the two-second overlap. Paused identification stays paused. Update both phone and watch for the new reset command; the face and resource bundle are unchanged.

Phone/watch 0.5.8 load optional orchestra display-name data from the resource bundle and fit supplied keywords into the existing watch name area. Di Sarli can be larger than Carlos; approved short names such as Caló and appended aliases such as LJD are supported. Unknown, ambiguous or nonfitting names retain their original styling. No keyword table is bundled in either APK. Without resource data or a supplied hint, the watch retains uniform styling. The small table is an optional member of the same resource ZIP as the index, song metadata and model, using the existing complete-bundle download and validation. See [KEYWORDS.md](KEYWORDS.md) for data and backward-compatible capability handling.

Optional display parameters can travel in the same resource ZIP as the index/model and song metadata, as `confidence-calibration.json`: `{"version":1,"method":"sigmoid","a":20.334478026462197,"b":-8.811640746438202}`. If present, declare its byte count and SHA256 in the existing manifest `files` map. The downloader validates size (up to 4096 bytes), checksum and schema before atomically replacing the complete bundle. Older ZIPs need no change; absent or unusable installed optional data uses the built-in defaults. No separate download is introduced. Parameters can be regenerated after index retesting, but this release does not automatically fit or activate new parameters. Source-label limitations and the small number of independent failure recordings make this calibration experimental.

Phone 0.5.11 adds **More options → Advanced** recognition speed settings. The default six offsets are −2.5%, −1.5%, −0.5%, 0%, +1.5% and +2%. Normal speed always runs live; up to eight additional offsets in the −3% to +3% range are checked by two bounded background workers. The count and values persist across restarts and are read at the next fallback search. “Reset to six” restores the tested defaults. Acceptance thresholds and song-boundary guards are unchanged. Larger speed sets have not been timed on the physical phone.

Phone 0.5.12 sends newly strong results (70% or higher on the displayed confidence scale) immediately, including after a manual reset, bypassing the regular watch update interval. This changes delivery timing only. Watch 0.5.10 also refreshes a changed strong match in the full-screen ambient display as it arrives; other ambient changes retain their usual scheduled updates. No forced screen wake or activity launch is added.

Phone and watch 0.5.13 add optional **DJ** popularity ranking, controlled from either device and recorded in history. It is off by default and requires DJ data in an updated library ZIP. The small relative boost introduces no new acoustic threshold. See [DJ.md](DJ.md) for the data format, scoring and validation limits.

Watch 0.5.14 replaces the modal Singer details window with a temporary full-name reveal in the existing singer line. A second tap, a different singer, leaving the view, or eight seconds closes the reveal. Orchestra/song updates remain visible throughout. No microphone, recognition algorithm or phone setting changes are involved.

Watch 0.5.15 enlarges singer names to a preferred 26sp in a 36dp line, between the orchestra and song-title sizes. Optional first names also use larger type. The controls screen orchestra size increases to retain that hierarchy. Long credits can shrink to 22sp; the temporary inline reveal is preserved.

The mandatory release gate also checks the saved physical-phone Solo Tango vals queries. The private release configuration must include `additional_field_fixtures` (manifest path/hash and pinned catalog path/hash). Missing or altered fixtures fail validation. These queries are independent of the album reference fingerprints and cover Vals de verano, Mujeres Vals, and Vals de invierno. Resource-index releases must run `tools/validate_field_fixtures.py` against the candidate catalog and current compiled native bridge, in addition to the existing recognition regression suite.

Phone/watch 0.5.18 make the watch update interval and immediate-update confidence selectable in watch settings. Defaults remain 5 seconds and 70%. Tap the orchestra or song to request the latest phone result; press and hold to reset with two seconds of retained audio. This replaces the earlier orchestra tap-to-reset gesture. Update both APKs; the separate watch face and recognition resources are unchanged. See [watch update controls](WATCH.md#watch-update-controls-phonewatch-0518) for choices and behavior.

### Native score-cache safety tests

Run `python3 tests/test_score_cache.py` with NumPy and a C++17 `g++` compiler. The ten tests compile the original matcher, an opt-in cached variant and a four-entry-per-frame stress variant against the same deterministic synthetic catalog. They require identical candidate IDs, scores, offsets, speeds, grouping and metadata. They also cover cache reuse, distinct query vectors, separate speed streams, rolling-window eviction, resets, offset jumps, stale-stream expiry, recent-window retention and isolation between catalogs.

The suite is included in `:app:validateRecognitionRelease`, alongside the existing saved physical-phone regressions and independent Solo Tango vals fixtures. It does not replace those fixtures or emulator app validation.

Negative controls demonstrate that the tests detect a disabled cache and a removed memory bound; these commands are expected to fail:

```sh
TANGO_TEST_DISABLE_CACHE=1 python3 tests/test_score_cache.py ScoreCacheTests.test_reuses_prior_frame_scores
TANGO_TEST_UNBOUNDED_CACHE=1 python3 tests/test_score_cache.py ScoreCacheTests.test_cache_bound_and_overflow_preserve_results
```

The cache is enabled by default in the shared native header (`TANGO_SCORE_CACHE=1`), so Android and host release-fixture builds exercise the same implementation. Tests explicitly compile `TANGO_SCORE_CACHE=0` as the uncached oracle. Its maximum is 4096 entries per retained frame; old frames own and release their entries. Activation requires the app release checks, including actual emulator recognition, before APK distribution.

### Replay recorded audio and inspect watch updates

The existing phone application accepts an explicit replay intent while recognition
is paused. Supply raw little-endian PCM16, mono, 8000 Hz, in complete half-second
blocks. Copy it to `/data/local/tmp/tangowiz-replay-NAME.pcm16`, then run:

```sh
adb shell am start -W -n org.tangowiz.app/.MainActivity \
  -a org.tangowiz.app.REPLAY_AUDIO \
  --es pcm /data/local/tmp/tangowiz-replay-NAME.pcm16 \
  --ez dry_run_watch true
```

Playback feeds the normal recognition service at the original playback pace,
including its native frontend, model, Adaptive workers, presentation rules and
watch update scheduler. It uses the installed resources and current settings.
The notification identifies audio replay; replay sessions have a `replay-`
prefix. During replay the activity keeps its screen awake; the replay-only
window flags are cleared when the run ends. Keep TangoWiz in the foreground
on phones that freeze background applications. Pause or Exit stops replay normally. Starting another replay while
listening is rejected.

Results are saved under the application's external files directory,
`Android/data/org.tangowiz.app/files/replays/replay-TIMESTAMP/`. `status.json`
reports completion/failure and processed audio seconds. `watch-trace.jsonl`
records recognition states, every watch scheduling decision (including skipped
updates), the exact base JSON payload prepared for publication, and explicit refresh/control
reply messages. Normal
session logs and saved fingerprints are copied there after processing drains.

`dry_run_watch` defaults to true: log the scheduled payloads without transmitting
them to the watch. This tests phone decisions and scheduling, not delivery or
watch rendering. Setting it to false explicitly permits normal transmission.
The replay does not change capture or recognition preferences. It runs inside
the existing application; update it with the same application ID and signing key.

### Vibration signals

The phone's **More options** menu and the watch each offer **Identification vibration** and **End-of-song vibration** independently. Identification inherits that device's previous **Vibration signal** setting; end-of-song vibration starts off and requires an explicit opt-in. New installations default both to off. Either type can be enabled on the phone, watch, or both, including end-of-song vibration with identification vibration off.

A single very light tick signals a stable confident identification; two light ticks signal about eight seconds remaining. Supported devices use LOW_TICK at 10% intensity. The bounded fallback uses 12 ms at amplitude 20/255, only with amplitude control. Devices unable to produce a controlled weak tick do not substitute a full-strength buzz. No haptic notification is posted and the display is not woken.

The watch shows the live result while one is available. When matching returns no candidates, it shows the last confident identification in square brackets with 0% current confidence. Before the first identification there is no fallback. The phone remembers the result when the identification policy confirms it, even between watch refreshes or with vibration disabled on both devices. Tentative matches and ending warnings leave it unchanged. Repeat-tick suppression affects vibration only.

After the normal confidence, score-gap and two-second stability checks, the phone suppresses a repeat identification tick on both devices when the live watch credits match and the projected musical ends differ by **at most 0.5 seconds**. It compares the matcher's normalized work title, orchestra and singer before watch-specific abbreviation or hiding. Dates, scores and recording group IDs do not distinguish the live card. Ambiguous credits, an unknown title or orchestra, or unusable timing allow the signal through. The last sent tick anchors the comparison, so suppressed estimates cannot gradually move the deadline. A new recognition session or song-boundary reset clears that memory.

The reference offset locates the first frame of the retained fingerprint window. Advance it by half a second per frame interval to locate the **current fingerprint**. Multiply the remaining reference time by the matched speed and add the current query timestamp in captured audio. This puts observations made at different times on the same clock, even when their source recordings have different introductions. The filter uses the same endpoint and projection as ending warnings, including the indexed fallback. It can compare projections early in a song, before an ending warning is armed. Ranking, confirmation history, matcher resets and ending warnings continue independently.

Phone 0.5.26 computes ending warnings for both phone and watch using per-reference timing consensus over the last 20 seconds (at least eight observations spanning 12 seconds). It rejects competing stable recordings, inconsistent endpoints, stale results and audio backlog. Within one acoustically verified family it selects the earliest supported endpoint; it never joins recordings merely because their titles match. A separate seven-frame native query confirms that the last four seconds still identify that family. The verifier uses the matching normal or promoted Adaptive speed stream; an unavailable speed stream causes abstention. Identification vibration and matcher-reset behavior retain their separate policies.

An optional `musical-endpoints.json` resource carries offline endpoints and verified source-family bindings. The current implementation accepts schema versions 1 and 2. Both schemas contain `catalog_sha256` and a `recordings` object keyed by exact source ID. Endpoint rows contain `musical_end_seconds`, `indexed_end_seconds` and `audio_sha256`; optional `family` values require offline acoustic evidence. Resource installation verifies the file checksum, schema and catalog binding. Missing evidence preserves indexed timing. A different indexed duration disables that source's correction. Version 2 additionally requires `decoded_end_seconds` and validates the musical end against that decoded audio duration. Its musical ending may be slightly beyond the last indexed slot: one-second fingerprint windows overlap at half-second intervals, and slot count is not decoded audio length. The measured end is preserved without clamping to slot count. Version-1 validation retains its older range restriction. Older apps without version-2 support reject the new optional resource before activating an incompatible bundle.

Calculated endpoints drive warning consensus and exported timing metadata. Matcher-context reset decisions deliberately retain indexed timing through `EndingReferenceData.Data.observeMatcherReset`. A paired saved-phone replay rejected using calculated timings for those resets: it lost previously strong windows and delayed recognition of Tango Mio in the reproduced transition. Keeping the two timelines separate retains native vector bounds, indexed IDs and matcher state behavior; late positions are ignored for musical warnings. No endpoint is inferred from live silence.

The AI catalog pipeline stores audited `catalog_audio_endpoints.calculated_end_seconds` by stable recording ID. The catalog ZIP can carry those measurements in a catalog-bound version-2 resource. The app uses indexed timing when the resource is absent.

The legacy diagnostic `tools/build_musical_endpoints.py --catalog CATALOG --reference-manifest MANIFEST --output OUTPUT` conservatively measures uninterrupted terminal digital silence offline after verifying source hashes. It preserves stereo channels, requires two seconds below −80 dBFS, and rejects duration mismatches. This is a digital-padding correction, not a general last-musical-note detector. Quiet fades and noisy tails need separate evidence. Run it inside the tracked resource pipeline and declare the output checksum/size in the resource manifest; this app change alone does not populate or publish offline measurements. Optional `--identity` input must be an independently prepared acoustic-binding artifact for the exact catalog. It does not change the catalog's recognition groups.


On the watch, signals require a visible TangoWiz activity, including its dim ambient display. The watch face and other apps suppress them even if the display service remains running. The phone toggle remains independent and works while identification runs. System haptic settings still apply. Watch notification permission is needed for the existing ongoing ambient-display session, not for a tick.

Ending warnings use separate evidence from the stricter matcher-reset decision, with repeated consistent offsets from a confidently identified recording. A short confidence dip or skipped match at the deadline does not discard an already armed warning; stale predictions and confident rival recordings still suppress it. The indexed fingerprint endpoint may include trailing silence. Audio and catalog data are unchanged. Physical feel depends on the device and must be checked on the watch; emulator validation does not establish hardware feel or phone timing.

Display-label comparison ignores spaces, periods, accents and capitalization. It preserves words, numbers, other punctuation and annotations: `4` and `cuatro` remain distinct. Original metadata and acoustic recording identities remain intact; broader equivalences require offline review.
