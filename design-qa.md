# Solar Master 3 visual QA

## Design criteria

[VictronConnect](https://www.victronenergy.com/panel-systems-remote-monitoring/victronconnect) informed the separation of live readings and diagnostics. [Tesla Energy Data](https://www.tesla.com/support/energy/powerwall/mobile-app/energy-data) helped distinguish power flows and time scales. [Apple Fitness](https://www.apple.com/watch/close-your-rings/) informed the progress display. Following [Emil Kowalski’s guidance on animation](https://emilkowal.ski/ui/you-dont-need-animations), the dashboard limits motion to level changes and press feedback so routine numeric updates stay steady.

The arc covers 0–100% SOC. Direction and sign accompany blue and green. Cell bars use a shared, bounded scale for deviations from the mean. Exact readings and extrema remain visible. Chart controls support inspection without precise gestures. The dashboard uses tabular numerals and respects `prefers-reduced-motion`.

## Reproduce the screenshots

Run `python3 tests/replay.py` with Playwright and Chromium. The test uses the packaged MAUI resources, a fixed clock and synthetic data. It runs independently of Android services and SQLite. The 390 × 844 screenshots show the initial viewport of each scrollable page. Diagnostic numbers in these images are synthetic.

| Screen | Light | Dark |
|---|---|---|
| Overview | [View](docs/qa/solar3/resumen.png) | [View](docs/qa/solar3/resumen-dark.png) |
| Energy | [View](docs/qa/solar3/energia.png) | [View](docs/qa/solar3/energia-dark.png) |
| Cells | [View](docs/qa/solar3/celdas.png) | [View](docs/qa/solar3/celdas-dark.png) |
| System | [View](docs/qa/solar3/sistema.png) | [View](docs/qa/solar3/sistema-dark.png) |

The replay checks the [disconnected state with no readings](docs/qa/solar3/offline.png), tab navigation, scrolling, calculator load changes, zoom, pan and power inspection. Scenarios cover idle, charging, variable discharge, missing sensors, high temperatures, large cell spread, partial data and connection loss. It checks for horizontal overflow at 320 × 640 with a 20 px root font.

Independent review identified missing glyphs, misplaced bars near extreme labels, inconsistent sample values, an ambiguous net power label and uncovered hours displayed as zero. The team adjusted typography, widths, legends, sample data and missing-value handling, then regenerated the images.

## Android acceptance

See the [3.0 emulator report](docs/delivery.md) and [3.0.1 startup and connection checks](docs/updates.md). Keep 2.0 screenshots separate from 3.x evidence.

Repeat on a current Android WebView. Check safe areas, rotation, numeric keyboard, 100%, 130% and 200% text scaling, contrast, TalkBack, file picker return and permission prompts. Verify radar selection, notification controls, GATT capture, screen lock, unexpected disconnects and cached data refresh.
