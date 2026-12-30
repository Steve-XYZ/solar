# Solar Master host screenshot QA

Run `bash render.sh /absolute/path/to/solar/native` from this folder on a Linux x86-64 host with Java 17 or 21, Android SDK 36 and build tools 36.0.0. Use an explicit SDK location via `ANDROID_HOME`. The app's Gradle wrapper is the default. Set `GRADLE=gradle` for a local Gradle 8.13 installation. Gradle needs access to its normal repositories or a populated cache.

The script makes a fresh directory under `TMPDIR`, copies the native production source, resources, build files and the synthetic legacy SQL fixture, and adds the Robolectric dependencies and fixtures there. It does not modify the repository or install an APK. The first run downloads a pinned Android 15 framework JAR (about 191 MiB) from Maven Central and verifies its SHA-512. To reuse a downloaded copy, set `ROBOLECTRIC_ANDROID_JAR` to its path. Native graphics support and other test dependencies are managed by Gradle.

The printed `screens` path contains the following evidence.

- PNG captures from the real Android view hierarchy via `drawToBitmap()` under Robolectric SDK 35 native graphics. The calculator is captured from the dialog window alone, so the underlying screen is transparent. System chrome and OEM rendering are outside the capture.
- Compose semantics trees in matching text files. They may include content below the visible fold.
- A JUnit XML report, build log and SHA-256 manifest of the exact copied `app/src/main` files. From the source native project, run `sha256sum --check /path/to/screens/source.sha256` to compare against the working tree.

The tests launch the real MainActivity. The test-only Application substitutes an in-memory synthetic radio and a separate Room database. No Bluetooth hardware or production user data participates. Discovery, permission denial, Bluetooth disabled, unsupported BLE and missing GATT characteristics are simulated states. The fake radio supplies read-only system and cell replies with the app's normal checksum. A delayed reply produces a stale state while the simulated channel remains connected. The history fixture synthesizes a day of readings at ten-second intervals, deliberately leaves a reception gap, aggregates through the production rollup code and stores the last 20 raw samples. This is a visualization fixture, not a history import test. Timestamps and time-dependent values vary by run.

The default viewport is 390 × 844 dp at 2× density. Narrow dark screens use 320 × 640 dp at 2× density and 150% text. Screenshots and test assertions support visual review. They cannot establish physical BLE behavior, TalkBack quality, system permission prompts, OEM performance or installation compatibility.
The recovery test seeds an interrupted startup marker in a test-only Application, captures the recovery route, then opens the normal panel with automatic reconnect disabled.

The midnight scenario creates a disposable SQLite database from the Android test fixture, opens it through the production import path, checks the same local instant on the dashboard and recent readings, recreates MainActivity, exercises Android Back, and verifies the stored UTC milliseconds. The host suite controls its test timezone for that scenario. It does not test the Android file picker.

The separate multi-device scenario imports the complete synthetic .NET SQLite backup. It simulates Bluetooth permission denial, navigates back, changes the offline history filter, verifies the selected device on the dashboard and recent page, and checks that no Bluetooth identity or reconnect setting was acquired from the backup.

## Tab switching regression tests

Three scenarios exercise the bottom bar through MainActivity. The first two queue 50 touches in ten bursts without waiting for Compose to become idle between taps. Each burst checks the last destination and its selected state. Another 23 individual tab choices synchronize between taps. The touch injector advances synthetic event timestamps by 12 ms between down and up and another 12 ms to the next tap. This checks input handling and navigation state. Use Android frame traces on a device for latency measurements.

- `repeatedTabsDuringSetupLivePollingAndResume` holds the fake radio in connection setup during the first burst. It then checks continued system and cell updates, background disconnect, one automatic reconnect on resume and retained Room readings after manual disconnect.
- `narrowOfflineBurstsPreserveChartsCalculatorAndBack` uses the 320 dp layout with 150% text. It checks the calculator and seven-day chart selection, traverses the local history Back stack, recreates the activity and verifies the offline rows without opening a radio connection.
- `visitedTabsExposeOnlyActiveControlsAndRestoreScroll` revisits a selected cell chart and expanded energy comparison after a theme change. It checks that scrolled content remains visible and that controls from hidden pages stay out of the merged semantics tree.
