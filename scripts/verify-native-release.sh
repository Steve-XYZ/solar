#!/usr/bin/env bash
# Verify an owner-signed APK against the unsigned input from the same build.
# This tool handles public material only.
set -euo pipefail
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
: "${SOLAR_NATIVE_CERT_SHA256:?Supply the independently recorded public certificate fingerprint}"
[[ $# == 2 ]] || { echo "Usage: $0 unsigned.apk signed.apk" >&2; exit 2; }
tools="$ANDROID_HOME/build-tools/36.0.0"
pin=${SOLAR_NATIVE_CERT_SHA256//:/}
pin=${pin,,}
[[ $pin =~ ^[0-9a-f]{64}$ ]] || { echo 'Invalid SHA-256 pin' >&2; exit 1; }
certs=$("$tools/apksigner" verify --verbose --print-certs "$2")
grep -qx 'Number of signers: 1' <<< "$certs"
grep -Fqx "Signer #1 certificate SHA-256 digest: $pin" <<< "$certs" || {
    echo 'Unexpected native signing certificate.' >&2
    exit 1
}
if grep -qi 'certificate DN: .*Android Debug' <<< "$certs"; then
    echo 'Android test certificates cannot sign native releases.' >&2
    exit 1
fi
"$tools/zipalign" -c -P 16 4 "$2"
manifest=$("$tools/aapt" dump badging "$2")
grep -Eq "^package: name='com[.]stevexyz[.]solarmaster' versionCode='[1-9][0-9]*' versionName='[0-9]+[.][0-9]+[.][0-9]+'" <<< "$manifest"
grep -Fq "launchable-activity: name='solar.master.MainActivity'" <<< "$manifest"
if grep -q '^application-debuggable' <<< "$manifest"; then exit 1; fi
if "$tools/apksigner" verify "$1" 2>/dev/null; then
    echo 'Expected the original unsigned build as the first input.' >&2
    exit 1
fi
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
head -n 1 <<< "$manifest"
echo "Certificate SHA-256 $pin"
sha256sum "$2"
wc -c "$2"
