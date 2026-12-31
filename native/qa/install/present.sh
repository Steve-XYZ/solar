#!/usr/bin/env bash
# Run only on the disposable hosted Android 15 AVD. One trace per instrumented process.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
stem=${2:?local trace stem}
key=solar-$(printf '%s' "$stem" | sha256sum | cut -c1-20)
remote=/data/misc/perfetto-traces/$key.pftrace
case ${1:?start or stop} in
  start)
    adb shell perfetto --txt -c - --detach="$key" -o "$remote" <<'CFG'
buffers { size_kb: 8192 fill_policy: RING_BUFFER }
data_sources { config { name: "android.surfaceflinger.frametimeline" } }
duration_ms: 120000
write_into_file: true
CFG
    ;;
  stop)
    adb shell perfetto --attach="$key" --stop
    adb pull "$remote" "$stem.pftrace"
    adb shell rm "$remote"
    python3 "$(dirname "$0")/present.py" "$stem.pftrace" "${3:?frames log}"
    ;;
  *) exit 2 ;;
esac
