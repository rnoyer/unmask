# Unmask — Architecture

Status: **validated** · Date: 2026-11-29 (validated 2026-11-30; revised 2026-11-30 after version and API checks)

## 1. Intent

Someone regularly leaves trash bags next to the building's front door. A phone at a
first-floor kitchen window, looking down at the street, records anyone who leaves a bag
in a user-selected rectangular area, so the person can be identified. Everything runs on the phone and
the LAN. Nothing goes to the cloud.

## 2. Goals, non-goals, anti-goals

**Goals**

- Android app (test device: Samsung Galaxy A50, Android 11 / API 30) running a fine-tuned
  YOLO26 model on the live camera feed.
- Recordings include **sound** (video + audio).
- A LAN-only web dashboard served by the phone: live view, drawing the detection area,
  settings (timings, clip length, pre-roll), and a list of recordings to download.
- Event "bag deposited": defined in §5.
- A web build of the same app that runs the full pipeline in a browser (webcam or video
  file), so detection can be tested on a PC.

**Non-goals (for now)**

- Notifications (planned for later).
- Dashboard authentication (LAN only, explicitly not needed).
- iOS.
- Face recognition / identification. The app records; the user identifies.

**Anti-goals** (failure even if it technically works)

- Missing the depositor's face because recording started too late.
- Filling storage or overheating the phone during 24/7 operation.
- Keeping clips of every passer-by (clips are discarded when no bag is left).

## 3. Constraints

- Expo SDK 58, React Native 0.88, Expo Router, TypeScript, Continuous Native Generation
  (no hand-edited `android/`). Native code lives in a **local Expo module** (`modules/`).
- Low-compute target device (Exynos 9610, Mali-G72). No NPU assumption. Every
  performance claim must be benchmarked on the A50.
- Training on the dev PC: RTX 3050 Ti, 4 GB VRAM.
- Public datasets only (no own footage yet).

## 4. Approaches considered

|       | Approach                                                                                                                                                   | Verdict                                                                                                                                           |
| ----- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| A     | VisionCamera v5 + react-native-fast-tflite frame processor + custom plugins for the encoder and HTTP server                                                | Rejected. VisionCamera has no pre-roll/ring buffer, so a custom encoder is needed anyway, and it stacks several frame consumers on a weak device. |
| **B** | **One local Expo module in Kotlin owns camera → encoder → inference → HTTP server. JS gets detections and status only. Event logic in shared TypeScript.** | **Chosen by the user.** One owner of the camera pipeline, stable 24/7, logic testable without a phone.                                            |

## 5. The event: "a bag was deposited"

Decided with the user; items marked _(builder call)_ are defaults I chose that can be changed.

```
            person in area ≥ personConfirm (1 s)
  IDLE ─────────────────────────────────────────▶ RECORDING
   ▲  (keeps a snapshot of the bags already            │
   │   in the area while nobody is there)              │ all persons out of area
   │                                                   │ ≥ personExit (2 s)
   │                                                   ▼
   │           no new bag                          DECIDING
   └──── discard clip ◀──────────────────────── (look for a bag not in the
   │                                              snapshot, stable ≥ bagStable 2 s)
   │           new bag                                  │
   └──── keep clip (+ tail) ◀───────────────────────────┘
```

- **Snapshot:** while IDLE, the set of bags in the area is updated continuously. It is
  frozen the moment a person _enters_ the area, so it reflects the area _before_ their
  arrival.
- **New bag:** a bag detection in the area that does not match (IoU below a threshold,
  _builder call_ 0.3) any bag in the snapshot, seen for ≥ `bagStable`.
- **Several people:** one recording covers all of them. The decision happens when the
  last person leaves.
- **Clip bounds:** [pre-roll, if enabled] + time in the area + `tail` (_builder call_,
  default 5 s) after the decision. The total is capped at `maxClipLength` (default 60 s).
  When the cap is hit, the clip is kept only if a new bag (one not in the snapshot) was
  seen during it, even briefly; otherwise it is discarded (user decision 2026-12-04: on the
  A50, someone staying in view produced a kept 60 s clip every minute). If people are still
  in the area, the next clip starts at once.
- **"In the area":** the bottom-centre point of the bounding box (the feet / where the
  bag rests) is inside the user's area _(builder call)_, edges included.
- **The area** is an axis-aligned rectangle in normalised coordinates. It defaults to the
  **whole image**. In the web dashboard the user can drag a smaller rectangle or square
  with the mouse.
