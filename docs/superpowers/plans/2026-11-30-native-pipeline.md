# Unmask Native Pipeline: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Android side. A local Expo module `unmask-pipeline` (Kotlin) runs camera → H.264/AAC encoders → ring buffer → MP4 clips, plus YOLO inference (LiteRT) and a LAN HTTP server (Ktor). It is driven by the shared TypeScript event engine running in React Native. Before committing to it, four device spikes on the Samsung A50 settle the open risks.

**Architecture:** Spec §6.1–6.3, with these rules:
- Pure logic (ring buffer, timestamp alignment, YOLO pre/post-processing, HTTP routes, storage guard, rate limiting) lives in the Android-free package `expo.modules.unmaskpipeline.core`. It is unit-tested on the host JVM.
- The Android glue lives in `expo.modules.unmaskpipeline.android` (CameraX, MediaCodec, MediaMuxer, LiteRT, the service) and is checked on the device with written checklists.
- The JS side runs `stepEngine` from `src/core` on every `onDetections` event and calls `startClip` / `finishClip` back.

**Tech Stack:**
- Kotlin 2.2.0, AGP 9.2.1, Java 17 (from RN 0.88), Expo Modules API (SDK 58)
- CameraX 1.7.0, MediaCodec / MediaMuxer, LiteRT 2.4.1 (`CompiledModel`)
- Ktor 3.3.3 (CIO), kotlinx-coroutines 1.10.2, JUnit 4.13.2

**Spec:** `docs/architecture.md`. **Feature map:** `docs/features/feature-map.md`.

**Plan sequence (plan 2 of 4):**
- Needs plan 1 (shared TS core) finished.
- Needs plan 4 Tasks 1–2 (probe exports) before Task 3 (S2).
- Tasks 2–5 are the spikes S1–S4. **Task 6 is a decision checkpoint, and Tasks 7–13 follow it.**

## Global Constraints

- **Never create or edit `android/`.** It is generated: `npx expo prebuild -p android --clean`.
  - Native code lives only in `modules/unmask-pipeline/android/src/**`.
  - Permissions and the service are declared in the module's own `AndroidManifest.xml`, which is merged into the app at build time.
