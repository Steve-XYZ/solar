using Microsoft.Maui.Platform;

namespace SolarBmsMonitor.App;

public partial class AppShell : NavigationPage
{
    readonly HistoryPage history;
    readonly DiagnosticsPage diagnostics;
    readonly InfoPage info;

    public AppShell(
        DashboardPage dashboardPage,
        HistoryPage historyPage,
        DiagnosticsPage diagnosticsPage,
        InfoPage infoPage
    ) : base(dashboardPage)
    {
        InitializeComponent();
        history = historyPage;
        diagnostics = diagnosticsPage;
        info = infoPage;
        SetHasNavigationBar(dashboardPage, false);
        Loaded += (_, _) => ApplyStatusBar();
        Pushed += (_, _) => ApplyStatusBar();
        Popped += (_, _) => ApplyStatusBar();
        PropertyChanged += (_, args) =>
        {
            if (args.PropertyName == nameof(BarBackgroundColor))
                ApplyStatusBar();
        };
    }

    void ApplyStatusBar()
    {
        if (Platform.CurrentActivity?.Window is not { } window || BarBackgroundColor is null)
            return;

        // Android 15 draws status icons over the MAUI app bar, even with the toolbar hidden.
        var decor = window.DecorView;
        decor.FindViewById(Resource.Id.navigationlayout_appbar)?.SetBackgroundColor(BarBackgroundColor.ToPlatform());
        if (!OperatingSystem.IsAndroidVersionAtLeast(35))
            window.SetStatusBarColor(BarBackgroundColor.ToPlatform());
        if (AndroidX.Core.View.WindowCompat.GetInsetsController(window, decor) is { } controller)
            controller.AppearanceLightStatusBars = Application.Current?.RequestedTheme != AppTheme.Dark;
    }

    public Task ShowHistoryAsync() => OpenAsync(history);

    public Task ShowDiagnosticsAsync() => OpenAsync(diagnostics);

    public Task ShowInfoAsync() => OpenAsync(info);

    private Task OpenAsync(Page page)
    {
        SetHasNavigationBar(page, true);
        return Navigation.PushAsync(page, animated: false);
    }
}
