using System.Globalization;

namespace SolarBmsMonitor.App.Converters;

public sealed class LocalTimeConverter : IValueConverter
{
    public object Convert(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        value is DateTimeOffset instant
            ? LocalClock.Format(instant, TimeZoneInfo.Local, parameter as string == "events")
            : "—";

    public object ConvertBack(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}