- **Toolchain** (from `node_modules/react-native/gradle/libs.versions.toml`): minSdk 24, targetSdk 36, compileSdk 37, Kotlin 2.2.0, AGP 9.2.1, NDK 27.1.12297006.
  - The dev PC has SDK platforms 36 and 36.1 only. **Platform `android-37` must be installed** (Task 1).
    - _Task 1 finding:_ Gradle installed `android-37` itself on the first build (licences already accepted).
  - **LiteRT needs `-Xskip-metadata-version-check`** (Task 1 finding, set in the module's `build.gradle`): LiteRT 2.3.0+ is built with Kotlin 2.4 and the Kotlin 2.2.0 compiler rejects its metadata; LiteRT 2.2.0 is unusable under AGP 9 (duplicate namespace). Gradle module project: `:unmask-pipeline`.
- **Dependency versions, verified on Maven 2026-11-30.** Choose library versions whose Kotlin stdlib is 2.2.x or lower: Ktor 3.6.x is built with Kotlin 2.3.21, so we pin Ktor 3.3.3, which is built with 2.2.21.

  | Group | Artifacts | Version |
  |---|---|---|
  | `androidx.camera` | `camera-core`, `camera-camera2`, `camera-lifecycle` | 1.7.0 |
  | `com.google.ai.edge.litert` | `litert`, `litert-gpu` | 2.4.1 |
  | `io.ktor` | `ktor-server-core`, `ktor-server-cio`, `ktor-server-websockets`, `ktor-server-cors` | 3.3.3 |
  | `io.ktor` (test) | `ktor-server-test-host`, `ktor-client-websockets` | 3.3.3 |
  | `org.jetbrains.kotlinx` | `kotlinx-coroutines-android` (and `-test` for tests) | 1.10.2 |
  | `androidx.lifecycle` | `lifecycle-service` | 2.11.1 |
  | test only | `junit:junit` | 4.13.2 |
  | test only | `org.json:json` (Android's `org.json` is stubbed on the JVM) | 20260814 |

- **Expo packages:** `expo-keep-awake ~58.0.4`, `expo-brightness ~58.0.3`, `expo-network ~58.0.6`. Install with `npx expo install`.
- **Device:** Samsung Galaxy A50, Android 11 (API 30), connected over USB (`adb devices` lists it).
  - Debug builds use `npx expo run:android --device`.
  - **S3 and S4 must use a release build**: `npx expo run:android --device --variant release`.
- **Clocks:**
  - Detection and engine time is `SystemClock.elapsedRealtime()` ms.
  - Clip `startedAt` is wall-clock epoch ms.
  - Media timestamps are µs, from `MediaCodec.BufferInfo.presentationTimeUs`.
- **The JS event engine uses no JS timers.** It only advances on `onDetections` events, so throttled JS timers in the background can't stall it.
- **JSON contract:** spec §6.3.1 (added by this plan's Task 6) is binding for the Ktor routes and for `src/core/api/types.ts`.
- **Model files** are published by plan 4 Task 8 to `modules/unmask-pipeline/android/src/main/assets/models/` and are git-ignored.
  - Inputs are NCHW float32 RGB 0–1.
  - The output layout comes from `manifest.json`: `end2end` `(1,N,6)` xyxy, or `raw` `(1,4+nc,A)` cx,cy,w,h + class scores (already sigmoided), which needs NMS. The manifest's `box_units` says whether box coordinates are `pixels` of the letterboxed input or `normalized` 0–1 of it; the probe found every LiteRT file `raw` + `normalized` (`ml/EXPORTS.md`).
- **JVM tests:**
  - Run with `cd android && ./gradlew :<module-project>:testDebugUnitTest --tests '<pattern>'`. Task 1 records `<module-project>` in the ledger and in `modules/unmask-pipeline/README.md`.
  - Gradle may download SDK components on first run.
- **Every task:** `npx expo lint`, `npx tsc --noEmit` and `npx jest` stay clean. Update the feature map and `docs/spikes/*.md` where a task says so.

## Review Focus

1. **Ring buffer starts mid-GOP or drops audio.** A clip that starts on a non-keyframe is unplayable; audio before the first keyframe is cut. Tests: Task 7 (`snapshotStartsAtKeyframe`, `audioAlignedToFirstKeyframe`).
2. **The JS side never answers a settings request** (JS suspended or reloading). The PUT returns 503 after 2 s and settings are unchanged. Test: Task 10 (`settingsPutTimesOutWith503`).
3. **A dashboard client disconnects mid-MJPEG or mid-WebSocket.** The server must not crash or leak; the next client works. Test: Task 10 (`mjpegClientDisconnectDoesNotBreakNextClient`).
4. **Storage fills up during 24/7 running.** The oldest clips are deleted down to the 1 GB floor; a clip being written is never deleted. Test: Task 10 (`storageGuardSkipsActiveClip`).
5. **The detection frame size differs from the model input** (letterboxing, odd YUV strides). Boxes map back correctly. Test: Task 9 (`yuvStridePaddingIgnored`, `letterboxRoundTrip`).

---

### Task 1: Scaffold the module, toolchain, starter-template cleanup, harness route

**Files:**
- Create: `modules/unmask-pipeline/**` (generated by `create-expo-module`), `modules/unmask-pipeline/README.md`
- Create: `src/app/spikes.tsx` (harness screen), `docs/spikes/README.md`
- Delete: the Expo starter files that cause the pre-existing lint/tsc errors and aren't used by Unmask: `src/app/explore.tsx`, `src/components/*`, `src/constants/theme.ts`, `src/hooks/*`, `src/global.css`, and `scripts/reset-project.js` with its `reset-project` npm script. Rewrite `src/app/_layout.tsx` (Stack) and `src/app/index.tsx` (placeholder "Unmask" text plus a link to `/spikes`).
- Modify: `package.json`

**Interfaces:**
- Produces: the module JS entry, imported as `import UnmaskPipeline from '@/../modules/unmask-pipeline/src/UnmaskPipelineModule'` (or whatever path the generator creates; record it), and the native function `getDeviceInfo(): { model: string; sdkInt: number; cameraHardwareLevel: 'LEGACY'|'LIMITED'|'FULL'|'LEVEL_3'|'EXTERNAL'|'UNKNOWN' }`.

- [x] **Step 1:** Run `EXPO_NONINTERACTIVE=1 npx create-expo-module@latest unmask-pipeline --local --name UnmaskPipeline --package expo.modules.unmaskpipeline --platform android --features Function AsyncFunction Event`. Check that `modules/unmask-pipeline/expo-module.config.json` exists. If the generator put it elsewhere, move it to `modules/unmask-pipeline/`.
- [x] **Step 2:** Delete the starter files listed above. Rewrite `_layout.tsx` and `index.tsx`. Run `npx expo lint && npx tsc --noEmit`. Expected: clean (the 4 pre-existing errors are gone).
- [x] **Step 3:** Add the dependency table from Global Constraints to `modules/unmask-pipeline/android/build.gradle`. Implement `getDeviceInfo` (read `CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL` of the back camera).
- [x] **Step 4:** Install SDK platform 37. Use `sdkmanager "platforms;android-37"` if `cmdline-tools` is present. Otherwise the user installs it from Android Studio → SDK Manager (USER STEP). _(Gradle installed android-37 itself)_
- [x] **Step 5:** Run `npx expo prebuild -p android --clean`, then `cd android && ./gradlew projects | grep -i unmask`, and record the module project name.
- [x] **Step 6:** Add `src/test/java/expo/modules/unmaskpipeline/core/SmokeTest.kt` (`assertEquals(2, 1 + 1)`). Run `./gradlew :<module-project>:testDebugUnitTest`. Expected: BUILD SUCCESSFUL, 1 test.
- [x] **Step 7:** Run `npx expo run:android --device`. The `/spikes` screen shows the `getDeviceInfo()` JSON. Record the hardware level in `docs/spikes/S1.md`. _(emulator 2026-12-02; A50 pending)_
- [x] **Step 8:** Commit with `git add -A modules src package.json package-lock.json docs/spikes && git commit -m "feat(native): scaffold unmask-pipeline module and spike harness"`

---

### Task 2: Spike S1, camera streams and encoder at 720p

**Files:**
- Create: `modules/unmask-pipeline/android/src/main/java/expo/modules/unmaskpipeline/android/spike/CameraSpike.kt`
- Modify: the module definition (function `runCameraSpike(durationS: Int): Promise<{ file: String, analysisFrames: Int, width: Int, height: Int }>`), `src/app/spikes.tsx`, `docs/spikes/S1.md`

**What it does:** it binds CameraX with two use cases on the back camera:
- `Preview`, whose `SurfaceProvider` creates a MediaCodec H.264 encoder (`video/avc`, 2 Mbit/s, 15 fps, I-frame interval 1 s) sized from the `SurfaceRequest` resolution (target 1280×720 via `ResolutionSelector`), and hands it the encoder's input surface.
- `ImageAnalysis` with `STRATEGY_KEEP_ONLY_LATEST`, target 640×480, YUV_420_888, which counts frames.

AudioRecord (mono, 44.1 kHz) feeds a MediaCodec AAC-LC encoder at 64 kbit/s. MediaMuxer writes `files/spikes/s1.mp4` for `durationS` seconds.

- [x] **Step 1:** Implement it. The camera needs a `LifecycleOwner`: use the current activity (`appContext.currentActivity as LifecycleOwner`).
- [x] **Step 2:** Request `CAMERA` and `RECORD_AUDIO` with `Permissions.askForPermissionsWithPermissionsManager(appContext.permissions, promise, …)` (verified in expo-modules-core 58). Declare both in the module manifest.
- [x] **Step 3:** Run a 10 s spike on the A50. Pull the file: `adb shell run-as <applicationId> cat files/spikes/s1.mp4 > /tmp/s1.mp4`. _(emulator 2026-12-02; A50 pending)_
- [x] **Step 4:** Run `ffprobe -v error -show_entries stream=codec_name,width,height,avg_frame_rate -of compact /tmp/s1.mp4`. Expected: `h264` at 1280×720, about 15 fps, plus `aac`. The analysis frame count is more than 0. _(emulator 2026-12-02; A50 pending; h264 1280x720 + aac OK, 3.8 fps on the emulator)_
- [x] **Step 5:** Record the results in `docs/spikes/S1.md`: hardware level, resolution the camera actually granted, fps, analysis fps, and pass/fail. _(emulator 2026-12-02; A50 pending)_
  - **Pass:** both use cases bound and the MP4 plays.
  - **Fallbacks, in order:** analysis at 320×240; video at 1280×720 → 960×540. Record which was used.
- [x] **Step 6:** Commit with `git commit -am "spike(S1): camera PRIV+YUV, H.264+AAC to MP4"` (after `git add` of new files).

---

### Task 3: Spike S2, inference benchmark

**Files:**
- Create: `.../android/spike/InferenceBenchmark.kt`
- Modify: module (`runInferenceBenchmark(file: String, accelerator: 'CPU'|'GPU', runs: Int): Promise<{ meanMs, p95Ms, initMs, outputShape: Int[], error?: String }>`, `startSustainedInference(file, accelerator, hz: Int)`, `stopSustainedInference(): { runs, meanMs, p95Ms, tempStartC, tempEndC, maxThermalStatus }`), `src/app/spikes.tsx`, `docs/spikes/S2.md`

**Inputs:** the probe `.tflite` files from plan 4 Task 2, pushed with `adb push ml/exports/probe/<f>.tflite /sdcard/Android/data/<applicationId>/files/models/`.

**What it does:**
- `CompiledModel.create(file.absolutePath, CompiledModel.Options(Accelerator.GPU|CPU))`, `createInputBuffers()`, `writeFloat(zeros)`, `run()`, `readFloat()`.
- 10 warm-up runs, then `runs` timed runs.
- Temperature: `BatteryManager` intent `EXTRA_TEMPERATURE` / 10. Thermal status: `PowerManager.currentThermalStatus` (API 29+).

- [x] **Step 1:** Implement it. Add `litert-gpu` (already in the deps).
- [x] **Step 2:** On the A50, run every probe file × {CPU, GPU} × 200 runs. If GPU init fails, record the error and keep going. _(emulator 2026-12-02; A50 pending; GPU fails on the emulator)_
- [x] **Step 3:** Run the best two configs in sustained mode at 5 Hz for 10 minutes each, with the screen on. _(A50 2026-12-04: both configs 10 min, see S2.md)_
- [x] **Step 4:** Fill `docs/spikes/S2.md` with a table: file, accelerator, init ms, mean ms, p95 ms, output shape, sustained temps. _(emulator 2026-12-02; A50 pending, provisional)_
  - **Pass:** at least one config has p95 ≤ 120 ms at 5 Hz sustained, and battery temperature ≤ 42 °C after 10 min.
  - **Choice:** the passing config with the lowest p95; prefer an `end2end` layout on a tie (the probe produced no `end2end` LiteRT file, so in practice this is the lowest p95). If none passes, choose the fastest overall. The chosen variant (imgsz, quantize, accelerator) goes in S2.md.
- [x] **Step 5:** Commit with `git commit -am "spike(S2): LiteRT benchmark on A50"` (after `git add`).

---

### Task 4: Spike S3, JS events in the background (release build)

**Files:**
- Create: `.../android/PipelineService.kt`. This is the first version: a `LifecycleService` with `foregroundServiceType="camera|microphone"`, a notification channel "Monitoring", and a partial wake lock.
- Modify: module manifest (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CAMERA`, `FOREGROUND_SERVICE_MICROPHONE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, and the `<service>` element), module (`startHeartbeat(intervalMs: Int)`, `stopHeartbeat(): { sent: Int, acked: Int, maxLatencyMs: Int }`, `ackHeartbeat(n: Int)`, event `onHeartbeat { n, sentAt }`), `src/app/spikes.tsx`, `docs/spikes/S3.md`

**What it does:** the service emits `onHeartbeat` every second. JS calls `ackHeartbeat(n)` straight from the listener, and native records the latency `elapsedRealtime − sentAt`. Request `POST_NOTIFICATIONS` only when `Build.VERSION.SDK_INT >= 33`.

- [x] **Step 1:** Implement it. Start the service with `ContextCompat.startForegroundService` while the app is visible. Call `startForeground(id, notification, FOREGROUND_SERVICE_TYPE_CAMERA or FOREGROUND_SERVICE_TYPE_MICROPHONE)` on API 29+.
- [x] **Step 2:** Build and run the release build. Start the heartbeat, then run three 10-minute scenarios: _(A50 2026-12-04: all three pass)_
  - (a) screen on, app foreground;
  - (b) screen off;
  - (c) app in the background (home button), screen on.
- [x] **Step 3:** Fill `docs/spikes/S3.md`: sent, acked and max latency for each scenario.
  - **Pass (per scenario):** acked/sent ≥ 99% and max latency ≤ 2000 ms.
  - **Mitigation to adopt** (spec §6.2 open risk): if (b) passes, there's nothing to do. If only (a) passes, the monitoring screen stays in the foreground with keep-awake and brightness dimmed (`expo-keep-awake` + `expo-brightness`). If (a) fails, port the engine to Kotlin (a new plan).
- [x] **Step 4:** Commit with `git commit -am "spike(S3): JS event delivery under foreground service"` (after `git add`). _(code committed d0065ce)_

---

### Task 5: Spike S4, pre-roll cost (1 h soak, release build)

**Files:**
- Modify: `CameraSpike.kt` (soak mode `startSoak(encodersAlwaysOn: Boolean, model: String, accelerator: String)`, `stopSoak(): { minutes, tempStartC, tempEndC, tempMaxC, batteryStartPct, batteryEndPct, cpuPctMean }`), `docs/spikes/S4.md`

**What it does:**
- Camera and inference always run, with the S2-chosen model at 5 Hz.
- With `encodersAlwaysOn`, the video and audio encoders run and their output is discarded.
- CPU %: sample `/proc/self/stat` utime+stime every 10 s.
- Temperatures: the same as S2.

- [x] **Step 1:** Implement it. _(code committed d0065ce, review fixes 7f36204)_
- [x] **Step 2:** Run two 60-minute soaks on the release build, with the phone at the window and charging as it will be in use: (a) encoders always on; (b) encoders off. _(A50 2026-12-04, at the desk on USB instead of the window: the user's choice)_
- [x] **Step 3:** Fill `docs/spikes/S4.md`.
  - **Decision rule:** keep pre-roll if, in (a), `tempMaxC ≤ 45` and `tempMaxC(a) − tempMaxC(b) ≤ 5`. Otherwise pre-roll is disabled by default: the setting stays, with default `preRollEnabled=false`.
- [x] **Step 4:** Commit with `git commit -am "spike(S4): pre-roll soak"` (after `git add`).

---

### Task 6: Decision checkpoint (docs only)

- [x] **Step 1:** Update `docs/architecture.md` with the S1–S4 outcomes:
  - §6.1: the chosen resolutions, inference variant and accelerator.
  - §6.2: the S3 mitigation.
  - Pre-roll kept or default-off.
- [x] **Step 2:** Add §6.3.1 "JSON contract" to the spec, verbatim from the block below. Update §6.1 bridge functions to the list in Task 11.
- [x] **Step 3:** Update the feature map: "Device spikes" → done; "Pre-roll" → done (kept) or to do (default off, with a note).
- [x] **Step 4:** If S2 chose a non-default inference input size or the S4 rule disables pre-roll, change `DEFAULT_SETTINGS` (`preRollEnabled`) in `src/core/settings` and its test in the same commit.
- [x] **Step 5:** Commit with `git commit -am "docs: record spike outcomes and JSON contract"`

**JSON contract (§6.3.1):**
```
GET  /api/status   → { state: "stopped"|"running"|"error", phase: "idle"|"recording"|"deciding"|"tail"|null,
                       fps: number, inferenceMs: number, batteryTempC: number|null, thermalStatus: number|null,
                       freeBytes: number, storageWarning: boolean, preRollActive: boolean, uptimeS: number, error?: string }
GET  /api/settings → Settings (src/core/settings schema)
PUT  /api/settings   body: partial patch → 200 Settings | 400 { errors: string[] } | 503 { errors: ["app not responding"] }
GET  /api/clips    → { clips: [{ id: string, startedAt: number, durationMs: number, sizeBytes: number,
                                 reason: "new_bag"|"no_new_bag"|"max_length"|"stopped", thumbnailUrl: string }] }  newest first
GET  /api/clips/:id            → video/mp4, Content-Disposition: attachment; filename="<id>.mp4"   | 404
GET  /api/clips/:id/thumbnail.jpg → image/jpeg | 404
DELETE /api/clips/:id          → 204 | 404
GET  /stream.mjpeg → multipart/x-mixed-replace; boundary=frame   (each part: Content-Type: image/jpeg)
WS   /ws  text frames: { type: "detections", t, frameWidth, frameHeight, detections: [{ cls, score, box: {x1,y1,x2,y2} }] }
                       { type: "engine", t, phase }
                       { type: "status", ...status }   every 2 s
CORS: any origin, methods GET PUT DELETE (LAN only, no auth, by spec).
Clip id: "yyyyMMdd-HHmmss" (local time), with suffix "-2", "-3"… on collision.
```

---

### Task 7: Encoded-sample ring buffer (JVM)

**Files:**
- Create: `.../core/media/EncodedSample.kt`, `.../core/media/SampleRingBuffer.kt`
- Test: `.../src/test/.../core/media/SampleRingBufferTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  enum class Track { VIDEO, AUDIO }
  class EncodedSample(val track: Track, val ptsUs: Long, val isKeyframe: Boolean, val data: ByteArray)
  class SampleRingBuffer(var maxDurationUs: Long) {
    fun add(sample: EncodedSample)
    fun snapshot(): List<EncodedSample>   // ordered by ptsUs, starts at a video keyframe
    fun clear()
    val sizeBytes: Long
  }
  ```

**Eviction rule:** after every `add`, while there is a second video keyframe K2 with `K2.ptsUs ≤ newestVideoPts − maxDurationUs`, drop everything with `ptsUs < K2.ptsUs`. The buffer therefore always covers at least `maxDurationUs` and starts at a keyframe.

**Snapshot rule:** start at the first video keyframe, and keep audio only from that keyframe's pts onward. If there's no keyframe yet, return an empty list.

- [x] **Step 1: Write the failing tests.** Video runs at 15 fps with a keyframe every 15 frames (1 s); audio is one sample every 23 220 µs. Each test fills the buffer from 0 to 12 s with `maxDurationUs = 10_000_000`:
  - `snapshotStartsAtKeyframe`: the first element is VIDEO and a keyframe.
  - `coversAtLeastMaxDuration`: last video pts − first pts ≥ 10 s and < 11 s.
  - `audioAlignedToFirstKeyframe`: no AUDIO pts is below the first keyframe's pts.
  - `emptyBeforeFirstKeyframe`: only non-key video frames gives an empty snapshot.
  - `shrinkMaxDurationEvictsOnNextAdd`: setting `maxDurationUs = 2_000_000`, then one more add, leaves the coverage between 2 s and 3 s.
  - `sizeBytesTracksContent`.
- [x] **Step 2: Run** `./gradlew :<module-project>:testDebugUnitTest --tests '*SampleRingBufferTest*'`. Expected: FAIL.
- [x] **Step 3: Implement it** with an `ArrayDeque`.
- [x] **Step 4: Run** the tests. Expected: PASS.
- [x] **Step 5: Commit** with `git commit -m "feat(native): keyframe-aligned encoded sample ring buffer"` (after `git add`).

---

### Task 8: Clip files, timestamp alignment, MP4 writer

**Files:**
- Create: `.../core/clips/ClipFiles.kt`, `.../core/clips/ClipIndex.kt`, `.../core/media/Timestamps.kt`, `.../android/media/Mp4ClipWriter.kt`
- Test: `ClipFilesTest.kt`, `TimestampsTest.kt`, `ClipIndexTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class ClipInfo(val id: String, val startedAt: Long, val durationMs: Long, val sizeBytes: Long, val reason: String)
  class ClipFiles(val dir: File) {                        // files/clips/
    fun newTemp(now: java.time.LocalDateTime): Pair<String, File>  // id per §6.3.1, file "<id>.mp4.part"
    fun keep(id: String, info: ClipInfo)                  // rename .part → .mp4, write "<id>.json"
    fun discard(id: String)                               // delete .part
    fun list(): List<ClipInfo>                            // from *.json, newest first
    fun delete(id: String): Boolean                       // mp4 + json + thumbnail
    fun file(id: String): File?; fun thumbnail(id: String): File?
  }
  fun rebase(samples: List<EncodedSample>, baseUs: Long): List<EncodedSample>  // pts - base; drops pts < base
  class Mp4ClipWriter(file: File, videoFormat: MediaFormat, audioFormat: MediaFormat?) {
    fun write(sample: EncodedSample); fun close()          // MediaMuxer; first video sample must be a keyframe
  }
  ```
  `ClipIndex` is not needed. Skip it if `ClipFiles.list()` covers it.

- [x] **Step 1: Write the failing tests** (JUnit `TemporaryFolder`):
  - `newTempIdFormatAndCollisionSuffix`: two calls in the same second give `20261130-142501` and `20261130-142501-2`.
  - `keepRenamesAndIndexes`.
  - `discardDeletesPart`.
  - `listNewestFirst`.
  - `deleteRemovesAllFiles`.
  - `rebaseSubtractsAndDropsEarlier`.
- [x] **Step 2: Run** the tests. Expected: FAIL.
- [x] **Step 3: Implement** the code. Use `org.json` for the `.json` sidecar (the JVM tests use the `org.json:json` test dependency).
- [x] **Step 4: Run** the tests. Expected: PASS.
- [x] **Step 5: Device check.** Reuse the S1 spike path with `Mp4ClipWriter` and a ring-buffer snapshot, then run the ffprobe check from Task 2. Expected: the file plays, and starts within about 1 s of the snapshot start. _(covered by the pipeline's pre-roll clip on the A50, checklist item 4)_
- [x] **Step 6: Commit** with `git commit -m "feat(native): clip files, timestamp rebase, MP4 writer"` (after `git add`).

---

### Task 9: YOLO preprocessing and postprocessing (JVM)

**Files:**
- Create: `.../core/detect/Letterbox.kt`, `.../core/detect/YuvToTensor.kt`, `.../core/detect/YoloDecode.kt`, `.../core/detect/RateLimiter.kt`, `.../core/detect/Detection.kt`
- Test: `LetterboxTest.kt`, `YuvToTensorTest.kt`, `YoloDecodeTest.kt`, `RateLimiterTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float)   // normalised 0–1
  data class Detection(val cls: String, val score: Float, val box: Box)           // cls "person"|"trash_bag"
  val CLASS_NAMES = listOf("person", "trash_bag")
  data class Letterbox(val scale: Float, val padX: Float, val padY: Float)
  fun computeLetterbox(frameW: Int, frameH: Int, inputSize: Int): Letterbox        // same formula as src/core/detection
  fun yuv420ToChw(y: ByteBuffer, u: ByteBuffer, v: ByteBuffer, width: Int, height: Int,
                  yRowStride: Int, uvRowStride: Int, uvPixelStride: Int, rotationDegrees: Int,
                  inputSize: Int, out: FloatArray)  // letterboxed, nearest-neighbour, pad value 114/255, RGB 0–1, planar CHW
  fun decodeEnd2End(out: FloatArray, rows: Int, lb: Letterbox, frameW: Int, frameH: Int, minScore: Map<String, Float>): List<Detection>
  fun decodeRaw(out: FloatArray, numClasses: Int, anchors: Int, lb: Letterbox, frameW: Int, frameH: Int,
                minScore: Map<String, Float>, nmsIou: Float = 0.5f): List<Detection>   // layout (1, 4+nc, A): cx,cy,w,h then scores; class-wise NMS
  class RateLimiter(var targetHz: Int) { fun shouldRun(nowMs: Long): Boolean }       // true at most targetHz times/s
  ```
  `rotationDegrees` comes from `ImageProxy.imageInfo.rotationDegrees`. `frameW` and `frameH` are post-rotation.

- [x] **Step 1: Write the failing tests:**
  - `letterboxMatchesTsCore`: 640×480 at 320 gives `(0.5, 0, 40)`, matching plan 1 Task 3.
  - `decodeEnd2EndSameVectorsAsTs`: copy the 5 cases from plan 1 Task 3 verbatim (bag row, threshold drop, unknown class, clamping, padding-only).
  - `decodeRawPicksBestClassAndNms`: two overlapping person anchors (IoU 0.8) keep the higher score only. A trash_bag anchor overlapping a person anchor is kept, because NMS is class-wise.
  - `yuvStridePaddingIgnored`: 4×2 planes with `yRowStride = 8` (padding bytes = 255) give the same output as `yRowStride = 4`.
  - `yuvGreyIsGrey`: Y = 128, U = V = 128 gives every non-pad value within 1/255 of 128/255.
  - `letterboxRoundTrip`: a frame-space point mapped to input space and back is within 1e-4.
  - `rotation90SwapsDims`.
  - `rateLimiter5Hz`: 100 calls over 1000 ms evenly spaced gives exactly 5 trues.
- [x] **Step 2: Run** the tests. Expected: FAIL.
- [x] **Step 3: Implement** the code. `decodeRaw`: per anchor, take the best class score; drop it if below `minScore[cls]`; convert cx,cy,w,h → xyxy; if the manifest's `box_units` is `normalized`, multiply by the input size; unmap via the letterbox; normalise and clamp; then greedy class-wise NMS at `nmsIou`.
- [x] **Step 4: Run** the tests. Expected: PASS.
- [x] **Step 5: Commit** with `git commit -m "feat(native): YOLO pre/post-processing for end2end and raw layouts"` (after `git add`).

---

### Task 10: LAN HTTP server (Ktor routes, JVM)

**Files:**
- Create: `.../core/http/Server.kt`, `.../core/http/Ports.kt`, `.../core/storage/StorageGuard.kt`
- Test: `ServerRoutesTest.kt`, `StorageGuardTest.kt`

**Interfaces:**
- Consumes: `ClipInfo` and `ClipFiles` (Task 8).
- Produces:
  ```kotlin
  interface StatusProvider { fun statusJson(): String }
  interface SettingsGateway { fun currentJson(): String; suspend fun requestPatch(patchJson: String): PatchResult }
  sealed interface PatchResult { data class Ok(val settingsJson: String): PatchResult
                                 data class Invalid(val errors: List<String>): PatchResult; object Timeout: PatchResult }
  interface ClipStore { fun list(): List<ClipInfo>; fun file(id: String): File?; fun thumbnail(id: String): File?; fun delete(id: String): Boolean }
  interface PreviewSource { val frames: kotlinx.coroutines.flow.SharedFlow<ByteArray> }   // JPEG bytes
  interface LiveFeed { val messages: kotlinx.coroutines.flow.SharedFlow<String> }          // §6.3.1 WS frames
  interface DashboardAssets { fun open(path: String): java.io.InputStream? }              // path relative to "dashboard/"
  fun Application.unmaskModule(status: StatusProvider, settings: SettingsGateway, clips: ClipStore,
                               preview: PreviewSource, live: LiveFeed, assets: DashboardAssets)
  fun startServer(port: Int = 8080, module: Application.() -> Unit): EmbeddedServer<*, *>  // CIO, host 0.0.0.0
  fun selectClipsToDelete(clips: List<ClipInfo>, freeBytes: Long, minFreeBytes: Long = 1L shl 30,
                          activeId: String?): List<String>   // oldest first until free ≥ min; never activeId
  ```
- Dashboard route `GET /{path...}`: try `path`, then `path + ".html"`, then `path + "/index.html"`; an empty path is `index.html`. The content type comes from `ContentType.defaultForFilePath`. `/api/*`, `/ws` and `/stream.mjpeg` take precedence.
- MJPEG: `respondBytesWriter(ContentType.parse("multipart/x-mixed-replace; boundary=frame"))`. Each frame is `--frame\r\nContent-Type: image/jpeg\r\nContent-Length: N\r\n\r\n<bytes>\r\n`.

- [x] **Step 1: Write the failing tests**, using `testApplication { application { unmaskModule(fakes…) } }`:
  - `statusReturnsProviderJson`.
  - `settingsGetReturnsCurrent`.
  - `settingsPutOkReturns200`, `settingsPutInvalidReturns400WithErrors`, `settingsPutTimesOutWith503`: the fake returns `Timeout`, and the body is `{"errors":["app not responding"]}`.
  - `clipsListNewestFirst`, `clipDownloadHasAttachmentHeader`, `clipMissingIs404`, `clipDeleteIs204ThenGetIs404`, `thumbnailServed`.
  - `dashboardServesIndexAndHtmlFallback`: `/` gives index.html, `/live` gives live.html, `/_expo/static/js/a.js` gives a JavaScript content type, and an unknown path is 404.
  - `corsAllowsAnyOrigin`: `Origin: http://192.168.1.10:8081` gives the `Access-Control-Allow-Origin` header.
  - `wsForwardsLiveMessages`: emit 2 messages and receive 2 text frames, in order.
  - `mjpegFirstPartWellFormed`: read until the second boundary and check the headers and JPEG magic `FF D8`.
  - `mjpegClientDisconnectDoesNotBreakNextClient`: client 1 cancels after one part, then client 2 receives a part.
  - `storageGuardDeletesOldestUntilFloor`, `storageGuardSkipsActiveClip`, `storageGuardNoopWhenEnoughSpace`.
- [x] **Step 2: Run** the tests. Expected: FAIL.
- [x] **Step 3: Implement** the code. The settings `requestPatch` timeout lives in the gateway implementation (Task 11, 2000 ms). `Timeout` maps to 503.
- [x] **Step 4: Run** the tests. Expected: PASS.
- [x] **Step 5: Commit** with `git commit -m "feat(native): Ktor LAN server routes, MJPEG, WS, storage guard"` (after `git add`).

---

### Task 11: Pipeline service and module bridge (device)

**Files:**
- Modify: `PipelineService.kt` (full version), the module definition
- Create: `.../android/CameraPipeline.kt`, `.../android/AudioPipeline.kt`, `.../android/LiteRtDetector.kt`, `.../android/JsSettingsGateway.kt`, `.../android/AssetDashboard.kt`, `.../android/SettingsStore.kt` (SharedPreferences "unmask", key "settings")
- Create: `docs/device-checklist.md`

**Interfaces (bridge, binding for Task 12):**
```
AsyncFunction requestPermissions(): { granted: boolean }
AsyncFunction start(): void            // starts PipelineService (camera, inference, server :8080)
AsyncFunction stop(): void
Function startClip(includePreRoll: boolean): void
Function finishClip(keep: boolean, reason: string): void
Function getSettingsJson(): string | null    // persisted settings, null on first run
Function applySettingsJson(json: string): void   // already validated by JS; persists + applies (inferenceRate, minScore, preRoll*)
Function resolveSettingsRequest(requestId: string, responseJson: string): void
         // responseJson: {"ok":true,"settings":{…}} | {"ok":false,"errors":[…]}
Function reportEnginePhase(phase: string, t: number): void
Function getStatusJson(): string             // §6.3.1 status
Events: onDetections { t, frameWidth, frameHeight, detections: [{cls,score,x1,y1,x2,y2}] }
        onStatus (status JSON fields, every 2 s)
        onSettingsRequest { requestId, patchJson }
        onHeartbeat (kept from S3)
```
Data flow:
- **Camera:** CameraX `Preview` goes to the encoder surface and `ImageAnalysis` goes to the detector. `RateLimiter(settings.inferenceRate)` gates each frame, then `yuv420ToChw` → `CompiledModel.run` → decode (layout from `models/manifest.json`; model file from the S2 choice).
- **Detections:** sent both as `onDetections` and to `LiveFeed`.
- **Encoders:** they write to `SampleRingBuffer` when pre-roll is enabled, and always to the active `Mp4ClipWriter` when there is one.
- **`startClip(true)`:** a new temp file is created, and the ring snapshot is rebased and written first.
- **`finishClip`:** keep or discard, a thumbnail at 50% via `MediaMetadataRetriever`, then the storage guard runs.
- **Preview JPEG:** produced only while an MJPEG client is connected (`subscriptionCount > 0`), at 3 fps, using `YuvImage.compressToJpeg` quality 70.

- [x] **Step 1:** Implement it. Run the existing JVM tests. Expected: still PASS.
- [x] **Step 2:** Write `docs/device-checklist.md`. Each item gets a checkbox and an expected result:
  1. Permissions granted, and the notification shows "Monitoring".
  2. `curl http://<phone-ip>:8080/api/status` returns `state: "running"`.
  3. `/stream.mjpeg` opens in a PC browser.
  4. With `startClip`/`finishClip(true)` driven by the spikes screen buttons, `/api/clips` lists a clip that plays with sound.
  5. `finishClip(false)` leaves no file in `files/clips/`.
  6. Screen off for 10 min: `/api/status` stays reachable, **and capture keeps running**: the analysis fps and the detection rate after 10 min are > 0 and within 20 % of the screen-on values (the camera must be bound to the service's `LifecycleOwner`, not the activity; no spike covered this — review finding, 2026-12-02).
  7. 1 h run: record the temperature into the checklist.
- [x] **Step 3:** Run the checklist on the A50 (items 1–6) and tick it in the file.
  - Patterns to keep from the Task 1–5 review: `start()` releases partial state on failure; the module's `OnDestroy` stops everything it started; `startForeground` failures are caught (no app crash); models are created and run on the same thread; notifications are optional when asking for permissions; ship a monochrome small-icon drawable.
- [x] **Step 4:** Commit with `git commit -m "feat(native): pipeline service and JS bridge"` (after `git add`).

---

### Task 12: JS side: bridge wrapper, engine runner, settings round trip, monitoring screen

**Files:**
- Create: `src/core/api/types.ts` (`PipelineStatus`, `ClipInfo`, `LiveMessage`, per §6.3.1)
- Create: `src/pipeline/native.ts` (typed wrapper of the module), `src/pipeline/engine-runner.ts`, `src/pipeline/settings-bridge.ts`
- Create: `src/pipeline/engine-runner.test.ts`, `src/pipeline/settings-bridge.test.ts`
- Modify: `src/app/index.tsx` (monitoring screen), `docs/features/feature-map.md`

**Interfaces:**
- Consumes: `stepEngine`, `createEngineState`, `stopEngine` (plan 1); `applySettingsPatch`, `parseSettings`, `DEFAULT_SETTINGS` (plan 1); and the bridge from Task 11.
- Produces:
  ```ts
  export interface PipelineNative { startClip(pre: boolean): void; finishClip(keep: boolean, reason: FinishReason): void;
    reportEnginePhase(phase: Phase, t: number): void; getSettingsJson(): string | null; applySettingsJson(json: string): void;
    resolveSettingsRequest(id: string, json: string): void; addListener(ev: string, fn: (e: any) => void): { remove(): void } }
  export function createEngineRunner(native: PipelineNative, getSettings: () => Settings): { onDetections(e: NativeDetectionsEvent): void; stop(t: number): void }
      // converts {x1..} → Detection, runs stepEngine, executes commands in order, reports the phase when it changes
  export function loadSettings(native: PipelineNative): Settings          // persisted → parseSettings, else DEFAULT_SETTINGS (and applies it)
  export function handleSettingsRequest(native: PipelineNative, current: Settings, e: { requestId: string; patchJson: string }): Settings
      // applySettingsPatch → resolveSettingsRequest(ok/errors) → on ok applySettingsJson; returns the new current
  ```

- [x] **Step 1: Write failing tests** with a fake `PipelineNative` that records calls:
  - `runnerStartsAndKeepsClip`: replay plan 1's "person leaves a bag" frames as native events. The calls are `startClip(true)`, then `finishClip(true, 'new_bag')`, and phases are reported `recording`, `tail`, `idle`.
  - `runnerIgnoresMalformedEvent`: an event with no `detections` makes no calls and doesn't throw.
  - `settingsRequestValid`: the response is `{"ok":true,…}` and `applySettingsJson` is called once.
  - `settingsRequestInvalid`: the response is `{"ok":false,"errors":[…]}` and `applySettingsJson` isn't called.
  - `settingsRequestBadJson`: `patchJson: "{"` gets an errors response.
  - `loadSettingsFirstRun`: `null` gives `DEFAULT_SETTINGS`, and `applySettingsJson` is called.
  - `loadSettingsCorrupt`: a corrupt stored value gives defaults.
- [x] **Step 2: Run** `npx jest src/pipeline`. Expected: FAIL.
- [x] **Step 3: Implement** `src/pipeline/*` and `src/core/api/types.ts`.
- [x] **Step 4: Run** the tests. Expected: PASS.
- [x] **Step 5: Build the monitoring screen** (`index.tsx`, native): state, phase, fps, temperature, and the dashboard URL `http://<ip>:8080` from `expo-network` `getIpAddressAsync()`. Start and Stop buttons. `useKeepAwake()` while running, and a "Dim screen" toggle via `expo-brightness` (set 0.05 and restore).
- [x] **Step 6:** Run `npx jest && npx expo lint && npx tsc --noEmit`. Expected: clean.
- [ ] **Step 7: Device check:** a real walk-through. Walk in with a bag and leave it: the clip is kept. Walk through carrying the bag: nothing is kept. Record both in `docs/device-checklist.md`. _(deferred by the user to the trained model: the COCO probe model barely detects bags; see docs/device-checklist.md)_
- [x] **Step 8:** Update the feature map: "Camera + recording pipeline", "On-device detection", "Event engine" (on the device) and "Recordings" (API) → done.
- [x] **Step 9: Commit** with `git commit -m "feat: JS engine runner, settings bridge, monitoring screen"` (after `git add`).

---

### Task 13: Dashboard packaging and the 1-hour run

**Files:**
- Create: `scripts/build-dashboard.mjs`
- Create: `modules/unmask-pipeline/android/src/main/assets/dashboard/index.html` (placeholder, kept only until plan 3 Task 9)
- Modify: `package.json` (`"build:dashboard": "expo export -p web && node scripts/build-dashboard.mjs"`), `.gitignore` (`modules/unmask-pipeline/android/src/main/assets/dashboard/` except the placeholder; `…/assets/models/`)

**Interfaces:**
- Produces: `build-dashboard.mjs` copies `dist/` into `…/assets/dashboard/`, excluding `models/` and `ort/` (those are web-test-mode files). It exits non-zero if `dist/index.html` is missing.

- [x] **Step 1:** Write `scripts/build-dashboard.test.mjs`, run with `node --test`: on a temp `dist/` containing `index.html`, `live.html`, `models/x.onnx` and `ort/y.wasm`, the copy contains the first two only.
- [x] **Step 2:** Run `node --test scripts/`. Expected: FAIL, then implement, then PASS.
- [x] **Step 3:** Run device checklist item 7 (1 h at the window, release build). Record the temperature and storage use. _(A50 at the desk on USB, the user's choice: pass, 27.4 → 28.2 °C max; see docs/device-checklist.md. Window run in sun still to do.)_
- [x] **Step 4:** Commit with `git commit -m "feat: dashboard packaging into APK assets"` (after `git add`).
