# unmask-pipeline (local Expo module, Android only)

Native side of Unmask: camera → encoders → ring buffer → MP4 clips, YOLO inference (LiteRT) and
the LAN HTTP server (Ktor). Plan: `docs/superpowers/plans/2026-11-30-native-pipeline.md`.

## Layout

- `src/UnmaskPipelineModule.ts`: JS entry. Import it from the app as
  `import UnmaskPipeline from '../../modules/unmask-pipeline/src/UnmaskPipelineModule'`
  (relative path; from `src/app/*`).
- `android/src/main/java/expo/modules/unmaskpipeline/`
  - `UnmaskPipelineModule.kt`: the module definition (JS-facing functions and events).
  - `core/`: pure Kotlin, no Android imports. Unit-tested on the host JVM.
  - `android/`: Android glue (CameraX, MediaCodec, LiteRT, service). Checked on the device.
- `android/src/test/java/expo/modules/unmaskpipeline/core/`: JVM unit tests.

## Functions

| Function | Returns |
|---|---|
| `getDeviceInfo()` | `{ model, sdkInt, cameraHardwareLevel }` (back camera, Camera2 level name) |

## Build and test

`android/` at the repo root is generated; never edit it.

```bash
npx expo prebuild -p android --clean
cd android && ./gradlew :unmask-pipeline:testDebugUnitTest   # JVM tests
npx expo run:android --device                                # dev build on the phone
```

Gradle project name: **`:unmask-pipeline`**.

## Toolchain notes

- compileSdk 37: Gradle installs platform `android-37` itself on first build (licences are already
  accepted in `~/Android/Sdk/licenses`); no `sdkmanager` needed.
- **LiteRT 2.4.1 needs `-Xskip-metadata-version-check`** (set in `android/build.gradle`, this
  module only). LiteRT 2.3.0+ is compiled with Kotlin 2.4, and RN 0.88's Kotlin 2.2.0 compiler
  refuses its class metadata. LiteRT 2.2.0 (Kotlin 2.3 metadata) is not usable: its `litert` and
  `litert-api` AARs share one namespace, which AGP 9's manifest merger rejects.
