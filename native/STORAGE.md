# History in the native app

## Moving a copy from Solar 3

1. Leave the installed .NET app and its data in place. In that app, open **Sistema → Datos locales** and make a SQLite backup in a trusted folder. Use the exported file. A copy of a live database can be missing committed records from its write-ahead log.
2. Open the separate native app. Disconnect Bluetooth monitoring. In **Sistema → Datos locales**, choose the import action and select the backup with Android’s file picker. Keep the original file.
3. Check the count of new records, the last reading in **Resumen** and the local date and time in **Lecturas recientes**. For multiple devices, switch between them under **Datos locales → Historial por equipo** while disconnected. Compare energy totals over the same interval for each device. A successful import clears the previous Bluetooth target and leaves automatic reconnection off. Selecting a history only changes which records are displayed.
4. To return to the original app, open it as usual. Solar Master 4 never opens its private database. The two installations accumulate history independently.

Solar Master 4 uses the separate package `com.stevexyz.solarmaster` and a private Room database called `solar-native.db`. There is no in-place upgrade or signing-key migration. Android’s file picker grants access to the selected document. Backups and exports are unencrypted and can include device identifiers and raw diagnostic frames. Choose a trusted destination and avoid sharing them publicly.

## Which file to use

| File | What it carries | What import can recover |
|---|---|---|
| Solar 3 or native SQLite backup, `.db3` | All devices, raw readings, three aggregate resolutions, connection sessions, signed intervals, alarms and diagnostic history | The most complete option. Open sessions are closed on import. App preferences, permissions and Bluetooth pairing stay separate. |
| Retained readings JSON | Array of Solar 3 snapshot objects for one device | Retained samples, sensor positions, individual cell timestamps, quality and recorded interval energy. Session IDs have meaning only within the source database. |
| Retained readings CSV | Solar 3 columns from `utc_ms` to `sensors` | Retained samples, interval energy, peak temperature and indexed cells and sensors. This format omits the device ID. Solar Master 4 labels these rows `IMPORT`. It cannot recover a cell timestamp, repeated-cell flag or device identity. |
| Recent CSV | UTF-8 BOM, offset timestamp, device ID, seven measurements, charge state and quality | Up to 100 most recent rows per export. The temperature is an average. It is preserved for CSV re-export and is never shown as an individual probe. There is no measured energy interval in this file. |
| Diagnostic JSON | App and BLE connection report | For inspection only. The report is a different format from an array of readings. |

Select **one** source format per history. SQLite is preferable because raw exports cannot recover older aggregates, sessions, signed intervals or diagnostics. CSV imports from different equipment can share the same `IMPORT` label. Keep them separate. Text imports preserve reported energy fields and rebuild rollups from the imported rows. They do not infer energy across missing samples.

## Merge behavior and recovery

- Both imports and live writes run through Room transactions. If a row cannot be decoded or an import fails validation, the transaction rolls back. Opening a backup copies the selected stream into a private temporary file, opens that copy read-only, checks version 3, table structure and SQLite integrity, and deletes the temporary file after use. The importer never attaches the source to Room or executes its DDL.
- Solar 3.1.1's old preflight checks for six tables, while its restore path reads seven. Solar Master 4 requires all seven, including `flows`, even when empty. It compares named columns, types and primary key order with the known layout, accepts the equivalent .NET and Android text and real types and allows SQLite and Android metadata. Missing tables, unexpected application tables or columns, unsupported versions and incomplete pages fail before copying any row.
- Existing data stays in place. A device and UTC millisecond identify a snapshot. An already retained reading must match the incoming measurements, energy, coverage and reuse flag. Session IDs are mapped to the destination by device and session start. Conflicting session totals, end times or signed flow intervals reject the entire copy. Prefer a complete backup after disconnecting. A repeated backup contributes no duplicate readings. An import can report zero new readings and still restore previously missing archival data.
- Imported aggregate buckets go directly into the archive. Existing and incoming non-overlapping intervals in one bucket are combined. An overlapping bucket must match all aggregate fields or be reproducible from retained local samples in the source interval. An incoming raw timestamp inside the span of an existing hourly aggregate without a matching retained reading is ambiguous, including after raw retention expires. The entire import then rolls back with “Las lecturas se solapan con el historial guardado.” Choose a file for a separate period. Keep the original backups. Even a real gap inside a stored hour can trigger this message because the aggregate alone cannot prove which readings it contains.
- The native backup is a consistent SQLite snapshot made in a Room transaction. Its public format has Solar 3 table names and version 3. Round trips into Solar Master 4 are covered by an instrumentation test. Restoring a preview backup into the original app is outside this migration path.
- The private Room schema is version 2. The explicit migration from native schema 1 adds the timestamp index. There was no published native version 1. The migration test reconstructs that earlier layout in a disposable test database. Room has no destructive fallback.

## Storage and calculations

