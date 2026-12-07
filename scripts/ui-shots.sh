#!/usr/bin/env bash
# Drives the debug APK on an emulator and saves screenshots of every main screen to ./shots.
# Used by .github/workflows/ui-screenshots.yml. Needs: adb, python3, a booted emulator.
set -u
APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
MODEL=${2:-}
PKG=com.banshpallabs.ekant
OUT=shots
mkdir -p "$OUT"

shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }

# tap the centre of the first node whose text or content-desc equals / starts with $1
tap() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  local xy
  xy=$(python3 - "$1" <<'EOF'
import re, sys, xml.etree.ElementTree as ET
want = sys.argv[1]
root = ET.parse('/tmp/ui.xml').getroot()
for n in root.iter('node'):
    t, d = n.get('text', ''), n.get('content-desc', '')
    if t == want or d == want or (len(want) > 3 and (t.startswith(want) or d.startswith(want))):
        x1, y1, x2, y2 = map(int, re.findall(r'\d+', n.get('bounds')))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
EOF
)
  if [ -n "$xy" ]; then adb shell input tap $xy; echo "tap '$1' at $xy"; else echo "NOT FOUND: '$1'"; fi
}

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done
sleep 25   # let the launcher settle (a cold software-GPU emulator is slow)
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard 2>/dev/null || true

adb shell settings put secure immersive_mode_confirmations confirmed
adb install -r "$APK"
adb shell settings put global window_animation_scale 0.5
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb logcat -c

launch() {
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
  adb shell am start -W -n $PKG/.MainActivity | grep -E 'Status|LaunchState|TotalTime'
  sleep "${1:-6}"
  echo "pid: $(adb shell pidof $PKG)"
  adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity'
}

top() { adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'; }

# if a full-screen ad is on top, report it and close it with its own close button
dismiss_ad() {
  local i t
  for i in 1 2 3 4; do
    t=$(top)
    echo "$t" | grep -q 'AdActivity' || return 0
    echo "AD ON TOP ($i): $t"
    tap "Got it"
    grep -oiE '(content-desc|text)="[^"]*(close|skip|continue)[^"]*"' /tmp/ui.xml | head -5
    tap "Interstitial close button"
    tap "Close"
    tap "close"
    sleep 2
    t=$(top)
    echo "$t" | grep -q 'AdActivity' && adb shell input keyevent KEYCODE_BACK
    sleep 3
  done
  echo "AD STILL ON TOP: $(top)"
}

# fail loudly in the log if the app is not running / crashed
check_alive() {
  if [ -z "$(adb shell pidof $PKG)" ]; then echo "APP NOT RUNNING after: $1"; adb logcat -b crash -d | tail -40; fi
}

# 1. first launch (no models -> Models screen; no app open ad on the very first launch)
launch 12
adb logcat -b crash -d
shot 01_first_launch 1
shot 01b_models_banner 10           # banner (test ad) should appear at the bottom
check_alive first_launch

# 2. inject a sample conversation (debug build allows run-as)
adb shell "run-as $PKG mkdir -p files/chats/demo1"
adb shell "run-as $PKG sh -c 'cat > files/chats/demo1/chat.json'" < scripts/demo-chat.json
echo "Phone specs: 8 GB RAM, 256 GB storage, Snapdragon 8 Gen 2." | adb shell "run-as $PKG sh -c 'cat > files/chats/demo1/att_demo.txt'"

# 3. second cold start: an app open test ad may show if it loads within 4 s
adb shell am force-stop $PKG
launch 10
shot 02_second_launch 1
top
dismiss_ad
adb shell input keyevent KEYCODE_BACK   # with no model the app opens on Models; back goes to chat
shot 02_home 3
check_alive back_from_models

# 4. drawer + saved chat
tap "Chats"
shot 03_drawer 2
adb shell input keyevent KEYCODE_BACK   # predictive back closes the drawer
shot 03b_drawer_closed_by_back 2
tap "Chats"
sleep 1
tap "Explain RAM vs storage"
shot 04_chat 3

# 5. read aloud (needs the TTS <queries> entry on Android 11+)
tap "Read aloud"
sleep 4
adb logcat -d | grep -iE 'TextToSpeech|tts' | tail -8
shot 05_read_aloud 1
tap "Read aloud"   # stop

# 6. voice typing opens the phone's speech recognizer (or a clear message)
tap "Voice typing"
shot 06_voice_typing 3
top
adb shell input keyevent KEYCODE_BACK
sleep 2

# 7. attach + use case sheets
tap "Attach"
shot 07_attach_sheet 2
adb shell input keyevent KEYCODE_BACK
tap "Use case"
shot 08_usecase_sheet 2
adb shell input keyevent KEYCODE_BACK

# 8. New chat after a finished chat -> interstitial test ad
tap "New chat"
shot 09_new_chat_interstitial 6
top
dismiss_ad
shot 10_home_after_ad 2
check_alive interstitial

# 9. Settings: ads card, rewarded video
tap "Chats"
sleep 1
tap "Settings"
shot 11_settings 4
tap "Watch a video"
shot 12_rewarded 8
top
sleep 40
shot 12b_rewarded_done 1
dismiss_ad
shot 13_settings_ad_free 3
check_alive rewarded

# 10. models screen (banner hidden while ad-free)
adb shell input keyevent KEYCODE_BACK
tap "Chats"
sleep 1
tap "Models"
shot 14_models 4

# 11. app open ad when coming back after 30 s+ (ad-free is active now, so expect NO ad)
adb shell input keyevent KEYCODE_HOME
sleep 35
launch 6
shot 15_return_no_ad_while_ad_free 1
top

# 12. light theme
adb shell input keyevent KEYCODE_BACK
tap "Chats"
sleep 1
tap "Settings"
sleep 2
tap "Light"
sleep 4
shot 16_settings_light 2
adb shell input keyevent KEYCODE_BACK
shot 17_home_light 4
check_alive end

adb logcat -d > "$OUT/logcat.txt"
adb logcat -b crash -d
grep -E 'EkantAds' "$OUT/logcat.txt" | tail -20
ls -la "$OUT"
