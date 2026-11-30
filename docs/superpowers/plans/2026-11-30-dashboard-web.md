# Unmask Dashboard + Web Test Mode: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build one Expo web bundle, exported statically, that serves two purposes:
- the **LAN dashboard** served by the phone: live view, rectangle area editor, settings, recordings;
- a **test mode** that runs the whole pipeline in a PC browser: webcam or video file → onnxruntime-web YOLO26 → the shared EventEngine → MediaRecorder clips.

**Architecture:** Screens talk only to a `CameraBackend`.
- `RemotePhoneBackend` uses the phone's `/api`, `/ws` and `/stream.mjpeg` (contract: spec §6.3.1).
- `BrowserBackend` runs everything locally.
- Settings and Recordings are universal React Native components, tested with RNTL.
- Live preview, the area editor and test mode are web-only (`.web.tsx`). Their logic is in pure functions tested with Jest, and their UI is covered by Playwright.

**Tech Stack:**
- Expo Router (static output), react-native-web
- onnxruntime-web 1.31.1, loaded as a UMD script
- MediaRecorder, `@testing-library/react-native` 14.1.0 + `test-renderer`
- Playwright 1.65.1, serve 14.2.8, ffmpeg (already installed)

**Spec:** `docs/architecture.md` §6.3–6.4. **Feature map:** `docs/features/feature-map.md` ("LAN dashboard", "Detection area", "Recordings", "Web test mode").

**Plan sequence (plan 3 of 4):**
- Needs plan 1, and plan 2 Task 12 (for `src/core/api/types.ts` and the monitoring screen).
- Task 10 needs plan 2 Task 13.
- Plan 4 Task 8 (`public/models/unmask-416.onnx`) is only needed by the real-model e2e test, which is skipped until it exists.

## Global Constraints

- **Static export:** `app.json` gets `"web": { "output": "static" }`, and `npx expo export -p web` writes `dist/`. Each route becomes `<route>.html`, and `public/` is copied into `dist/`. Don't use `public/assets/` (a reserved path).
- **Platform-specific route files need a universal twin** in `src/app` (Expo Router rule). So every route file in `src/app` only re-exports from `src/dashboard/screens/<name>`, which has `<name>.web.tsx` (real) and `<name>.tsx` (native stub or shared).
- **onnxruntime-web 1.31.1** is loaded as a **UMD script**, not bundled by Metro:
  - `scripts/copy-ort.mjs` copies `node_modules/onnxruntime-web/dist/ort.webgpu.min.js` and every `ort-wasm-simd-threaded.jsep.*` file into `public/ort/` (git-ignored).
  - The loader injects `<script src="/ort/ort.webgpu.min.js">` and uses `globalThis.ort`, typed with `import type * as Ort from 'onnxruntime-web'`.
  - Set `ort.env.wasm.wasmPaths = '/ort/'`.
  - Create the session with `executionProviders: ['webgpu']`. If that throws, use `['wasm']`.
  - The JS and the wasm come from the same package version (ORT requires it).
  - Without cross-origin isolation, wasm runs single-threaded. That's accepted.
- **Model input** is NCHW float32 RGB 0–1, letterboxed with pad value 114/255. Only manifest entries with `layout: "end2end"` and `names` equal to `{0: "person", 1: "trash_bag"}` are accepted; any other model gets "model missing / wrong classes".
- **Test-mode clock:** for a video file, `t = video.currentTime * 1000`. For a webcam, `t = performance.now()`.
- **RNTL** is installed with `npx expo install @testing-library/react-native test-renderer -- --save-dev` (RNTL 14 needs the peer `test-renderer ^1.0.0`).
- **`app.json` has uncommitted changes made by the user** (`extra.router.asyncRoutes`, `extra.eas`, `owner`). Before committing `app.json`, check `git diff app.json`. If hunks other than `web.output` are present, **stop with NEEDS_CONTEXT** and ask whether to include them.
- **Every task:** `npx jest`, `npx expo lint` and `npx tsc --noEmit` are clean, and the feature map is updated where a task says so.

## Review Focus

