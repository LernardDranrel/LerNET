#!/usr/bin/env bash
set -euo pipefail
sdk="$ANDROID_HOME"
avd="$sdk/cmdline-tools/latest/bin/avdmanager"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
emu="$sdk/emulator/emulator"
export PATH="$sdk/platform-tools:$PATH"
export ANDROID_USER_HOME="$RUNNER_TEMP/lernet-android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
old="$RUNNER_TEMP/previous.apk"
curl --fail --silent --show-error --location --retry 3 "https://github.com/LernardDranrel/LerNET/releases/download/v1.1.11/LerNET-1.1.11-android.apk" --output "$old"
echo "62800c6c955e8a6cf0b4fa31d749bda62ae5cf4baa50da837e1ccb117a655fb5  $old" | sha256sum --check -
image="system-images;android-30;google_apis;x86_64"
"$sdkmanager" --install "platform-tools" "emulator" "$image" > "$RUNNER_TEMP/sdk-install.log"
avd_path="$ANDROID_AVD_HOME/lernet-release.avd"
echo no | "$avd" create avd -n lernet-release -p "$avd_path" -k "$image" --device pixel_2
test -s "$avd_path/config.ini"
printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-30\n' "$avd_path" > "$ANDROID_AVD_HOME/lernet-release.ini"
"$emu" -list-avds | grep -Fx lernet-release
sed -i '/^disk.dataPartition.size=/d' "$avd_path/config.ini"
echo 'disk.dataPartition.size=2048M' >> "$avd_path/config.ini"
sudo chmod a+rw /dev/kvm
"$emu" -accel-check
df -h "$RUNNER_TEMP"
adb start-server
xvfb-run -a "$emu" -avd lernet-release -no-window -no-audio -no-boot-anim -no-snapshot -accel on -gpu swiftshader -feature -Vulkan -camera-back none -camera-front none -cores 2 -memory 2048 > "$RUNNER_TEMP/emulator.log" 2>&1 &
emulator_pid=$!
cleanup() {
    result=$?
    if (( result != 0 )); then
        tail -100 "$RUNNER_TEMP/emulator.log"
        adb devices
        timeout 5 adb logcat -d -s AndroidRuntime:E ActivityManager:E | tail -35 || true
    fi
    timeout 5 adb emu kill >/dev/null 2>&1 || true
}
trap cleanup EXIT
booted=false
for attempt in $(seq 1 100); do
    if ! kill -0 "$emulator_pid" 2>/dev/null; then echo 'Emulator process exited before boot'; exit 1; fi
    if [[ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then booted=true; break; fi
    sleep 4
done
if [[ "$booted" != true ]]; then echo 'Boot did not complete'; exit 1; fi
adb shell input keyevent 82
adb shell wm size 1080x2340
adb shell wm density 340
adb shell getprop ro.product.cpu.abilist
package=app.lernet
component=app.lernet/.MainActivity
launch() {
  adb shell am start -W -n "$component" | tee "$RUNNER_TEMP/app-launch"
  grep -q 'Status: ok' "$RUNNER_TEMP/app-launch"
  for attempt in $(seq 1 18); do
    adb shell uiautomator dump /sdcard/lernet-ui.xml >/dev/null 2>&1 || true
    if adb exec-out cat /sdcard/lernet-ui.xml | grep -F 'package="app.lernet"' > /dev/null; then
      return 0
    fi
    sleep 1
  done
  adb logcat -d -s AndroidRuntime:E | tail -80
  return 1
}
adb install "$old"
launch
python3 release-1.1.12/android-profile.py import
adb shell am force-stop "$package"
launch
python3 release-1.1.12/android-profile.py check
adb shell dumpsys package "$package" > "$RUNNER_TEMP/before"
uid_before=$(awk -F= '/^[[:space:]]*userId=/{print $2; exit}' "$RUNNER_TEMP/before" | tr -d '\r')
first_before=$(awk -F= '/firstInstallTime=/{print $2; exit}' "$RUNNER_TEMP/before" | tr -d '\r')
test -n "$uid_before" && test -n "$first_before"
adb shell am force-stop "$package"
adb install -r packages/LerNET-1.1.12-android.apk
launch
python3 release-1.1.12/android-profile.py check
adb shell dumpsys package "$package" > "$RUNNER_TEMP/after"
grep -q 'versionName=1.1.12' "$RUNNER_TEMP/after"
grep -q 'versionCode=131' "$RUNNER_TEMP/after"
uid_after=$(awk -F= '/^[[:space:]]*userId=/{print $2; exit}' "$RUNNER_TEMP/after" | tr -d '\r')
first_after=$(awk -F= '/firstInstallTime=/{print $2; exit}' "$RUNNER_TEMP/after" | tr -d '\r')
test "$uid_before" = "$uid_after"
test "$first_before" = "$first_after"
echo "Android API 30 preserved the selected VLESS profile, package UID and first installation time during the signed upgrade." | tee -a "$GITHUB_STEP_SUMMARY"
