#!/usr/bin/env bash
# Run in the disposable redroid guest's network namespace. ADB then remains reachable
# over loopback during loss of the physical Ethernet interface.
set -euxo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "$(uname -m)" = aarch64
container=lernet-android
pid=$(docker inspect -f '{{.State.Pid}}' "$container")
test "$pid" -gt 1
sudo test -e "/proc/$pid/ns/net"
hostns=$(readlink /proc/self/ns/net)
guestns=$(sudo readlink "/proc/$pid/ns/net")
test "$guestns" != "$hostns"
sudo nsenter --target "$pid" --net ip -br link
sudo nsenter --target "$pid" --net ip -4 -o route show table all
device=$(sudo nsenter --target "$pid" --net ip -j link show | python3 -c 'import json,re,sys; links=[x["ifname"] for x in json.load(sys.stdin) if re.fullmatch("eth[0-9]+",x["ifname"])]; assert len(links)==1,links; print(links[0])')
[[ "$device" =~ ^eth[0-9]+$ ]]
archive="$RUNNER_TEMP/fixture-xray-arm.zip"
curl -fsSL --retry 3 'https://github.com/XTLS/Xray-core/releases/download/v25.8.3/Xray-linux-arm64-v8a.zip' -o "$archive"
echo "7bcc35d375398c0df4b53ee004fb5b42402fcc0d331db5f2e6ac86cfc12b6a33  $archive" | sha256sum --strict -c -
if [[ ! -c /dev/net/tun ]]; then sudo modprobe tun; fi
docker exec -u 0 "$container" /system/bin/sh -c 'if [ ! -c /dev/tun ]; then mknod /dev/tun c 10 200 && chmod 0666 /dev/tun && restorecon /dev/tun; fi; ls -l /dev/tun'
ns=(sudo nsenter --target "$pid" --net)
inside=("${ns[@]}" env "ANDROID_ADB_SERVER_PORT=5081" "ANDROID_SERIAL=127.0.0.1:5555")
restore() {
    "${ns[@]}" ip link set dev "$device" up || true
    "${inside[@]}" adb -P 5081 kill-server >/dev/null 2>&1 || true
}
trap restore EXIT
"${inside[@]}" adb -P 5081 start-server
"${inside[@]}" adb -P 5081 connect 127.0.0.1:5555
"${inside[@]}" adb -P 5081 shell getprop ro.product.cpu.abi | grep -q arm64-v8a
mkdir -p "$RUNNER_TEMP/adb-vpn-lab"
# Pass an explicit server port to the standard platform tool even with older distro adb.
printf '#!/bin/sh\nexec /usr/bin/adb -P 5081 "$@"\n' > "$RUNNER_TEMP/adb-vpn-lab/adb"
chmod 755 "$RUNNER_TEMP/adb-vpn-lab/adb"
"${inside[@]}" "PATH=$RUNNER_TEMP/adb-vpn-lab:$PATH" "RUNNER_TEMP=$RUNNER_TEMP" "GITHUB_ACTIONS=true" \
    "LERNET_TEST_NAMESPACE=$guestns" "LERNET_TEST_ETHERNET=$device" "LERNET_TEST_XRAY=$archive" \
    python3 release-1.5.1/guest-release.py
