# Shipped inventory and native parity

Reference snapshot [Solar Master 3.1.1 (8)](https://github.com/Steve-XYZ/solar/tree/67adf7d3292506755e6e6e5c7217d430c0916763) on the repository default branch `master`. The reference includes PRs #8, #9 and the subsequent fixes. Inventory sources include the MAUI dashboard, embedded HTML and JavaScript, history and diagnostic pages, startup recovery, Android monitor service, core monitoring policies, PaceEX decoders and SQLite transfer code. The shipped application UI is Spanish. No additional application translation resources were found. Android controls system dialogs and date/time settings.

## Screen and behavior map

| Shipped behavior | Native implementation | Automated evidence or limitation |
|---|---|---|
| Startup, empty state, battery illustration, offline access, back, 4 tabs, dark theme | MainActivity, Solar, Theme, Home. Saveable tab content and scroll positions. Large type can switch tabs to two rows. | RenderTest, NavigationTest. OEM font rendering and TalkBack need a device. |
| Interrupted startup, backup, sanitized report, open without automatic reconnect | StartupGuard, Recovery. Marker contains a boolean only. Report names the version and Android release. | RenderTest recovery scenario. Clipboard and recovery picker require manual verification. |
| Discovery, permission rationale, retry, Android settings, saved-device recognition, signal and unsupported hardware | Solar connection page, AndroidBleTransport and BleSession. Explicit scan after explanation, PC- name filter, device ID and RSSI. | BleSessionTest, RenderTest and NavigationTest. Permission states use a synthetic transport. System permission dialogs on Android 12+ remain a phone check. |
| Connecting, retry and cooldown, diagnostic-only profiles, disconnect and reconnect | BleSession, SessionPolicy, MonitorService. Readiness follows setup and history initialization. Manual disconnect suppresses automatic resume. | Fake GATT tests cover partial setup, cancellation, corrupted responses, timeouts, callback ordering and repeated polls after JSON export. Background behavior needs real Android validation. |
| Resumen, first read, charging, discharging, idle, stale, cached, warnings | Segmented gauge, usable energy, power sparkline and link, expandable estimate, confidence and assumptions, health, cycles, temperatures, quick cells, voltage, current, remaining Ah and recorded daily totals. | DashboardTest and RenderTest. Cached values have their timestamp and no live autonomy. |
| Energía | Power, SOC, voltage, remaining Ah, maximum temperature, delta and cells 1–8. Periods 1 h, 6 h, 24 h, 7 d, 30 d, 90 d and all. Power extrema, SOC overlay, coverage, gaps, zoom, pan, scrub, buttons and reset. | ChartTest, RenderTest. Rendered data is synthetic. |
| Energy detail | Hourly and daily discharge, 12-week distribution, periods, equivalent cycles, lifetime energy, signed sessions, coverage and trend detail. Energy totals use recorded intervals only. | HistoryTest, ChartTest, StoreTest and RenderTest. See storage limitations for old or incomplete exports. |
| Calculator | Editable initial charge, persisted reserve, capacity, power, 100/500/1500 W presets, AC and efficiency. Scenario stays fixed through new readings. | CalculatorTest, RenderTest and NavigationTest. |
| Celdas | Minimum, spread, maximum, individual voltages and deviations over ±20 mV, extrema labels, T1–T4, MOSFET, ambient and system extrema. Tap to inspect one cell. Repeated deviations and missing sensor positions remain distinct. | ChartTest, PaceTest, DashboardTest and RenderTest. |
| Sistema | Device profile, settings, battery and privacy information, local data, diagnostics, update guidance. Unknown switches, protections and alarm status stay unverified. | RenderTest. No production signing, distribution or in-place update. |
| Local data, recent readings and transfers | Last 100 rows, CSV, full CSV and JSON, SQLite backup and non-destructive import with Android file picker. Solar Master 4 merges validated data and rejects ambiguous overlaps in one transaction. | StoreTest and RenderTest. [Schema, retention, limitations and upgrade guide](STORAGE.md). |
| Diagnostics | Read refresh, session metrics, initial RSSI, MTU, percentiles, rates, connection and error counters, read ages, cache, view, history-query and write times, SQLite size, profile, events, optional hex, copy, private JSON and external export. | BleSessionTest, NavigationTest, RenderTest. The private file is replaced on each save. |
| BLE, permissions, lifecycle | [Wire and lifecycle inventory](BLE.md) covers fixed queries, passive decoders, CRC, assembly, GATT, retry, polling and foreground notification. | PaceTest and BleSessionTest. Android OEM Bluetooth, actual sensor accuracy and real equipment behavior remain unverified. |

## Settings and calculation contract

- New profiles default to automatic reconnection off, foreground monitoring off, raw capture off, light theme, 48 hours of raw retention and 10% reserve. The remembered ID/name, automatic reconnect, theme, retention and reserve are private to Solar Master 4. The foreground service and hex capture are runtime choices. Selecting import explicitly turns off automatic reconnection before the picker opens. Bluetooth permissions and existing preferences do not migrate across Android package IDs.
- System data must come from the current verified connection and be younger than six seconds. Cells and temperature sensors have their own ten-second freshness window. Charge state uses ±0.25 A. A cell count other than eight, spread above 30 mV, temperature above 45 °C and an absolute change above 250 W between the most recent three and previous seven readings within twenty seconds are informational warnings. They send no commands.
- Usable kWh = max(0, SOC − reserve) × capacity / 100. Capacity in kWh = full Ah × 0.0256, with a nominal 300 Ah fallback. Forecast power averages at most 30 recent readings and resets on a change of direction, device, session or gap over ten seconds. Suppress stale, ambiguous and sub-10 W estimates.
- For discharge only, blend 80% current power magnitude with 20% average discharge for this local hour when available. Include historical hours from the preceding 91 days with over ten minutes of coverage and positive discharge. Charging uses the remaining energy to 100%. Hours = 1000 × relevant kWh / W. The interval divides hours by 1 ± relative standard deviation, bounded to 10–80% with a lower bound of 35% until ten readings. Above 25% variability the confidence is low.
- Calculator hours = 10 × kWh × max(0, SOC − reserve) × efficiency / W. DC efficiency is 1. AC uses 50–100%, default 92%. Capacity must be 0.1–100 kWh, load at least 1 W. A comma or dot is valid. Default capacity is 7.68 kWh and power is 500 W. Equivalent discharge cycles use 7.68 kWh. Recurring low voltage requires at least five deviations below −15 mV and more than one quarter of the selected series.
- [History integration](STORAGE.md) covers sign crossings, UTC storage, missing samples and retention. The app does not bridge missing telemetry or substitute zeros for unavailable values.

## Phone acceptance remaining

Use a fresh native install. Confirm certificate and package identity first. On a Samsung Galaxy S22, check Nearby Devices refusal and regrant, Bluetooth off/on, screen rotation, large font, TalkBack focus and announced units. With owner authorization and a compatible BMS, compare actual readings with the known-good app one at a time. Verify link loss, repeated system and cell polls, export during setup, background notification permission and screen-off behavior. Compare startup and PSS on identical builds, data and power conditions. No equipment changes are needed.

## Independent visual review

Reviewers scored the displayed interfaces, simulated flows, semantics and layout from a 27-screen first round, then 35 screens with the remedies and an additional recovery capture. These scores are design judgments. They do not score the Android permission dialog, TalkBack, radio, foreground-service reliability or a physical phone. Additional host tests reproduce a UTC midnight import across activity recreation.

| Observed scenario | First | Revised |
|---|---:|---:|
| Onboarding and discovery | 9.0 | 9.0 |
| Permission explanations and denial | 8.7 | 8.7 |
| Connection and recovery | 8.1 | 8.8 |
| Resumen with simulated live readings | 9.3 | 9.3 |
| Saved and stale readings | 9.1 | 9.1 |
| Charging and estimates | 8.8 | 8.8 |
| Energía and chart interaction | 8.7 | 8.9 |
| Calculator | 8.8 | 8.8 |
| Celdas and trends | 9.0 | 9.0 |
| Sistema | 8.8 | 8.8 |
| History and recent readings | 8.9 | 8.9 |
| Diagnostics | 8.6 | 8.9 |
| Storage and import | 8.8 | 8.8 |
| Accessibility semantics and narrow layout | 8.3 | 8.8 |
| Navigation | 8.9 | 8.9 |
| Spanish copy | 8.6 | 8.9 |
| Battery status | — | 9.0 |
| Update guidance | — | 8.6 |
| Profile and privacy | — | 9.0 |
| Cell deviation | — | 8.8 |
| Discharge heatmap | — | 8.6 |
| Interrupted startup | — | 8.8 |
| Offline history selector and device separation | — | 8.9 |

The unsupported-adapter action now returns to the dashboard. A connection without an approved read profile leads to diagnostics. Narrow layouts use two rows of navigation when needed. Cell descriptions include rank, voltage and deviation. The chart selector names the active metric, period targets have more room and a narrow 24-hour chart identifies distinct calendar dates.

## Multiple devices and legacy export boundaries

The full migration witness is a synthetic SQLite backup made by the original .NET 3.1.1 repository. See [the migration tests](app/src/androidTest/java/solar/master/StoreTest.kt) for archive-only history, recent samples, both flow directions, incomplete coverage, closing a live session, separate settings, a second import and rejection of partial or incompatible backups. The CSV and JSON controls contain five recent readings for LAB-A only. They cannot prove archival coverage or account for LAB-B. In Solar Master 4, **Sistema → Datos locales → Historial por equipo** selects archived data without remembering a Bluetooth target. The selected history ID and Bluetooth connection ID have separate preference keys.
