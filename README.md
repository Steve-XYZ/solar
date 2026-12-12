# Solar Master 3.0.1

Solar Master is a read-only Android battery monitor for the MUST LP16-24300, an eight-cell LiFePO₄ battery rated at 25.6 V, 300 Ah and 7.68 kWh. It connects over Bluetooth Low Energy (BLE) and keeps your history on the phone. The app uses Spanish. This repository uses English and quotes the Spanish controls where you need to find them.

**Upgrading from 3.0.0?** [Install 3.0.1 without uninstalling](docs/updates.md). The original ARM64 installer had a startup defect. Clearing storage or uninstalling can erase your history.

| Overview | Energy | Cells | System |
|---|---|---|---|
| ![Charge and power](docs/qa/solar3/resumen.png) | ![Energy history](docs/qa/solar3/energia.png) | ![Cell voltages](docs/qa/solar3/celdas-dark.png) | ![Device settings](docs/qa/solar3/sistema-dark.png) |

These screenshots use synthetic data. See [visual QA](design-qa.md) and the [3.0 delivery report](docs/delivery.md) for emulator captures, benchmarks and limitations.

## Connect and read the battery

1. Close other BLE apps using the battery. Tap **Conectar** and choose the authorized `PC-*` device. Grant Bluetooth access and, on Android 11 or earlier, location access while using the app.
2. In **Resumen** (Overview), check the age of the readings. The provisional convention uses positive current for charging and negative current for discharge. After a disconnect, the app marks the last reading as stale. Alarm status remains unknown.
3. In **Energía** (Energy), choose a time range, tap the chart to inspect a reading, then zoom and pan. Consumption refers to battery-side discharge. Adjusting the calculator reserve only affects the forecast.
4. In **Celdas** (Cells), compare voltage extremes, deviations and temperature trends. A missing value leaves its sensor position empty. Look for persistent differences before drawing conclusions.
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
