#!/bin/bash
# rebuild+install debug app, open /spikes
SP=$(cd "$(dirname "$0")" && pwd)
cd /home/romain/Code/unmask/android && ./gradlew -q :app:installDebug 2>&1 | grep -E "^e: |FAIL|What went wrong" -A3 | head -20
adb shell am force-stop com.unmask.app; adb shell monkey -p com.unmask.app 1 >/dev/null 2>&1
for i in $(seq 1 30); do sleep 2; $SP/tapbtn.sh Spikes >/dev/null 2>&1 && break; done; sleep 2; adb logcat -c
