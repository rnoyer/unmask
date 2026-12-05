# Unmask — Feature map

Statuses: **to do** · **on going** · **pending** (blocked or waiting on a decision/spike) · **done**.
Keep this file up to date whenever a feature changes status. Details live in
[`../architecture.md`](../architecture.md) and the plans in [`../superpowers/plans/`](../superpowers/plans/).

Plans: **core** = `2026-11-30-shared-ts-core.md` · **native** = `2026-11-30-native-pipeline.md` ·
**web** = `2026-11-30-dashboard-web.md` · **ml** = `2026-11-30-ml-pipeline.md`.

| Feature | Description | Plan | Status |
|---|---|---|---|
| Geometry helpers | Point-in-rectangle, IoU and box normalisation, all in 0–1 coordinates. | core T1 | done |
| Settings | Every tunable value (timings, clip length, pre-roll, area, thresholds) with defaults and validation. | core T2 | done |
| Detection decoding (web) | Turns the browser model's raw output into person / trash-bag boxes. | core T3 | done |
| Event engine | Decides when to start recording, and whether to keep the clip (a new bag was left) or drop it. | core T4–T6, native T12 | done (on the phone; capped clips kept only with a new bag, 2026-12-04). Real walk-through deferred to the trained model |
| Detection area | A rectangle where events count. Whole image by default; a smaller one can be dragged with the mouse in the dashboard. | core T1–T2, web T5 | core done; web T5 to do |
| Device spikes (S1–S4) | Checks on the Samsung A50: camera streams, inference speed, background running, pre-roll cost. | native T1–T6 | done (A50, 2026-12-04: S1 pass; S2 → w8a32, 320, GPU; S3 no mitigation; S4 keep pre-roll; details `docs/spikes/`) |
| Camera + recording pipeline | The phone films the street, and records video and sound, with optional pre-roll. | native T7, T8, T11 | done (A50 checklist items 1–6 pass; 1-hour run: see checklist item 7) |
| On-device detection | Runs the YOLO26 model on the live camera feed. | native T9, T11 | done (probe COCO model, front camera; bag detection needs the trained model) |
| Pre-roll | Keeps the last ~10 s in memory so a clip starts before the person arrives. On by default: spike S4 showed it is affordable on the A50. | native T5–T8 | done (A50: clip starts ~10 s before the trigger) |
| LAN dashboard | Web page served by the phone: live view, area, settings, recordings. | native T10, T13; web T1–T5, T10 | on going (phone server + packaging done; web to do) |
| Recordings | List, download and delete the clips that were kept. Oldest are deleted when storage runs low. | native T8, T10; web T4 | on going (phone side done; web T4 to do) |
| Web test mode | Runs the full detection pipeline in a PC browser from a webcam or a video file. | web T6–T9 | to do |
| Model training | Fine-tunes YOLO26n on public trash-bag and overhead-people datasets, then exports it for Android and the web. | ml T1–T8 | on going: T1–T2 done (Python project; export probe in `ml/EXPORTS.md` — all LiteRT exports are `raw`, ONNX is `end2end`); T3–T8 to do |
| Camera choice | Pick any of the phone's cameras (A50: back main, ultra-wide, depth, front) from the dashboard settings; the pipeline rebinds to it. Asked by the user 2026-12-04 after back-camera focus trouble. The A50 only exposes back main (0) and front (1, 2) to apps: its ultra-wide and depth lenses are hidden. | native (outside plan); web settings page | on going (setting `cameraId`, `GET /api/cameras`, in-service switch done; dashboard picker to do) |
| Notifications | Alerts when a clip is kept. | — | to do (later) |
