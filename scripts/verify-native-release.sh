#!/usr/bin/env bash
# Public inputs only. Compatible with the system Bash on macOS.
set -euo pipefail
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
[[ $# == 2 ]] || {
    echo "Usage: $0 --check-unsigned unsigned.apk | --check-previous previous.apk | unsigned.apk signed.apk" >&2
    exit 2
}
tools="$ANDROID_HOME/build-tools/36.0.0"
# Public certificate verified on the original owner-signed 4.0.0 (9) APK.
readonly owner_sha256=466c548613fa302eed736192a7a3d3106eeed93cee312562b84f79827c274a3f

check_apk() {
    local manifest
    "$tools/zipalign" -c -P 16 4 "$1"
    manifest=$("$tools/aapt" dump badging "$1")
    if [[ $manifest != "package: name='com.stevexyz.solarmaster' versionCode='$2' versionName='$3'"* ]]; then
        echo "Expected com.stevexyz.solarmaster $3 ($2)." >&2
        exit 1
    fi
    grep -Fq "launchable-activity: name='solar.master.MainActivity'" <<< "$manifest"
    if grep -q '^application-debuggable' <<< "$manifest"; then
        echo 'Refusing a debuggable APK.' >&2
        exit 1
    fi
}

check_owner() {
    local pin certs
    pin=${SOLAR_NATIVE_CERT_SHA256-$owner_sha256}
    pin=${pin//:/}
    pin=$(printf '%s' "$pin" | LC_ALL=C tr 'A-F' 'a-f')
    [[ $pin == "$owner_sha256" ]] || { echo 'Certificate pin differs from Solar Master 4.0.0.' >&2; exit 1; }
    certs=$("$tools/apksigner" verify --verbose --print-certs "$1")
    grep -qx 'Number of signers: 1' <<< "$certs"
    grep -Fqx "Signer #1 certificate SHA-256 digest: $pin" <<< "$certs" || {
        echo 'Unexpected native signing certificate.' >&2
        exit 1
    }
    if grep -qi 'certificate DN: .*Android Debug' <<< "$certs"; then
        echo 'Android test certificates cannot sign native releases.' >&2
        exit 1
    fi
    echo "Certificate SHA-256 $pin"
}

# Advance both versions together with the next reviewed Gradle release.
if [[ $1 == --check-previous ]]; then
    check_apk "$2" 9 4.0.0
    check_owner "$2"
    echo 'Verified previous Solar Master 4.0.0 (9).'
    exit 0
fi
unsigned=$1
if [[ $1 == --check-unsigned ]]; then unsigned=$2; fi
check_apk "$unsigned" 10 4.0.1
# Accept only the expected missing-signature diagnostic from Build Tools 36.
if report=$("$tools/apksigner" verify "$unsigned" 2>&1) ||
    ! grep -Fqx 'ERROR: Missing META-INF/MANIFEST.MF' <<< "$report"; then
    echo 'Expected the original unsigned Gradle build.' >&2
    exit 1
fi
if [[ $1 == --check-unsigned ]]; then
    echo 'Verified unsigned release metadata and alignment for Solar Master 4.0.1 (10).'
    exit 0
fi

check_owner "$2"
check_apk "$2" 10 4.0.1
# The app requires API 26. Sign with v2+ so the zip entries remain unchanged.
python3 - "$1" "$2" <<'PY'
import sys
import zipfile
with zipfile.ZipFile(sys.argv[1]) as source, zipfile.ZipFile(sys.argv[2]) as signed:
    names = source.namelist()
    if names != signed.namelist() or len(set(names)) != len(names):
        sys.exit("APK entry list mismatch")
    for name in names:
        if source.read(name) != signed.read(name):
            sys.exit("APK content mismatch")
PY
echo 'com.stevexyz.solarmaster 4.0.1 (10)'
if command -v sha256sum >/dev/null; then sha256sum "$2"; else shasum -a 256 "$2"; fi
wc -c "$2"
