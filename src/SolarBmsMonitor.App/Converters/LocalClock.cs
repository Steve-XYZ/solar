using System.Globalization;

namespace SolarBmsMonitor.App.Converters;

internal static class LocalClock
{
    public static string Format(DateTimeOffset instant, TimeZoneInfo zone, bool milliseconds) =>
        TimeZoneInfo.ConvertTime(instant, zone).ToString(
            milliseconds ? "dd/MM HH:mm:ss.fff" : "dd/MM HH:mm:ss",
            CultureInfo.InvariantCulture
        );
}
