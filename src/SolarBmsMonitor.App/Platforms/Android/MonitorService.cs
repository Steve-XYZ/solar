using Android.App;
using Android.Content;
using Android.Content.PM;
using Android.OS;
using SolarBmsMonitor.App.ViewModels;
using SolarBmsMonitor.Core.Calculations;
using Application = Android.App.Application;

namespace SolarBmsMonitor.App.Platforms.Android;

[Service(Exported = false, ForegroundServiceType = ForegroundService.TypeConnectedDevice)]
public sealed class MonitorService : Service
{
    const string Channel = "solar";
    public static bool Active { get; private set; }
    private static MonitorViewModel? model;
    private System.Threading.Timer? updates;

    public static void Start(MonitorViewModel vm)
    {
        if (!vm.IsConnected || Active)
            return;
        var context = Application.Context;
        context.StartForegroundService(new Intent(context, typeof(MonitorService)));
        model = vm;
        Active = true;
    }

    public static void Stop()
    {
        if (Active)
            Application.Context.StopService(
                new Intent(Application.Context, typeof(MonitorService))
            );
        Active = false;
        model = null;
    }

    public override IBinder? OnBind(Intent? intent) => null;

    public override StartCommandResult OnStartCommand(
        Intent? intent,
        StartCommandFlags flags,
        int startId
    )
    {
        var manager = (NotificationManager)GetSystemService(NotificationService)!;
        try
        {
            manager.CreateNotificationChannel(
                new NotificationChannel(Channel, "Monitor de batería", NotificationImportance.Low)
            );
            StartForeground(30, BuildStatus());
        }
        catch (Java.Lang.RuntimeException error)
        {
            // Android can revoke permission between the request and service startup.
            StopAfterFailure(error);
            return StartCommandResult.NotSticky;
        }
        if (model?.IsConnected != true)
        {
            StopSelf();
            return StartCommandResult.NotSticky;
        }
        updates ??= new System.Threading.Timer(
            _ =>
                MainThread.BeginInvokeOnMainThread(() =>
                {
                    if (!Active)
                        return;
                    try
                    {
                        manager.Notify(30, BuildStatus());
                    }
                    catch (Java.Lang.RuntimeException error)
                    {
                        StopAfterFailure(error);
                    }
                }),
            null,
            5000,
            5000
        );
        return StartCommandResult.NotSticky;
    }

    private void StopAfterFailure(Java.Lang.RuntimeException error)
    {
        Active = false;
        global::Android.Util.Log.Warn("SolarMonitor", error.GetType().Name);
        StopSelf();
    }

    private Notification BuildStatus()
    {
        var s = model?.Snapshot;
        var status =
            s == null
            || !MonitoringPolicy.Fresh(
                DateTimeOffset.UtcNow,
                s.Timestamp,
                s.IsStale,
                TimeSpan.FromSeconds(6)
            )
                ? "Esperando datos recientes"
                : $"{s.StateOfChargePercent:F0} %   ·   {s.PowerWatts:+0;-0;0} W   ·   "
                    + (
                        model?.Prediction?.Hours is double h
                            ? $"{(s.PowerWatts > 0 ? "Carga" : "Autonomía")} ≈ {h:F1} h"
                            : "En reposo"
                    );
        return new Notification.Builder(this, Channel)
            .SetSmallIcon(ApplicationInfo!.Icon)
            .SetContentTitle("Solar Master")
            .SetContentText(status)
            .SetOngoing(true)
            .SetOnlyAlertOnce(true)
            .SetContentIntent(
                PendingIntent.GetActivity(
                    this,
                    0,
                    new Intent(this, typeof(MainActivity)),
                    PendingIntentFlags.Immutable
                )
            )!
            .Build();
    }

    public override void OnDestroy()
    {
        updates?.Dispose();
        Active = false;
        model = null;
        base.OnDestroy();
    }
}