1. **Phone unreachable or restarting while the dashboard is open.** The WS reconnects with backoff, and the UI shows "phone unreachable" instead of freezing. Tests: Task 2 (`wsReconnectsWithBackoff`, `networkErrorMapsToUnreachable`).
2. **A degenerate drag** (a click without moving, or a drag outside the image). The area isn't saved as a zero-size box: the minimum size is 0.02 and the result is clamped to 0–1. Tests: Task 5 (`dragToBox` cases).
3. **A wrong or missing model file in test mode.** The UI shows a clear message, and nothing crashes. Test: Task 6 (`rejectsWrongClassNames`, `missingManifest`).
4. **Pre-roll requested within the first seconds of test mode.** The clip uses the recorder that exists, with a shorter pre-roll, rather than failing. Test: Task 7 (`claimEarlyGivesOnlyRecorder`).
5. **Settings rejected by the phone** (400 or 503). The form keeps the user's input and shows the server errors. Test: Task 3 (`showsServerErrorsAndKeepsInput`).

---

### Task 1: Web shell: static output, route split, Jest RNTL setup

**Files:**
- Modify: `app.json` (`web.output: "static"`), `package.json` (scripts `"copy-ort": "node scripts/copy-ort.mjs"`, `"preweb": "npm run copy-ort"`, `"export:web": "npm run copy-ort && expo export -p web"`), `.gitignore` (`public/ort/`, `public/models/`)
- Create: `src/screens/home.tsx` (moved from the plan 2 monitoring screen in `src/app/index.tsx`), `src/screens/home.web.tsx` (`<Redirect href="/live" />`)
- Create: `src/dashboard/screens/{live,settings,recordings,test-mode}.tsx` (native stub: "Open the dashboard from a PC" and the URL) and `{live,test-mode}.web.tsx` (placeholders for now). `settings` and `recordings` are universal; Tasks 3–4 replace their stubs.
- Create: `src/app/{live,settings,recordings,test-mode}.tsx` (re-exports), and `src/app/_layout.web.tsx` (a header with links Live · Settings · Recordings · Test mode, then `<Slot />`)
- Modify: `src/app/index.tsx` (re-export `@/screens/home`)
- Create: `scripts/copy-ort.mjs`

**Interfaces:**
- Produces: the routes `/`, `/live`, `/settings`, `/recordings`, `/test-mode`, and the module `src/dashboard/screens/*` that later tasks fill.

- [ ] **Step 1:** Run `npx expo install @testing-library/react-native test-renderer -- --save-dev`.
- [ ] **Step 2:** Make the route split and the stubs. Write `copy-ort.mjs`. It exits non-zero if the source files are missing, and prints the copied file names.
- [ ] **Step 3:** Run `npm run export:web && ls dist`. Expected: `index.html`, `live.html`, `settings.html`, `recordings.html`, `test-mode.html` and `ort/ort.webgpu.min.js`.
- [ ] **Step 4:** Run `npx expo run:android --device`. The native app still shows the monitoring screen at `/`.
- [ ] **Step 5:** Run `npx jest && npx expo lint && npx tsc --noEmit`. Expected: clean.
- [ ] **Step 6:** Check `git diff app.json` (see Global Constraints), then commit with `git add -A src scripts package.json package-lock.json .gitignore app.json && git commit -m "feat(web): static export, dashboard route shell"`

---

### Task 2: CameraBackend contract, RemotePhoneBackend, backend provider

**Files:**
- Create: `src/dashboard/backend/types.ts`, `src/dashboard/backend/remote-phone.ts`, `src/dashboard/backend/provider.tsx`
- Test: `src/dashboard/backend/remote-phone.test.ts`, `src/dashboard/backend/provider.test.tsx`

**Interfaces:**
- Consumes: `PipelineStatus`, `ClipInfo`, `LiveMessage` from `src/core/api/types.ts` (plan 2 Task 12); `Settings` and `Result` from `src/core/settings`.
- Produces:
  ```ts
  export type PreviewSource = { kind: 'mjpeg'; url: string } | { kind: 'media'; stream: MediaStream } | { kind: 'video'; element: HTMLVideoElement } | { kind: 'none' };
  export interface CameraBackend {
    readonly kind: 'phone' | 'browser';
    getStatus(): Promise<Result<PipelineStatus>>;
    getSettings(): Promise<Result<Settings>>;
    patchSettings(patch: unknown): Promise<Result<Settings>>;
    listClips(): Promise<Result<ClipInfo[]>>;
    clipUrl(id: string): string;
    thumbnailUrl(id: string): string;
    deleteClip(id: string): Promise<Result<true>>;
    subscribe(fn: (m: LiveMessage) => void): () => void;
    preview(): PreviewSource;
  }
  export function createRemotePhoneBackend(baseUrl: string, deps?: { fetch?: typeof fetch; WebSocket?: typeof WebSocket;
    setTimeout?: typeof setTimeout }): CameraBackend
  export function BackendProvider(props: { children: React.ReactNode; initialMode?: 'phone' | 'browser' }): JSX.Element
  export function useBackend(): CameraBackend
  export function useBackendMode(): { mode: 'phone' | 'browser'; setMode(m: 'phone' | 'browser'): void }  // mode persisted in sessionStorage key "unmask.mode"
  ```

