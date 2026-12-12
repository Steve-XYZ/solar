namespace SolarBmsMonitor.App;

public partial class AppShell : NavigationPage
{
    readonly DashboardPage dashboard;
    readonly DevicesPage devices;
    readonly HistoryPage history;
    readonly DiagnosticsPage diagnostics;
    readonly InfoPage info;

    public AppShell(
        DevicesPage devicesPage,
        DashboardPage dashboardPage,
        HistoryPage historyPage,
        DiagnosticsPage diagnosticsPage,
        InfoPage infoPage
    ) : base(dashboardPage)
    {
        InitializeComponent();
        dashboard = dashboardPage;
        devices = devicesPage;
        history = historyPage;
        diagnostics = diagnosticsPage;
        info = infoPage;
        SetHasNavigationBar(dashboard, false);
    }

    public async Task ShowDashboardAsync()
    {
        await Navigation.PopToRootAsync(false);
        await dashboard.SelectAsync(0);
    }

    public async Task ShowCellsAsync()
    {
        await Navigation.PopToRootAsync(false);
        await dashboard.SelectAsync(2);
    }

    public Task ShowConnectionAsync() => OpenAsync(devices);

    public Task ShowHistoryAsync() => OpenAsync(history);

    public Task ShowDiagnosticsAsync() => OpenAsync(diagnostics);

    public Task ShowInfoAsync() => OpenAsync(info);

    private Task OpenAsync(Page page)
    {
        SetHasNavigationBar(page, true);
        return Navigation.PushAsync(page);
    }
}
