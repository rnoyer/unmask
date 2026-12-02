# Device spikes (Samsung A50, Android 11)

Four spikes settle the native pipeline's open risks before Tasks 7–13 of
`docs/superpowers/plans/2026-11-30-native-pipeline.md` are built. Each writes its results to its
own file here.

| Spike | Question | Plan task | Build | Results |
|---|---|---|---|---|
| S1 | Can CameraX bind Preview (→ H.264 encoder) + ImageAnalysis (YUV) at 720p, plus AAC audio? | T2 | debug | `S1.md` |
| S2 | Which model file + accelerator gives the lowest p95 inference time? | T3 | debug | `S2.md` |
| S3 | Do JS events keep arriving with the screen off / app in the background? | T4 | **release** | `S3.md` |
| S4 | What does pre-roll (ring buffer) cost over a 1 h soak? | T5 | **release** | `S4.md` |

## Harness

The app's `/spikes` route (`src/app/spikes.tsx`, linked from the home screen) runs each spike
through the `unmask-pipeline` module. It shows `getDeviceInfo()` at the top.

## Running

1. Plug in the A50 with USB debugging on; `adb devices` must list it.
2. `npx expo run:android --device` (S3/S4: add `--variant release`).
3. Open **Spikes** on the home screen.