- **After keeping a clip,** the new bag joins the snapshot, so it doesn't trigger again.
- All timings are editable in the dashboard. Defaults: `personConfirm` 1 s,
  `personExit` 2 s, `bagStable` 2 s, `tail` 5 s, `maxClipLength` 60 s, pre-roll 10 s.

This logic is a **pure TypeScript state machine** (`src/core/event-engine`) fed with
timestamped detections. It never touches the camera, so it is fully unit-tested by
replaying scripted detection sequences.

## 6. System overview

```
┌──────────────────────────── Android phone ────────────────────────────┐
│  Local Expo module "unmask-pipeline" (Kotlin)                         │
│                                                                       │
│   CameraX ──PRIV──▶ MediaCodec H.264 (hw) ──▶ RingBuffer (pre-roll)   │
│   AudioRecord ────▶ MediaCodec AAC ─────────▶ RingBuffer (pre-roll)   │
│      │                                          │                     │
│      │                                          ▼                     │
│      │                                   ClipWriter (MediaMuxer, mp4) │
│      └──YUV (small)──▶ Analyzer ──▶ LiteRT YOLO26n ──▶ detections ──┐ │
│                          │                                          │ │
│                          └──▶ JPEG preview frames                   │ │
│                                                                     │ │
│   Ktor CIO HTTP server (LAN) ◀── settings / clips / MJPEG / WS ─────┤ │
│                                                                     │ │
│   Foreground service (camera type) keeps the pipeline alive         │ │
└─────────────────────────────────────────────────────────────────────┼─┘
                               events ▲ │ startClip / finishClip(keep) │
                                      │ ▼                              │
┌──────────── React Native JS (same app) ─────────────────────────────┴─┐
│  EventEngine (shared TS) · settings store · status screen             │
└───────────────────────────────────────────────────────────────────────┘

┌─────────── Browser on the LAN ───────────┐  ┌──── Browser (test mode) ─────────┐
│ Dashboard = Expo web static export,      │  │ Same web bundle, "standalone":   │
│ served by the phone's Ktor server        │  │ getUserMedia / video file →      │
│ talks to /api/* and /ws                  │  │ onnxruntime-web YOLO26 (.onnx) → │
│                                          │  │ EventEngine → MediaRecorder      │
└──────────────────────────────────────────┘  └──────────────────────────────────┘
```

### 6.1 Native module `unmask-pipeline` (Kotlin, `modules/unmask-pipeline`)

Scaffolded with `create-expo-module --local`. Responsibilities:

- **Camera (CameraX 1.7.x):** two streams only. **PRIV** feeds the encoder's input surface
  (720p, ~15 fps, _builder call_). A small **YUV** `ImageAnalysis` stream (e.g. 640×480)
  is used for inference and the preview. CameraX guarantees PRIV + YUV at preview size on
  every hardware level. The A50's actual level must be checked in Spike S1. The phone
  screen shows no camera preview, which saves power.
  **S1 (A50, 2026-12-04):** back camera level `LIMITED`; Preview 1280×720 + analysis
  640×480 `YUV_420_888` bind together, 14.7 fps each, with H.264 + AAC running. No fallback
  needed.
- **Encoder + ring buffer:** MediaCodec H.264 using the hardware encoder. When pre-roll is
  on, the encoder runs all the time and encoded samples (not raw frames) go into a
  time-bounded ring buffer that always starts at a keyframe. Estimate at 2 Mbit/s: about
  2.5 MB of RAM for 10 s. When pre-roll is off, the encoder starts on `startClip`.
  Pattern: Grafika `CircularEncoder`.
  **S4 outcome (A50, 2026-12-04): pre-roll stays on by default.** 60 min with the encoders
  always on vs 60 min without (release build, inference 5 Hz on GPU, on USB at a desk): battery
  max 26.8 °C in both, so the rule (max ≤ 45 °C and ≤ 5 °C above the encoders-off run) passes
  with a wide margin. The encoders cost ~28 % of one core in total (app +11, codec services +13,
  camera +5; the A50 has 8 cores). Details: `docs/spikes/S4.md`.
- **Audio:** AudioRecord (mono, 44.1 kHz _(builder call)_) → MediaCodec AAC-LC
  (~64 kbit/s). Audio samples go into the same time-bounded ring buffer as video (about
  80 KB for 10 s). Needs the `RECORD_AUDIO` permission and the foreground service type
  `camera|microphone`.
- **ClipWriter:** MediaMuxer → MP4 with a video track and an audio track, timestamps
  aligned on the first video keyframe, in app-private storage (`files/clips/`). It writes to a
  temp file and renames it on keep, or deletes it on discard.
