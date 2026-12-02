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
curl --fail --silent --show-error --location --retry 3 "https://github.com/LernardDranrel/LerNET/releases/download/v1.2.0/LerNET-1.2.0-android.apk" --output "$old"
echo "bc8daf1219f35015f0f3efed96dffb8f9bd0e40884d70b7da85cf289dbbee938  $old" | sha256sum --check -
api=34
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
avd_path="$ANDROID_AVD_HOME/lernet-release.avd"
echo no | "$avd" create avd -n lernet-release -p "$avd_path" -k "$image" --device pixel_2
test -s "$avd_path/config.ini"
printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-%s\n' "$avd_path" "$api" > "$ANDROID_AVD_HOME/lernet-release.ini"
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
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
adb shell getprop ro.product.cpu.abilist
bash release-1.2.1/check-device.sh app.lernet "$old" packages/LerNET-1.2.1-android.apk install
if [[ "${SIGNED_ARM_UI_VERIFIED:-false}" == true ]]; then
    echo "The x86-64 system installer verified both signed packages. The native ARM64 installation already exercised the configuration, notification and overlay." | tee -a "$GITHUB_STEP_SUMMARY"
    exit 0
fi
adb uninstall app.lernet
bt=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
python3 release-1.2.1/emulator-native.py "$old" packages/LerNET-1.2.1-android.apk native-qa/current.apk "$RUNNER_TEMP"
key="$RUNNER_TEMP/emulator-key.p12"
keytool -genkeypair -storetype PKCS12 -keystore "$key" -storepass testonly -keypass testonly -alias device -keyalg RSA -keysize 2048 -validity 15 -dname CN=EmulatorFixture
for version in previous current; do
    "$bt/zipalign" -P 16 -f 4 "$RUNNER_TEMP/$version.raw.apk" "$RUNNER_TEMP/$version.aligned.apk"
    "$bt/apksigner" sign --ks "$key" --ks-pass pass:testonly --out "$RUNNER_TEMP/$version.qa.apk" "$RUNNER_TEMP/$version.aligned.apk"
done
bash release-1.2.1/check-device.sh app.lernet "$RUNNER_TEMP/previous.qa.apk" "$RUNNER_TEMP/current.qa.apk" ui
