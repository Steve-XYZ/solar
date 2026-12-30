# Hardware validation

Use an authorized phone and battery under normal operating conditions. Never force a hazardous condition to generate a sample. Leave additional queries disabled.

## Solar Master 4 release checks

Record the exact app commit, build, Android version and phone model. Solar Master 4 installs alongside Solar 3. CI and fake radio tests leave these checks open.

- On a Galaxy S22, verify the launcher, Nearby Devices denial and regrant, notification permission, TalkBack labels and focus, large fonts, rotation, process restart and the physical checks below. Confirm that system and cell readings keep refreshing after **Sistema → Diagnóstico → Guardar JSON en la app**. This saves a private report without opening a picker.
- On a disposable test device, use a copy of a synthetic Solar 3 SQLite backup. Check [device separation and totals](../native/STORAGE.md), local time across midnight, duplicate import, settings and rollback. Verify the original installation still opens with its own history.
- Before any production migration, separately verify the authorized package ID, signing certificate, version ordering and upgrade from each supported distributed build. Demonstrate data preservation, recovery from interruption and rollback on disposable installations. Test consecutive native versions signed with the same permanent certificate. Solar 3 and the old preview have different package IDs. Keep production release approval separate.

## Prepare the test

1. Stop monitoring and close the other Solar installation, close BMS-TOOL completely and disable other BLE integrations. The BMS may support only one stable connection.
2. Confirm that the MUST LP16-24300 is operating normally and that its physical protection works independently of Solar.
3. Use a charged phone close to the battery. Avoid testing during wiring or protection changes.

## Capture the GATT profile

1. Tap **Buscar batería** on first launch or **Conectar** with saved data. Tap **Iniciar búsqueda** and grant Nearby Devices access on Android 12+ or location access on older Android versions.
2. Check the `PC-*` name, RSSI and available MAC address or identifier.
3. Connect once and wait for discovery.
4. In **Sistema → Diagnóstico → Exportar a archivo** in Solar Master 4, export JSON containing services, characteristics, properties, descriptors, MTU, timestamps and errors. The file picker may stop the foreground session. Reconnect before comparing readings if it did.
5. Check FFF1 for Notify or Indicate and descriptor 2902. FFF2 must support a write type. Solar Master 4 starts polling automatically after successful setup. If the required channel is absent, confirm that it stays in diagnostics only.

## Compare readings

1. After verifying the channel, enable diagnostic capture and tap **Actualizar lectura** once.
2. Use **Guardar JSON en la app** to check continued polling, then **Exportar a archivo** to save a copy while connected.
3. Disconnect and close Solar.
4. Open BMS-TOOL separately. Record the time, SOC, SOH, voltage, current, Ah, cycle count, all eight cell voltages and temperatures.
5. Repeat at idle, during known charging and during known discharge.
6. Compare raw fields with decoded values. Verify sign, scale, count and order. Remove MAC addresses and serial numbers before committing a capture as a fixture.

Require valid frames, consistent values and exactly eight cells under all three conditions before claiming full support. Check full capacity at offset 13 and design capacity at 17, ideally when they differ. Verify all six temperature positions, including absent readings.

## Recover from a timeout

1. Avoid repeated taps. Solar limits attempts to three and applies a cooldown.
2. Disconnect in Solar and wait 15–30 seconds.
3. Close both Solar and BMS-TOOL.
4. If the BMS remains busy, follow only the manufacturer's normal procedure for restarting the interface or battery. Never send reset or control commands from Solar.
5. Reopen one app and retain the failure log.

## Remaining acceptance checks

- **Installation and radio.** Launch Solar Master 4 on the authorized phone. Check permission handling on Android 12 and later and Android 11 and earlier. Verify the LP16-24300 GATT profile, negotiated MTU and 8S frames against BMS-TOOL.
- **Performance.** Measure launch to cached display, CCCD readiness to system data, and response receipt to display. Record p50, p95, p99, frequency, errors and coverage. Compare versions on the same phone. Use Android frame tracing to check smoothness.
- **Connection lifecycle.** Repeat connect and disconnect. Check resource cleanup, permission denial and revocation, Bluetooth off and on, range loss, cancellation and opt-in reconnection. Check for duplicate sessions or energy integration across connections.
- **Background lifecycle.** Test Home, lock, Doze and resume with the service both disabled and enabled. Check the notification and stop control. Terminate and restart the process. Verify stale readings and energy through the last committed batch.
- **Endurance and recovery.** Monitor for 24 hours. Record the phone model, OS and app versions, phone temperature, battery saver settings, memory, disk usage, pauses and coverage. Test export and recovery on a test device using disposable backups.
