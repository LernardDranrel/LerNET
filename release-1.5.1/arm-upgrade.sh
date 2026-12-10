#!/usr/bin/env bash
set -euo pipefail
test "$(uname -m)" = aarch64
unavailable() {
    echo "Native ARM Android environment unavailable: $1." | tee -a "$GITHUB_STEP_SUMMARY"
    echo "ARM64 guest could not be prepared."
    exit 1
}
sudo apt-get -qq update || unavailable 'runner package index'
sudo apt-get -qq install -y adb || unavailable 'runner Android tools'
if ! modinfo binder_linux >/dev/null 2>&1; then sudo apt-get -qq install -y "linux-modules-extra-$(uname -r)" || unavailable 'Binder kernel module'; fi
sudo modprobe binder_linux devices=binder,hwbinder,vndbinder || unavailable 'Binder kernel driver'
mkdir -p "$RUNNER_TEMP/lernet-phone-data"
docker run -d --name lernet-android --privileged -v "$RUNNER_TEMP/lernet-phone-data:/data" -p 127.0.0.1:5555:5555 \
    redroid/redroid@sha256:0a611199ba2e0b5d60af39b3327a517f6407231f4352114ed3bd3cbfe2be69aa androidboot.use_memfd=1 androidboot.redroid_gpu_mode=guest ro.adb.secure=0 \
    androidboot.redroid_width=1080 androidboot.redroid_height=2340 androidboot.redroid_dpi=340 || unavailable 'Android container'
trap 'docker logs --tail 30 lernet-android 2>&1; docker stop -t 5 lernet-android >/dev/null' EXIT
up=false
for attempt in $(seq 1 66); do
    if [[ "$(timeout 4 docker exec lernet-android /system/bin/getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then up=true; break; fi
    sleep 4
done
"$up" || {
    docker inspect --format '{{.State.Status}} {{.State.ExitCode}}' lernet-android
    timeout 5 docker exec lernet-android /system/bin/logcat -d -s ActivityManager:E init:E | tail -25 || true
    unavailable 'Android container did not finish booting'
}
adb connect 127.0.0.1:5555
export ANDROID_SERIAL=127.0.0.1:5555
adb shell getprop ro.product.cpu.abi | grep -q arm64-v8a
adb shell cmd connectivity airplane-mode enable
if [[ "${LERNET_COLD_ONLY:-0}" == 1 ]]; then
    adb install --no-incremental packages/LerNET-1.5.1-android.apk
    bash release-1.5.1/native-cold.sh
    exit 0
fi
old="$RUNNER_TEMP/previous.apk"
curl -fsSL --retry 3 "https://github.com/LernardDranrel/LerNET/releases/download/v1.5.0/LerNET-1.5.0-android.apk?previous=46948ff3" -o "$old"
digest=$(jq -er '.previous_assets["LerNET-1.5.0-android.apk"].digest | sub("^sha256:"; "")' release-1.5.1/build.json)
printf '%s  %s\n' "$digest" "$old" | sha256sum --strict --check -
bash release-1.5.1/check-device.sh app.lernet "$old" packages/LerNET-1.5.1-android.apk ui
echo "The published-certificate APK ran on ARM64 after an in-place upgrade."
