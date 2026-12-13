# Wear OS companion

The phone performs recognition with its existing CPU model and native C++ index scanner. The Wear app supplies controls, a Tile, a complication data source and an optional streaming microphone. The separate resource-only Watch Face Format face shows a large orchestra name, the song and a small clock. The face setup follows the working Run and Click project; it is an actual system watch face.

## Install

Install `TangoWiz-0.5.18.apk` on the phone, and both `TangoWiz-Watch-0.5.18.apk` and `TangoWiz-Face-0.5.0.apk` on the watch, for example with WearLoad or ADB. The companion and phone share the package ID and signing certificate required by the Wear OS Data Layer; the face has a separate package. Keep the phone's installed model/catalog. The watch needs neither of those large resources.

Add the TangoWiz Tile from the watch's Tile chooser. Select TangoWiz face in the normal face picker. Its large LONG_TEXT slot defaults to the TangoWiz orchestra/song provider; if the system requests a provider or permission, select TangoWiz orchestra and song. Companion minimum API 30; face minimum API 33/Wear OS 4. The face uses WFF 1 for broad compatibility.

## Use

- The phone's watch icon selects watch audio and starts listening; tap again to return to the phone microphone.
- The Tile shows the current result, start/pause and microphone controls, plus a history button opening the scrollable history view.
- Open the companion for recording/debug toggles, the result update interval, and immediate-update confidence. Tap the orchestra or song to request the latest phone result; press and hold to reset recognition with two seconds of retained audio. The phone has the same recording/debug controls and a Watch updates menu.
- The first microphone use requests permission on the watch. Capture runs in a foreground service with a visible notification and Stop action, while the normal watch face remains available.
- If Android blocks opening either app remotely, a tap-to-open notification provides a visible recovery path. Startup is acknowledged separately from recognition readiness; a delivered command does not mean the microphone is running.
- Saved audio and debugging artifacts remain on the phone and use its existing export/cleanup features. Watch history displays the latest 40 grouped entries from the phone's bounded history view. History percentages retain the original scale; live result percentages follow the phone's doubled display scale and are not calibrated probabilities.

The result interval defaults to 5 seconds and is configurable from 2 to 60 seconds. It controls result communication, not fingerprint computation or audio capture. The phone pushes current state by message and persists a latest DataItem for reconnects. The watch requests a local complication refresh for changed text/staleness, and renews unchanged live text after 5 minutes. Face data expires after 10 minutes without a renewal. Wear OS may throttle complication refreshes; exact real-watch latency and battery cost need measurement. The interactive companion/Tile shows connection and stale-result status separately.

## Transport and recovery

Controls use explicit desired state, unique request IDs, acknowledgements and bounded retries. The phone owns setting revisions; stale commands are rejected instead of overwriting newer settings. Duplicate accepted commands return the cached acknowledgement. Network sending is separate from the phone's control queue, and state pushes are coalesced.

Watch microphone audio uses a nearby-only ChannelClient stream, fixed versioned AudioWire frames, stream UUIDs, sequence/sample positions and 8 kHz mono PCM16. Hardware 8 kHz capture is tried first; supported 44.1/48 kHz input is filtered/resampled when needed. The stream has bounded queues and ends on malformed frames, gaps, disconnection or excessive backlog. No old audio is replayed and there is no silent switch to the phone microphone. A new stream UUID starts a fresh recognition session while retaining the loaded model/index. AudioWire layout and checks are documented in `wear-common/PROTOCOL.txt`.

## Validation scope

The 0.5.0 validation completed with 10 shared framing tests, five Wear emulator checks, two WFF provider-policy regression tests, and the phone synthetic watch-input recognition/reconnect test passing. The face was selected and rendered by the actual Wear OS watch-face runtime. Phone recognition identified the known Tanturi recording from ten seconds of PCM16 input; reconnect produced two recorded sessions while loading model and index only once.

The shared framing tests exercise roundtrip/endianness, truncation, malformed formats/lengths, sequence and position errors, and fragmented reads. Phone instrumentation exercises settings atomicity/retries and injects framed event PCM through the watch-input capture path to test real recognition, recording and reconnect isolation. This synthetic input test is not proof of a paired Bluetooth/Data Layer session. Wear instrumentation covers resampling, stale snapshot handling and the round companion UI; the face XML is checked with Google's official WFF validator. Physical Xiaomi Watch 2 screen-off capture, end-to-end latency, remote launch behavior and battery life still require device trials.


## Paired emulator validation

The 0.5.0 phone and watch runtime payloads were tested through the real Google Play services Data Layer on two paired emulators (phone API 35, Wear API 34). A known music fixture sent by ChannelClient from the watch was recognized as Ricardo Tanturi, and the pushed orchestra/title rendered on the actual WFF face. Explicit command retries and stale revisions passed. The production AudioRecord microphone service continued while the watch was Dozing; the phone saved 19.5 seconds of mono 8 kHz audio during a 20-second test. Both nodes reported a deliberate disconnect and reconnect, then the known audio matched again with a new stream UUID. The phone loaded its model/index only once across these tests.

The fixture test injects music on the watch; the microphone-service test uses the emulator's synthetic/silent hardware input. These establish transport/control/face functionality, not physical acoustic quality, Bluetooth range, battery life or phone/watch latency. Reproduction instructions are in [watch/TESTING.md](watch/TESTING.md). No recognition implementation change or new APK is required for these results.

## Full-screen ambient display (0.5.1)

Update the watch companion to `TangoWiz-Watch-0.5.1.apk`; the existing 0.5.0 phone app, catalog and face remain compatible. Tap ⛶ in the watch controls or Tile to open the full-screen display. It shows the orchestra prominently, song, small clock, and the existing live score when interactive. The gear opens controls; Back from controls returns to the display.