- **Inference:** LiteRT 2.4.1 `CompiledModel` running YOLO26n (compiled with `-Xskip-metadata-version-check`: LiteRT is built with Kotlin 2.4, RN 0.88 uses 2.2; see `modules/unmask-pipeline/README.md`). The export is `.tflite`
  with an **NCHW** float32 RGB 0–1 input, and input size 320 or 416.
  - **Variants:** FP32, `w8a32` (dynamic INT8) or static INT8. There is no separate FP16
    LiteRT export. All of these are decided by the S2 benchmark.
  - **Throttling:** it runs at a target rate (default 5 inferences/s), on GPU with CPU
    fallback.
  - **Postprocessing** (confidence threshold, scaling boxes back to the frame) is done in
    Kotlin and handles **both output layouts**. Ultralytics documents that LiteRT INT8 and
    `w8a16` fall back to the raw one-to-many head. The export probe (`ml/EXPORTS.md`) found
    that with Ultralytics 8.4.222 **every** LiteRT variant, FP32 and `w8a32` included, is
    `raw`: the end-to-end head needs `nms=False`, which the LiteRT exporter does not accept.
    Android therefore takes the `raw` path with NMS unless that changes. Those raw LiteRT
    outputs are also **normalised 0–1** (ONNX `end2end` is in input pixels); the manifest's
    measured `box_units` field says which, per file.
    - `end2end` `(1, N, 6)`: NMS-free, no NMS step.
    - `raw` `(1, 4+nc, anchors)`: class-wise NMS.
  - **Layout detection:** the layout is read from the model manifest written by `ml/`.
  - **S2 choice (A50, 2026-12-04): `w8a32`, input 320, GPU.** Benchmark p95 29 ms,
    sustained at 5 Hz p95 42 ms for 10 min, battery 25 → 26 °C. The GPU is 4–7× faster than
    the CPU (best CPU: static INT8 at 320, p95 111 ms). GPU init takes ~3 s (shader
    compilation): load once at start, off the main thread. 416 on GPU also fits (p95 59 ms
    sustained) if small bags need it; that is a model/config change. Details: `docs/spikes/S2.md`.
- **Preview frames:** the latest YUV frame is compressed to JPEG at a low rate (about
  2–5 fps) only while a dashboard client is connected.
- **HTTP server:** Ktor server CIO **3.3.3** on port 8080 _(builder call)_.
  - It is pinned to 3.3.x because Ktor 3.6 is built with Kotlin 2.3, while the RN 0.88
    toolchain is Kotlin 2.2.0.
  - It serves the dashboard's static files from the APK assets through a small custom
    route, because Ktor's `staticResources` reads the classpath, not Android assets. It
    also serves the API in §6.3.
  - CORS allows any origin (LAN only).
  - NanoHTTPD was rejected: last release 2016.
- **Foreground service** (`foregroundServiceType="camera|microphone"`) plus a wake lock, so
  monitoring continues with the screen off or dimmed. Its permissions and `<service>` are
  declared in the **module's own `AndroidManifest.xml`**, which is merged at build time.
  There is no config plugin, and `android/` is never edited.
- **JS bridge (Expo Modules API):** the full list is in plan
  `docs/superpowers/plans/2026-11-30-native-pipeline.md` Task 11.
  - Functions: `requestPermissions()`, `start()`, `stop()`, `startClip(includePreRoll)`
    (false for a clip that follows the previous one directly, so footage isn't
    duplicated), `finishClip(keep, reason)`, `getSettingsJson()`,
    `applySettingsJson(json)`, `resolveSettingsRequest(id, json)`,
    `reportEnginePhase(phase, t)` and `getStatusJson()`.
  - Events: `onDetections`, `onStatus`, `onSettingsRequest`, plus `onHeartbeat` (kept
    from Spike S3).
- **Settings flow:** `PUT /api/settings` is forwarded to JS as `onSettingsRequest`.
  1. JS validates it with the shared Zod schema and answers with
     `resolveSettingsRequest`.
  2. Native then persists the result (SharedPreferences) and applies it.
  3. If JS hasn't answered within 2 s, the PUT gets a 503.

  This keeps a single validator.

### 6.2 Shared TypeScript core (`src/core/`, no React, no platform APIs)

- `event-engine/`: the state machine from §5.
- `geometry/`: point-in-rectangle, IoU, coordinate normalisation (0–1, so the area stays
  independent of resolution).
- `settings/`: a schema (Zod) with defaults and validation. Used by the app, the
  dashboard and the native side via JSON.
