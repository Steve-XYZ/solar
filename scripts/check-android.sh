#!/usr/bin/env bash
# Reproduce the Android CI checks on Linux without a device or release key.
set -euo pipefail
cd "$(dirname "$0")/../native"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
./gradlew clean :app:assembleRelease :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug

# Check the packaged manifest so variant overrides cannot silently change the install target.
tools="$ANDROID_HOME/build-tools/36.0.0"
for variant in debug release; do
    if [[ "$variant" == release ]]; then
        apk=app/build/outputs/apk/release/app-release-unsigned.apk
        identity=com.stevexyz.solarmaster
    else
        apk=app/build/outputs/apk/debug/app-debug.apk
        identity=com.stevexyz.solarmaster.debug
    fi
    manifest=$("$tools/aapt" dump badging "$apk")
    grep -Fq "package: name='$identity' " <<< "$manifest"
    grep -Fq "launchable-activity: name='solar.master.MainActivity'" <<< "$manifest"
    if [[ "$variant" == release ]]; then
        if grep -q '^application-debuggable' <<< "$manifest" || "$tools/apksigner" verify "$apk" 2>/dev/null; then
            echo 'CI expects a non-debuggable, unsigned release.' >&2
            exit 1
        fi
        "$tools/zipalign" -c -P 16 4 "$apk"
    fi
    head -n 1 <<< "$manifest"
done
git diff --exit-code -- app/schemas
if [[ -n "$(git ls-files --others --exclude-standard -- app/schemas)" ]]; then
    echo 'Commit new Room schemas and the corresponding migration tests.' >&2
    exit 1
fi
bash qa/host/render.sh
