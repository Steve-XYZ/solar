#!/usr/bin/env bash
# Reproduce the Android CI checks on Linux without a device or release key.
set -euo pipefail
cd "$(dirname "$0")/../native"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
./gradlew clean :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug

# Check the packaged manifest so variant overrides cannot silently change the install target.
apk=app/build/outputs/apk/debug/app-debug.apk
manifest=$("$ANDROID_HOME/build-tools/36.0.0/aapt" dump badging "$apk")
grep -q "^package: name='com[.]stevexyz[.]solarmaster[.]preview' " <<< "$manifest"
grep -q "^launchable-activity: name='solar[.]preview[.]MainActivity'" <<< "$manifest"
echo 'Verified the separate preview package and launcher.'
git diff --exit-code -- app/schemas
if [[ -n "$(git ls-files --others --exclude-standard -- app/schemas)" ]]; then
    echo 'Commit new Room schemas and the corresponding migration tests.' >&2
    exit 1
fi
bash qa/host/render.sh
