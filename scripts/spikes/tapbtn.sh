#!/bin/bash
# usage: tapbtn.sh "<button text, uppercase>"  — taps the element whose text matches
b=$(adb exec-out uiautomator dump /dev/tty 2>/dev/null | grep -o "text=\"$1\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" | head -1 | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]')
[ -z "$b" ] && { echo "not found: $1"; exit 1; }
set -- $(echo $b | tr '[],' '   ')
adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 ))
