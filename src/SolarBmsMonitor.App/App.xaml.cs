using Microsoft.Extensions.DependencyInjection;
using SolarBmsMonitor.App.ViewModels;
using SolarBmsMonitor.Core.Calculations;
using SolarBmsMonitor.Core.Services;

namespace SolarBmsMonitor.App;

public partial class App : Application
{
    private readonly IServiceProvider _services;
    private IBleMonitorService? _bleService;
    private MonitorViewModel? _viewModel;

    public App(IServiceProvider services)
    {
        InitializeComponent();
        if (Preferences.ContainsKey("dark"))
            UserAppTheme = Preferences.Get("dark", false) ? AppTheme.Dark : AppTheme.Light;

        _services = services;
        global::Android.Runtime.AndroidEnvironment.UnhandledExceptionRaiser += (_, e) =>
        {
            try { StartupRecovery.Failed(e.Exception); }
            catch { /* Never replace the original exception. */ }
        };
    }

    protected override Window CreateWindow(IActivationState? activationState)
    {
        var window = new Window();
        void Recover(string report) =>
            window.Page = StartupRecovery.Page(_services, report, Open);

        void Open()
        {
            StartupRecovery.Begin();
            try
            {
                var shell = _services.GetRequiredService<AppShell>();
                _bleService = _services.GetRequiredService<IBleMonitorService>();
                _viewModel = _services.GetRequiredService<MonitorViewModel>();
                window.Page = shell;
            }
            catch (Exception error)
            {
                StartupRecovery.Failed(error);
                Recover(StartupRecovery.Previous() ?? error.GetType().Name);
            }
        }

        if (StartupRecovery.Previous() is string report)
            Recover(report);
        else
            Open();
        // Android Back can finish the activity while retaining the process and
        // singleton view model. The new window gets Created, not Resumed.
        window.Created += async (_, _) =>
        {
            if (window.Page is AppShell && _viewModel is { Suspended: true })
                await _viewModel.ResumeAsync();
        };
        window.Resumed += async (_, _) =>
        {
            if (window.Page is AppShell && _viewModel != null)
                await _viewModel.ResumeAsync();
        };
        window.Stopped += OnWindowStopped;
        return window;
    }

    private async void OnWindowStopped(object? sender, EventArgs eventArgs)
    {
        try
        {
            if (_viewModel == null || _bleService == null)
                return;
            if (
                MonitoringPolicy.KeepConnection(
                    _viewModel.IsConnected,
                    Platforms.Android.MonitorService.Active
                )
            )
                return;
            _viewModel.Suspended = true;
            _viewModel.CancelRetry();
            _viewModel.CancelActiveOperation();
            await _bleService.DisconnectAsync(CancellationToken.None);
        }
        catch
        {
            // App shutdown must continue; the BLE service still closes GATT in its finally path.
        }
    }
}
