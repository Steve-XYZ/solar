# Privacy and safety

## Local storage

Solar Master runs without accounts, a backend, advertising, analytics or external telemetry. The app stores the following in its private Android storage.

- BLE identifier, device name and signal strength
- Readings, charge and discharge intervals, and aggregates
- Events, errors and the GATT profile
- Raw frames during diagnostic capture only
- A startup marker and limited diagnostic details for [native recovery](../native/README.md#ownership-and-lifecycle) or [legacy recovery](updates.md)

The app creates JSON and CSV exports locally. Review and anonymize exports before sharing them. They can reveal MAC addresses, serial numbers or operating patterns. A SQLite backup contains data for every device. Uninstalling normally deletes the app's private storage. Copies saved elsewhere must be deleted separately.

## Read-only communication

The native transport accepts only the [two fixed telemetry requests](../native/BLE.md#wire-contract) in `PaceQuery`. Solar 3 uses `PaceExReadQuery`. The app has no `SendRawCommand` interface or parameter editor. It cannot change protection settings, voltage or current limits, toggle charging, discharge or MOSFETs, reset or calibrate the battery, change cell settings or access factory, firmware, CAN/RS485 or addressing functions.

BLE readings may be incomplete, late or wrong. Never use these readings to trigger contactors, loads, chargers or protection devices automatically. The BMS and independent electrical protection remain responsible for safety.

## Remaining risks

- Matching UUIDs alone cannot establish protocol compatibility. Solar also checks characteristic properties and the CCCD. Physical verification remains necessary.
- Android and the BMS may retain stale GATT state after a disconnect. Bounded retries and timeouts help, but the connection may need time to recover.
- The app declares `neverForLocation` because it does not derive location from scans. Android can filter certain beacons. Verify discovery of the actual `PC-*` device.
- Runtime forecasts include an indicative range. Actual runtime can fall outside it.
