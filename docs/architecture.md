# Unmask — Architecture

Status: **validated** · Date: 2026-11-29 (validated 2026-11-30)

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

| | Approach | Verdict |
|---|---|---|
| A | VisionCamera v5 + react-native-fast-tflite frame processor + custom plugins for the encoder and HTTP server | Rejected. VisionCamera has no pre-roll/ring buffer, so a custom encoder is needed anyway, and it stacks several frame consumers on a weak device. |
| **B** | **One local Expo module in Kotlin owns camera → encoder → inference → HTTP server. JS gets detections and status only. Event logic in shared TypeScript.** | **Chosen by the user.** One owner of the camera pipeline, stable 24/7, logic testable without a phone. |

## 5. The event: "a bag was deposited"

Decided with the user; items marked *(builder call)* are defaults I chose that can be changed.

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
  frozen the moment a person *enters* the area, so it reflects the area *before* their
  arrival.
- **New bag:** a bag detection in the area that does not match (IoU below a threshold,
  *builder call* 0.3) any bag in the snapshot, seen for ≥ `bagStable`.
- **Several people:** one recording covers all of them. The decision happens when the
  last person leaves.
- **Clip bounds:** [pre-roll, if enabled] + time in the area + `tail` (*builder call*,
  default 5 s) after the decision. The total is capped at `maxClipLength` (default 60 s).
  If the cap is hit while people are still in the area, the clip is kept *(builder call:
  someone lingering at the door counts as suspicious)*. That clip ends and the next one
  starts at once.
- **"In the area":** the bottom-centre point of the bounding box (the feet / where the
  bag rests) is inside the user's area *(builder call)*, edges included.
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
  (720p, ~15 fps, *builder call*). A small **YUV** `ImageAnalysis` stream (e.g. 640×480)
  is used for inference and the preview. CameraX guarantees PRIV + YUV at preview size on
  every hardware level. The A50's actual level must be checked in Spike S1. The phone
  screen shows no camera preview, which saves power.
- **Encoder + ring buffer:** MediaCodec H.264 using the hardware encoder. When pre-roll is
  on, the encoder runs all the time and encoded samples (not raw frames) go into a
  time-bounded ring buffer that always starts at a keyframe. Estimate at 2 Mbit/s: about
  2.5 MB of RAM for 10 s. When pre-roll is off, the encoder starts on `startClip`.
  Pattern: Grafika `CircularEncoder`.
- **Audio:** AudioRecord (mono, 44.1 kHz *(builder call)*) → MediaCodec AAC-LC
  (~64 kbit/s). Audio samples go into the same time-bounded ring buffer as video (about
  80 KB for 10 s). Needs the `RECORD_AUDIO` permission and the foreground service type
  `camera|microphone`.
- **ClipWriter:** MediaMuxer → MP4 with a video track and an audio track, timestamps
  aligned on the first video keyframe, in app-private storage (`files/clips/`). It writes to a
  temp file and renames it on keep, or deletes it on discard.
- **Inference:** LiteRT 2.4.x `CompiledModel` running YOLO26n (NMS-free, LiteRT/.tflite
  export, input 320 or 416, FP16 or INT8, all to be decided by benchmark). It is throttled
  to a target rate (default 5 inferences/s) and uses GPU with CPU fallback. Postprocessing
  (confidence threshold, scaling boxes back to the frame) is done in Kotlin. Because the
  model is NMS-free, no NMS step is needed.
- **Preview frames:** the latest YUV frame is compressed to JPEG at a low rate (about
  2–5 fps) only while a dashboard client is connected.
- **HTTP server:** Ktor server CIO 3.x on port 8080 *(builder call)*. It serves the
  dashboard's static files from the APK assets, plus the API in §6.3.
  (NanoHTTPD was rejected: last release 2016.)
- **Foreground service** (`foregroundServiceType="camera|microphone"`) plus a wake lock, so
  monitoring continues with the screen off or dimmed. Configured with a config plugin, not
  by editing `android/`.
