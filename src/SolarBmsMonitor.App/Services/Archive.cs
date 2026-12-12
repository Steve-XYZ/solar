using SolarBmsMonitor.Core.Calculations;
using SolarBmsMonitor.Core.Models;
using SQLite;

namespace SolarBmsMonitor.App.Services;

public sealed partial class SqliteBatteryRepository
{
    public int RawDays { get; set; } = 2;
    public long WriteMs { get; private set; }
    private readonly Queue<(
        BatterySnapshot Value,
        long Session,
        TaskCompletionSource<bool> Done
    )> pending = new();
    private bool running;
    private Task flush = Task.CompletedTask;
    private long maintenance;
    private static readonly int[] widths = [60000, 900000, 3600000];
    private static readonly string[] fields =
    [
        "PowerWatts",
        "StateOfChargePercent",
        "PackVoltageVolts",
        "PeakTemp",
        "RemainingCapacityAh",
        "CASE WHEN Reused THEN NULL ELSE CellDeltaMillivolts END",
        .. Enumerable
            .Range(0, 8)
            .Select(i =>
                $"CASE WHEN Reused THEN NULL ELSE json_extract(CellVoltagesJson,'$[{i}]') END"
            ),
    ];

    private static string Columns(Func<string, int, string> map) =>
        string.Join(",", fields.Select(map));

    private static readonly string definitions = Columns(
        (_, i) => $"S{i} REAL,N{i} INTEGER,L{i} REAL,H{i} REAL"
    );
    private static readonly string values = Columns(
        (x, _) => $"total({x}),count({x}),min({x}),max({x})"
    );
    private static readonly string updates = Columns(
        (_, i) =>
            $"S{i}=S{i}+excluded.S{i},N{i}=N{i}+excluded.N{i},L{i}=coalesce(min(L{i},excluded.L{i}),L{i},excluded.L{i}),H{i}=coalesce(max(H{i},excluded.H{i}),H{i},excluded.H{i})"
    );
    private static readonly string[] rollups = widths
        .Select(w => $"""
            INSERT INTO archive SELECT DeviceId,{w},TimestampUnixMilliseconds/{w}*{w},min(TimestampUnixMilliseconds),max(TimestampUnixMilliseconds),
            total(InWh),total(OutWh),total(Covered),{values}
            FROM snapshots WHERE Id>? GROUP BY DeviceId,TimestampUnixMilliseconds/{w}
            ON CONFLICT(DeviceId,Width,T) DO UPDATE SET Last=max(Last,excluded.Last),I=I+excluded.I,O=O+excluded.O,C=C+excluded.C,{updates}
            """
        )
        .ToArray();

    private static void Migrate(SQLiteConnection db)
    {
        int version = db.ExecuteScalar<int>("PRAGMA user_version");
        if (version > 3)
            throw new InvalidDataException("Formato de archivo más reciente");
        db.Execute(
            "CREATE TABLE IF NOT EXISTS flows(DeviceId TEXT,Session INTEGER,t INTEGER,endMs INTEGER,sign INTEGER,wh REAL, PRIMARY KEY(DeviceId,Session,t,sign)) WITHOUT ROWID"
        );
        db.Execute("CREATE INDEX IF NOT EXISTS flow_time ON flows(DeviceId,endMs)");
        if (version == 3)
            return;
        db.Execute(
            "CREATE INDEX IF NOT EXISTS history_time ON snapshots(DeviceId,TimestampUnixMilliseconds)"
        );
        db.Execute(
            "CREATE INDEX IF NOT EXISTS session_time ON snapshots(Session,TimestampUnixMilliseconds)"
        );
        db.Execute(
            $"CREATE TABLE archive(DeviceId TEXT,Width INTEGER,T INTEGER,First INTEGER,Last INTEGER,I REAL,O REAL,C INTEGER,{definitions}, PRIMARY KEY(DeviceId,Width,T)) WITHOUT ROWID"
        );
        db.Execute(
            "UPDATE snapshots SET PeakTemp=(SELECT max(value) FROM json_each(TemperaturesJson)) WHERE json_valid(TemperaturesJson)"
        );
        foreach (var sql in rollups)
            db.Execute(sql, 0);
        db.Execute("PRAGMA user_version=3");
    }

