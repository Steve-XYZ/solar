# Replaying tab switches

Use a disposable emulator with Android 8 or newer. Choose one target with `ANDROID_SERIAL`. The opt-in test uses the installed launcher, Compose and Room. Its instrumentation application creates a unique database and replaces the radio with a synthetic transport. No fixture is compiled into the preview APK.

For a paired comparison, run the steps on each source tree in order on the same emulator. For the baseline at `19a8a94`, copy just `app/src/androidTest/java/solar/preview/TabTraceTest.kt` from this revision into the equivalent path first. Use the same JDK, SDK, signing identity, device profile, display size, density and font scale for each pair.

From the `native` directory, in Bash:

```sh
set -euo pipefail
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for sample in true false; do
  name="$(git rev-parse --short HEAD)-$sample"
  adb logcat -c
  adb shell am instrument -w -e tabTrace true -e sample "$sample" \
    -e class solar.preview.TabTraceTest \
    com.stevexyz.solarmaster.preview.test/solar.preview.SolarTestRunner | tee "$name.txt"
  adb logcat -d -s SolarTabs:I ActivityManager:E > "$name.log"
  grep -q 'OK (1 test)' "$name.txt"
done
```

The database starts with a saved reading and 1,440 one-minute, 96 quarter-hour and 2,184 hourly buckets. The test warms the four pages, then exercises saved history and a simulated polling connection. Each mode has 12 individual switches and five bursts of eight taps 90 ms apart. It requires a selected frame at the end of each sequence and advancing live telemetry. For slow setup, background/resume, reconnect, Back, scroll, calculator, narrow text and hidden controls, also run the [host tests](host/README.md).

- Use the sampled pass for main-thread stack evidence only. Sampling omits the native poll loop and prints only app and Compose frames.
- In the unsampled pass, exclude `warm`. Each `SWITCH` reports phase, target index, milliseconds from the final scheduled input to the start of a draw with the requested tab selected, worst delivery delay within the sequence and elapsed time from the first scheduled input. This includes test lookup, queueing and rendering work before draw. It does not measure physical screen presentation. Intermediate tabs in bursts can coalesce.
- `FRAME` reports Android Window FrameMetrics total, layout and drawing milliseconds, then lost metric callbacks. Count slow and frozen frames separately from missing callbacks. Check ActivityManager for ANRs. Software graphics can dominate frame time. Repeat measurements on the target phone before drawing conclusions about physical responsiveness.