**Behaviour rules:**
- `baseUrl` is `process.env.EXPO_PUBLIC_PHONE_URL ?? ''`, which means same origin when served by the phone.
- Status mapping: 200 → ok. 400 → `{ok:false, errors: body.errors}`. 503 → `{ok:false, errors:['app not responding']}`. Network error → `{ok:false, errors:['phone unreachable']}`.
- The WS URL is derived from `baseUrl`, or from `location`, with `ws:` instead of `http:`. On close, it reconnects after 1 s, doubling each time up to 10 s, and the delay resets after a message is received. Malformed JSON is ignored.
- Until Task 8 adds `BrowserBackend`, `provider.tsx` returns the remote backend for both modes. Task 8 wires browser mode.

- [ ] **Step 1: Write failing tests** with a fake fetch and a fake WebSocket class:
  - `statusGetsApiStatus`: the URL is `http://p:8080/api/status`.
  - `patchSendsPutJson`, `patch400MapsErrors`, `patch503MapsNotResponding`, `networkErrorMapsToUnreachable`.
  - `deleteMaps204`.
  - `clipUrlAndThumbnailUrl`.
  - `subscribeParsesMessagesIgnoresMalformed`.
  - `wsReconnectsWithBackoff` (fake timers): reconnects at 1 s, then 2 s, then 4 s, resetting after a message.
  - `unsubscribeClosesSocket`.
  - `providerDefaultsToPhoneMode`, `providerRestoresModeFromSessionStorage`.
- [ ] **Step 2: Run** `npx jest src/dashboard/backend`. Expected: FAIL.
- [ ] **Step 3: Implement** the code.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** with `git commit -m "feat(web): CameraBackend contract and RemotePhoneBackend"` (after `git add`).

---

### Task 3: Settings screen (universal)

**Files:**
- Modify: `src/dashboard/screens/settings.tsx`
- Create: `src/dashboard/settings/fields.ts`
- Test: `src/dashboard/screens/settings.test.tsx`

**Interfaces:**
- Consumes: `useBackend`, `applySettingsPatch`, `Settings`.
- Produces:
  - `export const SETTING_FIELDS: { key: NumericSettingKey; label: string; unit: 'ms'|'s'|''; toDisplay(v:number):string; fromDisplay(s:string):number|null }[]`. Every numeric key in the schema is shown in seconds where its unit is ms. `preRollEnabled` is a Switch. `minScore.person` and `minScore.trash_bag` take 0–1. `area` is shown read-only, with an "Edit on Live" link.
  - The screen loads the settings. Save first validates client-side with `applySettingsPatch(current, patch)` and shows the errors. If it's valid, it calls `backend.patchSettings` and shows the server errors if there are any. The form always keeps what the user typed.

- [ ] **Step 1: Write failing RNTL tests**, with a fake backend passed through `BackendProvider`:
  - `rendersDefaultsInSeconds`: `tailMs` 5000 is shown as "5".
  - `clientValidationBlocksSave`: a negative value shows an error, and `patchSettings` isn't called.
  - `savesPatchInMs`: tail "8" sends `{ tailMs: 8000 }`.
  - `showsServerErrorsAndKeepsInput`: the backend returns `{ok:false, errors:['app not responding']}`, and the input still shows "8".
  - `preRollSwitchSendsBoolean`.
- [ ] **Step 2: Run** `npx jest src/dashboard/screens/settings`. Expected: FAIL.
- [ ] **Step 3: Implement** it with React Native components only (`View`, `Text`, `TextInput`, `Switch`, `Pressable`).
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** with `git commit -m "feat(web): settings screen"` (after `git add`).

