#!/usr/bin/env bash
# Walks the app through what people do with it, on the phone or emulator adb sees, and fails if it closed by itself.
#   scripts/phone-walk.sh FOLDER_WITH_APK FOLDER_FOR_WHAT_WAS_SEEN
set -u
apk=$(ls "$1"/*.apk | head -1); out=$2; mkdir -p "$out"
app=com.antharmaya.siphon.debug
# Without a name in it: Siphon has to find that out by itself.
magnet='magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337'
fell=0; n=0; last=

shot() { n=$((n + 1)); adb exec-out screencap -p > "$out/$(printf %02d $n)-$1.png"; }
# What the screen says. Another app that hangs puts a notice over everything: it is closed. Were it Siphon, that is a failure.
look() {
  local i s
  for i in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; s=$(adb shell cat /sdcard/ui.xml 2>/dev/null | tr -d '\r')
    echo "$s" | grep -q 'aerr_close' || break
    if echo "$s" | grep -qi 'text="Siphon[^"]*\(responding\|stopp\)'; then echo "SIPHON DOESN'T ANSWER" >&2; echo 1 > "$out/hangs"; fi
    set -- $(echo "$s" | tr '>' '\n' | grep aerr_close | head -1 | grep -oE '\[[0-9]+,[0-9]+\]' | tr -c '0-9' ' ')
    adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2
  done
  echo "$s"
}
# Taps what carries these words; quietly does nothing when it isn't there.
tap() {
  # A screen that moves can't always be read at the first try.
  local at i; for i in 1 2 3; do
    at=$(look | tr '>' '\n' | grep -E "(text|content-desc)=\"$1" | head -1 | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | grep -oE '[0-9]+' | tr '\n' ' ')
    [ -n "$at" ] && break; [ -n "${2:-}" ] || break; sleep 2
  done
  [ -n "$at" ] || { echo "  not there: $1"; return 1; }
  set -- $at; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2
}
# The same process as before, or it closed in between.
alive() {
  local now
  # An emulator that died is not the app closing: said as what it is, and the walk stops there.
  if ! timeout 30 adb shell true 2>/dev/null; then echo "THE PHONE WENT AWAY during: $1; this says nothing about the app"; exit 3; fi
  now=$(adb shell pidof $app | tr -d '\r')
  if [ -z "$now" ] || { [ -n "$last" ] && [ "$now" != "$last" ]; }; then echo "CLOSED BY ITSELF during: $1 (was ${last:-?}, is ${now:-nothing})"; fell=1; shot "closed-$1"; else echo "fine: $1 ($now)"; fi
  last=$now
}
open() { adb shell am start -W -n $app/com.antharmaya.siphon.MainActivity "$@" > /dev/null; sleep 6; last=$(adb shell pidof $app | tr -d '\r'); }

adb wait-for-device; adb logcat -c; adb logcat -b crash -c
adb shell settings put secure immersive_mode_confirmations confirmed # Android explains full screen once, right over the film
adb shell settings put global hide_error_dialogs 1 # another app falling over must not cover this one
# Android 12's web view keeps what a page says to itself unless asked; test phones read this file, real phones ignore it.
adb shell "echo '_ --force-renderer-accessibility' > /data/local/tmp/webview-command-line"
adb install -r -g "$apk" || exit 1
echo "Android $(adb shell getprop ro.build.version.release), page size $(adb shell getconf PAGE_SIZE)"

open; shot opened; alive opened
tap 'By kind'; tap 'Keep it'; shot home; alive home
for s in Connections Library Settings; do tap "$s"; shot "$s"; adb shell input keyevent BACK; sleep 1; done; alive places

echo "in other languages, picked in Siphon's own settings"
# Android 12 can leave part of a drawn page out of what it describes for a moment: looked at three times before failing.
says() { local i; for i in 1 2 3; do look | grep -q "$1" && { echo "  says: $1"; return 0; }; sleep 2; done; echo "DOES NOT SAY: $1"; fell=1; }
tap Settings; tap Language; shot languages; tap 'తెలుగు'; sleep 3; says 'సెట్టింగ్స్'; shot telugu-settings; adb shell input keyevent BACK; sleep 2; says 'లింక్ పేస్ట్'; shot telugu; alive telugu
tap 'సెట్టింగ్స్'; tap 'భాష'; tap 'العربية'; sleep 3; says 'الإعدادات'; shot arabic-settings; adb shell input keyevent BACK; sleep 2; says 'رابط'; shot arabic; alive arabic
open; says 'رابط'; shot arabic-opened-again
tap 'الإعدادات'; tap 'اللغة'; tap 'English'; sleep 3; says 'Settings'; adb shell input keyevent BACK; sleep 1; alive languages

echo "a film another app hands over, with subtitles in two languages"
adb shell mkdir -p /sdcard/Movies/Walk; adb push "$(dirname "$0")/walk-film.mp4" /sdcard/Movies/Walk/film.mp4 > /dev/null
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null 2>&1; sleep 4
id=$(adb shell "content query --uri content://media/external/video/media --projection _id:_display_name" | grep 'film.mp4' | grep -oE '_id=[0-9]+' | head -1 | tr -dc 0-9); echo "  its number: ${id:-none}"
adb shell "cmd package query-activities --brief -a android.intent.action.VIEW -t video/mp4 -d content://media/external/video/media/1" | grep -q "$app/com.antharmaya.siphon.PlayActivity" && echo "  offered by Android" || { echo "NOT OFFERED for a video"; fell=1; }
film() { adb shell am start -W -a android.intent.action.VIEW -d "content://media/external/video/media/$id" -t video/mp4 -n $app/com.antharmaya.siphon.PlayActivity > /dev/null; }
film; sleep 4; shot film; sleep 24; shot film-subtitles; says 'This is line'
size=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); adb shell input tap $((${size%x*} / 2)) $((${size#*x} / 3)); sleep 1; shot film-controls; for i in 1 2 3; do tap 'Subtitles and sound'; look | grep -q 'Telugu' && break; adb shell input tap $((${size%x*} / 2)) $((${size#*x} / 3)); sleep 1; done; shot film-choices; tap 'Telugu'; adb shell input keyevent BACK; sleep 9; shot film-telugu; says 'వాక్యం'
adb shell input keyevent BACK; sleep 2; film; sleep 2; says 'From the start'; shot film-goes-on; adb shell input keyevent BACK; sleep 1; alive film

echo "leaving while it plays: the small window, and back"
pinned() { adb shell dumpsys activity activities | grep "$app" | grep -q 'mode=pinned'; }
# A slow Android 12 emulator has let a Home press go by with the film still in front; a second press changes
# nothing for a film that did leave without its small window, so that still fails.
film; sleep 3; adb shell input keyevent HOME; sleep 3; pinned || { adb shell input keyevent HOME; sleep 4; }
if pinned; then echo "  goes on in the small window"; else echo "NO SMALL WINDOW"; fell=1; fi
shot small-window; film; sleep 2; adb shell input keyevent BACK; sleep 1; alive small-window

echo "the phone's own folders, turned on where the library offers them"
open; tap Library; shot library-before; if look | grep -q 'This phone'; then echo "THE GALLERY IS THERE UNASKED"; fell=1; else echo "  not there until asked for"; fi
says 'Phone gallery'; tap 'Turn on'; sleep 2; shot gallery-on; tap 'This phone'; sleep 3; shot folders; if ! look | grep -q 'All videos'; then
  # Say what Android and Siphon each saw, then look again a while later: a gallery that fills late is not one that never fills.
  echo "  Android has: $(adb shell 'content query --uri content://media/external/video/media --projection _display_name' | grep -c _display_name) video(s); Siphon read: $(adb logcat -d -s Siphon | grep "phone's gallery" | tail -2 | sed 's/.*gallery: //' | tr '\n' ';')"
  echo "  allowed: $(adb shell dumpsys package $app | grep -oE 'READ_EXTERNAL_STORAGE: granted=[a-z]+|READ_MEDIA_VIDEO: granted=[a-z]+' | sort -u | tr '\n' ' ')"
  sleep 10; shot folders-later; look | grep -q 'All videos' && echo "  it came after ten seconds more"; fi; says 'All videos'; tap 'Walk'; sleep 2; shot folder; tap 'film'; sleep 5; shot folder-film; adb shell input tap 500 700; sleep 1; tap 'Pause' again; sleep 1; tap 'Save frame' again; sleep 4; shot folder-frame; if adb shell ls /sdcard/Download/Siphon | grep -qE '^film [0-9hms]+\.jpg'; then echo "  a film standing still is kept as a photo"; else echo "THE FRAME WASN'T KEPT"; fell=1; fi; tap 'Trim' again; sleep 3; shot trim; tap 'Keep this part' again; for i in $(seq 30); do adb shell ls /sdcard/Download/Siphon | grep -qE '^film [0-9hms]+-[0-9hms]+\.mp4' && break; sleep 3; done; if adb shell ls /sdcard/Download/Siphon | grep -qE '^film [0-9hms]+-[0-9hms]+\.mp4'; then echo "  a stretch of the film is kept as a film"; else echo "THE STRETCH WASN'T KEPT"; fell=1; shot trim-failed; fi; sleep 2; alive trim; tap 'Delete'; sleep 2; shot folder-bin; adb shell input keyevent BACK; adb shell input keyevent BACK; adb shell input keyevent BACK; sleep 1; alive gallery

echo "a torrent"
adb shell am start -W -a android.intent.action.VIEW -d "'$magnet'" -n $app/com.antharmaya.siphon.MainActivity > /dev/null; sleep 25; shot torrent-looked; alive torrent-looked
tap 'Download all' || tap 'Download'; sleep 6; tap 'Not now'; shot torrent-started; alive torrent-started
tap 'Big Buck'; sleep 2; says 'Big Buck Bunny'; shot torrent-screen
for i in 1 2 3 4 5 6 7 8; do look | grep -q 'content-desc="Play, ' && break; sleep 5; done
echo "its film, played while it is downloaded"
tap 'Play, .*mp4'; sleep 25; shot torrent-film; adb shell input tap 500 700; sleep 1; shot torrent-film-controls; alive torrent-film
adb shell input keyevent BACK; sleep 2; adb shell input swipe 500 1300 500 700 300; sleep 1; tap 'See inside'; sleep 2; says 'Files'; shot torrent-inside
echo "the torrent part falls over; the app stays and the torrent goes on"
adb root > /dev/null 2>&1; sleep 4; adb wait-for-device
for how in SEGV KILL; do
  part=$(adb shell pidof $app:torrents | tr -d '\r')
  if look | grep -q ', saved"'; then echo "  all of it is here already, nothing is left to go on with"; break; fi
  if [ -z "$part" ]; then echo "  no torrent part is running"; else
    adb shell kill -s $how "$part"; now=; for i in 1 2 3 4 5 6; do sleep 4; now=$(adb shell pidof $app:torrents | tr -d '\r'); [ -n "$now" ] && break; done; echo "  ended with $how: was $part, is ${now:-nothing}"
    # On a fast line it has started again, brought the rest and ended before anyone looks.
    if [ -n "$now" ] && [ "$now" != "$part" ]; then :; elif look | grep -q ', saved"'; then echo "  it went on, and all of it is here"; else echo "THE TORRENT DID NOT GO ON after $how"; fell=1; fi
    shot "torrent-after-$how"; alive "torrent-after-$how"
  fi
done
for i in 1 2 3 4 5 6; do sleep 8; alive "torrent-$((i * 8))s"; done; shot torrent-later
if look | grep -q 'Couldn.*t download'; then echo "THE TORRENT WAS NOT SAVED"; fell=1; elif look | grep -q 'saved'; then echo "  saved, with its subtitles"; fi

echo "an article, in Siphon's own browser, and the part that draws it falling over"
adb shell am start -W -a android.intent.action.VIEW -d https://example.com -n $app/com.antharmaya.siphon.MainActivity > /dev/null; sleep 40; shot page; alive page
adb shell am start -W -a android.intent.action.VIEW -d https://example.com --ez siphon.page true -n $app/com.antharmaya.siphon.MainActivity > /dev/null; sleep 10; shot browser
pid=$(adb shell ps -A -o PID,NAME | grep -iE 'sandboxed_process|webview.*sandbox' | awk '{print $1}' | head -1)
[ -n "$pid" ] && { adb shell kill -9 "$pid"; echo "  its drawing part was ended"; sleep 6; }
shot browser-after; alive browser-after

echo "what a whole browser can do, on a small site of our own"
python3 "$(dirname "$0")/powers.py" 8099 & site=$!
for i in 1 2 3 4 5 6 7 8 9 10; do curl -s -o /dev/null http://localhost:8099/ && break; sleep 1; done; adb reverse tcp:8099 tcp:8099
# A page that did not come is loaded again; one Android 12 has drawn but not yet described is opened again, as it then is.
page() { open_page() { adb shell am start -W -a android.intent.action.VIEW -d http://localhost:8099/ --ez siphon.page true -n $app/com.antharmaya.siphon.MainActivity > /dev/null; }
  open_page; for i in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 4; look | grep -q "Make a table" && break; [ $((i % 4)) = 0 ] && { adb reverse tcp:8099 tcp:8099; tap 'Load it again' || open_page; }; done; }
page; shot powers; says 'Fill the screen'
tap 'Fill the screen' again; sleep 3; shot powers-full; if look | grep -qE 'Sign in here|Paste a link|Take from this page'; then echo "THE FILM DOESN'T FILL THE SCREEN"; fell=1; else echo "  the film fills the screen"; fi
adb shell input keyevent BACK; sleep 3; says 'Sign in here'
tap 'Sign in here' again; sleep 3; shot powers-window; says 'A window of its own'; for i in 1 2 3; do tap 'Say yes' again; sleep 2; look | grep -q 'Say yes' || break; done; says 'heard yes'; shot powers-heard
look | grep -q 'Make a table' || page # once a window has closed, Android 12 at times no longer says what is on the page
tap 'Make a table' again; sleep 12; if adb shell ls -R /sdcard/Download/Siphon | grep -q 'walk-numbers.csv'; then echo "  the page's own file is saved"; else echo "THE PAGE'S FILE DIDN'T COME"; fell=1; fi; shot powers-made
page; tap 'Behind a password'; for i in 1 2 3 4; do sleep 2; look | grep -q 'Sign in to' && break; done; shot powers-asks; says 'Sign in to localhost'
tap 'Your name there'; adb shell input text walk; tap 'Password'; adb shell input text secret; adb shell input keyevent BACK; sleep 1; shot powers-typed; tap 'Sign in"'; sleep 3; says 'Inside now'
alive powers

echo "songs: the phone's own card, and its next button"
adb shell am start -W -a android.intent.action.VIEW -d http://localhost:8099/songs --ez siphon.page true -n $app/com.antharmaya.siphon.MainActivity > /dev/null; for i in 1 2 3 4 5 6; do sleep 4; look | grep -q 'Bring Evening' && break; done
where() { look | tr '>' '\n' | grep 'Bring Evening' | head -1 | grep -oE 'bounds="\[[0-9]+,[0-9]+' | grep -oE '[0-9]+$'; }
low=$(where)
# Android 12 at times says nothing of a page that has just opened: opened again, it does. Only a button it places too high is a strip.
if [ -z "$low" ]; then adb shell am start -W -a android.intent.action.VIEW -d http://localhost:8099/songs --ez siphon.page true -n $app/com.antharmaya.siphon.MainActivity > /dev/null; for i in 1 2 3 4 5 6; do sleep 4; low=$(where); [ -n "$low" ] && break; done; fi
high=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f2)
if [ "${low:-0}" -gt $((high * 45 / 100)) ]; then echo "  a page as tall as the screen is"; else echo "THE PAGE IS A STRIP: its button is at ${low:-nowhere} of $high"; fell=1; fi; shot tall-page
tap 'Bring Evening' again; sleep 8; tap 'Bring Morning' again; sleep 8; kill $site 2>/dev/null
tap 'Close the browser' again; open; tap Library again; look | grep -q 'This phone' && tap 'Siphon"'; sleep 2; shot songs; tap '[^"]*[Mm]orning' again; sleep 5; shot song; says 'Asha Rao'; says 'content-desc="Next"'
adb shell input keyevent HOME; sleep 3
card() { adb shell dumpsys media_session | grep -A40 "package=$app" | grep -m1 'description='; }
card | grep -qi 'morning, Asha Rao' && echo "  the phone shows its name and who made it" || { echo "THE CARD SAYS: $(card)"; fell=1; }
adb shell cmd statusbar expand-notifications; sleep 3; shot song-card
# The command names no sender, which phones before Android 13 don't expect; a hand presses the card's own button.
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -lt 33 ]; then tap 'Seek to next' || tap 'Next'; else adb shell cmd media_session dispatch next; fi; sleep 4; shot song-card-next
card | grep -qi 'evening, Asha Rao' && echo "  next brings the next song" || { echo "NEXT DID NOT BRING IT: $(card)"; fell=1; }
adb shell cmd statusbar collapse; adb shell input keyevent 26; sleep 2; adb shell input keyevent 26; sleep 3; shot song-locked; adb shell wm dismiss-keyguard; sleep 2
adb shell cmd media_session dispatch pause; open; alive songs

echo "away and back, turned, and a phone short of memory"
adb shell input keyevent HOME; sleep 15; open; alive back
adb shell am send-trim-memory $app RUNNING_CRITICAL; sleep 2; alive short-of-memory
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot turned; adb shell settings put system user_rotation 0; sleep 3; alive turned

echo "taps at random"
# Other apps may fall over; only this one counts. 2500 taps take five minutes; on Android 11 and 12 emulators the
# tapper itself has stalled for an hour, so it gets fifteen, and is stopped on the phone too when it runs over.
timeout 900 adb shell monkey -p $app -s 7 --throttle 120 --pct-syskeys 0 --pct-appswitch 0 --ignore-timeouts --ignore-crashes 2500 > "$out/monkey.txt" 2>&1 \
  || { [ $? = 124 ] && { echo "  the tapper stalled; stopped after fifteen minutes"; timeout 30 adb shell pkill -f com.android.commands.monkey; }; }
shot random

adb logcat -d -b crash > "$out/crash.txt"; adb logcat -d | grep -iE "siphon|AndroidRuntime|libc  |DEBUG " | tail -3000 > "$out/log.txt"
adb shell dumpsys activity exit-info $app > "$out/exits.txt" 2>&1
grep -E "reason=|description=" "$out/exits.txt" | head -20
# 4: crash, 5: crash in native code, 6: didn't answer. An engine that can't start on an emulator isn't the app closing.
if grep -qE "Process: $app,|>>> $app <<<" "$out/crash.txt"; then echo "--- what it said"; grep -A60 -E "Process: $app,|>>> $app <<<" "$out/crash.txt" | head -80; fell=1; fi
# Only Siphon's own faults count: a crash (4), a native crash (5), not answering (6), failing to start (7) or using too
# much (9). Android tidying up (signalled when idle, low memory, a trimmed recent task) is not one.
if grep "process=$app reason" "$out/exits.txt" | grep -E "reason=(4|5|6|7|9) "; then echo "ANDROID SAYS SIPHON ITSELF ENDED BADLY (above)"; fell=1; fi
[ -e "$out/hangs" ] && { echo "IT STOPPED ANSWERING: see hangs"; fell=1; }
[ $fell = 0 ] || echo "the walk failed: the lines in capitals above say where"
exit $fell
