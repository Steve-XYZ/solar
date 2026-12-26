# History in the native preview

## Moving a copy from Solar 3

1. Leave the installed .NET app and its data in place. In that app, open **Sistema → Datos locales** and make a SQLite backup in a trusted folder. Use the exported file. A copy of a live database can be missing committed records from its write-ahead log.
2. Open the separate native preview. Disconnect Bluetooth monitoring. In **Sistema → Datos locales**, choose the import action and select the backup with Android’s file picker. Keep the original file.
3. Check the count of new records, the last reading in **Resumen** and the local date and time in **Lecturas recientes**. Compare energy totals over the same interval. A successful import leaves automatic reconnection off.
4. To return to the original app, open it as usual. The preview never opens its private database. The two installations accumulate history independently.

The preview uses a different package and a private Room database called `solar-native.db`. There is no in-place upgrade or signing-key migration. Android’s file picker grants access to the selected document. Backups and exports are unencrypted and can include device identifiers and raw diagnostic frames. Choose a trusted destination and avoid sharing them publicly.

## Which file to use

| File | What it carries | What import can recover |
|---|---|---|
| Solar 3 or preview SQLite backup, `.db3` | All devices, raw readings, three aggregate resolutions, connection sessions, signed intervals, alarms and diagnostic history | The most complete option. Open sessions are closed on import. App preferences, permissions and Bluetooth pairing stay separate. |
| Full history JSON | Array of Solar 3 snapshot objects for one device | Retained samples, sensor positions, individual cell timestamps, quality and recorded interval energy. Session IDs have meaning only within the source database. |
| Full history CSV | Solar 3 columns from `utc_ms` to `sensors` | Retained samples, interval energy, peak temperature and indexed cells and sensors. This format omits the device ID. The preview labels these rows `IMPORT`. It cannot recover a cell timestamp, repeated-cell flag or device identity. |
| Recent CSV | UTF-8 BOM, offset timestamp, device ID, seven measurements, charge state and quality | Up to 100 most recent rows per export. The temperature is an average. It is preserved for CSV re-export and is never shown as an individual probe. There is no measured energy interval in this file. |
| Diagnostic JSON | App and BLE connection report | For inspection only. The report is a different format from an array of readings. |

Select **one** source format per history. SQLite is preferable because raw exports cannot recover older aggregates, sessions, signed intervals or diagnostics. CSV imports from different equipment can share the same `IMPORT` label. Keep them separate. Text imports preserve reported energy fields and rebuild rollups from the imported rows. They do not infer energy across missing samples.

## Merge behavior and recovery

- Both imports and live writes run through Room transactions. If a row cannot be decoded or an import fails validation, the transaction rolls back. Opening a backup copies the selected stream into a private temporary file, opens that copy read-only, checks version 3, table structure and SQLite integrity, and deletes the temporary file after use. The importer never attaches the source to Room or executes its DDL.
- Existing data stays in place. A device and UTC millisecond identify a snapshot. An already retained reading must match the incoming measurements, energy, coverage and reuse flag. Session IDs are mapped to the destination by device and session start. A repeated backup contributes no duplicate readings. An import can report zero new readings and still restore previously missing archival data.
- Imported aggregate buckets go directly into the archive. Existing and incoming non-overlapping intervals in one bucket are combined. An overlapping bucket must match all aggregate fields or be reproducible from retained local samples in the source interval. An incoming raw timestamp inside the span of an existing hourly aggregate without a matching retained reading is ambiguous, including after raw retention expires. The entire import then rolls back with “Las lecturas se solapan con el historial guardado.” Choose a file for a separate period. Keep the original backups. Even a real gap inside a stored hour can trigger this message because the aggregate alone cannot prove which readings it contains.
- The native backup is a consistent SQLite snapshot made in a Room transaction. Its public format has Solar 3 table names and version 3. Round trips into the preview are covered by an instrumentation test. Restoring a preview backup into the original app is outside this migration path.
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

## Reproducing the storage checks

Run from `native/` with a disposable emulator connected.

```sh
./gradlew :app:testDebugUnitTest --tests solar.preview.HistoryTest
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=solar.preview.StoreTest
```

`app/src/androidTest/assets/legacy.sql` is a logical dump from a synthetic Solar 3 SQLite backup generated by the .NET repository. The three LAB samples end at `2026-12-16T04:59:57.377Z`, which is `2026-12-15 23:59:57.377` in Bogotá. The store test checks the original milliseconds after reopening, gaps and crossings, aggregate and raw retention, migration, backup round trips, import rollback and duplicate handling. These checks exercise storage on synthetic inputs. They do not validate physical Bluetooth equipment, Android's document provider UI or an in-place production update.
