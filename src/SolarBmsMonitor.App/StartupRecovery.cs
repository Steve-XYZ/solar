using Microsoft.Extensions.DependencyInjection;
using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.Core.Services;

namespace SolarBmsMonitor.App;

// No WebView, GATT or database initialization is required to open this page.
internal static class StartupRecovery
{
    private static string Marker => Path.Combine(FileSystem.AppDataDirectory, "startup.txt");
    private static bool pending;

    internal static string? Previous()
    {
        try
        {
            return File.Exists(Marker) ? File.ReadAllText(Marker) : null;
        }
        catch (IOException) { return null; }
    }

    internal static void Begin()
    {
        pending = true;
        Record("Inicio interrumpido antes de mostrar el panel.");
    }

    internal static void Ready()
    {
        if (!pending)
            return;
        try
        {
            File.Delete(Marker);
            pending = false;
        }
        catch (IOException) { }
    }

    internal static void Failed(Exception exception)
    {
        // No messages, paths, addresses, device names or telemetry in the report.
        var cause = exception.GetBaseException();
        var frames = new System.Diagnostics.StackTrace(cause, false).GetFrames()
            .Select(f => f.GetMethod())
            .Where(m => m?.DeclaringType?.Namespace?.StartsWith("SolarBmsMonitor", StringComparison.Ordinal) == true)
            .Take(5)
            .Select(m => $"{m!.DeclaringType!.Name}.{m.Name}");
        Record($"{cause.GetType().Name}\n{string.Join("\n", frames)}");
    }

    private static void Record(string detail)
    {
        try
        {
            File.WriteAllText(Marker, $"Solar {AppInfo.VersionString} ({AppInfo.BuildString}) · Android {DeviceInfo.VersionString}\n{detail}");
        }
        catch (IOException) { }
    }

    internal static Page Page(IServiceProvider services, string report, Action retry)
    {
        var status = new Label { Text = report };
        var open = new Button { Text = "Abrir sin reconexión automática" };
        var backup = new Button { Text = "Guardar copia del historial" };
        var copy = new Button { Text = "Copiar diagnóstico" };
        open.Clicked += (_, _) =>
        {
            Preferences.Set("auto", false);
            retry();
        };
        copy.Clicked += async (_, _) =>
        {
            try { await Clipboard.Default.SetTextAsync(report); }
            catch (Exception) { status.Text = report + "\nNo se pudo copiar."; }
        };
        backup.Clicked += async (_, _) =>
        {
            backup.IsEnabled = false;
            try
            {
                var repository = (SqliteBatteryRepository)services.GetRequiredService<IBatteryRepository>();
                var path = Path.Combine(FileSystem.CacheDirectory, $"Solar-{DateTime.Now:yyyyMMdd-HHmmss}.db3");
                await repository.InitializeAsync(default);
                await repository.BackupAsync(path);
                await Share.RequestAsync(new ShareFileRequest("Guardar copia", new ShareFile(path)));
            }
            catch (Exception ex) { status.Text = $"No se pudo crear la copia. {ex.GetType().Name}"; }
            finally { backup.IsEnabled = true; }
        };
        return new ContentPage
        {
            Content = new ScrollView
            {
                Content = new VerticalStackLayout
                {
                    Padding = 24,
                    Spacing = 18,
                    Children =
                    {
                        new Label { Text = "Solar Master · Recuperación", FontSize = 24 },
                        new Label { Text = "La sesión anterior se interrumpió. No desinstales la aplicación. Puedes guardar una copia antes de volver a abrir el panel." },
                        status, backup, copy, open,
                    }
                }
            }
        };
    }
}
