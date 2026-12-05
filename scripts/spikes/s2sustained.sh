#!/bin/bash
# Spike S2 Step 3: sustained inference at 5 Hz, screen on, app foreground.
# usage: s2sustained.sh <config index> <minutes>
#   config index = position in the /spikes "S2 sustained config" cycle:
#   0 320 CPU, 1 320 GPU, 2 320-w8a32 CPU, 3 320-w8a32 GPU, 4 320-int8 CPU, 5 320-int8 GPU,
#   6 416 CPU, 7 416 GPU, 8 416-w8a32 CPU, 9 416-w8a32 GPU, 10 416-int8 CPU, 11 416-int8 GPU
SP=$(cd "$(dirname "$0")" && pwd); IDX=${1:?config index}; MIN=${2:-10}
dump() { adb exec-out uiautomator dump /dev/tty | python3 -c '
import sys, xml.etree.ElementTree as E
s=sys.stdin.read(); s=s[:s.rfind("</hierarchy>")+12]
for n in E.fromstring(s).iter("node"):
    t=n.get("text")
    if t and t.strip(): print(t)'; }
adb shell settings put system screen_off_timeout 3600000
adb shell am force-stop com.unmask.app
adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard; sleep 1
adb shell monkey -p com.unmask.app 1 >/dev/null 2>&1; sleep 6
$SP/tapbtn.sh Spikes >/dev/null; sleep 3
for i in $(seq 1 "$IDX"); do
  cfg=$(dump | grep -m1 '^S2 SUSTAINED CONFIG')
  $SP/tapbtn.sh "$cfg" >/dev/null; sleep 1
done
echo "config: $(dump | grep -m1 '^S2 SUSTAINED CONFIG')"
$SP/tapbtn.sh "S2 SUSTAINED START" || exit 1
sleep $((MIN*60))
$SP/tapbtn.sh "S2 SUSTAINED STOP" || exit 1
sleep 5
dump | sed -n '/^S2 SUSTAINED STOP/,/^S3 HEARTBEAT START/p' | grep -v '^S[23] '
