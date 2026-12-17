#!/usr/bin/env bash
# Only run in an isolated GitHub-hosted emulator job.
set -eu
apk="$1"
package="$2"
[[ "$package" = io.github.draper002.simdisguise || "$package" = io.github.draper002.simdisguise.mobile ]]
export JAVA_HOME="$JAVA_HOME_21_X64"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/24.0/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" 'cmdline-tools;24.0'
image='system-images;android-37.0;default;x86_64'
sdkmanager 'emulator' "$image"
echo no | avdmanager create avd --name simdisguise_check --package "$image" --force
config="$HOME/.android/avd/simdisguise_check.avd/config.ini"
sed -i '/^disk.dataPartition.size[[:space:]]*=/d' "$config"
echo 'disk.dataPartition.size=2048M' >> "$config"
df -h "$HOME"
# Allow only this disposable hosted runner to use its virtual device.
if [ ! -w /dev/kvm ]; then
  sudo chgrp "$(id -gn)" /dev/kvm
  sudo chmod g+rw /dev/kvm
fi
export ANDROID_SERIAL=emulator-5560
adb start-server
emulator -avd simdisguise_check -partition-size 2048 -port 5560 -no-window -no-audio -no-snapshot -no-boot-anim \
  -no-metrics -camera-front none -camera-back none -gpu swiftshader -accel on \
  -network-user-mode-options restrict=on -wifi-user-mode-options restrict=on \
  > "$RUNNER_TEMP/emulator.log" 2>&1 &
emulator_pid=$!
trap 'kill "$emulator_pid" 2>/dev/null || true' EXIT
for i in {1..100}; do
  if ! kill -0 "$emulator_pid" 2>/dev/null; then tail -50 "$RUNNER_TEMP/emulator.log"; exit 1; fi
  if [ "$(timeout 6 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = 1 ]; then break; fi
  sleep 2
done
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 37
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
if [[ -n "${3:-}" ]]; then
  adb install -t "$3"
  adb install -t -r "$apk"
  echo 'Verified Android package upgrade using the previous release'
else
  adb install -t "$apk"
fi
adb shell am start -W -n "$package/io.github.draper002.simdisguise.MainActivity" | tee "$RUNNER_TEMP/startup.txt"
grep -q 'Status: ok' "$RUNNER_TEMP/startup.txt"
sleep 6
adb shell pidof "$package:ui"
adb shell dumpsys activity activities > "$RUNNER_TEMP/activity.txt"
grep -Ei '(ResumedActivity|topResumedActivity|mFocusedApp).*io\.github\.draper002\.simdisguise(\.mobile)?/(io\.github\.draper002\.simdisguise)?\.MainActivity' "$RUNNER_TEMP/activity.txt"
adb exec-out screencap -p > SimDisguise-Android17.png
python3 scripts/check-notification.py "$package"
