# Replaying tab switches

Use a disposable emulator with Android 8 or newer. Choose one target with `ANDROID_SERIAL`. The opt-in test uses the installed launcher, Compose and Room. Its instrumentation application creates a unique database and replaces the radio with a synthetic transport. No fixture is compiled into the preview APK.

Run the same test on both trees. For the previous preview at `07435a5`, copy this revision's `app/src/androidTest/java/solar/preview/TabTraceTest.kt` over the old harness first. Keep the JDK, SDK, signing identity, device profile, display and font scale fixed within each pair. Use multiple fresh emulators to repeat the comparison. Run the following from each `native` directory in Bash, with the old build first for install-over.

```sh
set -euo pipefail
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for profile in normal narrow; do
  if [[ "$profile" == narrow ]]; then
    adb shell wm size 640x1280
    adb shell wm density 320
    adb shell settings put system font_scale 1.5
  fi
  name="$(git rev-parse --short HEAD)-$profile"
  adb logcat -c
  adb shell am instrument -w -e tabTrace true -e extended true -e reference true \
    -e class solar.preview.TabTraceTest \
    com.stevexyz.solarmaster.preview.test/solar.preview.SolarTestRunner | tee "$name.txt"
  adb logcat -d -s SolarTabs:I ActivityManager:E > "$name.log"
  grep -q 'OK (1 test)' "$name.txt"
done
adb shell wm size reset
adb shell wm density reset
adb shell settings put system font_scale 1
```

The database starts with a saved reading and 1,440 one-minute, 96 quarter-hour and 2,184 hourly buckets. The test waits for the saved dashboard and locates all four targets before measuring. It records the initial Energía, Celdas and Sistema visits and return to Resumen as `warm`. Each measured mode has 36 individual switches and 15 bursts of eight taps 90 ms apart with `extended` enabled. The simulated live mode requires advancing telemetry. The optional `native` reference replaces the content of the same Activity window with a simple Android View that repaints a full background and destination label at each touch. It estimates device, scheduling and rendering overhead with much less application work. It cannot isolate GPU time by subtraction.

Run `python3 qa/tab_summary.py run1.log run2.log run3.log` on one build and display profile at a time. Check that instrumentation succeeded and review ActivityManager output before interpreting the results.

- Each `SWITCH` records phase, target, time from final scheduled input to start of draw with the expected selection, worst input queue delay in the sequence, and time from final scheduled input to return from dispatching DOWN and UP. Dispatch completion is an input acknowledgment, not visible feedback. Selection validation runs inside the draw listener after timestamping. Intermediate taps can coalesce. No metric measures physical display presentation.
- `FRAME` reports Android Window FrameMetrics intended vsync, total duration, layout/measure, draw, sync, command issue, buffer swap, GPU duration (API 31+) in whole milliseconds and dropped metric callbacks. Values can overlap. `PHASE` records uptime boundaries for assigning callbacks, including late arrivals. The summary excludes setup, reports medians and nearest-rank p95/p99, and counts frames above 16 and 700 ms. For small samples p99 can equal the maximum.
- Keep optional `-e sample true` stack sampling separate from timings. It omits the native poll loop and prints app and Compose frames. For slow setup, foreground/reconnect, Back, scroll restoration, calculator, narrow text and hidden controls, also run the [host tests](host/README.md).
