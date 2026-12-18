# Solar Master 3.1 visual review

See the [follow-up Android review and comparison gallery](docs/qa/solar-review/README.md) for the latest paired screenshots, scores, test output and remaining device checks. The original gallery below is preserved. The replay now writes to `artifacts/replay` by default.

The first gallery and both theme comparisons come from the packaged front end running in Chromium with deterministic, synthetic readings. In that gallery, the scanner uses simulated discovery results. No battery or production database participates in replay.

| Charging | Discharging |
|---|---|
| ![Charging toward full](docs/qa/solar31/charging.png) | ![Discharge and estimated runtime](docs/qa/solar31/resumen-dark.png) |

| Connection in dark mode | Connection in light mode |
|---|---|
| ![Dark Bluetooth discovery](docs/qa/solar31/conexion-dark.png) | ![Light Bluetooth discovery](docs/qa/solar31/conexion.png) |

## Walkthrough and findings

1. **Connect.** The phone screenshot showed the device name and overflow menu in near-white on white. A large animated radar separated the result from its action. The new screen keeps the name, signal strength and **Conectar** together in both themes. The illustration stays compact. Permission, unsupported hardware and disabled Bluetooth have distinct actions.
2. **Check the battery.** [Resumen](docs/qa/solar31/resumen.png) gives priority to state of charge, direction, usable energy above reserve, power, time estimate, reported health, cycle count and peak temperature. The original screen hid health and cycles in Sistema. Tap the estimate for assumptions. Tapping the device name opens connection details. Disconnection requires its own action.
3. **Review exceptions.** [Warnings](docs/qa/solar31/warning.png) appear above the gauge. [Saved readings](docs/qa/solar31/cached.png) lose their live color and time estimate after disconnection. The [first launch](docs/qa/solar31/offline.png) offers one search action. Unknown BMS alarms remain explicit in the battery details.
4. **Explore.** Tap power for energy history or the cell strip for all eight readings. Tap a cell to inspect [its history](docs/qa/solar31/cell-history.png). Each tab remembers its selected metric. The [calculator](docs/qa/solar31/calculator.png) opens from the top of Energía and reveals inverter efficiency for AC loads.
5. **Maintain.** Sistema puts reconnection, foreground monitoring and theme above expandable groups for hardware, local data, diagnostics and updates. The diagnostic pages use theme-aware secondary text. The technical controls remain separate from routine monitoring.

| Energy | Cells | System |
|---|---|---|
| ![Power history](docs/qa/solar31/energia.png) | ![Voltage deviations](docs/qa/solar31/celdas.png) | ![Monitoring options](docs/qa/solar31/sistema.png) |
| ![Dark power history](docs/qa/solar31/energia-dark.png) | ![Dark voltage deviations](docs/qa/solar31/celdas-dark.png) | ![Dark monitoring options](docs/qa/solar31/sistema-dark.png) |


## Design criteria

[VictronConnect](https://www.victronenergy.com/panel-systems-remote-monitoring/victronconnect) informed the separation of live readings and diagnostics. [Tesla Energy Data](https://www.tesla.com/support/energy/powerwall/mobile-app/energy-data) helped distinguish power flows and time scales. [Apple Fitness](https://www.apple.com/watch/close-your-rings/) informed the progress display. Following [Emil Kowalski’s guidance on animation](https://emilkowal.ski/ui/you-dont-need-animations), the dashboard limits motion to level changes and press feedback so routine numeric updates stay steady.

The arc covers 0–100% SOC. Arrows and Spanish state labels accompany blue and green. Current retains its sign. Cell bars use a shared, bounded scale for deviations from the mean. Exact readings and extrema remain visible. Chart controls support inspection without precise gestures. The dashboard uses tabular numerals and respects `prefers-reduced-motion`.

## Reproduce the screenshots

Run `python3 tests/replay.py` with Playwright and Chromium. The test uses the packaged MAUI resources, a fixed clock and synthetic data. It runs independently of Android services and SQLite. The 390 × 844 screenshots show the initial viewport of each scrollable page. Diagnostic numbers in these images are synthetic.

The replay checks the [disconnected state with no readings](docs/qa/solar31/offline.png), tab navigation, scrolling, calculator load changes, zoom, pan and power inspection. Scenarios cover idle, charging, variable discharge, missing sensors, high temperatures, large cell spread, partial data and connection loss. It checks for horizontal overflow at 320 × 640 with 20 px and 32 px root fonts and expanded settings.

## Readability and regression checks

The replay measures scanner text against the computed solid background. A ratio below 4.5 to 1 fails the test.

| Theme | Device name | Signal label | Connect action |
|---|---:|---:|---:|
| Light | 15.3 | 6.1 | 6.2 |
| Dark | 15.0 | 7.8 | 9.4 |

The first capture showed the search button reaching behind bottom navigation at a short viewport height. A compact illustration and tighter vertical spacing now keep the button above navigation at 384 × 613 and 320 × 568. The startup logo and the dashboard share the sunrise mark. The view applies the selected theme before loading its first readings and hides the gauge pointer until a valid charge level arrives.

The scanner replay exercises multiple devices, a device name containing markup, permission denial, disabled Bluetooth, unsupported hardware, retries, closing the connection screen and opening connection details without disconnecting. The replay also checks that a direction change suppresses the previous forecast and old cell readings cannot raise a new spread warning.

## Installed Android build

These captures show version 3.1.0 (7), Release x86_64, on Android 9 at 480 × 856. This emulator lacks BLE. The Android screenshots contain no simulated telemetry. The APK for ARM64 uses the same HTML, CSS and JavaScript.

| Launch | Overview | Bluetooth unavailable | System |
|---|---|---|---|
| ![Splash](docs/qa/solar31/android-splash.png) | ![Start in dark mode](docs/qa/solar31/android-inicio.png) | ![Connection unavailable](docs/qa/solar31/android-conexion.png) | ![Preferences](docs/qa/solar31/android-sistema.png) |

An update during startup triggered [recovery](docs/qa/solar31/android-recovery.png). Opening without automatic reconnection restored the dashboard. The search action opened the Bluetooth unavailable state. Android Back returned to the dashboard. The scanner and the search button fit the viewport. The emulator retained the previous theme across the upgrade. Switching to the [light theme](docs/qa/solar31/android-light.png) changed the dashboard immediately. The Android crash log was empty after these interactions.

System UI temporarily stopped responding while the host was compiling and emulating the CPU in software. The final launch reached the recovery activity in 30.524 seconds. This timing does not establish phone performance. Physical discovery, TalkBack, notification and battery behavior remain device checks.

## Android acceptance

See the [3.0 emulator report](docs/delivery.md) and [3.0.1 startup and connection checks](docs/updates.md). Keep 2.0 screenshots separate from 3.x evidence.

Repeat on a current Android WebView. Check safe areas, rotation, numeric keyboard, 100%, 130% and 200% text scaling, contrast, TalkBack, file picker return and permission prompts. Verify device selection, notification controls, GATT capture, screen lock, unexpected disconnects and cached data refresh.
