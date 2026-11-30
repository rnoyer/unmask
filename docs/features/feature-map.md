# Unmask — Feature map

Statuses: **to do** · **on going** · **pending** (blocked or waiting on a decision/spike) · **done**.
Keep this file up to date whenever a feature changes status. Details live in
[`../architecture.md`](../architecture.md) and the plans in [`../superpowers/plans/`](../superpowers/plans/).

| Feature | Description | Status |
|---|---|---|
| Geometry helpers | Point-in-rectangle, IoU and box normalisation, all in 0–1 coordinates. | on going |
| Settings | Every tunable value (timings, clip length, pre-roll, area, thresholds) with defaults and validation. | to do |
| Detection decoding (web) | Turns the browser model's raw output into person / trash-bag boxes. | to do |
| Event engine | Decides when to start recording, and whether to keep the clip (a new bag was left) or drop it. | to do |
| Detection area | A rectangle where events count. Whole image by default; a smaller one can be dragged with the mouse in the dashboard. | to do |
| Device spikes (S1–S4) | Checks on the Samsung A50: camera streams, inference speed, background running, pre-roll cost. | to do |
| Camera + recording pipeline | The phone films the street, and records video and sound, with optional pre-roll. | to do |
| On-device detection | Runs the YOLO26 model on the live camera feed. | to do |
| Pre-roll | Keeps the last ~10 s in memory so a clip starts before the person arrives. Kept only if spike S4 shows it is affordable. | pending |
| LAN dashboard | Web page served by the phone: live view, area, settings, recordings. | to do |
| Recordings | List, download and delete the clips that were kept. Oldest are deleted when storage runs low. | to do |
| Web test mode | Runs the full detection pipeline in a PC browser from a webcam or a video file. | to do |
| Model training | Fine-tunes YOLO26n on public trash-bag and overhead-people datasets, then exports it for Android and the web. | to do |
| Notifications | Alerts when a clip is kept. | to do (later) |
