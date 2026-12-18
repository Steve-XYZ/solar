using System.Text.Json;
using SolarBmsMonitor.App.Platforms.Android;
using SolarBmsMonitor.App.Services;
using SolarBmsMonitor.App.ViewModels;
using SolarBmsMonitor.Core.Models;
using SolarBmsMonitor.Core.Services;

namespace SolarBmsMonitor.Tests;

public sealed class ConnectionLifecycleTests : IBatteryRepository, IExportService
{
    private static readonly BleDevice Device = new("PC-Test", "test", -60, DateTimeOffset.UnixEpoch);
    private readonly TaskCompletionSource _session = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private int _ended;

    public ConnectionLifecycleTests() => Preferences.Set("auto", false);

    [Fact]
    public async Task RestoredCacheReplacesPreviousHistoryEvenWhenBackupIsEmpty()
    {
        var path = Path.GetTempFileName();
        using var store = new SqliteBatteryRepository(path);
        await store.InitializeAsync(default);
        await store.BackupAsync(path + ".empty");
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, store, this);
        var now = DateTimeOffset.UtcNow;
        Preferences.Set("device", "");
        await store.BeginSessionAsync(Device.DeviceId, now, default);
        var reading = new BatterySnapshot(now, Device.DeviceId, 78, 99, 26, -10, -260, 234,
            null, 300, 5, [3.3], [24], 0, ChargeState.Discharging, [], DataQuality.Valid, false);
        await store.SaveSnapshotIfSignificantAsync(reading, default);
        await store.EndSessionAsync(Device.DeviceId, now, "fin", default);
        await model.LoadCacheAsync();
        Assert.Single(model.History);
        model.SelectedDevice = Device;
        model.HistoricalLoad = 50;

        await store.RestoreAsync(path + ".empty", path + ".previous");
        await model.ReloadAfterRestoreAsync();
        Assert.Empty(model.History);
        Assert.Null(model.Snapshot);
        Assert.Null(model.SelectedDevice);
        Assert.Null(model.HistoricalLoad);