The display uses AndroidX ambient lifecycle callbacks and an Ongoing Activity attached to a connected-device foreground service. Grant its notification permission when prompted. It does not keep the screen bright or acquire a display wake lock. Incoming results are cached while ambient; rendering occurs on the system's ambient updates and immediately on exit from ambient. Interactive updates use the existing push path, bypassing complication scheduling. Low-bit ambient disables text antialiasing; burn-in-sensitive displays shift content within a safe inset on ambient ticks.

Back from the display, or its notification's Close display action, ends only that display session and notification. Identification and watch microphone capture remain separate. Explicit Home navigation is respected. When an already-selected ambient display needs the watch microphone started remotely, the permission/control flow returns to the full-screen display after starting the microphone service.

When the phone reports that listening has stopped, the full-screen display shows ▶ in place of the song. Tap ▶ on the awake watch to start listening with the phone's selected microphone. The result view returns when the phone reports that listening has started.

On Wear OS 5+, the Ongoing Activity supports staying visible past the return-to-face timeout. Older Wear OS versions can still apply their system return-to-face setting. Ambient drawing frequency remains controlled by Wear OS; this mode does not remove power-management limits. Physical Watch 2 behavior, sound quality, battery and latency still require device testing.

## Immediate confidence transitions (phone 0.5.2)

When the leading result crosses from tentative to the existing strong threshold (raw confidence score >=70, while listening without an error), the phone bypasses the configured result-update interval. It sends the current state immediately over MessageClient and updates the persistent DataItem with urgent priority, even if a recent tentative update was just sent. Continued strong results use the normal interval; a fall and recovery can trigger another immediate push. Scores, matcher thresholds, history and the watch protocol are unchanged. This affects phone scheduling, not Wear OS ambient or complication redraw limits. Use the existing watch 0.5.1 and face 0.5.0.

## Manual reset (phone/watch 0.5.5)

Tap the current orchestra in the watch companion or full-screen display to reset matching with the latest two seconds of captured audio. There is no extra watch button. The phone has a visible ↺ button beside Pause/Resume. Reset does not erase saved history, reload the recognition model/index, or change microphone selection. Existing accumulated matches and old speed-fallback results are discarded. Audio/debugging continues into a new session with a two-second overlap. Watch commands use a unique request ID and cached acknowledgements so transport retries do not repeatedly reset fresh evidence. Paused identification is not started by reset. Both updated APKs are required; the WFF face and catalog are unchanged.

## Orchestra keyword display (phone/watch 0.5.8)

The table belongs to downloadable resource data alongside the index/model. Neither APK bundles it. The phone loads the optional verified table once per data generation and supplies the current candidate's optional keyword hint. If the data/hint/capability is absent, the watch uses its original uniform display.

Shorter recognizable names, including Di Sarli, can be emphasized while context becomes smaller. Miguel Caló uses Caló; Roberto Caló stays distinct. A qualified whole name retains the baseline style when there is nothing to shorten. La Juan D’Arienzo appends LJD while keeping the full name. Unknown, ambiguous or nonfitting hints keep original autosizing. Cached names, identities, history, and tap-to-reset remain unchanged; the WFF face is unchanged.

The optional small table is included in the existing single resource ZIP alongside the index, song metadata and model. The existing downloader validates every member before activating the complete bundle; checksum/schema failures preserve the prior bundle. Native index/model bytes and formats remain unchanged. Protocol 1 gains backward-compatible supported-version/capability advertisements; legacy missing fields continue working with plain names. See [KEYWORDS.md](KEYWORDS.md).

## Watch update controls (phone/watch 0.5.18)

The watch settings now offer a result update interval picker (2, 5, 10, 30 or 60 seconds) and an immediate-update confidence picker (Any result, 25%, 50%, 70%, 90% or 100%). Defaults remain 5 seconds and 70%. The phone persists and acknowledges both settings. The selected confidence threshold replaces the fixed 70% boundary for immediate confidence-rise pushes and new-result rendering in the full-screen ambient display. Continued confident phone results still follow the selected interval; system ambient ticks and waking the display also render the current cache.

Tap the orchestra or song in either result screen to request the phone's current state, bypassing the periodic push interval. Press and hold instead to reset recognition, retaining the last two seconds. A long press is consumed and does not also trigger a refresh. Other controls and the singer-credit reveal retain their actions. Both phone and watch companion updates are needed for the new confidence setting. The separate WFF face, recognition model, catalog, matcher and score thresholds are unchanged.


## History navigation (watch 0.5.24)

Swipe right-to-left from the controls or maximized display to open history. History is a separate child screen: a left-to-right swipe or its fixed bottom **Close** button returns to the exact screen that opened it. The existing History button still works. Opening song details from history adds one level; swiping right or tapping Close returns to history, then back to its originating screen.

History keeps its manual **Refresh** button and existing phone-owned snapshot behavior. Automatic history updates are not enabled. The maximized display has a bottom Close control; closing that display does not pause identification. Display-name, update-interval and confidence dialogs also have fixed bottom Close controls and standard Wear swipe dismissal. Vertical scrolling and existing result tap/hold controls retain their actions.

Validation includes JVM gesture rejection/direction tests and real touch navigation on a round Wear OS emulator, covering both originating screens, nested song details, on-screen Close controls, settings dismissal and preservation of recognition state. Physical-watch timing is not inferred from emulator results. The phone remains 0.5.26; the watch face, recognition algorithm and resource-download behavior are unchanged.