---

### Task 4: Recordings screen (universal)

**Files:**
- Modify: `src/dashboard/screens/recordings.tsx`
- Test: `src/dashboard/screens/recordings.test.tsx`

**Interfaces:**
- Consumes: `useBackend`, `ClipInfo`.
- Produces: a list, newest first, of thumbnail, local date-time, duration (s), size (MB, 1 decimal) and reason.
  - **Download:** `Linking.openURL(backend.clipUrl(id))`. The phone sends `Content-Disposition: attachment`.
  - **Delete:** a two-step inline confirm (the button becomes "Confirm delete?" for 5 s). `Alert` is not used because it is a no-op on react-native-web.
  - A storage warning banner shows when `status.storageWarning` is set.

- [ ] **Step 1: Write failing tests:**
  - `listsClipsNewestFirst`.
  - `formatsSizeAndDuration`: 2 621 440 bytes → "2.5 MB"; 61 000 ms → "61 s".
  - `deleteNeedsConfirm`: the first press doesn't call `deleteClip`; the second press does, and the item disappears.
  - `confirmExpires` (fake timers, 5 s).
  - `downloadOpensClipUrl` (mock `Linking.openURL`).
  - `showsStorageWarning`.
  - `showsErrorWhenListFails`.
- [ ] **Step 2: Run** `npx jest src/dashboard/screens/recordings`. Expected: FAIL.
- [ ] **Step 3: Implement** it.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** with `git commit -m "feat(web): recordings screen"` (after `git add`).

---

### Task 5: Live screen (web): preview, detection overlay, rectangle area editor

**Files:**
- Create: `src/dashboard/live/geometry.ts`, `src/dashboard/live/Preview.web.tsx`, `src/dashboard/live/Overlay.web.tsx`, `src/dashboard/live/AreaEditor.web.tsx`
- Modify: `src/dashboard/screens/live.web.tsx`
- Test: `src/dashboard/live/geometry.test.ts`

**Interfaces:**
- Consumes: `useBackend`, `LiveMessage`, `Box`, `DEFAULT_SETTINGS.area`.
- Produces:
  ```ts
  export function pointerToNormalized(clientX: number, clientY: number, rect: { left: number; top: number; width: number; height: number }): Point  // clamped 0–1
  export function dragToBox(start: Point, end: Point, minSize = 0.02): Box | null   // ordered corners, clamped; null if width or height < minSize
  export function boxToCss(box: Box, width: number, height: number): { left: number; top: number; width: number; height: number }  // px
  ```
- Behaviour:
  - **Preview:** `mjpeg` renders a DOM `<img src>`; `media` renders a `<video autoPlay muted playsInline>` with `srcObject`; `video` mounts the given element.
  - **Container:** it keeps the frame's aspect ratio (`frameWidth/frameHeight` from the last detections message; default 4:3), so normalised coordinates map directly.
  - **Overlay:** detections are absolutely positioned boxes: person blue, trash_bag orange, with a score label. The current area is drawn as a dashed rectangle, and the engine phase is shown as a badge.
  - **Area editor:** "Edit area" toggles drag mode. You drag with pointer events on the container. On release, `dragToBox` runs, and a non-null result is saved with `patchSettings({ area })`. "Whole image" saves `{x1:0,y1:0,x2:1,y2:1}`.
  - **Status strip:** fps, inference ms, temperature and storage warning, refreshed every 2 s from `status` messages.

- [ ] **Step 1: Write failing tests:**
  - `pointerToNormalized` at the centre gives `{x:.5, y:.5}`, and outside the rect it is clamped.
  - `dragToBox` reversed drag gives ordered corners.
  - `dragToBox` click (start == end) gives `null`.
  - `dragToBox` with width 0.01 gives `null`.
  - `dragToBox` with an out-of-range end gives a clamped box.
  - `boxToCss` scaling.
- [ ] **Step 2: Run** `npx jest src/dashboard/live`. Expected: FAIL.
- [ ] **Step 3: Implement** the functions and components. The UI is checked by Playwright in Task 9.
- [ ] **Step 4: Run** the tests. Expected: PASS. Then run `npx expo start --web`, open `/live` with `EXPO_PUBLIC_PHONE_URL=http://<phone-ip>:8080`, and check the preview shows (manual).
- [ ] **Step 5: Commit** with `git commit -m "feat(web): live view, overlay, rectangle area editor"` (after `git add`).

