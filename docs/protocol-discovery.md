# PaceEX and PeiCheng protocol evidence

## Scope and sources

The MUST LP16-24300 still needs physical validation. The review on December 12, 2026 covered `patman15/aiobmsble` at `76da1674a496600f388567d8779ea3ae949bef79` and `patman15/BMS_BLE-HA` at `ec3f6132a5468ee0ad42c740d332cafbca33b364`.

- Android [BLE overview][1], [permissions][2], [scanning][3], [GATT connection][4] and [data transfer][5]
- .NET MAUI 10 [platform-specific code][6] and [local SQLite storage][7]
- [PaceEX decoder][8], [upstream tests][9], [PR 59][10] and [issue 17][11]
- [MUST LP16-48100 observed as PC-9662][12]. This supports the protocol family association. The LP16-24300 is a different model.
- [Connection timeout in aiobmsble PR 146][13]. The review found no recent Android-specific PaceEX issues. The transport also follows Android's documented constraints and BMS_BLE-HA's general connection behavior.

## Required GATT profile

| Role | UUID | Source | Requirement |
|---|---|---|---|
| Service | `0000FFF0-0000-1000-8000-00805F9B34FB` | `pace_bms.py` | Must be discovered |
| Notifications | `0000FFF1-0000-1000-8000-00805F9B34FB` | `pace_bms.py` | Notify or Indicate plus CCCD |
| Requests | `0000FFF2-0000-1000-8000-00805F9B34FB` | `pace_bms.py` | Write or WriteWithoutResponse |
| CCCD | `00002902-0000-1000-8000-00805F9B34FB` | GATT standard | Must belong to FFF1 |

Solar sends no BMS requests if the discovered profile fails these checks.

## Frame format

`9A | type/command (6 bytes) | length (1 byte) | payload (N) | Modbus CRC16 (2 bytes, big-endian) | 9D`

The frame occupies `11 + N` bytes. The CRC covers `9A` through the final payload byte, excluding the checksum and `9D`. The assembler handles fragments and multiple frames per notification, discards bytes preceding `9A`, expires incomplete frames and rejects invalid CRCs.

## Read allowlist

| Query | Reference TX frame |
|---|---|
| System | `9A00000A0000000019519D` |
| Cells and temperatures | `9A00000A020000020101289C9D` |
| Serial number | `9A00000002000000A0C89D` |
| Versions | `9A00000001000000E4C89D` |

The original four entries remain in the allowlist. Solar requests **only system and cell data**. Passive decoders let tests examine metadata, individual pack and balancing captures without sending those requests.

## Field evidence

The [PaceEX field table][14], [decoder][15] and [tests][16] provide protocol evidence. The [Home Assistant manifest][17] depends on aiobmsble 1.0.0-beta.6 and adds no independent physical confirmation. The [MUST LP1600 specifications][18] cover the 25.6 V family through the 24300 model, Bluetooth, 300 Ah capacity and protections. The manufacturer page includes no BLE byte map. No fields have local hardware verification.

Offsets are zero-based within the payload unless stated otherwise. Multibyte integers are big-endian except for the balancing mask. Confidence applies to the protocol interpretation.

