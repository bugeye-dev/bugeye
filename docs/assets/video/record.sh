#!/bin/sh
# Films the demo tour on a simulator, one clip per beat, with the tap log the edit needs.
# Usage: record.sh OUT_DIR [BEAT...]   Beats: open network mock montage crash share theme (default: all).
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../.." && pwd)
out=${1:?usage: record.sh OUT_DIR [BEAT...]}
shift
beats=${*:-open network mock montage crash share theme}
device=${DEVICE:-iPhone 17 Pro}
derived=${DERIVED_DATA:-$out/derived}
cues="$out/cues"
mkdir -p "$out" "$cues"

udid=$(xcrun simctl list devices available | grep -F "    $device (" | head -1 | sed -E 's/.*\(([0-9A-F-]{36})\).*/\1/')
[ -n "$udid" ] || { echo "No simulator named $device" >&2; exit 1; }
tester= recorder=
trap 'kill $tester $recorder 2>/dev/null || true' EXIT
now() { python3 -c 'import time; print(f"{time.time():.3f}")'; }
wait_for() { # file, pattern (or empty), seconds; gives up early if the test has stopped
    n=0
    while :; do
        if [ -f "$1" ] && { [ -z "$2" ] || grep -q "$2" "$1"; }; then return 0; fi
        n=$((n + 1)); [ $n -lt $(($3 * 20)) ] || return 1
        if [ -n "${tester:-}" ] && ! kill -0 "$tester" 2>/dev/null; then return 1; fi
        sleep 0.05
    done
}

xcrun simctl boot "$udid" 2>/dev/null || true
xcrun simctl bootstatus "$udid" -b >/dev/null
xcrun simctl ui "$udid" appearance light
xcrun simctl ui "$udid" content_size large
xcrun simctl status_bar "$udid" override --time 9:41 --dataNetwork wifi --wifiMode active --wifiBars 3 \
    --cellularMode active --cellularBars 4 --batteryState charged --batteryLevel 100

# Signed ad hoc, as simctl only launches signed apps; the shop shows as Fernway 2.4.0 (512).
set -- -project "$root/ios/Example/BugeyeExample.xcodeproj" -scheme BugeyeExample \
    -destination "platform=iOS Simulator,id=$udid" -derivedDataPath "$derived" CODE_SIGN_IDENTITY=- \
    INFOPLIST_KEY_CFBundleDisplayName=Fernway MARKETING_VERSION=2.4.0 CURRENT_PROJECT_VERSION=512
xcodebuild build-for-testing "$@" -quiet > "$out/build.log" 2>&1 || { grep -E "error:" "$out/build.log" | sort -u | head -20; exit 1; }

# The theme beat is three stills of the tools: two other accents in light, and Fernway's in dark.
film_theme() {
    for variant in 8B5CF6:light FB923C:dark 22D3EE:light; do
        accent=${variant%%:*}; look=${variant##*:}
        echo "Photographing $accent in $look"
        xcrun simctl ui "$udid" appearance "$look"
        rm -f "$cues"/theme.*
        xcrun simctl uninstall "$udid" dev.bugeye.example 2>/dev/null || true
        TEST_RUNNER_DEMO_CUE_DIR="$cues" TEST_RUNNER_DEMO_ACCENT="$accent" xcodebuild test-without-building "$@" \
            -only-testing:BugeyeExampleUITests/DemoTourTests/test7Theme > "$out/theme-$accent.test.log" 2>&1 &
        tester=$!
        wait_for "$cues/theme.ready" "" 240 || { echo "theme never got ready" >&2; exit 1; }
        sleep 0.6
        xcrun simctl io "$udid" screenshot "$out/theme-$accent-$look.png" > /dev/null 2>&1
        touch "$cues/theme.go"
        wait $tester || echo "  test failed, see $out/theme-$accent.test.log" >&2
    done
    xcrun simctl ui "$udid" appearance light
}

for beat in $beats; do
    if [ "$beat" = theme ]; then film_theme "$@"; continue; fi
    case $beat in
        open) test=test1Open ;; network) test=test2Network ;; mock) test=test3Mock ;;
        montage) test=test4Montage ;; crash) test=test5Crash ;; share) test=test6Share ;;
        *) echo "Unknown beat $beat" >&2; exit 1 ;;
    esac
    echo "Filming $beat"
    rm -f "$cues/$beat".*
    xcrun simctl uninstall "$udid" dev.bugeye.example 2>/dev/null || true
    if [ "$beat" = crash ]; then
        # XCTest fails a test whose app crashes, so crash it once before the test starts.
        xcrun simctl install "$udid" "$derived/Build/Products/Debug-iphonesimulator/BugeyeExample.app"
        xcrun simctl launch "$udid" dev.bugeye.example -demo -demoCrash > /dev/null
        sleep 4
    fi
    TEST_RUNNER_DEMO_CUE_DIR="$cues" xcodebuild test-without-building "$@" \
        -only-testing:"BugeyeExampleUITests/DemoTourTests/$test" > "$out/$beat.test.log" 2>&1 &
    tester=$!
    wait_for "$cues/$beat.ready" "" 240 || { echo "$beat never got ready" >&2; tail -20 "$out/$beat.test.log"; exit 1; }
    xcrun simctl io "$udid" recordVideo --codec=h264 --force "$out/$beat.mp4" > "$out/$beat.rec.log" 2>&1 &
    recorder=$!
    wait_for "$out/$beat.rec.log" "Recording started" 20
    now > "$cues/$beat.recstart"
    touch "$cues/$beat.go"
    wait_for "$cues/$beat.log" " end" 120 || echo "$beat never ended" >&2
    sleep 0.8
    kill -INT $recorder; wait $recorder || true
    if wait $tester; then echo "  ok"; else echo "  test failed, see $out/$beat.test.log" >&2; fi
done
xcrun simctl status_bar "$udid" clear
