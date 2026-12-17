using SolarBmsMonitor.App.Converters;

namespace SolarBmsMonitor.Tests;

public class LocalClockTests
{
    [Theory]
    [InlineData(-300, "11/12 21:05:06")]
    [InlineData(330, "12/12 07:35:06")]
    [InlineData(0, "12/12 02:05:06")]
    public void HistoryAndDiagnosticsDisplayTheSameInstant(int minutes, string expected)
    {
        var zone = TimeZoneInfo.CreateCustomTimeZone("test", TimeSpan.FromMinutes(minutes), "test", "test");
        var utc = new DateTimeOffset(2026, 12, 12, 2, 5, 6, 123, TimeSpan.Zero);
        Assert.Equal(expected, LocalClock.Format(utc, zone, false));
        Assert.Equal(expected + ".123", LocalClock.Format(utc.ToOffset(TimeSpan.FromHours(2)), zone, true));
    }
}
