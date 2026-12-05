#!/bin/bash
# Spike S4 (emulator or phone): soak (a) encoders on, (b) encoders off; app foreground, screen on.
SP=$(cd "$(dirname "$0")" && pwd); MIN=${1:-10}; WHICH=${2:-ab}   # usage: s4.sh <minutes> [a|b|ab]
PERMS="CAMERA RECORD_AUDIO"; [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 33 ] && PERMS="$PERMS POST_NOTIFICATIONS"
for p in $PERMS; do adb shell pm grant com.unmask.app android.permission.$p; done
adb shell settings put system screen_off_timeout 7200000   # > soak length; the spike camera is activity-bound
open_spikes() {
  adb shell input keyevent 224; sleep 1
  adb shell monkey -p com.unmask.app 1 >/dev/null 2>&1; sleep 6
  $SP/tapbtn.sh Spikes >/dev/null 2>&1; sleep 3
  for i in 1 2 3; do adb shell input swipe 540 2000 540 300 200; sleep 1; done; sleep 4
}
run() { # $1 name, $2 start button text
  adb shell am force-stop com.unmask.app; adb logcat -c
  open_spikes
  $SP/tapbtn.sh "$2" || { echo "$1: start not found"; return; }
  # Per-process CPU (encoders run in media.codec/mediaswcodec, the camera HAL in cameraserver).
  adb shell top -b -d 10 -n $((MIN*6)) | grep -E 'media.codec|mediaswcodec|cameraserver|camera.provider|com.unmask' > "$SP/s4-$1-top.txt" &
  TOP=$!
  sleep $((MIN*60 + 10))
  wait $TOP 2>/dev/null
  $SP/tapbtn.sh "S4 SOAK STOP" || echo "$1: stop not found"
  sleep 8
  echo "$1: $(adb logcat -d -s ReactNativeJS:V | grep '\[S4\] {' | tail -1)"
  echo "$1: top samples in $SP/s4-$1-top.txt"
  adb logcat -d | grep -E "FATAL" -A5 | head -8
}
[[ $WHICH == *a* ]] && run a-encoders-on "S4 SOAK START ENCODERS ON"
[[ $WHICH == *b* ]] && run b-encoders-off "S4 SOAK START ENCODERS OFF"
echo DONE
