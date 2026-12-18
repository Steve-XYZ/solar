# Solar Master 3.1.0

Solar Master is a read-only Android battery monitor for the MUST LP16-24300, an eight-cell LiFePO₄ battery rated at 25.6 V, 300 Ah and 7.68 kWh. It connects over Bluetooth Low Energy (BLE) and keeps your history on the phone. The app uses Spanish. This repository uses English and quotes the Spanish controls where you need to find them.

**Upgrading from 3.0.x?** [Install 3.1.0 without uninstalling](docs/updates.md). The original ARM64 installer had a startup defect. Clearing storage or uninstalling can erase your history.

| Overview | Energy | Cells | System |
|---|---|---|---|
| ![Charge and power](docs/qa/solar31/resumen.png) | ![Energy history](docs/qa/solar31/energia.png) | ![Cell voltages](docs/qa/solar31/celdas-dark.png) | ![Device settings](docs/qa/solar31/sistema-dark.png) |

[Browse both themes, the scanner and missing-data states](design-qa.md#solar-master-31-visual-review). These screenshots use synthetic data. The [original delivery report](docs/delivery.md) records 3.0 benchmarks and limitations.

## Connect and read the battery

1. Close other BLE apps using the battery. Tap **Buscar batería** on first launch or **Conectar** with saved readings. Choose the authorized `PC-*` device. Grant Bluetooth access and, on Android 11 or earlier, location access while using the app.
2. In **Resumen** (Overview), check the charge level, direction, power, time estimate, reported health and cycles. Tap the time estimate for assumptions, power for the history or the device name to manage the connection. The provisional convention uses positive current for charging and negative current for discharge. After a disconnect, the app marks the last reading as stale. Alarm status remains unknown.
3. In **Energía** (Energy), choose a time range, tap the chart to inspect a reading, then zoom and pan. Consumption refers to battery-side discharge. Choose **Calculadora** to explore loads. Changing the reserve updates the runtime forecast on the dashboard.
4. In **Celdas** (Cells), compare voltage extremes, deviations and temperature trends. Tap a cell for its history. A dash marks an unavailable reading without shifting the sensors. Look for persistent differences before drawing conclusions.
5. In **Sistema** (System), enable automatic reconnection or start background monitoring for the current connection. Android may interrupt monitoring. History remains available without Bluetooth or internet access.

## Back up your history

Save a SQLite backup to a trusted local folder under **Sistema → Datos locales**. The backup includes all devices and aggregates. CSV and JSON exports contain retained raw readings for the selected device. Restoring a Solar 3 backup requires confirmation, replaces the database, keeps the previous database in private storage and disables automatic reconnection.

## Build and test

Use .NET 10 SDK 10.0.301 or a later 10.0 feature band, MAUI Android, JDK 21, Android SDK 36 and Build Tools 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`. The minimum supported Android version is 8.0 (API 26).

```bash
dotnet workload install maui-android
dotnet restore
dotnet build src/SolarBmsMonitor.App -r android-x64 -p:EmbedAssembliesIntoApk=true
dotnet test tests/SolarBmsMonitor.Tests
dotnet format --verify-no-changes
python3 tests/test_update.py
SOLAR_BENCH=1 dotnet test tests/SolarBmsMonitor.Tests -c Release --logger 'console;verbosity=detailed'
python3 tests/replay.py
```

The visual replay runs outside the app and requires Playwright for Python and `/usr/bin/chromium`. To [build an ARM64 update](docs/updates.md), use the original signing key and the last distributed APK.

```bash
scripts/build-update.sh /path/to/previous-release.apk
```

## Technical references

- [Architecture, storage and calculations](docs/architecture.md)
- [PaceEX protocol evidence](docs/protocol-discovery.md)
- [Physical validation checklist](docs/hardware-validation.md)
- [Privacy and safety](docs/privacy-and-safety.md)
- [Third-party notices](THIRD-PARTY-NOTICES.md)

The PaceEX profile still needs validation on this battery. Keep independent electrical protection and certified instrumentation in place. Battery discharge alone cannot establish a power outage, solar generation or household consumption.
