# Replaying tab switches

Use a disposable emulator with Android 8 or newer. Choose one target with `ANDROID_SERIAL`. The opt-in test uses the installed launcher, Compose and Room. Its instrumentation application creates a unique database and replaces the radio with a synthetic transport. No fixture is compiled into the app APK.

Run from the `native` directory. Keep the JDK, SDK, signing identity, device profile, display and font scale fixed within comparison pairs. Keep the trace harness and summary script identical in both runs. A build with a different Android package ID installs separately. The [CI install test](install/check.sh) uses two consecutive codes of the regular ID in a temporary checkout.

For a historical comparison with `07435a5`, make a disposable checkout of that baseline. Its bundled trace has different fields and timing boundaries. From the current `native` directory, set `baseline` to the root of the disposable checkout and adapt only the Kotlin namespace for its test.

```sh
sed 's/solar[.]master/solar.preview/g' app/src/androidTest/java/solar/master/TabTraceTest.kt \
  > "${baseline:?}/native/app/src/androidTest/java/solar/preview/TabTraceTest.kt"
```

Run the commands below from each tree’s `native` directory. For the historical tree replace `solar.master` with `solar.preview` and `com.stevexyz.solarmaster.debug.test` with `com.stevexyz.solarmaster.preview.test`. Summarize both logs with this revision's `qa/tab_summary.py`.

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
    -e class solar.master.TabTraceTest \
    com.stevexyz.solarmaster.debug.test/solar.master.SolarTestRunner | tee "$name.txt"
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

## First visit to a populated plot

Android 10 and newer support the separate `-e coldCharts true` trial. Pass it with `-e tabTrace true` in a new instrumentation process. The trial visits Energía and then Celdas with a fresh in-memory app state and a seeded Room database. Each `PLOT` line reports milliseconds from the scheduled tap to the first measured, populated chart node, then to Android's frame commit callback for the fully visible plot. The separate `SUBMITTED` timestamp measures the first frame commit with populated layout, even when clipped. Its `query` value comes from Store and covers only the range query, excluding any additional summaries. The second `PLOT` interval includes scrolling by the accessibility action when the plot is below the fold. Android's callback indicates submission to the swap chain. Neither measure proves physical display time. This is a first visit within a running activity, separate from cold launcher startup.

For paired trials, run `bash native/qa/install/compare.sh ba47e5d9c5acc05107784bfd2ee6110b71659c0b` from the repository root on an isolated GitHub-hosted Android 15 AVD with the baseline commit available. It uses one copy of the current instrumentation trace on both trees. Both scratch builds use the same test certificate and test version code 10 to allow installation in either order without a downgrade. The separate upgrade test keeps each real version code. No owner key or APK is needed.

Each of four pairs per profile alternates build order, with the starting build reversed on the narrow profile. Each trial runs separate instrumentation processes for first visits and for input and frame timings. The short timing pass records four warm-up switches and, per data mode, twelve single taps and five bursts of eight taps. `COMBINED` pools the four timing logs per build and profile. Report frame duration, layout and draw separately from dispatch and selected-draw. The extra unmeasured frame drains pending frame callbacks at the end of each trial.

## Activation controls and display timing

Each pair includes another new process. In trials 1 and 4, `-e activation immediate` schedules the next touch as soon as the selected tab starts drawing. In trials 2 and 3, `-e activation ordinary` schedules the next touch at least 750 ms after the previous touch. The additional control `-e activation direct` starts with Celdas. All controls repeat the sequence immediately after draining the first four frames. The input scheduler only affects the test process. Compare the first four switches separately from repeated visits. With four immediate full runs and two additional immediate controls, each profile has six matched starts per build.

The paired harness uses `-e presentation true` on Android 15. Its Choreographer callback records the preferred vsync ID at the selected draw or qualifying chart layout. [present.sh](install/present.sh) captures the Android SurfaceFlinger FrameTimeline source in the disposable emulator. [present.py](install/present.py) joins the app process and vsync ID to a unique buffer, the matching display token and the end of the display frame. Both the scheduled input and the trace use BOOTTIME. A burst uses the last scheduled tap. `PRESENTED` is scheduled input to emulator display presentation, distinct from a Window frame's total duration. The chart's `layout` frame can be clipped and `visible` includes any accessibility scroll.

Report matching coverage. A dropped, missing or ambiguous token, invalid present fence, unsupported clock or unavailable data source cannot establish presentation. Neither the display marker nor the Android frame counters establish physical phone behavior. Do not pool the dedicated trace with untraced runs. Run `python3 -B native/qa/install/test_present.py` to verify the parser against synthetic packets.
