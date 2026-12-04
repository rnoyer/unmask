# Device checklist (Samsung A50)

Native plan `docs/superpowers/plans/2026-11-30-native-pipeline.md` Task 11 (items 1–6) and
Task 13 (item 7). Release build, A50 on USB. Drive the pipeline from `/spikes` → **Pipeline (Task 11)**
(`Pipeline start`, `Clip start`, `Clip keep`, `Clip discard`, `Pipeline status`, `Pipeline stop`).

Setup: models and `manifest.json` in `/sdcard/Android/data/com.unmask.app/files/models/`
(`adb push ml/exports/probe/*.tflite ml/exports/probe/manifest.json …`). The pipeline loads the
S2 choice, `probe-320-w8a32.tflite` on GPU (`LiteRtDetector.DEFAULT_MODEL`).
Phone IP: `adb shell ip -4 addr show wlan0`.

- [ ] **1. Permissions and notification.** Tap **Pipeline start** and grant camera and microphone.
  Expected: the status bar shows the eye icon and the notification "Monitoring"; the status
  returns `state: "running"`. Denying notifications (API 33+) does not block monitoring.
- [ ] **2. Status over the LAN.** `curl http://<phone-ip>:8080/api/status`.
  Expected: §6.3.1 JSON with `state: "running"`, `fps` ≈ 15, `inferenceMs` > 0,
  `preRollActive: true` (pre-roll on by default).
- [ ] **3. MJPEG preview.** Open `http://<phone-ip>:8080/stream.mjpeg` in a PC browser.
  Expected: live upright picture at ~3 fps; stopping the page and reopening it works.
- [ ] **4. Kept clip with sound.** **Clip start**, talk for ~10 s, **Clip keep**. Then
  `curl http://<phone-ip>:8080/api/clips` and download `/api/clips/<id>`.
  Expected: the clip is listed (reason `new_bag`, `durationMs` ≈ pre-roll + recording time,
  thumbnail URL works), plays upright with sound in sync, starts ~10 s before **Clip start**
  (pre-roll).
- [ ] **5. Discarded clip leaves nothing.** **Clip start**, wait 5 s, **Clip discard**.
  Expected: `adb shell run-as com.unmask.app ls files/clips` (debug build) or `/api/clips` shows
  no new clip and no `.part` file.
- [ ] **6. Screen off for 10 min.** Note `fps` and the detection rate (`adb logcat -s UnmaskPipeline`)
  with the screen on, press power, wait 10 min, then `curl …/api/status` from the PC (screen still off).
  Expected: the API answers, and `fps` and the detection rate are > 0 and within 20 % of the
  screen-on values (the camera is bound to the service's `LifecycleOwner`, not the activity).
- [ ] **7. 1-hour run (Task 13).** Monitoring for 1 h at the window. Record the battery
  temperature at start, max and end here.

## Results

_Not run yet._
