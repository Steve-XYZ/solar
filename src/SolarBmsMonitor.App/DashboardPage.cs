using System.Text.Json;
using SolarBmsMonitor.App.Platforms.Android;
using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.App.ViewModels;
using SolarBmsMonitor.Core.Services;

namespace SolarBmsMonitor.App;

public sealed class DashboardPage : ContentPage
{
    readonly WebView browser = new();
    readonly MonitorViewModel vm;
    readonly SqliteBatteryRepository db;
    readonly AndroidBleMonitorService ble;
    bool ready,
        busy;
    int range = 24,
        generation;
    string? device;
    long lastHistory,
        renderMs,
        measured;
    long? cacheMs;

    public DashboardPage(
        MonitorViewModel model,
        IBatteryRepository repository,
        IBleMonitorService service
    )
    {
        vm = model;
        db = (SqliteBatteryRepository)repository;
        ble = (AndroidBleMonitorService)service;
        db.RawDays = Preferences.Get("days", 2);
        // WebView 66 can use the GPU texture limit instead of the viewport as
        // its bitmap size when recording a hardware canvas on Android 9.
        browser.HandlerChanged += (_, _) =>
        {
            if (!OperatingSystem.IsAndroidVersionAtLeast(29)
                && browser.Handler?.PlatformView is Android.Webkit.WebView native)
            {
                native.SetLayerType(Android.Views.LayerType.Software, null);
            }
        };
        Content = browser;
        browser.Navigating += Navigate;
        browser.Navigated += async (_, e) =>
        {
            if (ready || e.Result != WebNavigationResult.Success)
                return;
            ready = true;
            await RenderAsync();
            try
            {
                var start = Environment.TickCount64;
                await vm.LoadCacheAsync();
                await RenderAsync();
                if (vm.Snapshot != null)
                    cacheMs = Environment.TickCount64 - start;
                await vm.ResumeAsync();
            }
            catch (Exception error)
            {
                await ErrorAsync(error);
            }
        };
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(vm.Snapshot) || e.PropertyName == nameof(vm.IsConnected))
                _ = RenderAsync();
        };
        Dispatcher.StartTimer(TimeSpan.FromSeconds(1), () =>
        {
            _ = RenderAsync();
            return true;
        });
        Loaded += async (_, _) =>
        {
            if (browser.Source != null)
                return;
            try
            {
                var html = await ReadAsync("index.html");
                browser.Source = new HtmlWebViewSource
                {
                    Html = html.Replace(
                            "/*css*/",
                            await ReadAsync("solar.css"),
                            StringComparison.Ordinal
                        )
                        .Replace("/*js*/", await ReadAsync("solar.js"), StringComparison.Ordinal),
                };
            }
            catch (Exception e)
            {
                await DisplayAlertAsync("Solar Master", e.Message, "Cerrar");
            }
        };
    }

    static async Task<string> ReadAsync(string name)
    {
        await using var stream = await FileSystem.OpenAppPackageFileAsync(name);
        using var reader = new StreamReader(stream);
        return await reader.ReadToEndAsync();
    }

    public Task SelectAsync(int index) => browser.EvaluateJavaScriptAsync($"tab({index})");

    Task<string> ErrorAsync(Exception error) =>
        browser.EvaluateJavaScriptAsync($"notice({JsonSerializer.Serialize(error.Message)})");

    async Task RenderAsync()
    {
        if (!ready || busy || vm.Suspended)
            return;
        busy = true;
        try
        {
            var s = vm.Snapshot;
            if (device != s?.DeviceId)
            {
                device = s?.DeviceId;
                lastHistory = 0;
                generation++;
            }
            var publish = ble.LastPublish;
            var payload = new
            {
                s,
                renderMs,
                cacheMs,
                forecast = vm.Prediction,
                vm.Reserve,
                vm.IsConnected,
                vm.IsConnecting,
                vm.StatusMessage,
                name = Preferences.Get("name", ""),
                auto = Preferences.Get("auto", false),
                dark = Preferences.Get(
                    "dark",
                    Application.Current?.RequestedTheme == AppTheme.Dark
                ),
                bg = MonitorService.Active,
                db.RawDays,
                db.WriteMs,
                metrics = ble.Metrics(),
                rssi = vm.SelectedDevice?.Rssi,
            };
            await browser.EvaluateJavaScriptAsync($"live({JsonSerializer.Serialize(payload)})");
            if (publish > 0 && vm.IsConnected && publish != measured)
            {
                renderMs = Environment.TickCount64 - publish;
                measured = publish;
            }
            if (
                device != null
                && (lastHistory == 0 || Environment.TickCount64 - lastHistory >= 30000)
            )
            {
                lastHistory = Environment.TickCount64;
                _ = HistoryAsync(device, ++generation);
            }
        }
        catch (Exception e)
        {
            System.Diagnostics.Debug.WriteLine(e);
        }
        finally
        {
            busy = false;
        }
    }

    async Task HistoryAsync(string id, int version)
    {
        try
        {
            var now = DateTimeOffset.Now;
            var start = Environment.TickCount64;
            var series = await db.RangeAsync(id, range, now.ToUnixTimeMilliseconds());
            var elapsed = Environment.TickCount64 - start;
            var hours = await db.HoursAsync(id, now.AddDays(-91).ToUnixTimeMilliseconds());
            var life = await db.RangeAsync(id, 0, now.ToUnixTimeMilliseconds());
            var flows = await db.FlowsAsync(
                id,
                range == 0 ? 0 : now.AddHours(-range).ToUnixTimeMilliseconds()
            );
            var size = await db.SizeAsync();
            if (version != generation)
                return;
            vm.HistoricalLoad = hours
                .Where(h =>
                    h.C > 600000
                    && h.O > 0
                    && DateTimeOffset.FromUnixTimeMilliseconds(h.T).LocalDateTime.Hour == now.Hour
                )
                .Select(h => (double?)(h.O * 3600000 / h.C))
                .Average();
            var json = await Task.Run(() =>
                JsonSerializer.Serialize(
                    new
                    {
                        series,
                        flows,
                        range,
                        elapsed,
                        size,
                        total = life.Any(h => h.C > 0) ? (double?)life.Sum(h => h.O) : null,
                        input = life.Any(h => h.C > 0) ? (double?)life.Sum(h => h.I) : null,
                        hours = hours.Select(h => new object[] { h.T, h.I, h.O, h.C }),
                    }
                )
            );
            if (version == generation)
                await browser.EvaluateJavaScriptAsync($"historyData({json})");
        }
        catch (Exception e)
        {
            await ErrorAsync(e);
        }
    }

    async void Navigate(object? sender, WebNavigatingEventArgs e)
    {
        if (!e.Url.StartsWith("solar:", StringComparison.Ordinal))
        {
            e.Cancel = ready;
            return;
        }
        e.Cancel = true;
        try
        {
            var parts = e.Url[6..].Trim('/').Split('/');
            int arg = parts.Length == 2 && int.TryParse(parts[1], out var n) ? n : 0;
            var shell = (AppShell)Shell.Current;
            switch (parts[0])
            {
                case "scan":
                    vm.CancelRetry();
                    await shell.ShowConnectionAsync();
                    break;
                case "refresh":
                    vm.RefreshTelemetryCommand.Execute(null);
                    break;
                case "disconnect":
                    vm.DisconnectCommand.Execute(null);
                    break;
                case "diagnostics":
                    await shell.ShowDiagnosticsAsync();
                    break;
                case "info":
                    await shell.ShowInfoAsync();
                    break;
                case "recent":
                    await shell.ShowHistoryAsync();
                    break;
                case "auto":
                    Preferences.Set("auto", arg == 1);
                    if (arg == 0)
                        vm.CancelRetry();
                    break;
                case "dark":
                    Preferences.Set("dark", arg == 1);
                    Application.Current!.UserAppTheme = arg == 1 ? AppTheme.Dark : AppTheme.Light;
                    break;
                case "reserve":
                    vm.Reserve = Math.Clamp(arg, 0, 100);
                    Preferences.Set("reserve", vm.Reserve);
                    break;
                case "days":
                    db.RawDays = Math.Clamp(arg, 2, 30);
                    Preferences.Set("days", db.RawDays);
                    break;
                case "bg":
                    if (arg == 0)
                        MonitorService.Stop();
                    else if (vm.IsConnected)
                    {
                        if (
                            OperatingSystem.IsAndroidVersionAtLeast(33)
                            && await Permissions.RequestAsync<Permissions.PostNotifications>()
                                != PermissionStatus.Granted
                        )
                            throw new InvalidOperationException(
                                "Permite las notificaciones para continuar"
                            );
                        MonitorService.Start(vm);
                    }
                    break;
                case "range" when arg is 1 or 6 or 24 or 168 or 720 or 2160 or 0:
                    range = arg;
                    if (device != null)
                        await HistoryAsync(device, ++generation);
                    break;
                case "backup":
                case "csv":
                case "json":
                    await db.InitializeAsync(default);
                    string ext = parts[0] == "backup" ? "db3" : parts[0];
                    string file = Path.Combine(
                        FileSystem.CacheDirectory,
                        $"Solar-{DateTime.Now:yyyyMMdd-HHmmss}.{ext}"
                    );
                    if (ext == "db3")
                        await db.BackupAsync(file);
                    else if (device != null)
                        await db.ExportAsync(file, device, ext == "csv");
                    else
                        throw new InvalidOperationException("Sin datos para exportar");
                    await Share.RequestAsync(
                        new ShareFileRequest("Guardar archivo", new ShareFile(file))
                    );
                    break;
                case "restore":
                    if (vm.IsConnected || vm.IsConnecting)
                        throw new InvalidOperationException("Desconecta antes de restaurar");
                    vm.CancelRetry();
                    Preferences.Set("auto", false);
                    var picked = await FilePicker.PickAsync();
                    if (
                        picked == null
                        || !await DisplayAlertAsync(
                            "¿Restaurar copia?",
                            "Se reemplazará el historial local. Se guardará la base anterior en el almacenamiento privado.",
                            "Restaurar",
                            "Cancelar"
                        )
                    )
                        break;
                    var path = Path.Combine(FileSystem.CacheDirectory, "import.db3");
                    await using (var stream = await picked.OpenReadAsync())
                    await using (var dest = File.Create(path))
                        await stream.CopyToAsync(dest);
                    await db.InitializeAsync(default);
                    await db.RestoreAsync(
                        path,
                        Path.Combine(
                            FileSystem.AppDataDirectory,
                            $"anterior-{DateTime.UtcNow.Ticks}.db3"
                        )
                    );
                    Preferences.Remove("device");
                    Preferences.Remove("name");
                    await DisplayAlertAsync(
                        "Copia restaurada",
                        "Vuelve a abrir Solar Master.",
                        "Cerrar"
                    );
                    Application.Current?.Quit();
                    break;
            }
            await RenderAsync();
        }
        catch (Exception error)
        {
            await ErrorAsync(error);
        }
    }
}
