#!/usr/bin/env bash
# Disposable GitHub-hosted emulator only. No build output leaves the runner.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
pkg=com.stevexyz.solarmaster
if adb shell pm path "$pkg" | grep -q 'package:'; then exit 1; fi
work=$(mktemp -d "$RUNNER_TEMP/solar.XXXXXXXX")
# Exercise the shipped 4.0.0 source, including its import logic, before updating.
# Only the isolated runner uses Android's test certificate for these release variants.
base=ba47e5d9c5acc05107784bfd2ee6110b71659c0b
for build in previous next; do
    rev=HEAD
    if [[ $build == previous ]]; then rev=$base; fi
    mkdir "$work/$build"
    git archive "$rev" native | tar -x -C "$work/$build"
    cd "$work/$build/native"
    cp qa/install/UpgradeTest.kt app/src/androidTest/java/solar/master/
    cat >> app/build.gradle.kts <<'KOTLIN'

android {
    testBuildType = "release"
    buildTypes.getByName("release").signingConfig = signingConfigs.getByName("debug")
}
KOTLIN
    ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest
    cd "$GITHUB_WORKSPACE"
done
cd "$work/previous/native"
apk=app/build/outputs/apk/release/app-release.apk
testapk=app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb install "$apk"
adb install -t "$testapk"
adb logcat -G 8M
adb logcat -c
instrument() {
    local cls=$1
    shift
    adb shell am instrument -w -e disposableAvd true "$@" -e class "solar.master.$cls" "$pkg.test/solar.master.SolarTestRunner" | tee "$work/result"
    grep -Eq 'OK \([1-9][0-9]* tests?\)' "$work/result"
}
launch() {
    adb shell am start -W -S -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$pkg/solar.master.MainActivity"
    for pass in {1..5}; do
        adb exec-out uiautomator dump /dev/tty > "$work/tree" || true
        if grep -Eq "$1" "$work/tree"; then echo "Launcher verified $1"; return; fi
    done
    head -c 2600 "$work/tree"
    exit 1
}
details() {
    "$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs "$apk" | grep 'certificate SHA-256 digest'
    adb shell pm list packages -U "$pkg" | tr -d '\r' | grep -F "package:$pkg uid:"
    adb shell dumpsys package "$pkg" | tr -d '\r' | grep -E '^ +(versionCode|firstInstallTime|appId|userId)='
}
details | tee "$work/prior"
launch 'Conecta tu batería'
instrument UpgradeTest -e phase fresh
launch 'Lectura guardada.*LAB-A'
cd "$work/next/native"
adb install -r "$apk"
adb install -r -t "$testapk"
details | tee "$work/current"
grep -Eq ' uid:[0-9]+' "$work/prior"
grep -Eq ' firstInstallTime=[0-9]' "$work/prior"
code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' app/build.gradle.kts)
[[ $code =~ ^[0-9]+$ ]]
[[ $code -gt 9 ]]
grep -Fq " versionCode=9 " "$work/prior"
grep -Fq " versionCode=$code " "$work/current"
diff <(grep -v versionCode "$work/prior") <(grep -v versionCode "$work/current")
launch 'Lectura guardada.*LAB-A'
instrument UpgradeTest -e phase upgraded
launch 'Lectura guardada.*LAB-A'
instrument StoreTest
instrument NavigationTest
instrument HistoryRecoveryTest
adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
adb shell pm grant "$pkg" android.permission.BLUETOOTH_CONNECT
instrument MonitorLifecycleTest
for profile in normal narrow; do
    if [[ $profile == narrow ]]; then
        adb shell wm size 640x1280
        adb shell wm density 320
        adb shell settings put system font_scale 1.5
    fi
    echo "Testing $profile"
    instrument TabTraceTest -e tabTrace true -e extended true
    adb logcat -d -s SolarTabs:I ActivityManager:E > "$work/frames"
    grep -E 'START |STOP ' "$work/frames"
    [[ $(grep -c 'SWITCH ' "$work/frames") == 106 ]]
    python3 qa/tab_summary.py "$work/frames"
    adb logcat -d -b events -s am_anr:I am_crash:I > "$work/events"
    if grep -E 'am_(anr|crash).*com[.]stevexyz[.]solarmaster' "$work/events"; then exit 1; fi
    adb logcat -c
done