---

### Task 6: Browser inference: ORT loader, preprocessing, detectors

**Files:**
- Create: `src/dashboard/browser/ort-loader.web.ts`, `src/dashboard/browser/preprocess.ts`, `src/dashboard/browser/detector.ts`, `src/dashboard/browser/onnx-detector.web.ts`, `src/dashboard/browser/scripted-detector.ts`, `src/dashboard/browser/model-manifest.ts`
- Test: `preprocess.test.ts`, `scripted-detector.test.ts`, `model-manifest.test.ts`

**Interfaces:**
- Consumes: `computeLetterbox`, `decodeYolo26` (plan 1 Task 3), `Detection`, `Settings.minScore`.
- Produces:
  ```ts
  export interface Detector { detect(frame: ImageData, t: number): Promise<Detection[]>; dispose(): void }
  export function imageDataToChw(img: ImageData, inputSize: number, out: Float32Array): Letterbox   // nearest-neighbour, pad 114/255, RGB 0–1
  export type ModelEntry = { file: string; imgsz: number; layout: 'end2end' | 'raw'; names: Record<string, string> }
  export function pickWebModel(manifest: unknown): Result<ModelEntry>   // needs .onnx, end2end, names {0:person,1:trash_bag}
  export function loadOrt(): Promise<typeof import('onnxruntime-web')>  // script tag, once
  export function createOnnxDetector(entry: ModelEntry, minScore: Record<DetectionClass, number>): Promise<Detector>
      // input name "images", output [0]; webgpu then wasm
  export type DetectionScript = { fromMs: number; toMs: number; detections: Detection[] }[]
  export function createScriptedDetector(script: DetectionScript): Detector   // returns detections whose [fromMs,toMs] contains t
  ```
  The manifest is read from `/models/manifest.json`, which plan 4 Task 8 writes.

- [ ] **Step 1: Write failing tests:**
  - `imageDataToChw` with a 4×2 red image at inputSize 4 gives padY = 1. Pad rows are 114/255, and the red channel of the image rows is 1.
  - `pickWebModel` accepts a valid manifest; `rejectsWrongClassNames` (80 COCO names); `rejectsRawLayout`; `missingManifest` (null gives an error).
  - `scriptedDetector` returns detections inside the window, inclusive at both ends, and `[]` outside.
- [ ] **Step 2: Run** `npx jest src/dashboard/browser`. Expected: FAIL.
- [ ] **Step 3: Implement** the code. `onnx-detector.web.ts` is checked by Playwright (Task 9, real-model test).
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** with `git commit -m "feat(web): browser detectors (ONNX via UMD ORT, scripted)"` (after `git add`).

---

### Task 7: Browser recording: rolling pre-roll recorders, clip store

**Files:**
- Create: `src/dashboard/browser/rolling-planner.ts`, `src/dashboard/browser/recorder.web.ts`, `src/dashboard/browser/clip-store.ts`
- Test: `rolling-planner.test.ts`, `clip-store.test.ts`

**Interfaces:**
- Produces:
  ```ts
  export type PlannerAction = { type: 'start'; id: string } | { type: 'stopDiscard'; id: string };
  export class RollingPlanner {
    constructor(preRollMs: number, enabled: boolean)
    tick(now: number): PlannerAction[]        // start one if none started within preRollMs; discard unclaimed ones older than 2×preRollMs
    claim(now: number, includePreRoll: boolean): { id: string; actions: PlannerAction[] }
        // includePreRoll && enabled: the oldest running recorder with age ≤ 2×preRollMs (age ≥ preRollMs preferred), else start fresh
        // otherwise: start a fresh one. The claimed id leaves the rolling set.
    release(id: string): void                 // the claimed clip finished
  }
  export interface ClipStore { add(info: ClipInfo, blob: Blob, thumb: Blob | null): void; list(): ClipInfo[];
    url(id: string): string; thumbnailUrl(id: string): string; delete(id: string): boolean }
  export function createMemoryClipStore(createObjectURL = URL.createObjectURL, revoke = URL.revokeObjectURL): ClipStore
  ```
  `recorder.web.ts` wraps `MediaRecorder`. It picks the first type supported by `MediaRecorder.isTypeSupported` from `['video/webm;codecs=vp9,opus', 'video/webm;codecs=vp8,opus', 'video/webm']`, and collects chunks with `timeslice` 1000. Clip ids use the same `yyyyMMdd-HHmmss` format as the phone.

