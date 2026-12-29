# Solar Master · Android preview

This is the primary Android development project. It builds a separate Kotlin preview for observing a MUST LP16-24300 over Bluetooth LE. Open this directory in Android Studio and select JDK 21 for Gradle. The existing .NET solution, MAUI application, Android ID, signing path and release scripts remain independent.

**Installation** uses `com.stevexyz.solarmaster.preview`, version `4.0.0-preview.2` (2), Android 8.0 or later. The APK is a debug build. It requires no production keystore, pairing credentials, accounts, Internet permission or storage permission. Keep the working Solar 3 installation. An APK produced by another developer may have a different debug certificate. Back up the preview before changing installations.

**Migration** is optional. Read [STORAGE.md](STORAGE.md) before importing. Use a copy exported from Solar 3, preserve the original and check the imported equipment, time and totals. Disconnect before making or importing a complete backup. The two installations do not synchronize.

**Safety** is enforced at the transport boundary. Only two fixed read queries can be sent. The Android characteristic subscription uses the standard CCCD. There is no raw command, battery control or inverter interface. Use a disposable emulator for tests. See [BLE.md](BLE.md) for service discovery, wire layout, checksums, retry budgets, timeouts and hardware checks.

## Build and verify

Use JDK 21, SDK platform 36 and build tools 36.0.0. The wrapper pins Gradle 8.13 and verifies its checksum. The sources target JVM 17. Run from this directory.

```sh
./gradlew clean :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest
bash qa/host/render.sh
```

For unaccelerated emulator runs, append `-Pandroid.testInstrumentationRunnerArguments.softwareAvd=true` to the connected test command to allow extra time for Espresso to reach idle. This changes test timeouts only.

The app is in `app/build/outputs/apk/debug/app-debug.apk`. The instrumentation APK is for tests only. The integrated tests use a runner with a separate preferences file, database and synthetic transport. The [optional host suite](qa/host/README.md) injects a test application only inside a temporary build and records PNGs and semantics trees using Android 15 framework code and Robolectric native graphics. The packaged preview contains neither the replay transport nor seeded telemetry. The [tab switching test](qa/tab-switching.md) records launcher timings on a disposable emulator. The [parity matrix](PARITY.md) identifies the tests and remaining device work.

From the repository root on Linux, `scripts/check-android.sh` runs the device-free checks, including the host suite. Run the connected tests separately on a disposable emulator. Before any production transition, complete the [hardware and upgrade checklist](../docs/hardware-validation.md). A successful build on `master` does not distribute an update.

## Ownership and lifecycle

- `MainActivity` and Compose collect lifecycle-aware flows, save tab, route and scroll state, and stop discovery or monitoring on backgrounding. A configuration change retains the application-scoped session. A connected-device service is an explicit per-connection opt-in. Its notification follows that same session.
- `SolarModel` owns settings, session callbacks, input/output and sample windows. `BleSession` serializes setup, polling, retries and teardown. Cancelling an attempt invalidates later callbacks. A lost channel clears live readings before storage cleanup.
- Room transactions keep the reading, its archive, session energy and signed intervals consistent. A device selection scopes both cached reads and exports. UTC timestamps are converted to local time at the display boundary.
- The startup marker is cleared after the first dashboard frame and history query. On the next launch after an interrupted start, recovery can copy a sanitized report, request a backup or continue with auto-reconnect disabled.
- The device file picker can put the activity in the background. Save a private report for uninterrupted diagnostics. External report export freezes the current profile before opening the picker. If Android ends the process during export, repeat the action.
