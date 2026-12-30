# Solar Master

Solar Master is a read-only Android monitor for the MUST LP16-24300, an eight-cell LiFePO₄ battery rated at 25.6 V, 300 Ah and 7.68 kWh. The interface is in Spanish. Readings and energy history stay on the phone.

**Android development starts in [native/](native/README.md).** Open that directory in Android Studio for Kotlin, Jetpack Compose, Room, coroutines, Flow and Android Bluetooth LE. The repository's default branch is `master`.

| If you want to… | Start here |
|---|---|
| Develop or test Android | Build the development build below. Its separate ID is `com.stevexyz.solarmaster.debug`. |
| Keep using Solar Master 3.x | Keep the installed .NET MAUI app and its history. See [legacy updates and recovery](docs/updates.md) for `com.stevexyz.solarbmsmonitor`. |
| Compare data in both apps | Use the [SQLite import guide](native/STORAGE.md). The two installations do not synchronize. |

**Solar Master 4** uses `com.stevexyz.solarmaster` and starts disconnected, with empty history and new preferences. Keep Solar 3 and any earlier preview installed. Their data stays separate. Stop monitoring in other apps before connecting. The [native signing guide](native/RELEASE.md) describes the permanent key requirement. CI never distributes an installer. [Physical Galaxy S22 and battery checks](docs/hardware-validation.md) remain open.

## Build and run the development build

Use JDK 21, Android SDK platform 36 and Build Tools 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`. From the repository root on Linux or macOS, run

```sh
cd native
./gradlew clean :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
```

The APK is `native/app/build/outputs/apk/debug/app-debug.apk` relative to the repository root. On Windows use `gradlew.bat`. For a disposable Android 8.0+ emulator, select it in Android Studio and run **app**, or run these commands from `native/` with only that emulator connected.

```sh
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:installDebug
adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n com.stevexyz.solarmaster.debug/solar.master.MainActivity
```

The clean app opens without data and waits for you to start discovery. Instrumentation uses a synthetic radio and isolated data. The [host suite](native/qa/host/README.md) renders the actual Compose screens with synthetic readings. See [architecture](docs/architecture.md), [feature coverage](native/PARITY.md) and the [BLE contract](native/BLE.md).

For all automated checks that run without a device, use `scripts/check-android.sh` from the repository root on Linux. It checks both APK identities and launchers, Room schema changes, JVM tests, lint and Compose host scenarios. Run instrumentation separately on an emulator before merging changes to the app.

## Connect and read the battery

1. Use one authorized reader at a time. Close the other Solar app and other BLE readers first. Tap **Buscar batería** on first launch or **Conectar** with saved readings. Tap **Iniciar búsqueda**. Grant Nearby Devices access on Android 12+ or location access on Android 11 and earlier. Choose the authorized `PC-*` device and tap **Conectar**.
2. In **Resumen** (Overview), check the charge level, direction, power, time estimate, reported health and cycles. Tap the time estimate for assumptions, power for the history or the device name to manage the connection. The provisional convention uses positive current for charging and negative current for discharge. After a disconnect, the app labels the last reading as saved and hides the live forecast. Alarm status remains unknown.
3. In **Energía** (Energy), choose a time range, tap the chart to inspect a reading, then zoom and pan. Consumption refers to battery-side discharge. Choose **Calculadora** to explore loads. Changing the reserve updates the runtime forecast on the dashboard.
4. In **Celdas** (Cells), compare voltage extremes, deviations and temperature trends. Tap a cell for its history. A dash marks an unavailable reading without shifting the sensors. Look for persistent differences before drawing conclusions.
5. In **Sistema** (System), enable automatic reconnection or start background monitoring for the current connection. Android may interrupt monitoring. History remains available without Bluetooth or internet access.

## Bring history into Solar Master 4

1. Disconnect and use **Sistema → Datos locales** in Solar 3 to save a SQLite backup outside the app. Keep the original file. CSV and JSON exports contain only one device’s retained readings.
2. In Solar Master 4, open **Sistema → Datos locales → Seleccionar archivo** and choose a copy of the backup. Solar Master 4 merges validated records into its own database and leaves automatic reconnect off. Permissions and preferences are separate.
3. Compare **Historial por equipo** for multiple devices, recent timestamps and energy totals. See [backup compatibility and rollback](native/STORAGE.md) before importing. Solar 3 has different restore behavior and can replace its own database.

## Maintain Solar 3.x

The .NET MAUI solution in `src/` and `SolarBmsMonitor.sln` remains available for existing installations. Follow the [legacy build and recovery instructions](docs/updates.md) for this path. The original 3.0.0 ARM64 installer had a startup defect. Keep the installed package and its history intact.

[Legacy screenshots](design-qa.md#solar-master-31-visual-review) use synthetic data. The [original delivery report](docs/delivery.md) records 3.0 benchmarks and limitations.

## Technical references

- [Architecture, storage and calculations](docs/architecture.md)
- [PaceEX protocol evidence](docs/protocol-discovery.md)
- [Physical validation checklist](docs/hardware-validation.md)
- [Privacy and safety](docs/privacy-and-safety.md)
- [Third-party notices](THIRD-PARTY-NOTICES.md)

The PaceEX profile still needs validation on this battery. Keep independent electrical protection and certified instrumentation in place. Battery discharge alone cannot establish a power outage, solar generation or household consumption.