    public Task<bool> SaveSnapshotIfSignificantAsync(
        BatterySnapshot snapshot,
        CancellationToken cancellationToken
    )
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (
            snapshot.IsStale
            || snapshot.DeviceId == "PREVIEW"
            || !_activeSessionIds.TryGetValue(snapshot.DeviceId, out long session)
        )
            return Task.FromResult(false);
        var done = new TaskCompletionSource<bool>(
            TaskCreationOptions.RunContinuationsAsynchronously
        );
        lock (pending)
        {
            if (pending.Count >= 128)
                throw new IOException("Cola de histórico llena");
            pending.Enqueue((snapshot, session, done));
            flush = done.Task;
            if (!running)
            {
                running = true;
                _ = Task.Run(DrainAsync, CancellationToken.None);
            }
        }
        return done.Task;
    }

    private async Task DrainAsync()
    {
        while (true)
        {
            await Task.Delay(1050).ConfigureAwait(false);
            (BatterySnapshot Value, long Session, TaskCompletionSource<bool> Done)[] batch;
            lock (pending)
            {
                if (pending.Count == 0)
                {
                    running = false;
                    return;
                }
                batch = pending.ToArray();
                pending.Clear();
            }
            var start = Environment.TickCount64;
            try
            {
                await _database.RunInTransactionAsync(db =>
                {
                    long id = db.ExecuteScalar<long>("SELECT coalesce(max(Id),0) FROM snapshots");
                    foreach (var (sample, session, _) in batch)
                    {
                        var last = db.FindWithQuery<SnapshotRow>(
                            "SELECT * FROM snapshots WHERE Session=? ORDER BY TimestampUnixMilliseconds DESC LIMIT 1",
                            session
                        );
                        var row = SnapshotRow.FromModel(sample);
                        row.Session = session;
                        if (last != null)
                        {
                            long dt =
                                row.TimestampUnixMilliseconds - last.TimestampUnixMilliseconds;
                            if (dt <= 0)
                                continue;
                            if (row.CellsTime != null && row.CellsTime == last.CellsTime)
                            {
                                row.Reused = true;
                                row.PeakTemp = row.MaxT;
                            }
                            var energy = EnergySlice.Between(last.PowerWatts, row.PowerWatts, dt);
                            if (energy.CoveredMs > 0)
                                RecordFlow(db, session, last, row, energy);
                            row.InWh = energy.InWh;
                            row.OutWh = energy.OutWh;
                            row.Covered = energy.CoveredMs;
                            db.Execute(
                                "UPDATE connection_sessions SET EstimatedChargedWattHours=EstimatedChargedWattHours+?, EstimatedDischargedWattHours=EstimatedDischargedWattHours+? WHERE Id=?",
                                row.InWh,
                                row.OutWh,
                                session
                            );
                        }
                        db.Insert(row);
                        foreach (var alarm in sample.Alarms.Where(a => a.IsActive))
                            db.Insert(EventRow.FromAlarm(sample, alarm));
                    }
                    foreach (var sql in rollups)
                        db.Execute(sql, id);
                    if (start >= maintenance)
                    {
                        Prune(db, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), RawDays);
                        maintenance = start + 3600000;
                    }
                });
                WriteMs = Environment.TickCount64 - start;
                foreach (var item in batch)
                    item.Done.TrySetResult(true);
            }
            catch (Exception e)
            {
                foreach (var item in batch)
                    item.Done.TrySetException(e);
            }
        }
    }

    internal static void Prune(SQLiteConnection db, long now, int days)
    {
        db.Execute(
            "DELETE FROM snapshots WHERE Session IS NOT NULL AND TimestampUnixMilliseconds<? AND Id NOT IN (SELECT max(Id) FROM snapshots GROUP BY DeviceId)",
            now - Math.Clamp(days, 2, 30) * 86400000L
        );
        db.Execute(
            "DELETE FROM archive WHERE (Width=60000 AND T<?) OR (Width=900000 AND T<?)",
            now - 90 * 86400000L,
            now - 365 * 86400000L
        );
        db.Execute(
            "DELETE FROM diagnostics WHERE TimestampUnixMilliseconds<?",
            now - 7 * 86400000L
        );
    }

    public sealed class Point
    {
        public long T { get; set; }
        public long A { get; set; }
        public long B { get; set; }
        public double? P { get; set; }
        public double? L { get; set; }
        public double? H { get; set; }
        public double? Soc { get; set; }
        public double? V { get; set; }
        public double? Temp { get; set; }
        public double? Ah { get; set; }
        public double? Delta { get; set; }
        public double I { get; set; }
        public double O { get; set; }
        public long C { get; set; }
        public long N { get; set; }
        public double? X0 { get; set; }
        public double? X1 { get; set; }
        public double? X2 { get; set; }
        public double? X3 { get; set; }
        public double? X4 { get; set; }
        public double? X5 { get; set; }
        public double? X6 { get; set; }
        public double? X7 { get; set; }
    }

    private static readonly string means = string.Join(
        ",",
        new[]
        {
            "P",
            "Soc",
            "V",
            "Temp",
            "Ah",
            "Delta",
            "X0",
            "X1",
            "X2",
            "X3",
            "X4",
            "X5",
            "X6",
            "X7",
        }.Select((name, i) => i is 3 or 5 ? $"max(H{i}) {name}" : $"sum(S{i})/sum(N{i}) {name}")
    );

    public async Task<List<Point>> RangeAsync(string device, int hours, long now)
    {
        await InitializeAsync(default);
        var width = hours switch
        {
            0 => 3600000,
            <= 168 => 60000,
            <= 2160 => 900000,
            _ => 3600000,
        };
        long from =
            hours == 0
                ? await _database.ExecuteScalarAsync<long>(
                    "SELECT min(T) FROM archive WHERE DeviceId=? AND Width=?",
                    device,
                    width
                )
                : now - hours * 3600000L;
        long stride = Math.Max(width, (now - from) / 540 / width * width);
        if (hours is > 0 and <= 6)
        {
            stride = hours * 6000;
            return await _database.QueryAsync<Point>(
                $"""
                SELECT TimestampUnixMilliseconds/{stride}*{stride} T,min(TimestampUnixMilliseconds) A,max(TimestampUnixMilliseconds) B,
                avg(PowerWatts) P,min(PowerWatts) L,max(PowerWatts) H,avg(StateOfChargePercent) Soc,avg(PackVoltageVolts) V,max(PeakTemp) Temp,avg(RemainingCapacityAh) Ah,max({fields[
                    5
                ]}) Delta,
                total(InWh) I,total(OutWh) O,total(Covered) C,count(PowerWatts) N,{string.Join(
                    ",",
                    fields.Skip(6).Select((x, i) => $"avg({x}) X{i}")
                )}
                FROM snapshots WHERE DeviceId=? AND TimestampUnixMilliseconds BETWEEN ? AND ? GROUP BY 1 ORDER BY 1
                """,
                device,
                from,
                now
            );
        }
        return await _database.QueryAsync<Point>(
            $"""
            SELECT T/{stride}*{stride} T,min(First) A,max(Last) B,min(L0) L,max(H0) H,total(I) I,total(O) O,total(C) C,sum(N0) N,{means}
            FROM archive WHERE DeviceId=? AND Width=? AND T BETWEEN ? AND ? GROUP BY 1 ORDER BY 1
            """,
            device,
            width,
            from / width * width,
            now
        );
    }

    public Task<List<Point>> HoursAsync(string device, long from) =>
        _database.QueryAsync<Point>(
            "SELECT T,I,O,C,N0 N,S0/N0 P,H0 H,L0 L,H3 Temp,H5 Delta FROM archive WHERE DeviceId=? AND Width=3600000 AND T>=? ORDER BY T",
            device,
            from
        );

    public Task<string> LatestAsync() =>
        _database.ExecuteScalarAsync<string>(
            "SELECT DeviceId FROM snapshots ORDER BY TimestampUnixMilliseconds DESC LIMIT 1"
        );

    public async Task BackupAsync(string path)
    {
        Task writes;
        lock (pending)
            writes = flush;
        await writes;
        await _database.BackupAsync(path);
    }

    public Task<long> SizeAsync() =>
        _database.ExecuteScalarAsync<long>(
            "SELECT page_count*page_size FROM pragma_page_count(),pragma_page_size()"
        );

    // Sessions follow measured sign. At a crossing, use the same linear split as EnergySlice.
    private static void RecordFlow(
        SQLiteConnection db,
        long session,
        SnapshotRow last,
        SnapshotRow row,
        EnergySlice energy
    )
    {
        long start = last.TimestampUnixMilliseconds,
            end = row.TimestampUnixMilliseconds;
        double p = last.PowerWatts!.Value,
            q = row.PowerWatts!.Value;
        void Segment(int sign, long a, long b, double wh)
        {
            if (wh <= 0)
                return;
            if (
                db.Execute(
                    "UPDATE flows SET endMs=?,wh=wh+? WHERE DeviceId=? AND endMs=? AND Session=? AND sign=?",
                    b,
                    wh,
                    row.DeviceId,
                    a,
                    session,
                    sign
                ) == 0
            )
                db.Execute(
                    "INSERT INTO flows VALUES(?,?,?,?,?,?)",
                    row.DeviceId,
                    session,
                    a,
                    b,
                    sign,
                    wh
                );
        }
        if (p * q < 0)
        {
            long zero = start + (long)Math.Round((end - start) * Math.Abs(p / (p - q)));
            Segment(Math.Sign(p), start, zero, p > 0 ? energy.InWh : energy.OutWh);
            Segment(Math.Sign(q), zero, end, q > 0 ? energy.InWh : energy.OutWh);
        }
        else
            Segment(Math.Sign(p + q), start, end, energy.InWh + energy.OutWh);
    }

    public sealed class Flow
    {
        public long Start { get; set; }
        public long EndTime { get; set; }
        public int Direction { get; set; }
        public double WattHours { get; set; }
    }

    public Task<List<Flow>> FlowsAsync(string device, long from) =>
        _database.QueryAsync<Flow>(
            "SELECT t Start,endMs EndTime,sign Direction,wh WattHours FROM flows WHERE DeviceId=? AND endMs>=? ORDER BY endMs DESC LIMIT 8",
            device,
            from
        );
}
