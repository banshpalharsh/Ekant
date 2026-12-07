#!/usr/bin/env bash
# Drives the debug APK on an emulator and saves screenshots of every main screen to ./shots.
# Used by .github/workflows/ui-screenshots.yml. Needs: adb, python3, a booted emulator.
set -u
APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
MODEL=${2:-}
PKG=dev.banshpal.localmind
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

# 1. first launch
launch 12
adb logcat -b crash -d
shot 01_first_launch 1
# 2. inject a sample conversation (debug build allows run-as)
adb shell "run-as $PKG mkdir -p files/chats/demo1"
adb shell "run-as $PKG sh -c 'cat > files/chats/demo1/chat.json'" < scripts/demo-chat.json
echo "Phone specs: 8 GB RAM, 256 GB storage, Snapdragon 8 Gen 2." | adb shell "run-as $PKG sh -c 'cat > files/chats/demo1/att_demo.txt'"
if [ -n "$MODEL" ] && [ -f "$MODEL" ]; then
  adb shell mkdir -p /sdcard/Android/data/$PKG/files/models
  adb push "$MODEL" /sdcard/Android/data/$PKG/files/models/TinyTest-Q.gguf
fi

adb shell am force-stop $PKG
launch 8
shot 02_start_screen 1
adb shell input keyevent KEYCODE_BACK   # with no model the app opens on Models; go back to chat
shot 02_home 3

# 3. drawer + saved chat
tap "Chats"
shot 03_drawer 2
tap "Explain RAM vs storage"
shot 04_chat 3
adb shell input swipe 500 1500 500 600 300
shot 05_chat_scrolled 2

# 4. attach sheet
tap "Attach"
shot 06_attach_sheet 2
adb shell input keyevent KEYCODE_BACK

# 5. use-case sheet
tap "Use case"
shot 07_usecase_sheet 2
adb shell input keyevent KEYCODE_BACK

# 6. new chat + model picker + load
tap "New chat"
sleep 1
tap "Choose a model"
shot 08_model_sheet 3
tap "TinyTest"
shot 09_loading 4
sleep 25
shot 10_home_ready 1

# 7. send a message
tap "Message Ekant"
adb shell input text "Write%sa%sshort%spoem%sabout%sthe%ssea"
shot 11_typing 1
tap "Send"
sleep 20
adb shell input keyevent KEYCODE_BACK
shot 12_reply 2

# 8. settings, then the same screens in dark theme
tap "Chats"
sleep 1
tap "Settings"
shot 13_settings 3
tap "Dark"
sleep 4
shot 14_settings_dark 2
tap "Aurora"
sleep 4
shot 15_settings_dark_aurora 2
tap "Ocean"
sleep 4
adb shell input keyevent KEYCODE_BACK
shot 16_home_dark 4
tap "Chats"
shot 17_drawer_dark 2
tap "Explain RAM vs storage"
shot 18_chat_dark 3
adb shell input swipe 500 700 500 1700 300
shot 19_chat_dark_top 2
tap "Attach"
shot 20_attach_dark 2
adb shell input keyevent KEYCODE_BACK
tap "Chats"
sleep 1
tap "Models"
shot 21_models_dark 3
adb logcat -d > "$OUT/logcat.txt"
adb logcat -b crash -d
ls -la "$OUT"