- [ ] **Step 1: Write failing tests** (preRoll 10000, enabled):
  - `tick(0)` starts A.
  - `tick(10000)` starts B.
  - `tick(20000)` starts C and stop-discards A.
  - `claim(25000, true)` gives B (age 15 s).
  - `claimEarlyGivesOnlyRecorder`: with only A started at 0, `claim(5000, true)` gives A.
  - `claimWithoutPreRollStartsFresh`.
  - `disabledNeverRolls`: `tick` gives `[]`, and `claim` starts fresh.
  - `releasedIdNotDiscarded`.
  - `clipStore`: add and list newest first; `delete` revokes URLs; `url` of an unknown id gives `''`.
- [ ] **Step 2: Run** `npx jest src/dashboard/browser/rolling-planner src/dashboard/browser/clip-store`. Expected: FAIL.
- [ ] **Step 3: Implement** the code.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** with `git commit -m "feat(web): rolling pre-roll recorders and in-memory clip store"` (after `git add`).

---

### Task 8: BrowserBackend and the test-mode screen

**Files:**
- Create: `src/dashboard/browser/browser-backend.web.ts`, `src/dashboard/browser/frame-loop.ts`
- Modify: `src/dashboard/backend/provider.tsx` (mode `browser` gives a singleton `BrowserBackend` on web), `src/dashboard/screens/test-mode.web.tsx`
- Test: `src/dashboard/browser/frame-loop.test.ts`

**Interfaces:**
- Consumes: Tasks 2, 6 and 7; `stepEngine`, `createEngineState`, `stopEngine`, `applySettingsPatch`, `DEFAULT_SETTINGS`.
- Produces:
  ```ts
  export type Source = { kind: 'webcam' } | { kind: 'file'; file: File };
  export function createFrameLoop(opts: { intervalMs: () => number; now: () => number; grab: () => ImageData | null;
    detector: Detector; onFrame: (f: DetectionFrame) => void; schedule?: (fn: () => void, ms: number) => unknown }): { start(): void; stop(): void }
      // one detect in flight at most; skips the tick while busy
  export interface BrowserBackend extends CameraBackend { start(source: Source, detector: Detector): Promise<void>; stop(): void; running: boolean }
  export function createBrowserBackend(): BrowserBackend
  ```
- Behaviour:
  - **Settings** are kept in memory and persisted to `localStorage` key `unmask.browserSettings` (read wrapped in try/catch), and validated with `applySettingsPatch`.
  - **Each frame:** run `stepEngine`, then execute the commands:
    - `startClip` claims a recorder (`RollingPlanner.claim`);
    - `finishClip` stops it, and on keep adds it to the clip store with a thumbnail from the canvas (`toBlob('image/jpeg', .7)`);
    - then emit `LiveMessage`s (`detections`, `engine`) to subscribers.
  - **Status** comes from the loop: fps, and the last inference ms.
  - **Test-mode screen:**
    - source picker (Webcam / Video file) and model status (from `pickWebModel`);
    - Start and Stop buttons, plus the Live preview and overlay reused from Task 5;
    - a link to Recordings, and "Exit test mode" (`setMode('phone')`);
    - `?detector=scripted&script=<url>` swaps in the scripted detector (used by e2e).

- [ ] **Step 1: Write failing tests** with a fake scheduler and a fake detector:
  - `frameLoopCallsDetectAtInterval`.
  - `frameLoopSkipsWhileBusy`: a slow detector means no overlapping calls.
  - `frameLoopStopHalts`.
  - `frameLoopSkipsNullGrab`.
- [ ] **Step 2: Run** `npx jest src/dashboard/browser/frame-loop`. Expected: FAIL.
- [ ] **Step 3: Implement** the code. Wire the provider and build the screen.
- [ ] **Step 4: Run** the tests. Expected: PASS. Then run `npm run web`, open `/test-mode` with a webcam (manual): the preview shows, and the status counts fps.
- [ ] **Step 5: Commit** with `git commit -m "feat(web): browser backend and test-mode screen"` (after `git add`).

---

### Task 9: Playwright end-to-end

