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
    for attempt in $(seq 1 24); do
        adb shell uiautomator dump /sdcard/lernet-ui.xml >/dev/null 2>&1 || true
        if adb exec-out cat /sdcard/lernet-ui.xml | grep -F "package=\"$package\"" > /dev/null; then return 0; fi
        sleep 1
    done
    mkdir -p "$RUNNER_TEMP/installed-screens"
    adb exec-out screencap -p > "$RUNNER_TEMP/installed-screens/android-first-window.png" || true
    adb exec-out cat /sdcard/lernet-ui.xml > "$RUNNER_TEMP/installed-screens/android-first-window.xml" || true
    adb shell dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' || true
    adb logcat -b crash -d | tail -48
    return 1
}
identity() {
    adb shell dumpsys package "$package" > "$RUNNER_TEMP/device-package-info"
    local uid first
    uid=$(adb shell cmd package list packages -U --user 0 "$package" | tr -d '\r' | awk -v p="package:$package" '$1==p && $2~/^uid:/{sub(/^uid:/,"",$2); print $2; exit}')
    first=$(awk -F= '/firstInstallTime=/{gsub(/\r/,"",$2);print $2;exit}' "$RUNNER_TEMP/device-package-info")
    if [[ ! "$uid" =~ ^[0-9]+$ || -z "$first" ]]; then
        echo "Could not read installation identity of $package: uid=$uid firstInstallTime=$first" >&2
        return 1
    fi
    echo "$uid $first"
}
adb install --no-incremental "$old"
if [[ "$exercise" == ui ]]; then
    adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
    launch
    python3 release-1.5.1/android-profile.py import "$package"
    adb shell am force-stop "$package"
    launch
    python3 release-1.5.1/android-profile.py check "$package"
    mkdir -p "$RUNNER_TEMP/installed-screens"
    adb exec-out screencap -p > "$RUNNER_TEMP/installed-screens/android-before-upgrade.png"
fi
if [[ "$exercise" == install ]]; then python3 release-1.5.1/observe-translation.py 1.5.0; fi
before=$(identity)
echo "$package before upgrade: $before"
adb shell am force-stop "$package"
adb install --no-incremental -r "$new"
if [[ "$exercise" == install ]]; then python3 release-1.5.1/observe-translation.py 1.5.1; fi
after=$(identity)
echo "$package after upgrade: $after"
test "$before" = "$after"
grep -Fq 'versionName=1.5.1' "$RUNNER_TEMP/device-package-info"
grep -Fq 'versionCode=147' "$RUNNER_TEMP/device-package-info"
echo "$package upgraded in place with its UID and first installation time preserved." | tee -a "$GITHUB_STEP_SUMMARY"
if [[ "$exercise" == ui ]]; then
    launch
    python3 release-1.5.1/android-profile.py check "$package"
    mkdir -p "$RUNNER_TEMP/installed-screens"
    adb exec-out screencap -p > "$RUNNER_TEMP/installed-screens/android-after-upgrade.png"
    python3 release-1.5.1/android-profile.py site "$package"
    python3 release-1.5.1/android-profile.py mechanism "$package"
    python3 release-1.5.1/android-profile.py network "$package"
    adb exec-out screencap -p > "$RUNNER_TEMP/installed-screens/android-network.png"
    python3 release-1.5.1/android-profile.py board "$package"
    python3 release-1.5.1/android-profile.py trace "$package"
    adb shell am force-stop "$package"
    launch
    python3 release-1.5.1/android-profile.py check "$package"
    python3 release-1.5.1/android-profile.py boost "$package"
    echo "$package opened both versions and retained its selected fixture profile." | tee -a "$GITHUB_STEP_SUMMARY"
fi