- **JS bridge (Expo Modules API):** functions `start()`, `stop()`, `startClip(includePreRoll)`
  (false for a clip that follows the previous one directly, so footage isn't duplicated),
  `finishClip(keep)`, `setSettings()`; events `onDetections`, `onStatus`,
  `onSettingsChanged`.

### 6.2 Shared TypeScript core (`src/core/`, no React, no platform APIs)

- `event-engine/`: the state machine from §5.
- `geometry/`: point-in-rectangle, IoU, coordinate normalisation (0–1, so the area stays
  independent of resolution).
- `settings/`: a schema (Zod) with defaults and validation. Used by the app, the
  dashboard and the native side via JSON.
- `detection/`: the `Detection` type and YOLO output decoding for the web/ONNX path.

**Open risk:** on Android the EventEngine runs in the RN JS runtime. If Android suspends JS
while the app is in the background, events would be missed. Mitigations, in order: keep
the app in the foreground in a "monitoring" screen with the screen dimmed (the phone sits
at the window permanently anyway); otherwise run the JS engine in a headless context; as a
last resort, port the engine to Kotlin, keeping the TS tests as the specification. This is
verified in Spike S3.

### 6.3 LAN API (served by the phone)

| Method | Path | Purpose |
|---|---|---|
| GET | `/` | Dashboard (static web export) |
| GET | `/api/status` | Pipeline state, fps, inference ms, temperature, free storage |
| GET/PUT | `/api/settings` | Read/update settings (validated against the shared schema) |
| GET | `/api/clips` | List kept clips (id, start time, duration, size, thumbnail) |
| GET | `/api/clips/:id` | Download MP4 |
| DELETE | `/api/clips/:id` | Delete a clip |
| GET | `/stream.mjpeg` | Live preview (MJPEG) |
| WS | `/ws` | Live detections + engine state (for drawing overlays client-side) |

Storage guard *(builder call)*: when free space drops below 1 GB, the oldest clips are
deleted first, and the dashboard shows a warning.

### 6.4 Dashboard + web test mode (one Expo web bundle)

- Built with `expo export -p web` as a **static** export, which means changing
  `web.output` from `"server"` to `"static"` in `app.json`. The output is copied into the
  native module's assets at build time.
- A `CameraBackend` interface hides where the data comes from:
  - `RemotePhoneBackend`: the dashboard served by the phone (`/api`, `/ws`,
    `/stream.mjpeg`).
  - `BrowserBackend`: test mode. getUserMedia or a video file → onnxruntime-web (WebGPU
    with WASM fallback) running the `.onnx` export of the same model → the same
    EventEngine → MediaRecorder (video + audio) for clips (pre-roll via a canvas-capture ring buffer, or
    none).
- Screens: Live (video + area editor: drag a rectangle over the image with the mouse, whole image by default + detection
  overlay), Settings, Recordings (list + download + delete).
- On the phone itself, the RN screens are minimal: monitoring status, dashboard URL/IP,
  start/stop.

### 6.5 ML pipeline (`ml/`, Python, uv-managed)

- Ultralytics (version pinned) with a YOLO26n base.
- Classes: `person`, `trash_bag`.
- Data (licences checked per dataset in the feature doc):
  - Trash bags: Roboflow Universe garbage-bag sets (e.g. "garbarge-bag", 1,725 images,
    CC BY 4.0).
  - People seen from above: VisDrone2019-DET `pedestrian` + `people` merged into `person`
    (licence not stated officially; personal use); MOT17/MOT20 high-angle sequences
    (MOT17-04, MOT20-03; CC BY-NC-SA 3.0); a COCO `person` subset to avoid forgetting.
  - A curation script that filters for high-angle views and remaps labels.
- Training fits within 4 GB VRAM (small batch, imgsz 416/640, AMP).
- Export: `format="litert"` (→ `.tflite`, Android) and `format="onnx"` (web), FP16 and
  INT8 variants, with evaluation (mAP per class) on a held-out high-angle split.
- Known risk: a gap between public data and the real window viewpoint. A later upgrade is
  to fine-tune on own footage, which the app itself will be collecting.

## 7. Testing strategy (TDD)

| Layer | Tool | What |
|---|---|---|
| Shared TS core | Jest (jest-expo) | Event-engine scenarios (person passes with bag → discard; leaves bag → keep; bag pre-existing → discard; two people; lingering cap), geometry, settings schema |
| RN/web UI | React Native Testing Library | Area editor, settings form, recordings list |
| Kotlin | JUnit + Robolectric where possible | Ring buffer (keyframe start, time bound, audio/video alignment), YOLO postprocessing, HTTP routes (Ktor test host), storage guard |
| ML | pytest | Label remapping, dataset curation, export sanity (output shape, known-image detection) |
| On device | Benchmark harness screen + manual checklist | fps, inference ms per delegate, CPU/RAM, temperature over 1 h, pre-roll cost |
| Web end-to-end | Playwright *(builder call)* | Test mode with a recorded video file → expected kept/discarded clips |

## 8. Spikes before committing (on the A50)

- **S1 Camera:** the A50's hardware level; PRIV + YUV bind succeeds; encoder surface works
  at 720p.
- **S2 Inference:** YOLO26n at 320/416, FP16 vs INT8, GPU vs CPU; ms per inference and
  sustained temperature.
- **S3 Background:** whether JS events keep arriving with the screen off under the
  foreground service.
- **S4 Pre-roll cost:** CPU/battery/temperature, with the video + audio encoders always on vs only on
  trigger. **This decides whether pre-roll stays.**

## 9. Left to the builder

Exact resolutions and bitrates, the IoU threshold, port number, thumbnail generation,
dashboard visual design, and the file layout inside `modules/` and `src/`. Everything here
marked *(builder call)* can be changed without revisiting this document.