| Table | Contents |
|---|---|
| `devices` | ID, BLE name, RSSI, optional hardware metadata, first and latest connection |
| `snapshots` | UTC milliseconds, numeric pack measurements, nullable sensor slots and cells, charge and quality flags, alarm JSON, session reference, energy, coverage and cell freshness |
| `connection_sessions` | Start, end, reason and integrated watt-hours per direction |
| `flows` | Contiguous intervals of the same measured sign within a connection session |
| `archive` | Device, UTC bucket width and start, first and last readings, energy in both directions, covered milliseconds, sums, counts, minima and maxima for 14 measurements |
| `battery_events` | Imported alarm code and description by device and UTC instant |
| `diagnostics` | UTC timestamp, direction, message and optional hexadecimal frame data |

Room exposes the newest readings as a Flow. Each fresh system reading commits with its bucket updates, sign intervals and session energy. Reopening the database closes interrupted sessions. Duplicate or earlier system timestamps within a session are ignored. A repeated cell frame contributes no extra cell samples or delta. Missing probes retain their original positions.

Power samples no more than 10 seconds apart are integrated with a trapezoid. A change of sign splits the interval at its linear zero crossing. Positive power represents charge. The interval belongs to its ending reading. A reconnect or a longer gap adds no energy or coverage across the break. UTC epoch milliseconds are stored unchanged. Local conversion occurs when displaying the reading or grouping hourly totals by calendar day.

- Raw charts use 6-second or 36-second buckets for 1 or 6 hours. Normal raw retention is 2, 7 or 30 days, keeping the most recent reading per device. Rows without a session, including text imports and old unmapped rows, are retained.
- Minute aggregates serve 24 hours and 7 days, with 90 days of retention. Quarter-hour aggregates serve 30 and 90 days, with 365 days of retention. Hourly aggregates remain available for lifetime charts.
- Each field has its own sample count. Downsampling weights measurements by those counts, shows extrema for power, and uses peaks for temperature and cell delta. The first aggregate bucket starts at its UTC boundary. Diagnostic retention is seven days. Cleanup runs on a successful live write, at most hourly.

## Synthetic 3.1.1 full-history witness

The test fixture `app/src/androidTest/assets/solar-311.db3.gz.b64` contains the actual SQLite file produced by the .NET 3.1.1 `SqliteBatteryRepository.BackupAsync` at commit `67adf7d3292506755e6e6e5c7217d430c0916763`. A local .NET 10 harness used only synthetic measurements, created two device records and four sessions, called the original retention routine and left LAB-B's recent session open. Neither Solar Master 4 APK nor the production app includes these Android test assets.

To inspect a disposable copy, run the following from `native/`.

```sh
base64 --decode app/src/androidTest/assets/solar-311.db3.gz.b64 | gzip -dc > /tmp/solar-311-lab.db3
sha256sum /tmp/solar-311-lab.db3
```

The decoded file is 81,920 bytes. Its SHA-256 is `8810a4270d156b77fd31d0278f31b89f29d9cd7a2245c28463d3b9219065b30c`.

The older interval begins at `2025-09-01T10:15:00Z`. Only the hourly aggregates and signed intervals survive for its measurements. The recent interval begins at `2026-12-26T22:05:00Z`. Both devices have gaps longer than 10 seconds, which contribute zero coverage.

| Device and interval | Measurements | Raw rows retained | Charged (Wh) | Discharged (Wh) | Covered / elapsed |
|---|---:|---:|---:|---:|---:|
| LAB-A older | 4 | 0 | 5 | 3 | 8 / 28 s |
| LAB-A recent | 5 | 5 | 1.25 | 1.25 | 8 / 28 s |
| LAB-B older | 4 | 0 | 1 | 2 | 6 / 26 s |
| LAB-B recent | 5 | 5 | 3 | 4 | 15 / 35 s |

The expected lifetime totals are 6.25 Wh in and 4.25 Wh out over 16 measured seconds for LAB-A, and 4 Wh in and 6 Wh out over 21 measured seconds for LAB-B. The .NET `ExportAsync` controls `solar-311-lab-a.csv` and `solar-311-lab-a.json` contain only LAB-A's five retained rows. They cannot establish full-history recovery.

The instrumentation test supplies the backup to the same document callback used after selection, with a private file URI, a fake radio and isolated preferences. It closes and reopens Room, reconstructs the application model and verifies both histories, exact coverage, signed intervals, closed sessions, duplicate import behavior and the absence of a reconnect target. It also checks that Solar Master 4's theme, retention and reserve preferences survive. This test exercises the callback independently of Android's picker UI. A separate failure test checks truncated copies and invalid shapes with pre-existing local data and forces a late invalid bucket to verify the transaction rolls back all seven tables.

## Reproducing the storage checks

Run from `native/` with a disposable emulator connected.

```sh
./gradlew :app:testDebugUnitTest --tests solar.master.HistoryTest
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=solar.master.StoreTest
```

`app/src/androidTest/assets/legacy.sql` is a logical dump from a synthetic Solar 3 SQLite backup generated by the .NET repository. The three LAB samples end at `2026-12-16T04:59:57.377Z`, which is `2026-12-15 23:59:57.377` in Bogotá. The store test checks the original milliseconds after reopening, gaps and crossings, aggregate and raw retention, migration, backup round trips, import rollback and duplicate handling. These checks exercise storage on synthetic inputs. They do not validate physical Bluetooth equipment, Android's document provider UI or an in-place production update.
