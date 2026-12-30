# Solar Master architecture

## Native Android

The [Android Studio project](../native/README.md) builds Solar Master 4. The main sources live under [solar.master](../native/app/src/main/java/solar/master). Data stays on the phone.

| Responsibility | Implementation |
|---|---|
| Launch and UI | `MainActivity` starts Compose. `Solar` collects lifecycle-aware flows and manages navigation through Resumen, Energía, Celdas and Sistema. `StartupGuard` offers recovery if a previous launch stopped before the first dashboard frame and history query. |
| Session and lifecycle | The application-scoped `SolarModel` owns one `BleSession`. It serializes connection attempts, retries, polling and teardown. Rotation retains the session. Stopping the activity closes the link unless the user opted into foreground monitoring for an established connection. |
| Bluetooth | `AndroidBleTransport` handles scanning and GATT callbacks. `PaceQuery` restricts requests to the two [fixed read frames](../native/BLE.md). A connection without the verified profile can expose diagnostics only. System and cell readings have independent freshness checks. |
| Storage | `Store` commits readings, aggregates and measured energy intervals together using Room. `EnergyDb` registers schema migrations. UTC milliseconds remain unchanged in storage. Dashboard and history use the phone’s local time. [Storage and import details](../native/STORAGE.md) |
| Display and calculations | `Snapshot` distinguishes live, stale and saved readings. The dashboard suppresses stale estimates. Chart queries retain gaps. Calculator inputs describe a scenario and never become equipment commands. [Formulas and coverage](../native/PARITY.md) |

## Boundaries to preserve

