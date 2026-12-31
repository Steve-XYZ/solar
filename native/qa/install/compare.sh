#!/usr/bin/env bash
# Run only in a new, disposable hosted AVD. Do not publish these test packages.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
pkg=com.stevexyz.solarmaster
if adb shell pm path "$pkg" | grep -q 'package:'; then exit 1; fi
work=$(mktemp -d "$RUNNER_TEMP/trials.XXXXXXXX")
base=${1:?Pass the baseline commit}
git rev-parse HEAD "$base"
trace=app/src/androidTest/java/solar/master/TabTraceTest.kt
for build in base candidate; do
    revision=HEAD
    if [[ $build == base ]]; then revision=$base; fi
    mkdir "$work/$build"
    git archive "$revision" native | tar -x -C "$work/$build"
    project=$work/$build/native
    cp "native/$trace" "$project/$trace"
    # Match only the test version code to alternate without downgrades.
    cat >> "$project/app/build.gradle.kts" <<'KOTLIN'

android {
    testBuildType = "release"
    buildTypes.getByName("release").signingConfig = signingConfigs.getByName("debug")
    defaultConfig.versionCode = 10
}
KOTLIN
    (cd "$project" && ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest)
done
adb logcat -G 8M
for profile in standard narrow; do
    if [[ $profile == narrow ]]; then
        adb shell wm size 640x1280
        adb shell wm density 320
        adb shell settings put system font_scale 1.5
    fi
    for trial in 1 2 3 4; do
        order=(base candidate)
        if [[ $profile == standard && $((trial % 2)) == 0 || $profile == narrow && $((trial % 2)) == 1 ]]; then
            order=(candidate base)
        fi
        for build in "${order[@]}"; do
            echo "TRIAL $profile $trial $build"
            apk="$work/$build/native/app/build/outputs/apk"
            adb install -r "$apk/release/app-release.apk"
            adb install -r -t "$apk/androidTest/release/app-release-androidTest.apk"
            control=immediate
            if [[ $trial == 2 || $trial == 3 ]]; then control=ordinary; fi
            for pass in charts switches "$control"; do
                echo "PASS $pass"
                stem="$work/$profile-$build-$trial-$pass"
                options=()
                case "$pass" in
                    charts) options=(-e coldCharts true) ;;
                    switches) ;;
                    *) options=(-e activation "$pass") ;;
                esac
                adb logcat -c
                trace_ok=false
                if bash native/qa/install/present.sh start "$stem"; then
                    trace_ok=true
                else
                    echo 'UNAVAILABLE SurfaceFlinger capture'
                fi
                adb shell am instrument -w -e tabTrace true -e presentation true "${options[@]}" \
                    -e class solar.master.TabTraceTest "$pkg.test/solar.master.SolarTestRunner" | tee "$work/result"
                adb logcat -d -v threadtime -s SolarTabs:I ActivityManager:E > "$work/frames"
                if $trace_ok; then
                    bash native/qa/install/present.sh stop "$stem" "$work/frames" || echo 'UNAVAILABLE SurfaceFlinger join'
                fi
                grep -E 'PLOT |SUBMITTED |START |STOP |SWITCH (warm|first|repeat) |ANR in' "$work/frames" || true
                grep -q 'OK (1 test)' "$work/result"
                adb logcat -d -b events -s am_anr:I am_crash:I > "$work/events"
                if grep -E 'am_(anr|crash).*com[.]stevexyz[.]solarmaster' "$work/events"; then exit 1; fi
                if [[ $pass == charts ]]; then
                    [[ $(grep -c 'SUBMITTED ' "$work/frames") == 2 ]]
                    [[ $(grep -c 'PLOT ' "$work/frames") == 2 ]]
                    python3 native/qa/tab_summary.py "$work/frames"
                elif [[ $pass == switches ]]; then
                    [[ $(grep -c 'SWITCH ' "$work/frames") == 38 ]]
                    dest="$work/$profile-$build-$trial.log"
                    cp "$work/frames" "$dest"
                    python3 native/qa/tab_summary.py "$dest"
                else
                    [[ $(grep -c 'SWITCH ' "$work/frames") == 8 ]]
                    grep -E 'SolarTabs: (FRAME|PHASE |PHASES )' "$work/frames"
                fi
            done
        done
    done
    for build in base candidate; do
        echo "COMBINED $profile $build"
        python3 native/qa/tab_summary.py "$work/$profile-$build-"*.log
    done
done
