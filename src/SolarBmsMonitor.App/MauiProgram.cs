using Microsoft.Extensions.Logging;
using Microsoft.Maui.Handlers;
using SolarBmsMonitor.App.Platforms.Android;
using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.App.ViewModels;
using SolarBmsMonitor.Core.Services;

namespace SolarBmsMonitor.App;

public static class MauiProgram
{
    public static MauiApp CreateMauiApp()
    {
        // An unset minimum must stay zero. On some Android runtimes a
        // saturated pixel conversion overrides even an exact measure spec.
        ViewHandler.ViewMapper.AppendToMapping(nameof(IView.MinimumHeight), (handler, view) =>
        {
            if (handler.PlatformView is global::Android.Views.View native && native.MinimumHeight > 1000000)
                native.SetMinimumHeight(0);
        });
        ViewHandler.ViewMapper.AppendToMapping(nameof(IView.MinimumWidth), (handler, view) =>
        {
            if (handler.PlatformView is global::Android.Views.View native && native.MinimumWidth > 1000000)
                native.SetMinimumWidth(0);
        });
        var builder = MauiApp.CreateBuilder();
        builder
            .UseMauiApp<App>()
            .ConfigureMauiHandlers(handlers => handlers.AddHandler<ContentPage, ViewportPageHandler>())
            .ConfigureFonts(fonts =>
            {
                fonts.AddFont("OpenSans-Regular.ttf", "OpenSansRegular");
                fonts.AddFont("OpenSans-Semibold.ttf", "OpenSansSemibold");
                fonts.AddFont("FontAwesomeSolid.ttf", "FontAwesomeSolid");
                fonts.AddFont("FontAwesomeBrands.ttf", "FontAwesomeBrands");
            });

#if DEBUG
        builder.Logging.AddDebug();
#endif

        builder.Services.AddSingleton<IBleMonitorService, AndroidBleMonitorService>();
        builder.Services.AddSingleton<IBatteryRepository>(_ => new SqliteBatteryRepository(Path.Combine(FileSystem.AppDataDirectory, "solar-bms-monitor.db3")));
        builder.Services.AddSingleton<IExportService, LocalExportService>();
        builder.Services.AddSingleton<MonitorViewModel>();
        builder.Services.AddSingleton<AppShell>();
        builder.Services.AddSingleton<DevicesPage>();
        builder.Services.AddSingleton<DashboardPage>();
        builder.Services.AddSingleton<HistoryPage>();
        builder.Services.AddSingleton<DiagnosticsPage>();
        builder.Services.AddSingleton<InfoPage>();

        return builder.Build();
    }
}