**Files:**
- Create: `playwright.config.ts`, `e2e/global-setup.ts` (makes `e2e/media/testsrc.webm` with ffmpeg if it's missing), `e2e/test-mode.spec.ts`, `e2e/area.spec.ts`
- Create: `public/e2e-fixtures/leave-bag.json`, `public/e2e-fixtures/pass-by.json`
- Modify: `package.json` (`"e2e": "npm run export:web && playwright test"`), `.gitignore` (`e2e/media/*.webm`, `test-results/`, `playwright-report/`), `scripts/build-dashboard.mjs` plus its test (also exclude `e2e-fixtures/`), the jest config (`testPathIgnorePatterns: ["/e2e/"]`)

**Interfaces:**
- Fixture boxes are copied from `src/core/event-engine/testing/script.ts` (`PERSON`, `BAG`):
  - `leave-bag.json`: PERSON 0–4800 ms, BAG 3000–40000 ms.
  - `pass-by.json`: PERSON + BAG 0–4800 ms.
- Test video: `ffmpeg -y -f lavfi -i testsrc=size=640x480:rate=15 -f lavfi -i sine=frequency=440:sample_rate=48000 -t 40 -c:v libvpx -b:v 1M -c:a libopus e2e/media/testsrc.webm`
- Config:
  - `webServer: { command: 'npx serve dist -l 4173', port: 4173 }` (serve 14 does clean URLs, so `/test-mode` resolves to `test-mode.html`);
  - project `chromium`; `use.baseURL = 'http://localhost:4173'`;
  - Chromium launch args `--autoplay-policy=no-user-gesture-required`.

- [ ] **Step 1:** Run `npx expo install @playwright/test serve -- --save-dev && npx playwright install chromium`.
- [ ] **Step 2: Write the specs:**
  - `keeps clip when a bag is left`: open `/test-mode?detector=scripted&script=/e2e-fixtures/leave-bag.json`, choose the file `e2e/media/testsrc.webm` with `setInputFiles`, and press Start. Within 30 s, Recordings shows 1 clip with reason `new_bag`, and its thumbnail loads.
  - `discards clip when the person passes with the bag`: the `pass-by.json` fixture. After 12 s of media time, Recordings shows 0 clips.
  - `area editor saves a dragged rectangle` (area.spec): in test mode, Live → "Edit area" → mouse drag from 25%/25% to 75%/75% of the preview box. The Settings screen then shows the area within ±0.02 of `0.25, 0.25, 0.75, 0.75`.
  - `real model detects (skipped without files)`: `test.skip(!fs.existsSync('public/models/unmask-416.onnx') || !fs.existsSync('e2e/media/real-deposit.mp4'))`. With the real detector on the real clip, expect 1 kept clip.
- [ ] **Step 3: Run** `npm run e2e`. Expected: 3 passed, 1 skipped.
- [ ] **Step 4: Commit** with `git commit -m "test(web): Playwright e2e for test mode and area editor"` (after `git add`).

---

### Task 10: Dashboard served by the phone

**Files:**
- Delete: `modules/unmask-pipeline/android/src/main/assets/dashboard/index.html` (the plan 2 placeholder; the folder becomes fully git-ignored)
- Modify: `package.json` (`build:dashboard` runs `export:web` first), `docs/device-checklist.md` (a "Dashboard" section), `docs/architecture.md` (§6.4 as built), `docs/features/feature-map.md`

- [ ] **Step 1:** Run `npm run build:dashboard && npx expo run:android --device --variant release`.
- [ ] **Step 2:** On the PC, open `http://<phone-ip>:8080`, and add these checklist items:
  1. `/` redirects to `/live`.
  2. The live MJPEG shows, with detection boxes.
  3. Draw an area: the next detections outside it are ignored. Check this by walking outside it: no clip.
  4. Change `tail` to 8 s: the next kept clip is about 3 s longer.
  5. Recordings: download plays with sound; delete removes it.
  6. Stop the app: the dashboard shows "phone unreachable"; restart it: it reconnects within 10 s.

  Tick each one.
- [ ] **Step 3:** Update the feature map: "LAN dashboard", "Detection area", "Recordings", "Web test mode" → done. Update the spec §6.4 to match the build (UMD ORT, rolling recorders, in-memory clips).
- [ ] **Step 4: Commit** with `git commit -m "feat: dashboard served by the phone; docs"` (after `git add`).
