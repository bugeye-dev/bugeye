#!/bin/sh
# Films the Android sample's demo tour on a running emulator: bubble, Network, mock a call to 500, Share.
# Usage: record-android.sh OUT_DIR [EMULATOR_SERIAL]   (builds nothing; install android/sample first)
set -eu
out=${1:?usage: record-android.sh OUT_DIR [emulator-XXXX]}
emu=${2:-$(adb devices | awk '/^emulator-/ && $2 == "device" {print $1; exit}')}
[ -n "$emu" ] || { echo "No emulator running" >&2; exit 1; }
case $emu in emulator-*) ;; *) echo "Emulator only: $emu" >&2; exit 1 ;; esac
mkdir -p "$out"
a() { adb -s "$emu" "$@"; }
tap() { a shell input tap "$1" "$2"; }
# Taps the node whose text or content description is exactly $1 (or "@edit": the text field), found in the UI tree (optional $2: x override).
tapt() {
    for _ in 1 2 3; do
        a shell uiautomator dump /sdcard/bugeye-ui.xml >/dev/null 2>&1
        xy=$(a exec-out cat /sdcard/bugeye-ui.xml | python3 -c '
import re, sys
import xml.etree.ElementTree as ET
want = sys.argv[1]
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    sys.exit()
for n in root.iter("node"):
    if want in (n.get("text"), n.get("content-desc")) or (want == "@edit" and "EditText" in n.get("class", "")):
        l, t, r, b = map(int, re.findall(r"\d+", n.get("bounds")))
        print((l + r) // 2, (t + b) // 2)
        break
' "$1")
        [ -z "$xy" ] || break
        sleep 0.5
    done
    [ -n "$xy" ] || { echo "Not on screen: $1" >&2; exit 1; }
    set -- $xy "${2:-}"
    tap "${3:-$1}" "$2"
}
# Presses Back until the sample's own screen is showing again.
back_to_app() {
    for _ in 1 2 3 4 5; do
        a shell uiautomator dump /sdcard/bugeye-ui.xml >/dev/null 2>&1
        a exec-out cat /sdcard/bugeye-ui.xml | grep -q 'text="Fire request"' && return 0
        a shell input keyevent KEYCODE_BACK; sleep 0.5
    done
}
remote=/sdcard/bugeye-demo.mp4
touches=$(a shell settings get system show_touches)
[ "$touches" = null ] && touches=0

cleanup() {
    a shell pkill -2 screenrecord 2>/dev/null || true
    a shell rm -f "$remote" || true
    a shell am broadcast -a com.android.systemui.demo -e command exit >/dev/null 2>&1 || true
    a shell settings delete global sysui_demo_allowed >/dev/null 2>&1 || true
    a shell settings put system show_touches "${touches:-0}" || true
}
trap cleanup EXIT

# A clean status bar and visible touches; both are undone on exit.
a shell settings put global sysui_demo_allowed 1
demo() { a shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
demo enter
demo clock -e hhmm 0941
demo network -e wifi show -e level 4
demo network -e mobile show -e datatype none -e level 4
demo battery -e level 100 -e plugged false
demo notifications -e visible false
a shell settings put system show_touches 1

a shell am force-stop dev.bugeye.sample
a shell pm clear dev.bugeye.sample >/dev/null
a shell am start -n dev.bugeye.sample/.MainActivity >/dev/null
sleep 4.0

# Warm-up off camera, so the list already holds a call.
tapt "Fire request"; sleep 3.5
tap 990 1170; sleep 2.5
tapt "Network"; sleep 1.6
back_to_app

a shell screenrecord --size 1080x2400 --bit-rate 14000000 "$remote" &
sleep 1.5

# 1. Open: the app at rest, then the bubble.
sleep 1.4
tap 990 1170; sleep 1.8                # the floating bubble
# 2. Network list and a call's detail.
tapt "Network"; sleep 1.6
tapt "/get"; tap 212 724; sleep 2.0    # straight to Overview: the Response body shows the caller's IP, edit.py drops those frames
# 3. Mock this call: 200 becomes 500.
tapt "Mock this call"; sleep 1.4
a shell input swipe 540 1700 540 600 500; sleep 1.0
tapt "200"; sleep 0.6
a shell input keyevent KEYCODE_MOVE_END
for _ in 1 2 3 4; do a shell input keyevent KEYCODE_DEL; done
a shell input text 500; sleep 1.0
tapt "Save"; sleep 0.6
back_to_app
tapt "Fire request"; sleep 3.0         # the app's next call now answers 500
# 4. Share session.
tap 990 1170; sleep 1.6
tapt "Share session"; sleep 1.4
tapt "@edit"; sleep 0.6
a shell input text Checkout%sfails%swith%s500; sleep 1.0
a shell input keyevent KEYCODE_BACK; sleep 0.6
tapt "Attach screenshot" 880; sleep 2.0

a shell pkill -2 screenrecord || true
sleep 2
wait || true
a pull "$remote" "$out/raw.mp4" >/dev/null
a shell rm "$remote"
echo "$out/raw.mp4"
