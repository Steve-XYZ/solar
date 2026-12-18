# Solar Master 3.0 delivery report

> **The original 3.0.0 ARM64 APK is withdrawn.** It lacks JNI startup methods. [Install 3.0.1 over the previous version](updates.md) to preserve your data. This report records the original 3.0.0 delivery.

Base commit `a2581ca` on `master`. Android package `com.stevexyz.solarbmsmonitor`, version 3.0.0 (5), minimum Android 8.0, target API 36. Physical validation remains open. Do not rely on this app for electrical protection decisions.

## What changed

- Four Spanish screens in light and dark themes show cached readings, connection state, live power, individual cell bars, temperatures with missing readings, sessions and a calendar. Native scanner, GATT profile and diagnostic pages remain available.
- A monotonic scheduler replaced the five-second loop. System updates publish independently. The transport consolidates manual refreshes, limits retries, supports an optional connected-device service, verifies the BLE profile and requests only `0A00` and `0A02`.
- Local SQLite storage uses a bounded queue, transactional batches and multiple archive resolutions. It preserves older data, offers backup, confirmed restore and CSV/JSON export, and integrates consecutive power readings through zero crossings. Integration stops at session boundaries and excessive gaps.
- The app estimates runtime and charge completion using reserve, recent load and historical patterns. It offers DC and AC scenarios, coverage metrics, cell comparisons and explainable advisories. Energy figures describe the battery side only.

The [architecture guide](architecture.md) explains the local Canvas renderer, time axes, inspection, scaling, extrema and gaps. The [protocol matrix](protocol-discovery.md) records each field's source, conversion and verification status.

| Overview | Energy | Cells | System |
|---|---|---|---|
| ![Overview](qa/solar3/resumen.png) | ![Energy](qa/solar3/energia-dark.png) | ![Cells](qa/solar3/celdas.png) | ![System](qa/solar3/sistema-dark.png) |

Chromium replay uses synthetic data. See [both themes and the disconnected state](../design-qa.md).

## Measurements

The Release run of `ReplayTests` used `SOLAR_BENCH=1` on Linux x64, .NET SDK 10.0.405, MAUI Android 10 and JDK 21. The database contained 129,600 rows at one-minute intervals over 90 days, eight cells, two temperatures and variable power. Initial migration took 8,156 ms. The table gives median host read and materialization times over seven repetitions. Host load affects these results.

| Query | Result |
|---|---:|
| Previous 1,000-row limit on the same database | 16.48 ms for 1,000 rows covering only 16 h 39 min |
| 1 h / 6 h | 0.97 / 4.38 ms |
| 24 h / 7 days | 8.99 / 27.69 ms |
| 30 / 90 days | 8.99 / 21.10 ms |
| Lifetime | 8.43 ms representing all 129,600 rows |

The baseline recreates the limited query on the migrated repository. No phone APK comparison was performed. The first 30-day run with minute buckets took 227.41 ms. Switching to 15-minute buckets reduced the median to 14.46 ms on the immediate rerun. End-to-end Android tap-to-redraw time remains unmeasured.

The deterministic model assigns 120 ms to a system response and 180 ms to a cell response. The old loop would take 300 ms to publish the first reading and 5.3 seconds between updates, about 16,301 updates per day. The new scheduler executed 86,400 system reads and 28,800 cell reads in a virtual day. The first system reading could publish at 120 ms. These simulated times do not establish radio performance, physical latency or 24-hour stability.

## Verification

- The baseline passed 59 tests. The expanded suite passed 73, covering reference frames, CRCs, fragmentation, missing sensors, variable latency, canceled initialization, sessions, gaps, zero crossings, backup, restore, repeatable migration, retention and forecasting.
- Checks included restore, transitive dependency review, Debug x86_64 and Release ARM64 builds, static analysis and formatting. See the [README](../README.md) for current commands.
- The Release test APK used a local Android Debug certificate. No distribution key was available. Upgrading an owner-signed installation was untested. The build disabled AOT and trimming to preserve members accessed through SQLite and JSON reflection.
- The withdrawn 3.0.0 APK passed `apksigner` v2/v3 verification. Its SHA-256 was `dc6e5c9e4a6993b641975b7788e298737145d0fec06daeabf2e32e45c5d30624`. See the [3.0.1 verification](updates.md) for the replacement.
- Chromium replay exercised all four screens, navigation, scrolling, both themes, zoom, inspection, calculator and partial data. Independent review led to fixes in sensor mapping, reused readings, pending writes before backup and visual presentation.

## Installed Android 9 Debug build

The x86_64 API 28 emulator ran at 480 × 856 with WebView 66 and software CPU emulation. No BMS or simulated readings were present. Checks included restarting after process termination, restoring a saved theme, tapping all four tabs, [scrolling to settings](qa/solar3/android-ajustes-dark.png) and switching themes. The [startup capture](qa/solar3/android-inicio.png) shows the splash screen.

| Theme | Overview | Energy | Cells | System |
|---|---|---|---|---|
| Light | ![Overview](qa/solar3/android-resumen.png) | ![Energy](qa/solar3/android-energia.png) | ![Cells](qa/solar3/android-celdas.png) | ![System](qa/solar3/android-sistema.png) |
| Dark | ![Overview](qa/solar3/android-resumen-dark.png) | ![Energy](qa/solar3/android-energia-dark.png) | ![Cells](qa/solar3/android-celdas-dark.png) | ![System](qa/solar3/android-sistema-dark.png) |

After Home and resume, Android restored the dashboard in the same process. ActivityManager recorded a pause timeout under emulation. Repeat on a phone with active BLE.

Testing exposed a crash from a 256 MiB bitmap, incorrect initial zoom and a stalled startup state. After layout and loading fixes, `dumpsys` confirmed usable bounds from (0, 30) to (480, 796). Android reported 35.223 seconds to display the activity on the final cold start. The content appeared later. This software-emulated measurement cannot predict phone or ARM64 performance.

## Acceptance limits

The host lacked KVM. During Android 11 software emulation, System UI stopped responding, the package manager restarted and installation failed.

The targets for cached display under 500 ms, first physical reading under one second, UI update under 100 ms, complete range switching under 200 ms and 60 FPS remain unmeasured. The System screen reports operation timings, delivery to the view and frequencies. Delivery excludes final Android composition. Policy tests do not exercise real GATT callbacks, vendor permissions or Doze survival.

Without an authorized battery, the team could not verify current sign, MTU, cadence, 8S temperature positions or additional query compatibility. Serial number, versions, balancing and pack decoding remain passive. Alarm and protection states remain unknown. Full capacity comes from protocol documentation. Forecasts omit the final charging taper. Abrupt termination can lose the last in-memory batch. Legacy records do not generate retrospective energy totals. Complete the [hardware checklist](hardware-validation.md) before claiming physical validation.
