using System.Diagnostics;
using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.Core.Calculations;
using SQLite;
using Xunit.Abstractions;

namespace SolarBmsMonitor.Tests;

public sealed class ReplayTests(ITestOutputHelper output)
{
    [Fact]
    public async Task LegacyMigrationAndRangeBenchmark()
    {
        var path = Path.GetTempFileName();
        bool benchmark = Environment.GetEnvironmentVariable("SOLAR_BENCH") == "1";
        int samples = benchmark ? 129600 : 2400;
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        using (var db = new SQLiteConnection(path))
        {
            db.Execute(
                "CREATE TABLE snapshots(Id INTEGER PRIMARY KEY AUTOINCREMENT, DeviceId TEXT,TimestampUnixMilliseconds INTEGER,PowerWatts REAL,CellVoltagesJson TEXT,TemperaturesJson TEXT,AlarmsJson TEXT)"
            );
            db.Execute(
                """
                WITH RECURSIVE series(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM series WHERE n+1<?)
                INSERT INTO snapshots(DeviceId,TimestampUnixMilliseconds,PowerWatts,CellVoltagesJson,TemperaturesJson,AlarmsJson)
                SELECT 'a',?-n*60000,(n%800)-400,'[3.2,3.21,3.22,3.2,3.2,3.2,3.2,3.2]','[25,29]','[]' FROM series
                """,
                samples,
                now
            );
        }
        using var repo = new SqliteBatteryRepository(path);
        var sw = Stopwatch.StartNew();
        await repo.InitializeAsync(default);
        output.WriteLine($"migration {samples} records {sw.ElapsedMilliseconds}ms");
        var legacy = await repo.GetRecentSnapshotsAsync("a", 1000, null, default);
        Assert.Equal(1000, legacy.Count);
        foreach (int range in new[] { -1, 1, 6, 24, 168, 720, 2160, 0 })
        {
            List<double> times = [];
            for (int i = 0; i < (benchmark ? 7 : 1); i++)
            {
                sw.Restart();
                if (range < 0)
                    await repo.GetRecentSnapshotsAsync("a", 1000, null, default);
                else
                {
                    var points = await repo.RangeAsync("a", range, now);
                    if (range == 0)
                    {
                        Assert.Equal(samples, points.Sum(p => p.N));
                        Assert.Equal(0, points.Sum(p => p.C));
                        Assert.Equal(29, points[0].Temp);
                    }
                }
                times.Add(sw.Elapsed.TotalMilliseconds);
            }
            output.WriteLine(
                $"hours {range} median {times.Order().ElementAt(times.Count / 2):F2} ms"
            );
        }
        using var again = new SqliteBatteryRepository(path);
        await again.InitializeAsync(default);
        Assert.Equal(samples, (await again.RangeAsync("a", 0, now)).Sum(p => p.N));
    }

    [Fact]
    public void DeterministicDay()
    {
        var cadence = new Cadence();
        long now = 0,
            systems = 0,
            cells = 0;
        while (now < 86400000)
        {
            now += cadence.Wait(now);
            if (now >= 86400000)
                break;
            var cell = cadence.CellsDue(now);
            var end = now + (cell ? 180 : 120);
            cadence.Record(cell, now, end, true);
            if (cell)
                cells++;
            else
                systems++;
            now = end;
        }
        output.WriteLine(
            $"24 virtual hours system {systems} cells {cells}. Legacy {86400000 / 5300}"
        );
        Assert.InRange(systems, 85000, 86401);
        Assert.InRange(cells, 28000, 28801);
    }
}
