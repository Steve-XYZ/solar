using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.Core.Calculations;
using SolarBmsMonitor.Core.Models;
using SQLite;

namespace SolarBmsMonitor.Tests;

public sealed class ArchiveTests
{
    [Fact]
    public void BackgroundRequiresBothServiceAndConnection()
    {
        Assert.False(MonitoringPolicy.KeepConnection(true, false));
        Assert.False(MonitoringPolicy.KeepConnection(false, true));
        Assert.True(MonitoringPolicy.KeepConnection(true, true));
        var now = DateTimeOffset.UtcNow;
        var ttl = TimeSpan.FromSeconds(6);
        Assert.False(MonitoringPolicy.Fresh(now, null, false, ttl));
        Assert.False(MonitoringPolicy.Fresh(now, now, true, ttl));
        Assert.False(MonitoringPolicy.Fresh(now, now - ttl, false, ttl));
        Assert.True(MonitoringPolicy.Fresh(now, now, false, ttl));
    }

    [Fact]
    public void ReconnectsStopUntilStable()
    {
        var b = new ReconnectBudget();
        foreach (int delay in new[] { 3, 6, 12 })
        {
            b.Observe(0);
            Assert.Equal(TimeSpan.FromSeconds(delay), b.AfterLoss(100));
        }
        Assert.Null(b.AfterLoss(101));
        b.Observe(200);
        b.Observe(60200);
        Assert.Equal(TimeSpan.FromSeconds(3), b.AfterLoss(60300));
    }

    static BatterySnapshot Sample(DateTimeOffset t, double p) =>
        new(
            t,
            "a",
            50,
            98,
            26,
            p / 26,
            p,
            150,
            null,
            300,
            12,
            [3.2, 3.3],
            [24],
            100,
            ChargeState.Unknown,
            [],
            DataQuality.Valid,
            false
        );

    [Fact]
    public async Task BatchesAndRecovers()
    {
        var path = Path.GetTempFileName();
        using var store = new SqliteBatteryRepository(path);
        var now = DateTimeOffset.FromUnixTimeMilliseconds(
            DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - 10000
        );
        await store.BeginSessionAsync("a", now, default);
        await Task.WhenAll(
            new[] { 0, 1, 1, 0, 2 }.Select(i =>
                store.SaveSnapshotIfSignificantAsync(
                    Sample(now.AddSeconds(i), i == 0 ? 3600 : -3600) with
                    {
                        CellsAt = now,
                        Sensors = [22, null, 24],
                    },
                    default
                )
            )
        );
        var latest = Assert.Single(await store.GetRecentSnapshotsAsync("a", 1, null, default));
        Assert.Equal(now, latest.CellsAt);
        Assert.Equal([22, null, 24], latest.Sensors);
        await store.EndSessionAsync("a", now.AddSeconds(3), "fin", default);
        await store.BeginSessionAsync("a", now.AddSeconds(4), default);
        await store.SaveSnapshotIfSignificantAsync(Sample(now.AddSeconds(4), 3600), default);
        foreach (var range in new[] { 1, 6, 24, 168, 720, 2160, 0 })
        {
            var points = await store.RangeAsync(
                "a",
                range,
                DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            );
            Assert.Equal(4, points.Sum(p => p.N));
            Assert.Equal(.25, points.Sum(p => p.I), 6);
            Assert.Equal(1.25, points.Sum(p => p.O), 6);
            Assert.Equal(2000, points.Sum(p => p.C));
            Assert.Equal(3.3, points[0].X1!.Value, 5);
        }
        var flows = await store.FlowsAsync("a", 0);
        Assert.Equal(2, flows.Count);
        Assert.Equal(1.25, flows[0].WattHours);
        Assert.Equal(.25, flows[1].WattHours);
        var copy = path + ".copy";
        await store.BackupAsync(copy);
        await store.EndSessionAsync("a", now.AddSeconds(5), "fin", default);
        await store.RestoreAsync(copy, path + ".recovery");
        Assert.True(await store.SizeAsync() > 0);
        using var db = new SQLiteConnection(copy);
        SqliteBatteryRepository.Prune(db, now.AddDays(400).ToUnixTimeMilliseconds(), 2);
        Assert.Equal(1, db.ExecuteScalar<int>("select count(*) from snapshots"));
        Assert.Equal(4, db.ExecuteScalar<int>("select sum(N0) from archive"));
    }

    [Fact]
    public void Timing()
    {
        var c = new Cadence();
        c.Record(false, 0, 100, true);
        Assert.True(c.CellsDue(100));
        c.Record(true, 100, 250, true);
        Assert.Equal(750, c.Wait(250));
        c.Record(false, 1000, 2000, false);
        Assert.True(c.NextSystem >= 3000);
    }

    [Fact]
    public void Energy()
    {
        Assert.Equal(new EnergySlice(.25, 2.25, 4000), EnergySlice.Between(1800, -5400, 4000));
        foreach (var ms in new[] { -1, 0, 10001 })
            Assert.Equal(default, EnergySlice.Between(1, 1, ms));
        Assert.Equal(default, EnergySlice.Between(double.NaN, 1, 500));
    }

    [Fact]
    public void ForecastUsesReserve()
    {
        var f = Forecast.Estimate(60, 10, 8, [-1000], null);
        Assert.Equal(4, f.Hours);
        Assert.True(f.Low < f.Hours && f.High > f.Hours);
        Assert.Null(Forecast.Estimate(60, 10, 8, [], null).Hours);
    }
}
