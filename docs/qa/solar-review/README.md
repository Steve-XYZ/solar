# Solar Master Android review

[Draft #9](https://github.com/Steve-XYZ/solar/pull/9) compares the candidate with [the head of #8](https://github.com/Steve-XYZ/solar/commit/ef48581c95cd5519100f7e72b18df0cff81da4c8). All sample readings are synthetic. The Android captures use an isolated emulator. No real battery, user database or production update participated.

[Midnight check](#history-across-local-midnight) · [Android screens](#android-launcher-and-native-pages) · [Dashboard scenarios](#dashboard-replay) · [Categories](#dashboard-categories) · [Test output](checks.txt) · [Device checklist](#still-to-check-on-a-phone)

Each score is out of 10. The threshold is 8.5 for **each** observed screen, flow and category. A dash means evidence was missing. Device acceptance remains open. Independent AI reviewers received the scenarios and evidence under neutral labels without an assigned version order. Device clocks and differences in available evidence can still give clues.

| Before | After |
|---|---|
| ![Recent readings in Bogotá before](before/android-history.png) | ![Recent readings in Bogotá after](after/android-history.png) |
| ![Diagnostics without BLE before](before/android-diagnostics.png) | ![Diagnostics without BLE after](after/android-diagnostics.png) |

## What changed during review

- **Connection setup.** On the baseline, the transport could report success before the local session started. A concurrent export could cancel setup and leave the dashboard connected without polling. In [the baseline probes](regressions.txt), a delayed session insert exposed premature success and a separate run timed out waiting for polling. The view model now schedules the read loop for verified channels before publishing success, handles interrupted session starts and keeps exports independent. A diagnostics-only link still cannot poll. A scheduled poll does not establish that fresh readings have arrived.
- **Local time.** For the same stored UTC instant, `2026-12-17T00:19:11Z`, the Bogotá dashboard showed `16 dic. 19:19` while recent readings showed `17/12 00:19:11`. History now displays `16/12 19:19:11`. Event labels also use local time. UTC persistence and export formats are unchanged.
- **Dashboard review.** The first candidate scored 8.1 for returning while connected, 7.8 for offline Energía, 8.3 for navigation and 8.2 for freshness. A dedicated return action, a dated offline notice and explicit limits on recorded intervals address those findings. A second independent reviewer scored the paired replay below.
- **Android review.** Back from the dashboard could finish the activity and leave the next launch searching for readings until a Home and resume cycle. A new window now resumes the suspended view model. A repeated launch in the same process recovered the saved readings. The initial diagnostics candidate scored 8.3 for guiding an unsupported phone to connect. The revised page explains the hardware prerequisite. History and capacity now use Spanish decimal commas.
- **Plot rendering.** [The first Android candidate](initial-android-chart.png) had a populated canvas and tooltip but the WebView 66 compositor did not display the plot. Selecting a software layer for that WebView generation restored [the 24-hour plot](after/android-chart.png). The narrow segment represents 216 samples covering only 0.2% of the window. Other WebView versions retain their usual acceleration.
- **Calculator.** With AC off, the saved 78% charge, 10% reserve and 7.68 kWh capacity imply 5.2224 kWh available. Selecting 1.5 kW instead of 500 W changed the Android estimate from 10.4 to 3.5 hours, as expected for a constant load.
- **Relaunch and zoom.** The initial rendering fallback worked on cold launch. After activity recreation the [plot disappeared again](round-zoom.png). Binding the fallback to each new WebView handler covers the recreated view as well.
- **Empty database.** The reviewer rated [unsupported discovery](round-empty-scan.png) 8.0 and [recent readings](round-empty-recent.png) 8.2 because of suggestions that required saved history or a Bluetooth radio. The scanner now checks for a saved reading before suggesting history. The empty history page names the hardware requirement and hides the period hint and export action.

## Android launcher and native pages

| Scenario | Before | After | Baseline capture | Candidate capture |
|---|---:|---:|---|---|
| First launch without readings | 9.2 | 9.2 | [before](before/android-home.png) | [after](after/android-home.png) |
| Unsupported Bluetooth and Android Back | 9.2 | 9.3 | [before](before/android-scanner.png) | [after](after/android-scanner.png) |
| Resumen with stored readings | 8.6 | 9.1 | [before](before/android-cached.png) | [after](after/android-cached.png) |
| Celdas with stored readings | — | 8.8 | — | [after](after/android-celdas.png) |
| Sistema settings | 8.7 | 9.0 | [before](before/android-sistema.png) | [after](after/android-sistema.png) |
| Recent readings | 6.2 | 9.2 | [before](before/android-history.png) | [after](after/android-history.png) |
| Dashboard and history clock agreement | 3.0 | 9.6 | [before](before/android-history.png) | [after](after/android-history.png) |
| Diagnostics status and empty events | 7.2 | 9.0 | [before](before/android-diagnostics.png) | [after](after/android-diagnostics.png) |
| Battery information | 7.5 | 9.0 | [before](before/android-info.png) | [after](after/android-info.png) |
| Android Back then launcher relaunch | 2.0 | 9.0 | [before](before/android-resume.png) | [after](after/android-resume.png) |
| Energía with stored data | — | 8.9 | — | [after](after/android-energia2.png) |
| Sparse 24-hour power chart | — | 8.5 | — | [after](after/android-chart.png) |
| Calculator · 500 W | — | 9.1 | — | [after](after/android-calculator.png) |
| Change preset to 1.5 kW | — | 9.1 | — | [after](after/android-scenario.png) |
| Chart after Android Back and relaunch | — | 9.0 | — | [after](after/android-warm-chart.png) |
| Select previous reading and zoom | — | 8.9 | — | [after](after/android-zoom.png) |
| Zoomed chart legibility | — | 8.8 | — | [after](after/android-zoom.png) |
| Unsupported discovery without saved readings | — | 9.1 | — | [after](after/android-empty-scan.png) |
| Recent readings without data | — | 9.0 | — | [after](after/android-empty-recent.png) |
| Diagnostics without data | — | 9.0 | — | [after](after/android-empty-diagnostics.png) |

### Native categories

| Criterion | Before | After |
|---|---:|---:|
| Hierarchy | 9.0 | 9.0 |
| Navigation and task clarity | 7.4 | 8.9 |
| Spanish copy | 7.8 | 9.1 |
| Freshness and estimates | 6.3 | 9.2 |
| Sparse chart legibility | — | 8.5 |
| Visible accessibility | 8.6 | 8.7 |

The installed empty-database journey scored 9.1 overall. The reviewer assigned 9.1 for hierarchy, 9.1 for task clarity, 9.2 for Spanish, 9.4 for data honesty and 8.8 for visible accessibility after retesting. The diagnostics page with stored readings earned 9.0 for task clarity and 9.2 for Spanish. For the offline calculator, hierarchy and task clarity both scored 9.0, Spanish 9.2, estimate honesty 9.5 and visible accessibility 8.7.

### Connection logic with a simulated transport

These scores cover only the named deterministic test cases. The emulator has no Bluetooth radio. OS permission prompts, physical discovery, data reception, reconnect timing and actual battery behavior remain unverified.

| Case | Before | After |
|---|---:|---:|
| Cancel during session insertion | 9.0 | 9.0 |
| No device found | 9.0 | 9.0 |
| Unsupported Bluetooth | 9.0 | 9.0 |
| Disabled Bluetooth | 9.0 | 9.0 |
| Link lost during setup | 2.0 | 9.0 |
| History failure during monitoring | 9.0 | 9.0 |
| Retry after permission denial | 9.0 | 9.0 |
| Concurrent CSV export during setup | 2.0 | 9.0 |
| JSON diagnostics export during setup with continued readings | 2.0 | 9.2 |
| Resume with automatic reconnect | 9.0 | 9.0 |
| Diagnostic-only profile and refresh feedback | 7.5 | 9.0 |

The original view model passed 7 of these 11 cases. Its diagnostic-only profile correctly avoided polling in the test. The last assertion failed because manual refresh lacked diagnostic-only feedback. Two other failures involved the timing of connection success. The JSON test timed out awaiting the first poll. The revised view model passed all eleven cases.

The JSON test invokes the command bound to the diagnostics export button while the test repository holds the session insert. It uses the production JSON writer with a temporary test directory, reads the file back and verifies the synthetic device and profile. On the baseline, export succeeded but the first poll timed out. The revised code consumed six consecutive simulated replies, alternating system and cell data. Cell replies reused the system timestamp while advancing the cell timestamp, as in the Android service. The test checked both view model values after each pair and cancellation after disconnect. It does not cover Android file permissions or real BLE packet arrival.

## History across local midnight

The independent reviewer scored local display 9.7 and UTC persistence across the process restart 9.8 out of 10.

The isolated database held three synthetic records from the app repository. The last UTC instant was `2026-12-16T04:59:57.377Z`, just before midnight in Bogotá on December 15. Resumen shows local time to the minute. Sistema → Lecturas recientes shows seconds.

| Visit | Resumen | Lecturas recientes |
|---|---|---|
| Initial launcher start | ![Dashboard before process restart](after/android-midnight-first.png) | ![Recent readings before process restart](after/android-history-first.png) |
| After stopping and reopening the app | ![Dashboard after process restart](after/android-midnight-restart.png) | ![Recent readings after process restart](after/android-history-restart.png) |

Each time the app was stopped, the emulator’s debug SQLite file and its write-ahead log were copied for a read-only query. The [launcher and storage trace](midnight.txt) records the two processes and both query results. The query compared all three pairs of timestamps with the original fixture, including the exact latest value `1797397197377` for both system and cells.

```sql
SELECT TimestampUnixMilliseconds, CellsTime
FROM snapshots
ORDER BY TimestampUnixMilliseconds;
```

## Dashboard replay

| Scenario | Before | After | Baseline capture | Candidate capture |
|---|---:|---:|---|---|
| Startup loading | 8.6 | 8.6 | [before](before/loading.png) | [after](after/loading.png) |
| Onboarding | 9.1 | 9.1 | [before](before/offline.png) | [after](after/offline.png) |
| Discovery in progress | 8.1 | 9.0 | [before](before/search.png) | [after](after/search.png) |
| Discovery result | 9.1 | 9.1 | [before](before/conexion.png) | [after](after/conexion.png) |
| Permission denied and recovery guidance | 8.9 | 8.9 | [before](before/PermissionDenied.png) | [after](after/PermissionDenied.png) |
| Bluetooth disabled | 8.9 | 8.9 | [before](before/BluetoothDisabled.png) | [after](after/BluetoothDisabled.png) |
| Unsupported Bluetooth | 9.0 | 9.1 | [before](before/Unsupported.png) | [after](after/Unsupported.png) |
| Scan limit and retry | 8.1 | 9.0 | [before](before/RetryLimitReached.png) | [after](after/RetryLimitReached.png) |
| Transient scan failure | 6.5 | 8.9 | [before](before/TransientFailure.png) | [after](after/TransientFailure.png) |
| Connection failure and retry | 7.8 | 8.8 | [before](before/error.png) | [after](after/error.png) |
| Connecting and cancel | 8.9 | 8.9 | [before](before/IsConnecting.png) | [after](after/IsConnecting.png) |
| Connected and return | 7.6 | 9.3 | [before](before/IsConnected.png) | [after](after/IsConnected.png) |
| Disconnect affordance | 8.6 | 9.0 | [before](before/IsConnected.png) | [after](after/IsConnected.png) |
| Diagnostics-only connection | 5.0 | 8.6 | [before](before/diagnostic-only.png) | [after](after/diagnostic-only.png) |
| Reconnect presentation | 8.2 | 8.7 | [before](before/reconnect.png) | [after](after/reconnect.png) |
| Resumen · live discharge | 9.1 | 9.3 | [before](before/resumen.png) | [after](after/resumen.png) |
| Resumen · charging | 9.1 | 9.3 | [before](before/charging.png) | [after](after/charging.png) |
| Resumen · connected with stale data | 8.3 | 9.0 | [before](before/saved-connected.png) | [after](after/saved-connected.png) |
| Resumen · offline cache | 8.4 | 9.0 | [before](before/cached.png) | [after](after/cached.png) |
| Warning | 8.8 | 8.9 | [before](before/warning.png) | [after](after/warning.png) |
| Expanded discharge forecast | 7.4 | 9.0 | [before](before/assumptions.png) | [after](after/assumptions.png) |
| Expanded charging forecast | 8.8 | 8.9 | [before](before/charge-assumptions.png) | [after](after/charge-assumptions.png) |
| Energía · chart and history | 8.1 | 9.0 | [before](before/energia.png) | [after](after/energia.png) |
| Charge overlay | 7.5 | 8.7 | [before](before/overlay.png) | [after](after/overlay.png) |
| Energía · offline | 7.3 | 8.9 | [before](before/offline-energy.png) | [after](after/offline-energy.png) |
| Energía · empty interval | 8.3 | 8.6 | [before](before/no-history.png) | [after](after/no-history.png) |
| History query error and retry | — | 8.7 | — | [after](after/query-error.png) |
| Calculator | 8.0 | 9.1 | [before](before/calculator.png) | [after](after/calculator.png) |
| Celdas · live | 8.7 | 9.0 | [before](before/celdas.png) | [after](after/celdas.png) |
| Celdas · stale | 7.9 | 8.8 | [before](before/stale.png) | [after](after/stale.png) |
| Celdas · without readings | 8.5 | 8.6 | [before](before/large-20-2.png) | [after](after/large-20-2.png) |
| Cell trend | 8.4 | 9.0 | [before](before/cell-history.png) | [after](after/cell-history.png) |
| Sistema | 8.7 | 9.0 | [before](before/sistema.png) | [after](after/sistema.png) |
| Charge and discharge sessions | 9.0 | 9.0 | [before](before/sessions.png) | [after](after/sessions.png) |
| Expanded diagnostics | 8.5 | 8.5 | [before](before/metrics.png) | [after](after/metrics.png) |
| Local storage and history controls | 8.9 | 8.9 | [before](before/storage.png) | [after](after/storage.png) |
| Energía · 320 × 640 with 20 px root | 8.6 | 8.9 | [before](before/large-20-1.png) | [after](after/large-20-1.png) |
| Energía · 320 × 640 with 32 px root | 8.7 | 8.5 | [before](before/large-32-1.png) | [after](after/large-32-1.png) |

## Dashboard categories

| Criterion | Before | After |
|---|---:|---:|
| Hierarchy | 8.8 | 9.1 |
| Navigation and task clarity | 8.1 | 9.0 |
| Spanish copy | 8.0 | 9.0 |
| Chart legibility | 7.9 | 8.8 |
| Data freshness and estimates | 7.7 | 8.9 |
| Narrow screens and large text | 8.7 | 8.5 |
| Visible accessibility | 8.5 | 8.7 |
| Responsiveness in replay | 9.2 | 8.8 |

The offline notice pushes totals lower at the largest size. Replay verifies the last action remains reachable on every tab. The overlay cursor can crowd the 0% label and the empty chart message is small. The expanded technical view can omit the unit next to an unavailable cell frequency. The review did not independently validate daily totals against hardware.

## Paired dashboard gallery


| Before | After |
|---|---|
| ![Return to dashboard before](before/IsConnected.png) | ![Return to dashboard after](after/IsConnected.png) |
| ![Stored energy totals before](before/offline-energy.png) | ![Stored energy totals after](after/offline-energy.png) |
| ![Power and charge level before](before/overlay.png) | ![Power and charge level after](after/overlay.png) |
| ![Calculator before](before/calculator.png) | ![Calculator after](after/calculator.png) |

## Additional views

| Scenario | Before | After |
|---|---|
| bottom-1 | [before](before/bottom-1.png) | [after](after/bottom-1.png) |
| bottom-3 | [before](before/bottom-3.png) | [after](after/bottom-3.png) |
| celdas-dark | [before](before/celdas-dark.png) | [after](after/celdas-dark.png) |
| conexion-dark | [before](before/conexion-dark.png) | [after](after/conexion-dark.png) |
| energia-dark | [before](before/energia-dark.png) | [after](after/energia-dark.png) |
| large-20-0 | [before](before/large-20-0.png) | [after](after/large-20-0.png) |
| large-20-3 | [before](before/large-20-3.png) | [after](after/large-20-3.png) |
| large-32-0 | [before](before/large-32-0.png) | [after](after/large-32-0.png) |
| large-32-2 | [before](before/large-32-2.png) | [after](after/large-32-2.png) |
| large-32-3 | [before](before/large-32-3.png) | [after](after/large-32-3.png) |
| resumen-dark | [before](before/resumen-dark.png) | [after](after/resumen-dark.png) |
| sistema-dark | [before](before/sistema-dark.png) | [after](after/sistema-dark.png) |

## How to reproduce

Use the repository’s .NET 10 SDK, MAUI Android workload, JDK 21, Android SDK 36, Python, Playwright and `/usr/bin/chromium`. Run the candidate harness against each set of assets. `SOLAR_SOURCE` is for comparing the older version and skips candidate-only assertions. Leave it unset for full verification.

```sh
dotnet test tests/SolarBmsMonitor.Tests -c Release
python3 tests/test_update.py
git worktree add --detach ../solar-base ef48581c95cd5519100f7e72b18df0cff81da4c8
SOLAR_SOURCE=../solar-base SOLAR_GALLERY=artifacts/before python3 tests/replay.py
SOLAR_GALLERY=artifacts/after python3 tests/replay.py
dotnet build src/SolarBmsMonitor.App -r android-x64 -p:EmbedAssembliesIntoApk=true \
  -p:AndroidSdkDirectory="$ANDROID_HOME" -p:JavaSdkDirectory="$JAVA_HOME" -p:AndroidPackageFormats=apk
dotnet format --verify-no-changes --no-restore
```

The [replay](../../../tests/replay.py) loads the bundled resources in Chromium at 390 × 844 with a fixed clock and Bogotá time. It replaces the Android bridge with recorded actions. Separate checks use a 320 × 640 viewport and 20 or 32 px root text. Those sizes approximate larger text. Scanner foreground/background contrast exceeded 4.5 to 1 for the checked labels in both themes.

In one paired run with 446 intervals and 40 iterations, the 95th percentile for an unchanged live render was 1 ms for both. Cycling all four tabs with a forced layout took 20 ms before and 17 ms after at the 95th percentile. Reruns with the emulator running recorded 25 and 31 ms for the four tabs. Other runs varied with host load. These are synchronous browser measurements and cannot establish a phone speedup.

The Android sessions used a software-emulated x86_64 API 28 device at 480 × 856, WebView 66.0.3359.158 and a local debug build. The app opened via its resolved MAIN/LAUNCHER activity. Screenshots were collected as each flow was revised. The final Android build for empty storage and midnight testing used application commit [2c03910](https://github.com/Steve-XYZ/solar/commit/2c0391053e6f491bbeb0df16cb6393fe3429fdc6). Subsequent changes were confined to tests and documentation. Tests used Android input, Back and real page actions in the debuggable WebView. The same isolated SQLite snapshot was read through the app on both versions. It contained 216 synthetic samples one second apart, created through the repository under device ID LAB. No fixture or test transport ships in the app. Software emulation caused slow launch, an Android System UI stall and transient callback timeouts during baseline testing. A launcher wait could time out before the app finished loading. Captures were taken after checking the active page.

[Connection tests](../../../tests/SolarBmsMonitor.Tests/ConnectionLifecycleTests.cs) run the app view model with controlled callbacks and a delayed repository. [Clock tests](../../../tests/SolarBmsMonitor.Tests/LocalClockTests.cs) cover UTC, UTC−05:00 across midnight and UTC+05:30. The update checks exercise the scripts only. No production signing key, release or installation on a user device was used.

## Still to check on a phone

- On a test handset with a current WebView, check cold launch, smooth gestures, rotation, system bars, numeric keyboard, actual font and display scaling, TalkBack focus and announcement order. Check the chart and calculator with touch and assistive navigation.
- With permission and suitable test hardware, verify real Android permission denial, Settings return, Bluetooth toggling, discovery, first valid measurements, reconnect after loss, screen lock, foreground notification and cancellation. Validate the displayed values and hardware-specific estimates independently.
- Check populated GATT services and diagnostic events, real CSV/JSON destinations, file picker cancellation, and backup and restore on disposable test data. Verify upgrade compatibility separately in a controlled release test. The package, version, update code, storage schema, query restrictions and safety limits have not changed.
