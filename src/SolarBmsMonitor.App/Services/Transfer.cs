using System.Globalization;
using System.Text.Json;
using SQLite;

namespace SolarBmsMonitor.App.Services;

public sealed partial class SqliteBatteryRepository
{
    private static readonly string[] tables =
    [
        "snapshots",
        "archive",
        "devices",
        "diagnostics",
        "connection_sessions",
        "battery_events",
        "flows",
    ];

    public async Task RestoreAsync(string path, string recovery)
    {
        using var source = new SQLiteConnection(path, SQLiteOpenFlags.ReadOnly);
        if (
            source.ExecuteScalar<string>("PRAGMA integrity_check") != "ok"
            || source.ExecuteScalar<int>("PRAGMA user_version") != 3
            || source.ExecuteScalar<int>(
                "SELECT count(*) FROM sqlite_master WHERE type='table' AND name IN ('snapshots','archive','devices','diagnostics','connection_sessions','battery_events')"
            ) != 6
        )
            throw new InvalidDataException("Copia de Solar 3 no válida");
        await BackupAsync(recovery);
        await _database.ExecuteAsync("ATTACH DATABASE ? AS saved", path);
        try
        {
            await _database.RunInTransactionAsync(db =>
            {
                foreach (var table in tables)
                {
                    db.Execute($"DELETE FROM main.{table}");
                    var columns = string.Join(
                        ",",
                        db.GetTableInfo(table).Select(column => $"[{column.Name}]")
                    );
                    db.Execute(
                        $"INSERT INTO main.{table} ({columns}) SELECT {columns} FROM saved.{table}"
                    );
                }
                db.Execute(
                    "UPDATE connection_sessions SET EndedUnixMilliseconds=?,EndReason='Restaurada' WHERE EndedUnixMilliseconds IS NULL",
                    DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                );
            });
        }
        finally
        {
            await _database.ExecuteAsync("DETACH DATABASE saved");
        }
    }

    public async Task ExportAsync(string path, string device, bool csv)
    {
        await using var writer = new StreamWriter(path);
        await writer.WriteAsync(
            csv
                ? "utc_ms,soc,volts,amps,watts,ah,max_c,delta_mv,in_wh,out_wh,coverage_ms,cells,sensors\n"
                : "["
        );
        long id = 0;
        while (true)
        {
            var rows = await _database.QueryAsync<SnapshotRow>(
                "SELECT * FROM snapshots WHERE Id>? AND DeviceId=? ORDER BY Id LIMIT 512",
                id,
                device
            );
            if (rows.Count == 0)
                break;
            foreach (var r in rows)
            {
                if (csv)
                    await writer.WriteLineAsync(
                        string.Create(
                            CultureInfo.InvariantCulture,
                            $"{r.TimestampUnixMilliseconds},{r.StateOfChargePercent},{r.PackVoltageVolts},{r.CurrentAmps},{r.PowerWatts},{r.RemainingCapacityAh},{r.PeakTemp},{r.CellDeltaMillivolts},{r.InWh},{r.OutWh},{r.Covered},\"{r.CellVoltagesJson}\",\"{r.Sensors ?? r.TemperaturesJson}\""
                        )
                    );
                else
                    await writer.WriteAsync((id > 0 ? "," : "") + JsonSerializer.Serialize(r));
                id = r.Id;
            }
        }
        if (!csv)
            await writer.WriteAsync("]");
    }
}