- Keep test data and fake radios in the test and host harnesses. Use the [emulator and host tests](../native/README.md#build-and-verify) for changes to the app. A simulator cannot establish [physical compatibility](hardware-validation.md).
- Keep the native package, database and preferences separate from Solar 3 and older previews. Users explicitly choose backup copies. Room upgrades cover native databases only. When changing the schema, commit its generated JSON, register the migration and test reopening existing data.
- The legacy update tooling targets the existing .NET identity and key. A new production installation or upgrade path requires separate approval and verification.

## Legacy .NET MAUI implementation

The remaining sections describe Solar 3.x, retained for [maintenance and recovery](updates.md).

### Components

`Core` owns the models, connection rules, sampling schedule, forecasting and energy integration. `Protocol.PaceEx` validates and decodes frames independently of Android. `App` connects .NET MAUI, native Android Bluetooth and sqlite-net-pcl. Repository tests run the production persistence code against temporary databases.

The main MAUI page loads HTML, CSS and JavaScript bundled under `Resources/Raw`. The content policy blocks external resources. The native `Navigating` handler intercepts `solar://` actions and dispatches only recognized commands. The page receives JSON and has no direct access to GATT or SQLite. The connection view shares the dashboard's theme, type scale and back navigation. Information, recent readings and diagnostics use native XAML pages.

Opening the connection view never disconnects an active session. Android owns discovery, permission requests and GATT. The view can select a numeric result key from the current scan. The native handler validates that key and resolves the device. Scan batches invalidate previous keys. RSSI updates replace the device in place to keep the tap target stationary. The Back action cancels pending scans and restores the previous tab and scroll position. A successful connection returns to the dashboard.

The forecast includes the direction of its recent power average. The dashboard withholds the estimate when the current charge state disagrees with that direction, when idle or when the system reading has expired. Stale cell data cannot trigger a live spread warning.

The old Microcharts implementation used categories, limited queries to 1,000 rows and lacked time-based inspection and min/max envelopes. The local Canvas renderer supports proportional millisecond axes, touch inspection, zoom, pan, gaps and extrema without an additional charting dependency.

### BLE acquisition

The app limits scan duration and can reconnect directly by device ID with consent. It requests high connection priority during setup, requests an MTU of 247 and returns to balanced priority. Android determines the negotiated parameters. Solar requires service FFF0 and checks FFF1, FFF2 and the CCCD against the [expected profile](protocol-discovery.md).

Separate gates serialize sessions, GATT operations and queries. Callbacks check GATT identity. After a query timeout, the app ends the connection because a late response of the same type carries no request ID.

The scheduler uses monotonic `TickCount64`. It schedules from the previous start, leaves time after slow responses and avoids queued requests. An exponential latency average and failure penalties adjust the initial targets of one second for system data and three seconds for cells and temperatures. System data publishes before the cell request. Manual refreshes share one pending signal. Fragments expire after two seconds. The transport formats hexadecimal strings only during capture.

The view tracks `Timestamp` and `CellsAt` separately. A cell response updates the display immediately and joins the next system record, avoiding duplicate power integration. Averages exclude previously counted cells. The last cell response can be lost if the connection drops before the next system record. The display marks system readings stale after six seconds and cell readings after ten.

The transport limits connection attempts to three. Automatic reconnection waits 3, 6 and 12 seconds after a loss. One minute of data resets the retry budget. An explicit disconnect cancels reconnection. Stopping the window disconnects BLE unless the optional `connectedDevice` foreground service is active. The service is private, updates its notification every five seconds and does not restart after process death. It holds no CPU wake lock. Doze can interrupt collection.

### Storage and retention

SQLite uses write-ahead logging, schema `user_version` 3 and composite indexes on device/time and session/time. Migration extends existing tables and generates aggregates once. It preserves legacy 2.x rows and leaves unobserved energy unknown. Design capacity recorded before 3.0 may reflect payload offset 13. Restarting marks previously open sessions as interrupted.

A queue of up to 128 entries batches writes over 1.05 seconds. Each transaction writes readings, session energy, charge and discharge intervals, and three aggregate resolutions. An abrupt process exit can lose the pending batch. Cleanup runs on writes at most once an hour. Diagnostics expire after seven days.

| Resolution | Retention | Chart ranges |
|---|---|---|
| Raw | 2, 7 or 30 days plus the last record per device | 1 h, 6 h |
| 1 minute | 90 days | 24 h, 7 days |
| 15 minutes | 365 days | 30 days, 90 days |
| 1 hour | Indefinite | Lifetime |

Each field stores a sum, count, minimum and maximum. Averages use sample counts as weights. Buckets also retain first and last timestamps, energy in each direction and milliseconds covered. Further downsampling groups by time. The query rounds the start down to the first bucket boundary. A gap within a reduced bucket may appear as partial coverage.

### Calculations

- **Power and energy.** Power in watts equals volts times amps. Within a session, the integrator uses trapezoids for positive intervals up to ten seconds. A linear zero crossing splits the interval into two triangles. Duplicate or older readings never advance the accumulator. Energy belongs to the ending timestamp, introducing up to ten seconds of uncertainty at day boundaries. The calendar groups UTC hourly buckets by their local start time.
- **Equivalent full cycles.** Divide observed discharge by 7.68 kWh. Direction changes, gaps and reconnections split sessions. A discharge session alone cannot confirm grid status.
- **Usable energy.** Subtract reserve from SOC, clamp at zero, divide by 100, multiply by full capacity in Ah and 25.6 V, then divide by 1,000 for kWh. The fallback is 300 Ah.
- **Forecast.** Use up to 30 recent readings in the same direction. When historical discharge for that hour exists, the runtime model weights recent average power at 80% and historical power at 20%. Charging estimates run to 100%. No estimate appears below 10 W. The range uses bounded relative deviation, with a 35% minimum for fewer than ten readings. Its confidence is qualitative.
- **Advisories.** The dashboard flags 45 °C, 30 mV, power changes over 250 W between the last three readings and the preceding seven, and negative cell deviations over 15 mV in at least five intervals and over 25% of the range. The last rule depends on chart resolution. These thresholds have no protection function.

### Android rendering and recovery

A `NavigationPage` hosts the dashboard and stacks auxiliary XAML pages. Four tabs share one WebView. Its bounds account for system bars, cutouts and the keyboard. On the API 28 emulator, both Shell and NavigationPage reported 16,777,215 pixels per axis inside a 480 × 856 frame. WebView 66 attempted a 256 MiB bitmap. Version 3.0.1 constrains page measurements to the Android fragment and clears saturated native minimum sizes. Check native dimensions, text rows and bottom navigation after layout changes.

The page calls Android's `EvaluateJavascript` with serialized JSON and a bounded callback wait. The document allows only embedded scripts and styles and requires no `eval`. A startup marker remains until the first successful dashboard update. The [recovery page](updates.md) can open without a WebView or BLE connection.
