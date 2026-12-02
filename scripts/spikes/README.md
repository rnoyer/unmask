# Spike automation (adb)

Drive the `/spikes` harness from the host over adb (uiautomator taps). Results are read from
logcat (`ReactNativeJS: [S3] {...}` / `[S4] {...}`). Package id: `com.unmask.app`.

| Script | Does |
|---|---|
| `tapbtn.sh "<TEXT>"` | Taps the element whose text matches (RN buttons are UPPERCASE). |
| `relaunch.sh` | Debug build + install, launch, open **Spikes**. |
| `s3.sh <minutes>` | S3: three heartbeat scenarios (foreground, screen off, background). Release APK. |
| `s4.sh <minutes>` | S4: soak with encoders on, then off; also records per-process CPU with `top`. Release APK. |

Release APK for one ABI (all-ABI builds exhaust a 14 GB machine with the emulator running):
`cd android && ./gradlew :app:assembleRelease -PreactNativeArchitectures=x86_64` (A50: `arm64-v8a`),
then `adb install -r app/build/outputs/apk/release/app-release.apk`.
