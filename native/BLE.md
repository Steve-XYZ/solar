# Native Bluetooth behavior

This preview reads PaceEX telemetry. It has no pairing, control, calibration, balancing, firmware update, inverter configuration or arbitrary write interface. The comparison sources are [the .NET Android service](../src/SolarBmsMonitor.App/Platforms/Android/AndroidBleMonitorService.cs), [the monitor view model](../src/SolarBmsMonitor.App/ViewModels/MonitorViewModel.cs), [the monitoring policies](../src/SolarBmsMonitor.Core/Calculations/Monitoring.cs) and [the protocol evidence and offsets](../docs/protocol-discovery.md).

## Discovery, access and sessions

| Operation | Behavior |
| --- | --- |
| Permissions | Android 8–11 uses legacy Bluetooth declarations and runtime fine location. Android 12+ requests nearby-device scan and connect with `neverForLocation`. The app does not request background location. It handles a missing BLE adapter, switched-off Bluetooth and permission changes separately. |
| Discovery | Low-latency, all matches for 12 seconds. Only names starting with `PC-`, ignoring case, enter the UI. The address identifies each result, and subsequent advertisements refresh RSSI. Tapping a result cancels the scan before connecting. Empty results and transient scanner failures have three attempts with waits of 2 and 4 seconds. |
| Setup | One application-scoped `BleSession` owns a cancellable operation and a distinct callback per connection. A mutex fences replacement against teardown. Direct LE connection has a 12-second timeout. High priority during discovery, 8 seconds for services, MTU request 247 with a 3-second fallback to 23, 8 seconds for subscription, then balanced priority. Three attempts with 1- and 2-second waits, then 15 seconds of cooldown. |
| Profile | Require a single FFF0 service with FFF2 Write or Write Without Response and FFF1 Notify or Indicate with its own CCCD 2902. Missing or ambiguous channels allow diagnostic inspection only. The only descriptor operation is the standard FFF1 notification subscription, preferring indications where available. |
| Polling | The polling coroutine publishes connected status after setup and history initialization. A diagnostic-only connection remains distinct. A single request can be in flight, with 8 seconds for Android's write callback and 5 seconds for a matching reply. A late callback belongs to its original link. Transport loss closes the link. Invalid payload values cause paced retries. |
| Reconnection | Automatic resume uses the remembered device only when enabled and permitted. Established-link losses can retry after 3, 6 and 12 seconds. A minute of stable readings restores the budget. Manual disconnection prevents auto-resume for the current process. |
| Lifecycle | Configuration changes retain the session. The activity stopping cancels scans, setup and active links unless the user enabled the connected-device foreground service for an established link. Android 13+ requires notification permission for this opt-in. Notification updates every 5 seconds use a 6-second freshness limit. The service is non-sticky and stops on loss. Reconnection waits for foreground use. |
| Diagnostics | The report preserves the original fields, numeric directions and GATT capability bits. UTC timestamps use ISO 8601. The JSON writer snapshots diagnostics independently of connection setup. Hex capture is opt-in. The report holds up to 2,000 entries, dropping 250 at the limit. The visible capture list holds 500. Reports may contain Bluetooth identifiers and raw telemetry. |

## Wire contract

The frame is `9A | type[6] | payload length[1] | payload | CRC[2] | 9D`. The CRC starts at `FFFF` and uses the reflected Modbus polynomial `A001` through the final payload byte. The transmitted checksum is big-endian. The assembler expires an incomplete fragment after 2 seconds and validates markers, size and CRC.

| Original allowlist | Frame | Native disposition |
| --- | --- | --- |
| System | `9A00000A0000000019519D` | Fixed, copied per poll |
| Cells and temperatures | `9A00000A020000020101289C9D` | Fixed, copied per poll |
| Serial | `9A00000002000000A0C89D` | Documentation and passive decoding only |
| Version | `9A00000001000000E4C89D` | Documentation and passive decoding only |

The two polling queries match the shipped app. Pack, balance, serial and version responses have passive decoders. No additional request builders exist. The parser retains the original unsigned scales, signed current, pack and cell limits, voltage and temperature bounds, six optional sensor slots and separate cell and system timestamps. A cell update cannot advance the system timestamp. Active balancing and protection states are not inferred.

Nominal system and cell periods are 1 and 3 seconds. As in the original, the latency average uses a 25% weight for the latest exchange. The base interval is at least 1 second or 1.6 times the smoothed latency, with per-group exponential backoff capped at 16 seconds before the cell multiplier. Manual refresh is conflated. It never introduces another in-flight query.

## Verification boundary

Run `./gradlew :app:testDebugUnitTest --tests 'solar.preview.PaceTest' --tests 'solar.preview.BleSessionTest'` from this directory. The JVM tests replay the existing [anonymized vectors](../tests/SolarBmsMonitor.Tests/PaceExProtocolTests.cs) and synthetic failures with virtual time. See [third-party notices](../THIRD-PARTY-NOTICES.md) for the aiobmsble attribution. The gated setup test calls the same JSON serializer the app uses, then checks multiple system powers, cell voltages and timestamps.

These tests exercise the Kotlin parser and session through a fake transport. They do not validate the radio, the Android Bluetooth stack, an S22 or an LP16-24300. Physical validation remains necessary for the advertised name and address type, permissions and revocation, actual GATT capabilities, callback and MTU behavior, sustained throughput, reconnection, screen-off foreground monitoring, temperature sensor identities, power sign and reported capacity. No hardware contact is required for the automated tests.
