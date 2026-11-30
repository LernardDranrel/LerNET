#!/usr/bin/env bash
set -euo pipefail
test "$(uname -m)" = aarch64
unavailable() {
    echo "Native ARM Android environment unavailable: $1." | tee -a "$GITHUB_STEP_SUMMARY"
    echo "ready=false" >> "$GITHUB_OUTPUT"
    exit 0
}
sudo apt-get -qq update || unavailable 'runner package index'
sudo apt-get -qq install -y adb || unavailable 'runner Android tools'
if ! modinfo binder_linux >/dev/null 2>&1; then sudo apt-get -qq install -y "linux-modules-extra-$(uname -r)" || unavailable 'Binder kernel module'; fi
sudo modprobe binder_linux devices=binder,hwbinder,vndbinder || unavailable 'Binder kernel driver'
docker run -d --name lernet-android --privileged -p 127.0.0.1:5555:5555 \
    redroid/redroid:14.0.0_64only-latest androidboot.use_memfd=1 androidboot.redroid_gpu_mode=guest \
    androidboot.redroid_width=1080 androidboot.redroid_height=2340 androidboot.redroid_dpi=340 || unavailable 'Android container'
trap 'docker logs --tail 30 lernet-android 2>&1; docker stop -t 5 lernet-android >/dev/null' EXIT
up=false
for attempt in $(seq 1 66); do
    adb connect 127.0.0.1:5555 >/dev/null 2>&1 || true
    if [[ "$(timeout 4 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then up=true; break; fi
    sleep 4
done
"$up" || unavailable 'Android container did not finish booting'
adb shell getprop ro.product.cpu.abi | grep -q arm64-v8a
echo "ready=true" >> "$GITHUB_OUTPUT"
old="$RUNNER_TEMP/previous.apk"
curl -fsSL --retry 3 "https://github.com/LernardDranrel/LerNET/releases/download/v1.1.11/LerNET-1.1.11-android.apk" -o "$old"
echo "62800c6c955e8a6cf0b4fa31d749bda62ae5cf4baa50da837e1ccb117a655fb5  $old" | sha256sum --check -
bash release-1.1.12/check-device.sh app.lernet "$old" packages/LerNET-1.1.12-android.apk ui
echo "passed=true" >> "$GITHUB_OUTPUT"
