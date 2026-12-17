// Only compiled into the desktop test project, alongside the app's real view model.
// Deliver synthetic callbacks inline so tests control their exact order.
using System.Threading.Channels;
using SolarBmsMonitor.Core.Models;
using SolarBmsMonitor.Core.Services;

namespace SolarBmsMonitor.App.Services
{
    internal static class FileSystem
    {
        public static string AppDataDirectory { get; set; } = "";
    }
}

namespace SolarBmsMonitor.App.ViewModels
{
    internal static class MainThread
    {
        public static void BeginInvokeOnMainThread(Action action) => action();
    }

    internal static class Preferences
    {
        private static readonly Dictionary<string, object> Values = [];

        public static T Get<T>(string key, T fallback) =>
            Values.TryGetValue(key, out var value) ? (T)value : fallback;

        public static void Set<T>(string key, T value) where T : notnull => Values[key] = value;
    }
}

namespace Microsoft.Maui.ApplicationModel.DataTransfer
{
    internal sealed class Clipboard
    {
        public static Clipboard Default => throw new NotSupportedException();
        public Task SetTextAsync(string text) => throw new NotSupportedException();
    }
}

namespace SolarBmsMonitor.App.Platforms.Android
{
    internal static class MonitorService
    {
        public static void Stop() { }
    }

    internal sealed class AndroidBleMonitorService : IBleMonitorService
    {
        public BleAvailability Availability { get; set; } = BleAvailability.Ready;
        public BleDevice? Discovery { get; set; }
        public bool PermissionGranted { get; set; } = true;
        public BleConnectionState ConnectionState { get; private set; } = BleConnectionState.Disconnected;
        public bool CaptureDiagnosticFrames { get; set; }
        public GattProfile? CurrentProfile { get; set; } =
            new(DateTimeOffset.UnixEpoch, null, [], null, null, null, true);
        public event EventHandler<BleConnectionState>? ConnectionStateChanged;
        public event EventHandler<BleDevice>? DeviceDiscovered;
        public event EventHandler<DiagnosticEntry>? DiagnosticEntryReceived { add { } remove { } }
        public event EventHandler<BatterySnapshot>? SnapshotReceived;
        private readonly Channel<(BatterySnapshot Reading, TaskCompletionSource Applied)> _samples =
            Channel.CreateUnbounded<(BatterySnapshot, TaskCompletionSource)>();
        public TaskCompletionSource<CancellationToken> FirstPoll { get; set; } =
            new(TaskCreationOptions.RunContinuationsAsynchronously);

        public Task<bool> EnsurePermissionsAsync(CancellationToken token) => Task.FromResult(PermissionGranted);

        public void Report(BleConnectionState state)
        {
            ConnectionState = state;
            ConnectionStateChanged?.Invoke(this, state);
        }

        public Task ConnectAsync(BleDevice device, CancellationToken token)
        {
            Report(BleConnectionState.Disconnected); // clean up the previous GATT
            Report(BleConnectionState.Connecting);
            Report(BleConnectionState.Connected);
            return Task.CompletedTask;
        }

        public Task DisconnectAsync(CancellationToken token)
        {
            Report(BleConnectionState.Disconnecting);
            Report(BleConnectionState.Disconnected);
            return Task.CompletedTask;
        }

        public async Task DeliverNextPollAsync(BatterySnapshot reading)
        {
            var applied = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            await _samples.Writer.WriteAsync((reading, applied));
            await applied.Task.WaitAsync(TimeSpan.FromSeconds(5));
        }

        public async Task QueryTelemetryAsync(CancellationToken token)
        {
            FirstPoll.TrySetResult(token);
            var (reading, applied) = await _samples.Reader.ReadAsync(token);
            SnapshotReceived?.Invoke(this, reading);
            applied.SetResult();
        }

        public Task ScanAsync(TimeSpan duration, CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            if (Discovery != null)
                DeviceDiscovered?.Invoke(this, Discovery);
            return Task.CompletedTask;
        }
        public DiagnosticReport CreateDiagnosticReport() =>
            new("test", Discovery, CurrentProfile, [], 1, 0, 0, DateTimeOffset.UnixEpoch);
        public void Refresh() => throw new NotSupportedException();
        public ValueTask DisposeAsync() => ValueTask.CompletedTask;
    }
}