| Response | Fields | Evidence and implementation |
|---|---|---|
| `0A00` | Pack count at 0, signed 32-bit current at 1 ÷ 100 A, unsigned 32-bit voltage at 5 ÷ 100 V | High. The fixture gives −4.23 A and 53.01 V. Positive for charging is provisional. A secondary device may report zero packs with an empty system record. Solar rejects that record. |
| `0A00` | Remaining capacity at 9, full at 13, design at 17, all unsigned 32-bit ÷ 100 Ah | High for remaining and design. Medium for full capacity, which appears in the table but is absent from the upstream output. Both full and design are 100 Ah in the fixture. A regression test changes only offset 13 and recomputes the CRC to verify that design stays constant. Solar retains hundredths where upstream truncates design capacity. |
| `0A00` | SOC at 21 and SOH at 22 in percent, unsigned 32-bit cycle count at 23 | High. The fixture gives 74%, 100% and 239 cycles. |
| `0A00` | Maximum and minimum cell temperatures at 45 and 49 | High. The fixture gives 22.7 and 22.2 °C. Short replies omit these fields. |
| `0A01` | Signed 16-bit current at 1, voltage at 3, remaining at 5, design at 9, SOC at 11, SOH at 12, cycles at 13 | High. Divide 16-bit measurements by 100. Percentages use one byte and cycles are integers. Passive only. The fixture gives −3.84 A and 53.02 V. Keep pack and system records separate. Solar does not substitute a pack for an empty system record until the request is validated. |
| `0A02` | Count at 3, cell i at `4 + 4i`, unsigned 16-bit mV | High for 16S. The 8S fixture is synthetic. Cell readings describe the first pack only. |
| `0A02` | Sensor i at `6 + 4i` for i = 0 through 5 | High for position. The proposed order is four cell sensors, MOSFET and ambient. Verify identities on the MUST. Convert with `(u16 − 2731) / 10` °C. Missing readings and values outside −50 to 150 °C stay null at their original index. |
| `0A03` | Little-endian unsigned 16-bit mask at 6, bit 0 for cell 1 | Passive. Reference mask `0x1FB7`. Voltage extrema cannot establish active balancing. |
| `0002` and `0001` | Serial length at 0, firmware and hardware lengths at 1 and 56 | Passive, length-bounded ASCII. Upstream traces lack the version request. |
| Alarms and protections | No verified offsets | Unknown. Home Assistant calculates its `problem` indicator separately from any protection status. |
| Power, energy, runtime, spread and equivalent cycles | Calculated | See [formulas and limitations](architecture.md). |

Collect authorized captures under separate, normal operating conditions and compare timestamps with BMS-TOOL. Require documented read-only semantics and model compatibility before testing additional requests. Do not probe by trial and error.

[1]: https://developer.android.com/develop/connectivity/bluetooth/ble/ble-overview
[2]: https://developer.android.com/develop/connectivity/bluetooth/bt-permissions
[3]: https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices
[4]: https://developer.android.com/develop/connectivity/bluetooth/ble/connect-gatt-server
[5]: https://developer.android.com/develop/connectivity/bluetooth/ble/transfer-ble-data
[6]: https://learn.microsoft.com/dotnet/maui/platform-integration/invoke-platform-code?view=net-maui-10.0
[7]: https://learn.microsoft.com/dotnet/maui/data-cloud/database-sqlite?view=net-maui-10.0
[8]: https://github.com/patman15/aiobmsble/blob/main/aiobmsble/bms/pace_bms.py
[9]: https://github.com/patman15/aiobmsble/blob/main/tests/bms/test_pace_bms.py
[10]: https://github.com/patman15/aiobmsble/pull/59
[11]: https://github.com/patman15/aiobmsble/issues/17
[12]: https://github.com/patman15/BMS_BLE-HA/issues/521
[13]: https://github.com/patman15/aiobmsble/pull/146
[14]: https://github.com/patman15/aiobmsble/blob/76da1674a496600f388567d8779ea3ae949bef79/docs/pace_bms.md
[15]: https://github.com/patman15/aiobmsble/blob/76da1674a496600f388567d8779ea3ae949bef79/aiobmsble/bms/pace_bms.py
[16]: https://github.com/patman15/aiobmsble/blob/76da1674a496600f388567d8779ea3ae949bef79/tests/bms/test_pace_bms.py
[17]: https://github.com/patman15/BMS_BLE-HA/blob/ec3f6132a5468ee0ad42c740d332cafbca33b364/custom_components/bms_ble/manifest.json
[18]: https://www.mustpower.com/product/lp1600-series-2-5630-72kwh/
