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
