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
    CancellationTokenSource? scan;
    int scanOffset, scanAttempt;
    bool connectionVisible;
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
        // Older WebViews can report Android's unbounded measurement as their
        // preferred size. Only arrange within the visible native content area.
        var viewport = new AbsoluteLayout { SafeAreaEdges = SafeAreaEdges.None };
        global::Android.Views.View? root = null;
        void Resize(object? sender, EventArgs args)
        {
            if (root == null || root.Width <= 0 || root.Height <= 0)
                return;
            var insets = AndroidX.Core.View.ViewCompat.GetRootWindowInsets(root)?.GetInsets(
                AndroidX.Core.View.WindowInsetsCompat.Type.SystemBars()
                    | AndroidX.Core.View.WindowInsetsCompat.Type.DisplayCutout()
                    | AndroidX.Core.View.WindowInsetsCompat.Type.Ime()
            );
            var scale = DeviceDisplay.MainDisplayInfo.Density;
            int x = insets?.Left ?? 0, y = insets?.Top ?? 0;
            // The native navigation bar can retain the status inset after popping a page.
            var consumedTop = Math.Max(0, root.Height - viewport.Height * scale);
            var bounds = new Rect(
                x / scale,
                Math.Max(0, y - consumedTop) / scale,
                (root.Width - x - (insets?.Right ?? 0)) / scale,
                (root.Height - y - (insets?.Bottom ?? 0)) / scale
            );
            if (bounds.Width > 0 && bounds.Height > 0 && AbsoluteLayout.GetLayoutBounds(browser) != bounds)
                AbsoluteLayout.SetLayoutBounds(browser, bounds);
        }
        // Starting at one pixel makes WebView 66 retain a 4x page zoom after resize.
        var display = DeviceDisplay.MainDisplayInfo;
        AbsoluteLayout.SetLayoutBounds(
            browser,
            new Rect(0, 0, display.Width / display.Density, display.Height / display.Density)
        );
        viewport.SizeChanged += Resize;
        viewport.Loaded += (_, _) =>
        {
            root = Platform.CurrentActivity?.FindViewById<global::Android.Views.View>(
                global::Android.Resource.Id.Content
            );
            if (root != null)
                root.LayoutChange += Resize;
            Resize(null, EventArgs.Empty);
        };
        viewport.Unloaded += (_, _) =>
        {
            if (root != null)
                root.LayoutChange -= Resize;
            root = null;
        };
        browser.HandlerChanged += (_, _) =>
        {
            // WebView 66 on Android 9 can render a populated 2D canvas as a blank
            // layer. Keep normal acceleration on newer WebViews.
            if (browser.Handler?.PlatformView is global::Android.Webkit.WebView view
                && global::Android.Webkit.WebView.CurrentWebViewPackage?.VersionName?.StartsWith(
                    "66.", StringComparison.Ordinal
                ) == true)
                view.SetLayerType(global::Android.Views.LayerType.Software, null);
        };
        viewport.Children.Add(browser);
        Content = viewport;
        browser.SetAppThemeColor(BackgroundColorProperty, Color.FromArgb("#F6F9FA"), Color.FromArgb("#09141E"));
        browser.Navigating += Navigate;
        vm.ConnectionSucceeded += (_, _) =>
        {
            if (connectionVisible)
                _ = CloseConnectionAsync(true);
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
                if (DarkTheme)
                    html = html.Replace("<body>", "<body class=\"night\">", StringComparison.Ordinal);
                browser.Source = new HtmlWebViewSource
                {
                    Html = html.Replace(
                            "/*css*/",
                            await ReadAsync("solar.css"),
                            StringComparison.Ordinal
                        )
                        .Replace("/*js*/", await ReadAsync("solar.js"), StringComparison.Ordinal),
                };
                // A local HTML document may not raise Navigated on older WebViews.
                // Start the cache read immediately and retry delivery on the UI timer.
                ready = true;
                var start = Environment.TickCount64;
                await vm.LoadCacheAsync();
                await RenderAsync();
                if (vm.Snapshot != null)
                    cacheMs = Environment.TickCount64 - start;
                if (!vm.Suspended)
                    await vm.ResumeAsync();
            }
            catch (Exception e)
            {
                await DisplayAlertAsync("Solar Master", e.Message, "Cerrar");
            }
        };
    }

    static bool DarkTheme =>
        Preferences.Get("dark", Application.Current?.RequestedTheme == AppTheme.Dark);

    static async Task<string> ReadAsync(string name)
    {
        await using var stream = await FileSystem.OpenAppPackageFileAsync(name);
        using var reader = new StreamReader(stream);
        return await reader.ReadToEndAsync();
    }

    // Android can execute a script directly without the eval wrapper blocked by CSP.
    sealed class ScriptResult : Java.Lang.Object, global::Android.Webkit.IValueCallback
    {
        public readonly TaskCompletionSource<bool> Done = new(TaskCreationOptions.RunContinuationsAsynchronously);

        public void OnReceiveValue(Java.Lang.Object? value) => Done.TrySetResult(value?.ToString() == "true");
    }

    async Task<bool> ScriptAsync(string script)
    {
        // A navigation or Android suspending the renderer can drop a callback.
        // These calls also run from async UI event handlers, which must not throw.
        try
        {
            if (browser.Handler?.PlatformView is not global::Android.Webkit.WebView view
                || !view.IsAttachedToWindow)
                return false;
            var result = new ScriptResult();
            view.EvaluateJavascript(script, result);
            return await result.Done.Task.WaitAsync(TimeSpan.FromSeconds(10));
        }
        catch (Exception e) when (e is TimeoutException or ObjectDisposedException or Java.Lang.IllegalStateException)
        {
            global::Android.Util.Log.Warn("SolarPanel", e.GetType().Name);
            return false;
        }
    }

    protected override bool OnBackButtonPressed()
    {
        if (!connectionVisible)
            return base.OnBackButtonPressed();
        _ = CloseConnectionAsync();
        return true;
    }

    async Task CloseConnectionAsync(bool connected = false)
    {
        connectionVisible = false;
        scan?.Cancel();
        await ScriptAsync(connected ? "closeScanner(true)" : "closeScanner(false)");
    }

    async Task ScanAsync()
    {
        if (!connectionVisible || scan != null || vm.IsConnecting || vm.IsConnected || vm.Suspended)
            return;
        vm.CancelRetry();
        using var source = new CancellationTokenSource();
        scan = source;
        var token = source.Token;
        try
        {
            for (var attempt = 1; attempt <= BleScanRetryPolicy.MaximumAutomaticAttempts; attempt++)
            {
                scanAttempt = attempt;
                // Every rescan invalidates old buttons. The view can only select a
                // result from this scan, never supply an arbitrary BLE address.
                scanOffset += vm.Devices.Count + 1;
                var outcome = await vm.ScanAsync(token);
                if (!BleScanRetryPolicy.ShouldRetry(outcome, attempt))
                {
                    if (outcome == BleScanOutcome.NoDeviceFound)
                        vm.MarkAutomaticScanLimitReached();
                    break;
                }
                await Task.Delay(BleScanRetryPolicy.DelayAfterAttempt(attempt), token);
                if (vm.Suspended || vm.IsConnected || vm.IsConnecting)
                    break;
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        finally
        {
            scan = null;
        }
    }

    Task<bool> ErrorAsync(Exception error) =>
        ScriptAsync($"notice({JsonSerializer.Serialize(error.Message)})");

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
                build = AppInfo.VersionString + " (" + AppInfo.BuildString + ")",
                renderMs,
                cacheMs,
                forecast = vm.Prediction,
                vm.Reserve,
                vm.IsConnected,
                telemetry = vm.GattProfile?.NotificationsEnabled == true,
                vm.IsConnecting,
                scanner = connectionVisible ? new
                {
                    active = scan != null,
                    attempt = scanAttempt,
                    limit = BleScanRetryPolicy.MaximumAutomaticAttempts,
                    outcome = vm.LastScanOutcome?.ToString(),
                    results = vm.Devices.Select((d, i) => new
                    {
                        key = scanOffset + i,
                        d.Name,
                        d.Rssi,
                        remembered = d.DeviceId == Preferences.Get("device", ""),
                    }),
                } : null,
                vm.StatusMessage,
                name = Preferences.Get("name", ""),
                auto = Preferences.Get("auto", false),
                dark = DarkTheme,
                bg = MonitorService.Active,
                db.RawDays,
                db.WriteMs,
                metrics = ble.Metrics(),
                rssi = vm.SelectedDevice?.Rssi,
            };
            if (!await ScriptAsync($"typeof live === 'function' && (live({JsonSerializer.Serialize(payload)}), true)"))
                return;
            StartupRecovery.Ready();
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
            global::Android.Util.Log.Warn("SolarPanel", e.GetType().Name + " " + e.StackTrace);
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
                await ScriptAsync($"historyData({json})");
        }
        catch (Exception e)
        {
            global::Android.Util.Log.Warn("SolarPanel", e.GetType().Name);
            if (version == generation)
                await ScriptAsync("historyFailure()");
        }
    }

    async void Navigate(object? sender, WebNavigatingEventArgs e)
    {
        if (!e.Url.StartsWith("solar:", StringComparison.Ordinal))
        {
            e.Cancel = !e.Url.StartsWith("file:///android_asset/", StringComparison.Ordinal) && e.Url != "about:blank";
            return;
        }
        e.Cancel = true;
        try
        {
            var parts = e.Url[6..].Trim('/').Split('/');
            int arg = parts.Length == 2 && int.TryParse(parts[1], out var n) ? n : 0;
            var shell = (AppShell)Window!.Page!;
            switch (parts[0])
            {
                case "scan":
                    if (connectionVisible)
                        break;
                    connectionVisible = await ScriptAsync("openScanner()");
                    await ScanAsync();
                    break;
                case "rescan":
                    await ScanAsync();
                    break;
                case "back":
                    await CloseConnectionAsync();
                    break;
                case "choose" when connectionVisible && !vm.IsConnected && !vm.IsConnecting:
                    var index = arg - scanOffset;
                    if (index >= 0 && index < vm.Devices.Count)
                    {
                        var selected = vm.Devices[index];
                        scan?.Cancel();
                        await vm.ConnectAsync(selected);
                    }
                    break;
                case "permissions" when connectionVisible:
                    AppInfo.ShowSettingsUI();
                    break;
                case "refresh":
                    vm.RefreshTelemetryCommand.Execute(null);
                    break;
                case "disconnect":
                    vm.DisconnectCommand.Execute(null);
                    if (connectionVisible)
                        await CloseConnectionAsync();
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
                    generation++;
                    device = null;
                    cacheMs = null;
                    range = 24;
                    ready = false;
                    try
                    {
                        await vm.ReloadAfterRestoreAsync();
                    }
                    finally
                    {
                        browser.Source = new HtmlWebViewSource { Html = ((HtmlWebViewSource)browser.Source).Html };
                        ready = true;
                    }
                    await DisplayAlertAsync("Copia restaurada", "Historial local actualizado.", "Aceptar");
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