- `detection/`: the `Detection` type and YOLO output decoding for the web/ONNX path. ONNX
  is exported with `nms=False`, which gives `(1, 300, 6)` rows of `x1, y1, x2, y2, score,
class` in input pixels.
- `api/`: TypeScript types for the JSON contract in §6.3.1.
- The engine uses **no JS timers**. It only advances on detection frames, so throttled
  background timers can't stall it.

**Open risk:** on Android the EventEngine runs in the RN JS runtime. If Android suspends JS
while the app is in the background, events would be missed. Mitigations, in order: keep
the app in the foreground in a "monitoring" screen with the screen dimmed (the phone sits
at the window permanently anyway); otherwise run the JS engine in a headless context; as a
last resort, port the engine to Kotlin, keeping the TS tests as the specification. This is
verified in Spike S3.

**S3 outcome (A50, 2026-12-04): no mitigation needed.** Under the foreground service, 1 s
native → JS heartbeats (acked from JS) arrived 100 % with the screen off (Doze, 628/628, max
16 ms), in the background (627/627) and in the foreground (626/626), 10 min each, release
build. Not yet covered: hours-long Doze (Task 13's 1-hour run) and the real per-frame JS load.

### 6.3 LAN API (served by the phone)

| Method  | Path             | Purpose                                                           |
| ------- | ---------------- | ----------------------------------------------------------------- |
| GET     | `/`              | Dashboard (static web export)                                     |
| GET     | `/api/status`    | Pipeline state, fps, inference ms, temperature, free storage      |
| GET/PUT | `/api/settings`  | Read/update settings (validated against the shared schema)        |
| GET     | `/api/clips`     | List kept clips (id, start time, duration, size, thumbnail)       |
| GET     | `/api/clips/:id` | Download MP4                                                      |
| DELETE  | `/api/clips/:id` | Delete a clip                                                     |
| GET     | `/stream.mjpeg`  | Live preview (MJPEG)                                              |
| WS      | `/ws`            | Live detections + engine state (for drawing overlays client-side) |

Also: `GET /api/clips/:id/thumbnail.jpg`. The exact JSON shapes are in §6.3.1 (added by the
native plan, Task 6, after the spikes).

#### 6.3.1 JSON contract

```
GET  /api/status   → { state: "stopped"|"running"|"error", phase: "idle"|"recording"|"deciding"|"tail"|null,
                       fps: number, inferenceMs: number, batteryTempC: number|null, thermalStatus: number|null,
                       freeBytes: number, storageWarning: boolean, preRollActive: boolean, uptimeS: number, error?: string }
GET  /api/cameras  → { cameras: [{ id: string, facing: "back"|"front"|"external", focalMm: number|null,
                                   autofocus: boolean, isDefault: boolean, active: boolean }] }
                     (the cameras the app can open; Settings.cameraId picks one, null = the default back camera;
                      changing it rebinds the camera inside
                      the running service; a recording clip is kept as "stopped" and the engine restarts idle.
                      If the new camera fails to start, the previous one is used again: state stays "running"
                      with `error` set (cleared by the next successful switch), and that id is not retried
                      until cameraId changes. state "error" means no camera works: set cameraId to another camera (or null), then Stop and Start. Added 2026-12-04: the A50's back camera can't focus.)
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

Storage guard _(builder call)_: when free space drops below 1 GB, the oldest clips are
deleted first, and the dashboard shows a warning. A clip being written is never deleted, nor
the clip just kept (the newest evidence survives even when 1 GB can't be reached). Unfinished
`.part` files left by a crash are deleted at pipeline start.

### 6.4 Dashboard + web test mode (one Expo web bundle)

- Built with `expo export -p web` as a **static** export, which means changing
  `web.output` from `"server"` to `"static"` in `app.json`. The output is copied into the
  native module's assets at build time.
- A `CameraBackend` interface hides where the data comes from:
  - `RemotePhoneBackend`: the dashboard served by the phone (`/api`, `/ws`,
    `/stream.mjpeg`).
  - `BrowserBackend`: test mode. The pipeline:
    1. getUserMedia or a video file.
    2. onnxruntime-web 1.31.1, loaded as a UMD script from `public/ort/` rather than
       bundled by Metro, with WebGPU and WASM fallback. It runs the `.onnx` export of the
       same model.
    3. The same EventEngine.
    4. MediaRecorder (video + audio) for clips.

    Pre-roll uses two or three staggered MediaRecorders, which gives between `preRoll`
    and 2×`preRoll` of footage before the trigger. Test-mode clips are kept in memory.

- Screens: Live (video + area editor: drag a rectangle over the image with the mouse, whole image by default + detection
  overlay), Settings, Recordings (list + download + delete).
- On the phone itself, the RN screens are minimal: monitoring status, dashboard URL/IP,
  start/stop, keep-awake and an optional dimmed screen.
- Settings and Recordings are universal RN components. Live and the area editor are web-only
  (`.web.tsx`, re-exported from `src/app` per Expo Router's platform-extension rule).

### 6.5 ML pipeline (`ml/`, Python, uv-managed)

- **Stack:** Python 3.12, Ultralytics 8.4.222 (AGPL-3.0, personal use), and PyTorch
  2.14.1+cu130. `litert-torch` needs torch < 2.15, and the dev GPU driver supports CUDA
  13.0. The base model is YOLO26n.
- **Classes:** `0 = person`, `1 = trash_bag`, everywhere.
- **Data:** licences are recorded per dataset in `ml/DATASETS.md`.
  - **Trash bags:**
    - Roboflow Universe garbage-bag sets, chosen by the user. They need a free account and
      API key, because the pages can't be fetched automatically. Licence is checked on
      each page.
    - Open Images V7 "Plastic bag": annotations CC BY 4.0, images CC BY 2.0, via
      FiftyOne. Reviewed by eye, because shopping bags aren't bin bags.
  - **People seen from above:**
    - VisDrone2019-DET `pedestrian` + `people` merged into `person`. There's no licence
      file in the repo, so it's recorded as academic/personal use. Boxes under 16 px at
      train size are dropped.
    - MOT17-04 and MOT20-03, both "elevated viewpoint", CC BY-NC-SA 3.0, with a temporal
      train/test split.
    - A COCO `person` subset via FiftyOne, to avoid forgetting.
  - A curation script remaps labels, dedupes, and builds a held-out high-angle test split.
- **Training** fits within 4 GB VRAM: imgsz 416, AutoBatch at a 0.7 memory fraction, AMP.
- **Export:**
  - ONNX FP32 with `nms=False` for the web.
  - LiteRT FP32, `w8a32` and static INT8 at 320 and 416 for Android.
  - Each file's real input/output shapes and layout are recorded in `manifest.json`, and a
    parity test checks the exports against the `.pt`.
  - Evaluation: mAP per class on the held-out high-angle split.
- Known risk: a gap between public data and the real window viewpoint. A later upgrade is
  to fine-tune on own footage, which the app itself will be collecting.

## 7. Testing strategy (TDD)

| Layer          | Tool                                        | What                                                                                                                                                           |
| -------------- | ------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Shared TS core | Jest (jest-expo)                            | Event-engine scenarios (person passes with bag → discard; leaves bag → keep; bag pre-existing → discard; two people; lingering cap), geometry, settings schema |
| RN/web UI      | React Native Testing Library                | Area editor, settings form, recordings list                                                                                                                    |
| Kotlin         | JUnit + Robolectric where possible          | Ring buffer (keyframe start, time bound, audio/video alignment), YOLO postprocessing, HTTP routes (Ktor test host), storage guard                              |
| ML             | pytest                                      | Label remapping, dataset curation, export sanity (output shape, known-image detection)                                                                         |
| On device      | Benchmark harness screen + manual checklist | fps, inference ms per delegate, CPU/RAM, temperature over 1 h, pre-roll cost                                                                                   |
| Web end-to-end | Playwright _(builder call)_                 | Test mode with a recorded video file → expected kept/discarded clips                                                                                           |

## 8. Spikes before committing (on the A50)

Implementation plans: `docs/superpowers/plans/2026-11-30-*.md`. Global order:

1. ML plan Tasks 1–2: the export probe with pretrained weights.
2. The shared TS core.
3. The native pipeline, which includes these spikes.
4. The dashboard + web test mode.

The rest of the ML plan runs in parallel. Each spike's results go in
`docs/spikes/S<n>.md`, with the pass rule given in the plan.

- **S1 Camera:** the A50's hardware level; PRIV + YUV bind succeeds; encoder surface works
  at 720p.
- **S2 Inference:** YOLO26n at 320/416, LiteRT FP32 vs w8a32 vs INT8 (probe exports of the pretrained model), GPU vs CPU; ms per inference and
  sustained temperature.
- **S3 Background:** whether JS events keep arriving with the screen off under the
  foreground service.
- **S4 Pre-roll cost:** CPU/battery/temperature, with the video + audio encoders always on vs only on
  trigger. **This decides whether pre-roll stays.**

## 9. Left to the builder

Exact resolutions and bitrates, the IoU threshold, port number, thumbnail generation,
dashboard visual design, and the file layout inside `modules/` and `src/`. Everything here
marked _(builder call)_ can be changed without revisiting this document.
