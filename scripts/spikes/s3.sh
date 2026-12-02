#!/bin/bash
# Spike S3 on the emulator: three 10-minute heartbeat scenarios on the release build.
SP=$(cd "$(dirname "$0")" && pwd); MIN=${1:-10}
for p in CAMERA RECORD_AUDIO POST_NOTIFICATIONS; do adb shell pm grant com.unmask.app android.permission.$p; done
adb shell settings put system screen_off_timeout 3600000
open_spikes() {
  adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard; sleep 1
  adb shell monkey -p com.unmask.app 1 >/dev/null 2>&1; sleep 6
  $SP/tapbtn.sh Spikes >/dev/null 2>&1; sleep 3
  adb shell input swipe 540 2000 540 300 200; sleep 1; adb shell input swipe 540 2000 540 300 200; sleep 2
}
run() { # $1 = scenario name, $2 = action after start, $3 = action before stop
  adb shell am force-stop com.unmask.app; adb logcat -c
  open_spikes
  $SP/tapbtn.sh "S3 HEARTBEAT START" || { echo "$1: start button not found"; return; }
  sleep 3; eval "$2"
  sleep $((MIN*60))
  eval "$3"
  open_spikes
  $SP/tapbtn.sh "S3 HEARTBEAT STOP" || echo "$1: stop button not found"
  sleep 3
  echo "$1: $(adb logcat -d -s ReactNativeJS:V | grep '\[S3\] {' | tail -1)"
}
run a-foreground-screen-on ":" ":"
run b-screen-off "adb shell input keyevent 26" ":"
run c-background-screen-on "adb shell input keyevent 3" ":"
echo DONE
