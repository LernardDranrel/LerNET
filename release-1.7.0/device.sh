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
api=33
image="system-images;android-$api;google_apis;x86_64"
install_sdk_part() {
    local part="$1"
    for attempt in 1 2 3; do
        if "$sdkmanager" --install "$part" > "$RUNNER_TEMP/sdk-install.log"; then return 0; fi
        tail -5 "$RUNNER_TEMP/sdk-install.log"
        sleep 3
    done
    return 1
}
if [[ ! -x "$emu" ]]; then install_sdk_part emulator; fi
if [[ ! -x "$sdk/platform-tools/adb" ]]; then install_sdk_part platform-tools; fi
if [[ ! -s "$sdk/system-images/android-$api/google_apis/x86_64/system.img" ]]; then install_sdk_part "$image"; fi
avd_path="$ANDROID_AVD_HOME/LerNetReview33.avd"
echo no | "$avd" create avd -n LerNetReview33 -p "$avd_path" -k "$image" --device pixel_2
test -s "$avd_path/config.ini"
printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-%s\n' "$avd_path" "$api" > "$ANDROID_AVD_HOME/LerNetReview33.ini"
"$emu" -list-avds | grep -Fx LerNetReview33
sed -i '/^disk.dataPartition.size=/d' "$avd_path/config.ini"
echo 'disk.dataPartition.size=3072M' >> "$avd_path/config.ini"
sudo chmod a+rw /dev/kvm
"$emu" -accel-check
df -h "$RUNNER_TEMP"
adb start-server
export ANDROID_SERIAL=emulator-5590
xvfb-run -a "$emu" -avd LerNetReview33 -port 5590 -no-window -no-audio -no-boot-anim -no-snapshot -accel on -gpu swiftshader -feature -Vulkan -camera-back none -camera-front none -cores 2 -memory 2048 > "$RUNNER_TEMP/emulator.log" 2>&1 &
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
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
adb shell getprop ro.product.cpu.abilist
adb shell input keyevent 82
adb shell wm dismiss-keyguard
adb shell settings put global device_provisioned 1
adb shell settings put secure user_setup_complete 1
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell wm size 1080x2340
adb shell wm density 440
# libbox pauses if Android reports no underlying network. All test sockets use local fixtures.
adb shell cmd connectivity airplane-mode disable
adb shell svc data enable
adb shell svc wifi enable
for attempt in $(seq 1 36); do
    if adb shell ip route get 192.0.2.1 2>/dev/null | grep -Eq ' dev (wlan|eth|rmnet|radio)[^ ]+'; then break; fi
    sleep 2
done
adb shell ip route get 192.0.2.1 | grep -E ' dev (wlan|eth|rmnet|radio)[^ ]+'
adb shell dumpsys connectivity | grep -m1 'Active default network:' || true
sleep 3
bt="$sdk/build-tools/36.0.0"
if [[ ! -x "$bt/aapt2" ]]; then install_sdk_part "build-tools;36.0.0"; fi
export PATH="$bt:$PATH"
# Supply the Windows tool names the package inspector normally uses.
shim="$RUNNER_TEMP/qa-tools"
mkdir -p "$shim/bin" "$shim/build-tools/36.0.0"
ln -s "$JAVA_HOME/bin/java" "$shim/bin/java.exe"
ln -s "$JAVA_HOME/bin/java" "$shim/bin/java"
ln -s "$bt/aapt2" "$shim/build-tools/36.0.0/aapt2.exe"
ln -s "$bt/lib" "$shim/build-tools/36.0.0/lib"
ANDROID_HOME="$shim" JAVA_HOME="$shim" python3 -B -X utf8 ../qa/release-1.7.0/device.py
