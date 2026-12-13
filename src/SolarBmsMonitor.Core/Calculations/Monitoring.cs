namespace SolarBmsMonitor.Core.Calculations;

public readonly record struct EnergySlice(double InWh, double OutWh, long CoveredMs)
{
    public static EnergySlice Between(double? a, double? b, long ms)
    {
        if (
            a is not double x
            || b is not double y
            || !double.IsFinite(x)
            || !double.IsFinite(y)
            || ms is <= 0 or > 10000
        )
            return default;
        var span = TimeSpan.FromMilliseconds(ms);
        return new(
            BatteryCalculations.IncomingEnergyKilowattHours(x, y, span) * 1000,
            BatteryCalculations.IncomingEnergyKilowattHours(-x, -y, span) * 1000,
            ms
        );
    }
}

public sealed class Cadence
{
    private double latency;
    private int systemFailures;
    private int cellFailures;
    public long NextSystem { get; private set; }
    public long NextCells { get; private set; }

    public bool CellsDue(long now) =>
        now >= NextCells && NextSystem != 0 && (now < NextSystem || NextCells < NextSystem);

    public long Wait(long now) => Math.Max(0, Math.Min(NextSystem, NextCells) - now);

    public void Record(bool cells, long start, long end, bool ok)
    {
        latency = 0.75 * latency + 0.25 * Math.Max(0, end - start);
        ref int failures = ref (cells ? ref cellFailures : ref systemFailures);
        failures = ok ? 0 : Math.Min(4, failures + 1);
        // After a malformed reply, pause even if another group became due while waiting.
        if (!ok)
        {
            NextSystem = Math.Max(NextSystem, end + 500);
            NextCells = Math.Max(NextCells, end + 500);
        }
        long interval = (long)
            Math.Clamp(Math.Max(1000, latency * 1.6) * (1 << failures), 1000, 16000);
        if (cells)
            NextCells = Math.Max(end + 50, start + interval * 3);
        else
            NextSystem = Math.Max(end + 50, start + interval);
    }
}

public sealed record Forecast(
    double Usable,
    double? Hours,
    double? Low,
    double? High,
    string Confidence
)
{
    public bool? Charging { get; init; }

    public static Forecast Estimate(
        double soc,
        double reserve,
        double kwh,
        IReadOnlyList<double> recent,
        double? usual
    )
    {
        double usable = Math.Max(0, soc - reserve) * kwh / 100;
        if (recent.Count == 0)
            return new(usable, null, null, null, "Sin lecturas recientes");
        double mean = recent.Average();
        bool charging = mean > 0;
        double watts = Math.Abs(mean);
        if (watts < 10)
            return new(usable, null, null, null, "En reposo");
        double spread = Math.Sqrt(recent.Average(x => Math.Pow(x - mean, 2)));
        if (!charging && usual is > 0)
            watts = watts * .8 + usual.Value * .2;
        var wh = 1000 * (charging ? (100 - soc) * kwh / 100 : usable);
        double variability = Math.Clamp(spread / watts, recent.Count < 10 ? .35 : .1, .8);
        return new(
            usable,
            wh / watts,
            wh / watts / (1 + variability),
            wh / watts / (1 - variability),
            variability > .25 ? "Baja · carga variable o pocos datos" : "Media · potencia estable"
        )
        { Charging = charging };
    }
}

public sealed class ReconnectBudget
{
    private int failures;
    private long? since;

    public void Reset()
    {
        failures = 0;
        since = null;
    }

    public void Observe(long now)
    {
        since ??= now;
        if (now - since >= 60000)
            failures = 0;
    }

    public TimeSpan? AfterLoss(long now)
    {
        if (since.HasValue && now < since.Value)
            Reset();
        since = null;
        return failures >= 3 ? null : TimeSpan.FromSeconds(3 << failures++);
    }
}

public static class MonitoringPolicy
{
    public static bool KeepConnection(bool connected, bool serviceActive) =>
        connected && serviceActive;

    public static bool Fresh(
        DateTimeOffset now,
        DateTimeOffset? timestamp,
        bool stale,
        TimeSpan limit
    ) => !stale && timestamp is { } t && t <= now && now - t < limit;
}
