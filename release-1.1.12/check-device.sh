#!/usr/bin/env bash
set -euo pipefail
package=$1
old=$2
new=$3
exercise=$4
component="$package/app.lernet.MainActivity"
adb shell input keyevent 82
adb shell wm dismiss-keyguard
adb shell settings put global device_provisioned 1
adb shell settings put secure user_setup_complete 1
adb shell wm size 1080x2340
adb shell wm density 340
launch() {
    adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$component"
    for attempt in $(seq 1 10); do
        adb shell uiautomator dump /sdcard/lernet-ui.xml >/dev/null 2>&1 || true
        if adb exec-out cat /sdcard/lernet-ui.xml | grep -F "package=\"$package\"" > /dev/null; then return 0; fi
        sleep 1
    done
    adb logcat -b crash -d | tail -48
    return 1
}
identity() {
    adb shell dumpsys package "$package" > "$RUNNER_TEMP/device-package-info"
    awk -F= '/^[[:space:]]*userId=|firstInstallTime=/{gsub(/\r/,"",$2); print $2}' "$RUNNER_TEMP/device-package-info"
}
adb install "$old"
if [[ "$exercise" == ui ]]; then
    launch
    python3 release-1.1.12/android-profile.py import "$package"
    adb shell am force-stop "$package"
    launch
    python3 release-1.1.12/android-profile.py check "$package"
fi
before=$(identity)
test "$(echo "$before" | wc -l)" -ge 2
adb shell am force-stop "$package"
adb install -r "$new"
after=$(identity)
test "$before" = "$after"
grep -Fq 'versionName=1.1.12' "$RUNNER_TEMP/device-package-info"
grep -Fq 'versionCode=131' "$RUNNER_TEMP/device-package-info"
echo "$package upgraded in place with its UID and first installation time preserved." | tee -a "$GITHUB_STEP_SUMMARY"
if [[ "$exercise" == ui ]]; then
    launch
    python3 release-1.1.12/android-profile.py check "$package"
    echo "$package opened both versions and retained the selected VLESS profile across the update." | tee -a "$GITHUB_STEP_SUMMARY"
fi