        await store.RestoreAsync(path + ".previous", path + ".recovery");
        await model.ReloadAfterRestoreAsync();
        Assert.True(model.Snapshot?.IsStale);
        Assert.Equal(78, Assert.Single(model.History).StateOfChargePercent);
        Assert.False(transport.FirstPoll.Task.IsCompleted);
    }

    [Fact]
    public async Task CanceledScanStopsAdvertisingAnActiveSearch()
    {
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, this, this);
        Assert.Equal(BleScanOutcome.Canceled, await model.ScanAsync(new CancellationToken(true)));
        Assert.False(model.IsScanning);
        Assert.Equal("Búsqueda cancelada.", model.StatusMessage);
    }

    [Fact]
    public async Task RetryAfterPermissionDenialCanDiscoverAndStartReading()
    {
        await using var transport = new AndroidBleMonitorService { PermissionGranted = false, Discovery = Device };
        using var model = new MonitorViewModel(transport, this, this);
        Assert.Equal(BleScanOutcome.PermissionDenied, await model.ScanAsync());
        Assert.Empty(model.Devices);
        Assert.False(transport.FirstPoll.Task.IsCompleted);

        transport.PermissionGranted = true;
        Assert.Equal(BleScanOutcome.DeviceFound, await model.ScanAsync());
        _session.SetResult();
        await model.ConnectAsync(Assert.Single(model.Devices));
        var token = await transport.FirstPoll.Task.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.True(model.IsConnected);
        model.DisconnectCommand.Execute(null);
        Assert.True(token.IsCancellationRequested);
        Assert.False(model.IsConnected);
    }

    [Theory]
    [InlineData(BleAvailability.Unsupported, BleScanOutcome.Unsupported)]
    [InlineData(BleAvailability.Disabled, BleScanOutcome.BluetoothDisabled)]
    [InlineData(BleAvailability.Ready, BleScanOutcome.NoDeviceFound)]
    public async Task UnavailableScanDoesNotStartPolling(BleAvailability availability, BleScanOutcome expected)
    {
        await using var transport = new AndroidBleMonitorService { Availability = availability };
        using var model = new MonitorViewModel(transport, this, this);
        Assert.Equal(expected, await model.ScanAsync());
        if (availability == BleAvailability.Unsupported)
        {
            Assert.Contains("no admite Bluetooth", model.StatusMessage);
            Assert.Contains("teléfono compatible", model.EmptyGattText);
        }
        Assert.False(model.IsScanning);
        Assert.False(model.IsConnected);
        Assert.False(transport.FirstPoll.Task.IsCompleted);
    }

    [Fact]
    public async Task ExportDuringSetupCannotLeaveConnectedWithoutPolling()
    {
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, this, this);
        var successes = 0;
        model.ConnectionSucceeded += (_, _) => successes++;

        var connecting = model.ConnectAsync(Device);
        Assert.True(model.IsConnecting);
        Assert.False(model.IsConnected);
        Assert.Equal(0, successes);
        model.ExportHistoryCommand.Execute(null);
        _session.SetResult();
        await connecting;

        Assert.True(model.IsConnected);
        Assert.False(model.IsConnecting);
        Assert.Equal(1, successes);
        var token = await transport.FirstPoll.Task.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.False(token.IsCancellationRequested);
        model.DisconnectCommand.Execute(null);
        Assert.True(token.IsCancellationRequested);
        Assert.False(model.IsConnected);
        Assert.Equal(1, _ended);
        Preferences.Set("auto", true);
        await model.ResumeAsync();
        Assert.False(model.IsConnected);
    }

    [Fact]
    public async Task DiagnosticsJsonDuringSetupKeepsSystemAndCellReadingsRefreshing()
    {
        var directory = Directory.CreateTempSubdirectory();
        FileSystem.AppDataDirectory = directory.FullName;
        try
        {
            await using var transport = new AndroidBleMonitorService { Discovery = Device };
            using var model = new MonitorViewModel(transport, this, new LocalExportService());
            var connecting = model.ConnectAsync(Device);
            Assert.False(connecting.IsCompleted);

            // Use the command bound by DiagnosticsPage while the session insert is gated.
            var exported = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            var command = model.ExportDiagnosticsCommand;
            command.CanExecuteChanged += (_, _) =>
            {
                if (command.CanExecute(null))
                    exported.TrySetResult();
            };
            command.Execute(null);
            await exported.Task.WaitAsync(TimeSpan.FromSeconds(5));
            var json = await File.ReadAllTextAsync(model.LastExportPath);
            var report = JsonSerializer.Deserialize<DiagnosticReport>(json);
            Assert.Equal(Device.DeviceId, report?.Device?.DeviceId);
            Assert.True(report?.Profile?.NotificationsEnabled);

            _session.SetResult();
            await connecting;
            var token = await transport.FirstPoll.Task.WaitAsync(TimeSpan.FromSeconds(5));
            var time = DateTimeOffset.UtcNow.AddSeconds(-4);
            var sample = new BatterySnapshot(time, Device.DeviceId, 78, 99, 26, -10, -260, 234,
                null, 300, 127, [], [], null, ChargeState.Discharging, [], DataQuality.Valid, false);
            for (var i = 0; i < 3; i++)
            {
                // A cell reply reuses the system timestamp, as in AndroidBleMonitorService.
                var system = time.AddSeconds(i);
                sample = sample with { Timestamp = system, PowerWatts = -260 - i };
                await transport.DeliverNextPollAsync(sample);
                Assert.Equal(system, model.Snapshot?.Timestamp);
                Assert.Equal(-260d - i, model.Snapshot?.PowerWatts);
                var cells = system.AddMilliseconds(250);
                double voltage = 3.32 + i * .001;
                sample = sample with
                {
                    CellsAt = cells,
                    CellVoltages = [voltage, 3.32, 3.32, 3.32, 3.32, 3.32, 3.32, 3.32],
                };
                await transport.DeliverNextPollAsync(sample);
                Assert.Equal(cells, model.Snapshot?.CellsAt);
                Assert.Equal(voltage, model.Snapshot?.CellVoltages[0]);
                Assert.Equal(-260d - i, model.Snapshot?.PowerWatts);
                Assert.True(model.IsConnected);
                Assert.False(token.IsCancellationRequested);
            }
            model.DisconnectCommand.Execute(null);
            Assert.True(token.IsCancellationRequested);
        }
        finally
        {
            FileSystem.AppDataDirectory = "";
            directory.Delete(recursive: true);
        }
    }

    [Fact]
    public async Task LinkLossDuringSessionStartClosesTheSessionWithoutPublishingSuccess()
    {
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, this, this);
        var successes = 0;
        model.ConnectionSucceeded += (_, _) => successes++;
        var connecting = model.ConnectAsync(Device);
        transport.Report(BleConnectionState.Disconnected);
        _session.SetResult();
        await connecting;
        Assert.False(model.IsConnected);
        Assert.False(model.IsConnecting);
        Assert.Equal(0, successes);
        Assert.False(transport.FirstPoll.Task.IsCompleted);
        Assert.Equal(1, _ended);
    }

    [Fact]
    public async Task ManualCancelDuringInsertDoesNotLeakASessionOrRestartPolling()
    {
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, this, this);
        Preferences.Set("auto", true);
        var connecting = model.ConnectAsync(Device);
        model.DisconnectCommand.Execute(null);
        _session.SetResult();
        await connecting;
        await model.ResumeAsync();
        Assert.False(model.IsConnecting);
        Assert.False(model.IsConnected);
        Assert.False(transport.FirstPoll.Task.IsCompleted);
        Assert.Equal(1, _ended);
    }

    [Fact]
    public async Task ResumeWithAutoReconnectRestartsPollingAfterSuspension()
    {
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, this, this);
        _session.SetResult();
        await model.ConnectAsync(Device);
        var first = await transport.FirstPoll.Task.WaitAsync(TimeSpan.FromSeconds(5));

        model.Suspended = true;
        model.CancelActiveOperation();
        await transport.DisconnectAsync(default);
        Assert.True(first.IsCancellationRequested);
        Assert.False(model.IsConnected);

        transport.FirstPoll = new(TaskCreationOptions.RunContinuationsAsynchronously);
        Preferences.Set("auto", true);
        await model.ResumeAsync();
        var second = await transport.FirstPoll.Task.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.True(model.IsConnected);
        Assert.Equal(Device.DeviceId, model.SelectedDevice?.DeviceId);
        Assert.False(second.IsCancellationRequested);
        Assert.NotEqual(first, second);
    }

    [Fact]
    public async Task HistoryFailureDoesNotPreventLiveMonitoring()
    {
        await using var transport = new AndroidBleMonitorService();
        using var model = new MonitorViewModel(transport, this, this);
        _session.SetException(new IOException("Sin espacio"));
        await model.ConnectAsync(Device);
        Assert.True(model.IsConnected);
        Assert.Contains("Sin espacio", model.StatusMessage);
        var token = await transport.FirstPoll.Task.WaitAsync(TimeSpan.FromSeconds(5));
        transport.Report(BleConnectionState.Disconnected);
        Assert.True(token.IsCancellationRequested);
    }

    [Fact]
    public async Task DiagnosticProfileCannotStartPolling()
    {
        await using var transport = new AndroidBleMonitorService();
        transport.CurrentProfile = transport.CurrentProfile! with { NotificationsEnabled = false };
        using var model = new MonitorViewModel(transport, this, this);
        _session.SetResult();
        await model.ConnectAsync(Device);
        Assert.True(model.IsConnected);
        Assert.False(transport.FirstPoll.Task.IsCompleted);
        Assert.Contains("GATT", model.StatusMessage);
        model.RefreshTelemetryCommand.Execute(null);
        Assert.Contains("Solo diagnóstico", model.StatusMessage);
    }

    Task IBatteryRepository.InitializeAsync(CancellationToken token) => Task.CompletedTask;
    Task IBatteryRepository.SaveDeviceAsync(DeviceInfo device, CancellationToken token) => Task.CompletedTask;
    Task IBatteryRepository.BeginSessionAsync(string id, DateTimeOffset started, CancellationToken token) =>
        _session.Task.WaitAsync(token);

    Task IBatteryRepository.EndSessionAsync(string id, DateTimeOffset ended, string reason, CancellationToken token)
    {
        _ended++;
        return Task.CompletedTask;
    }

    public Task<string> ExportHistoryCsvAsync(IReadOnlyList<BatterySnapshot> snapshots, CancellationToken token) =>
        Task.FromResult("test.csv");

    public Task<string> ExportDiagnosticsJsonAsync(DiagnosticReport report, CancellationToken token) =>
        throw new NotSupportedException();

    public Task<bool> SaveSnapshotIfSignificantAsync(BatterySnapshot snapshot, CancellationToken token) =>
        throw new NotSupportedException();

    Task IBatteryRepository.SaveDiagnosticAsync(DiagnosticEntry entry, CancellationToken token) =>
        throw new NotSupportedException();

    public Task<IReadOnlyList<BatterySnapshot>> GetRecentSnapshotsAsync(
        string id, int limit, DateTimeOffset? since, CancellationToken token) =>
        throw new NotSupportedException();
}
