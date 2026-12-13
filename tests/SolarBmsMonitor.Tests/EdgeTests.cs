using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.Core.Calculations;
using SolarBmsMonitor.Protocol.PaceEx;

namespace SolarBmsMonitor.Tests;

public sealed class EdgeTests
{
    [Fact]
    public void SlowRequestsDoNotAccumulate()
    {
        var c = new Cadence();
        c.Record(false, 0, 2500, true);
        Assert.True(c.CellsDue(2500));
        c.Record(true, 2500, 5300, true);
        Assert.Equal(0, c.Wait(5300));
        c.Record(false, 5300, 8200, false);
        Assert.True(c.NextSystem > 8200);
        Assert.True(c.Wait(8200) > 0);
        var lag = c.NextSystem - 5300;
        long previous = 0;
        for (int i = 0; i < 15; i++)
        {
            long start = previous = c.NextSystem;
            c.Record(false, start, start + 50, true);
        }
        Assert.True(lag > 1000);
        Assert.Equal(1000, c.NextSystem - previous);
    }

    [Fact]
    public async Task CancellationAndOfflineRestore()
    {
        var path = Path.GetTempFileName();
        using var repo = new SqliteBatteryRepository(path);
        using var cancellation = new CancellationTokenSource();
        cancellation.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() =>
            repo.InitializeAsync(cancellation.Token)
        );
        await repo.InitializeAsync(default);
        await Assert.ThrowsAsync<InvalidDataException>(() =>
            repo.RestoreAsync(Path.GetTempFileName(), path + ".recovery")
        );
        Assert.Empty(
            await repo.RangeAsync("missing", 24, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())
        );
    }

    [Fact]
    public void MissingThermistorDoesNotShiftMosfetOrAmbient()
    {
        // Synthetic 8S frame with an absent second probe.
        var bytes = new byte[47];
        bytes[0] = 0x9a;
        bytes[3] = 10;
        bytes[4] = 2;
        bytes[7] = 36;
        bytes[11] = 8;
        for (int i = 0; i < 8; i++)
        {
            bytes[12 + i * 4] = 12;
            bytes[13 + i * 4] = 240;
            if (i == 1)
                continue;
            bytes[14 + i * 4] = 11;
            bytes[15 + i * 4] = (byte)(180 + i);
        }
        bytes[^1] = 0x9d;
        var crc = PaceExCrc.Compute(bytes.AsSpan(0, bytes.Length - 3));
        bytes[^3] = (byte)(crc >> 8);
        bytes[^2] = (byte)crc;
        var assembler = new PaceExFrameAssembler();
        var time = DateTimeOffset.UnixEpoch;
        var warnings = new List<string>();
        for (int i = 0; i < 2; i++)
        {
            var frames = assembler.Append(
                bytes,
                time.AddSeconds(i * 4),
                TimeSpan.FromSeconds(2),
                warnings.Add
            );
            Assert.True(PaceExParser.TryParseCells(Assert.Single(frames), out var cells, out _));
            Assert.Equal([26.5, null, 26.7, 26.8, 26.9, 27.0], cells!.Sensors);
        }
        Assert.Empty(warnings);
    }

    [Fact]
    public void ChargeAndDischargeForecastsUseDifferentTargets()
    {
        var charging = Forecast.Estimate(75, 25, 8, [1000], 250);
        Assert.True(charging.Charging);
        Assert.Equal(2, charging.Hours);
        var discharge = Forecast.Estimate(75, 25, 8, [-1000], 500);
        Assert.False(discharge.Charging);
        Assert.Equal(4000d / 900, discharge.Hours!.Value, 6);
        Assert.Null(Forecast.Estimate(75, 25, 8, [0], null).Hours);
    }
}
