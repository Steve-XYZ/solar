# Hardware validation

Use an authorized phone and battery under normal operating conditions. Never force a hazardous condition to generate a sample. Leave additional queries disabled.

## Prepare the test

1. Close BMS-TOOL completely and disable other BLE integrations. The BMS may support only one stable connection.
2. Confirm that the MUST LP16-24300 is operating normally and that its physical protection works independently of Solar.
3. Use a charged phone close to the battery. Avoid testing during wiring or protection changes.

## Capture the GATT profile

1. Tap **Conectar**, grant Nearby Devices access and scan.
2. Check the `PC-*` name, RSSI and available MAC address or identifier.
3. Connect once and wait for discovery.
4. In **Sistema → Perfil GATT y tramas**, export JSON containing services, characteristics, properties, descriptors, MTU, timestamps and errors.
5. Check FFF1 for Notify or Indicate and descriptor 2902. FFF2 must support a write type. Stop before requesting telemetry if any check fails.

## Compare readings

1. After verifying the channel, enable diagnostic capture and tap **Actualizar lectura** once.
2. Export the JSON immediately.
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

- **Installation and radio.** Launch the signed ARM64 APK on a phone. Check permission handling on Android 12 and later and Android 11 and earlier. Verify the LP16-24300 GATT profile, negotiated MTU and 8S frames against BMS-TOOL.
- **Performance.** Measure launch to cached display, CCCD readiness to system data, and response receipt to display. Record p50, p95, p99, frequency, errors and coverage. Compare versions on the same phone. Use Android frame tracing to check smoothness.
- **Connection lifecycle.** Repeat connect and disconnect. Check resource cleanup, permission denial and revocation, Bluetooth off and on, range loss, cancellation and opt-in reconnection. Check for duplicate sessions or energy integration across connections.
- **Background lifecycle.** Test Home, lock, Doze and resume with the service both disabled and enabled. Check the notification and stop control. Terminate and restart the process. Verify stale readings and energy through the last committed batch.
- **Endurance and recovery.** Monitor for 24 hours. Record the phone model, OS and app versions, phone temperature, battery saver settings, memory, disk usage, pauses and coverage. Test export and recovery on a test device using disposable backups.
