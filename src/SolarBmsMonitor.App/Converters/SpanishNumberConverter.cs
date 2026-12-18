using System.Globalization;

namespace SolarBmsMonitor.App.Converters;

public sealed class SpanishNumberConverter : IValueConverter
{
    public object Convert(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        value is double number
            ? number.ToString(parameter as string, CultureInfo.GetCultureInfo("es-ES"))
            : "—";

    public object ConvertBack(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}
