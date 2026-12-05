# Device checklist (Samsung A50)

Native plan `docs/superpowers/plans/2026-11-30-native-pipeline.md` Task 11 (items 1–6) and
Task 13 (item 7). Release build, A50 on USB. Drive the pipeline from `/spikes` → **Pipeline (Task 11)**
(`Pipeline start`, `Clip start`, `Clip keep`, `Clip discard`, `Pipeline status`, `Pipeline stop`).

Setup: models and `manifest.json` in `/sdcard/Android/data/com.unmask.app/files/models/`
(`adb push ml/exports/probe/*.tflite ml/exports/probe/manifest.json …`). The pipeline loads the
S2 choice, `probe-320-w8a32.tflite` on GPU (`LiteRtDetector.DEFAULT_MODEL`).
Phone IP: `adb shell ip -4 addr show wlan0`.

- [x] **1. Permissions and notification.** Tap **Pipeline start** and grant camera and microphone.
  Expected: the status bar shows the eye icon and the notification "Monitoring"; the status
  returns `state: "running"`. Denying notifications (API 33+) does not block monitoring.
- [x] **2. Status over the LAN.** `curl http://<phone-ip>:8080/api/status`.
  Expected: §6.3.1 JSON with `state: "running"`, `fps` ≈ 15, `inferenceMs` > 0,
  `preRollActive: true` (pre-roll on by default).
- [x] **3. MJPEG preview.** Open `http://<phone-ip>:8080/stream.mjpeg` in a PC browser.
  Expected: live upright picture at ~3 fps; stopping the page and reopening it works.
- [x] **4. Kept clip with sound.** **Clip start**, talk for ~10 s, **Clip keep**. Then
  `curl http://<phone-ip>:8080/api/clips` and download `/api/clips/<id>`.
  Expected: the clip is listed (reason `new_bag`, `durationMs` ≈ pre-roll + recording time,
  thumbnail URL works), plays upright with sound in sync, starts ~10 s before **Clip start**
  (pre-roll).
- [x] **5. Discarded clip leaves nothing.** **Clip start**, wait 5 s, **Clip discard**.
  Expected: `adb shell run-as com.unmask.app ls files/clips` (debug build) or `/api/clips` shows
  no new clip and no `.part` file.
- [x] **6. Screen off for 10 min.** Note `fps` and the detection rate (`adb logcat -s UnmaskPipeline`)
  with the screen on, press power, wait 10 min, then `curl …/api/status` from the PC (screen still off).
  Expected: the API answers, and `fps` and the detection rate are > 0 and within 20 % of the
  screen-on values (the camera is bound to the service's `LifecycleOwner`, not the activity).
- [x] **7. 1-hour run (Task 13).** Monitoring for 1 h at the window. Record the battery
  temperature at start, max and end here.

## Results

A50 (Android 11), release build, on USB at a desk, 2026-12-04 evening. Pipeline started from
the monitoring screen (`index.tsx` **Start**); clips driven from `/spikes`.

| Item | Result |
|---|---|
| 1 | Pass. Notification "Monitoring" / "Unmask is watching the camera"; status `running`. |
| 2 | Pass. `fps` 16.3, `inferenceMs` 66–89 (EMA), `preRollActive: true`, `phase: "idle"`. First run showed `phase: null` while running and could leak `state: "starting"`: fixed in 9a0290a. |
| 3 | Pass. ~2.8 JPEG/s, 480×640 portrait, upright; reopening works. `/` serves the placeholder page. |
| 4 | **Failed first, pass after fix 9a0290a.** First clip: audio 6091 s after video, `durationMs` 6 170 522 (video pts clock: the A50 reports a REALTIME timestamp source but the encoder surface is MONOTONIC; boot − monotonic was 6144 s). After the fix: 26.0 s clip for a 12 s recording (`startedAt` ≈ 10 s before **Clip start** = pre-roll), audio 0.011–25.88 s, video 1280×720 rotation −90 (plays portrait), keyframes every ~1 s, thumbnail upright, `Content-Disposition: attachment; filename="<id>.mp4"`, `DELETE` 204. Speech-in-sync check: during the Task 12 walk-through. |
| 5 | Pass (API): no new clip listed. The `.part` deletion is covered by `ClipFilesTest`; not inspectable on a release build. |
| 6 | Pass. Screen on: 16.4 fps, detections 5.0 Hz (WS count over 20 s). After 10 min with the display OFF: 16.5 fps, 5.05 Hz, API answering. |
| 7 | Pass (at the desk on USB, the user's choice; window/sun still to do). 2026-12-04 23:04 → 00:08, 64 min, release build of a373894 (before the review fixes), front camera, display OFF the whole time, phone flat facing the ceiling (no one in view, so no clips). State `running` throughout, no crash or restart (same pid). Battery 27.4 °C start, 28.2 max, 27.3 end, thermal status 0. Detections 4.9–5.0 Hz in every 10 s sample. Camera 20–25 fps; 8 fps from ~23:55 when the room light went off (frame mean luma 17/255 vs 128): longer exposure, detection rate unaffected. Inference EMA 61–77 ms. App memory (PSS) 189 → 198 MB, then 142–155 MB after a GC at ~23:28: no leak. Free storage −80 MB with no new clip (not the app's clip files; a recording minute costs ~18 MB). |

**Camera choice (2026-12-04, outside the plan).** The back camera (id 0) stays blurry: continuous
autofocus (picture, then video mode) settles in `PASSIVE_UNFOCUSED`, lens parked at 1 m, also in
normal light at 2–5 m (user). Probe: apps can open ids 0, 1, 2 only; the ultra-wide/depth lenses
(hidden ids 20, 23, 50, 52) answer "Unknown camera ID". `GET /api/cameras` lists 0 (back, AF), 1
and 2 (front, fixed focus). `PUT /api/settings {"cameraId":"1"}` → 200, the pipeline restarted on
camera 1 in ~10 s and detected a person. Front camera: sharp, upright, not mirrored in the live view
(user, printed text at ~1 m); the saved clip (rotation tag 90°) has the same orientation, audio
from 0.017 s. The A50 now runs on `cameraId: "1"`.
After the review fixes (in-service switch, build of 97af196's code): with the display OFF and the
app in the background, `PUT {"cameraId":"0"}` → 200, "switching camera 1 → 0" in 1.4 s, status
`running` at 14.8 fps, detections 5 Hz; back to "1" the same way (8 fps in the dark room, 5 Hz).

**Task 12 walk-through (Step 7): deferred** to the trained model. With the COCO probe model and
backpack/handbag/suitcase standing in for `trash_bag` (phone-only manifest edit, threshold 0.25),
bags were barely detected (user: "way too bad"); persons were detected up to 0.95. One clip with
the bag put down was kept as `new_bag`. Test setup reverted (original manifest, threshold 0.4).
