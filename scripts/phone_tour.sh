#!/usr/bin/env bash
# Walk the app's screens on the phone over USB and bring back a picture of each step.
# Runs inside the debug app (ScreenTour), so it needs no taps from outside and shows over the lock screen.
#   scripts/phone_tour.sh [link to share] ["title|title" to open in Reading] [out dir]
set -euo pipefail
link=${1:-}; open=${2:-}; out=${3:-tour}
cd "$(dirname "$0")/../android"
adb install -r -t app/build/outputs/apk/debug/app-arm64-v8a-debug.apk >/dev/null
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
adb shell rm -rf /sdcard/Android/data/com.antharmaya.siphon.debug/files/tour
args=()
[[ -n $link ]] && args+=(-e link "$link")
[[ -n $open ]] && args+=(-e open "$open")
# The phone's shell reads the line again: each argument goes quoted.
adb shell "am instrument -w ${args[*]+$(printf '%q ' "${args[@]}")} -e class com.antharmaya.siphon.ScreenTour com.antharmaya.siphon.debug.test/androidx.test.runner.AndroidJUnitRunner"
mkdir -p "$out"
adb pull /sdcard/Android/data/com.antharmaya.siphon.debug/files/tour/. "$out" >/dev/null
ls "$out"
