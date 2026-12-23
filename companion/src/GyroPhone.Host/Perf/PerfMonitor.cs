using System.Text.Json;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Settings;

namespace GyroPhone.Host.Perf;

/// <summary>Whether the frame watcher runs.</summary>
public enum FrameWatchState
{
    Off,
    On,
    /// <summary>Windows refused: watching frames needs admin rights or the "Performance Log Users" group.</summary>
    NeedsPermission,
    Failed,
}

/// <summary>A frame watch that isn't one: the state to show, and why.</summary>
public sealed record FrameTrouble(FrameWatchState State, string Error);

/// <summary>Reports every frame any program shows with Direct3D (Windows: ETW).</summary>
public interface IFrameSource : IDisposable
{
    /// <summary>Starts calling <paramref name="present"/>(process id, time on the <see cref="IClock"/>, µs) from its own thread.</summary>
    FrameWatchState Start(Action<int, long> present, out string? error);
    void Stop();
    /// <summary>What keeps a source that started from giving frames, found only after the start; null while nothing does.</summary>
    FrameTrouble? Trouble => null;
}

/// <summary>The PC's processor load (Windows: performance counters).</summary>
public interface ISystemLoad : IDisposable
{
    /// <summary>The load since the call before, or null when it can't be read.</summary>
    LoadSample? Sample();
}

/// <summary>Which program is in front, and program names.</summary>
public interface IForeground
{
    int ForegroundPid();
    /// <summary>The process's name (without .exe), or null when it is gone.</summary>
    string? NameOf(int pid);
}

/// <summary>Diagnostics is on (for the FPS overlay's "● DIAG"): for how long, s, and how many minutes it keeps.</summary>
public sealed record RecordingView(string Name, double Elapsed, int Seconds, double GameSeconds);

/// <summary>
/// One second of the PC's load while Diagnostics is on, with the program in front, the link's path and the game the
/// frame watch followed (0 and null: none, or frames aren't watched).
/// </summary>
public readonly record struct LoadSecond(long AtUs, LoadSample? Load, string? Front, string? Path, int GamePid = 0, string? Game = null)
{
    public bool GameInFront => Game != null && Game == Front;
}

/// <summary>
/// The Performance page's monitor (docs/spec/pc-companion.md, "Performance"): watches the game's frames only
/// while an FPS overlay is on (<see cref="Watch"/>); while Diagnostics is on (<see cref="SetDiagnostics"/>) keeps
/// the PC's load each second, and a Save (<see cref="Save"/>) makes a record of the kept minutes (the phone link's
/// seconds, the path the packets took, the PC's load): the newest <see cref="MaxRuns"/> in perf/runs.jsonl, shown
/// together in perf/results.html (<see cref="PerfReport"/>).
/// </summary>
public sealed class PerfMonitor : IDisposable
{
    public const int MaxRuns = 50;
    private static readonly JsonSerializerOptions Json = new() { WriteIndented = false };

    private readonly IFrameSource _source;
    private readonly ISystemLoad? _load;
    private readonly IForeground _foreground;
    private readonly IClock _clock;
    private readonly Action<string> _log;
    private readonly object _lock = new();
    private readonly Dictionary<int, string?> _names = [];
    private readonly List<PerfRun> _runs = [];
    private Timer? _timer;
    private bool _watch, _checking;
    private string? _busy;
    private long _diagSinceUs = long.MinValue;
    private int _diagMinutes = 3;
    private const int KeepLoads = 1860;
    private readonly LoadSecond[] _loads = new LoadSecond[KeepLoads];
    private int _loadsHead, _loadsCount;
    private LoadSample? _lastLoad;
    private int _game;
    // The setup while Diagnostics runs (read every SetupEvery seconds on the timer), and its changes.
    private const int SetupEvery = 5;
    private List<SetupItem>? _setup;
    private readonly List<(long AtUs, DateTime At, string Text)> _setupChanges = [];
    private int _setupTick;
    private FloorBook? _floors;
    // What Diagnostics records besides the link (HostSettings.RecordLoad, RecordFrames).
    private bool _recordLoad = true, _recordFrames = true;
    // Diagnostics' System readings (memory, graphics cards), each with its time, while it records the PC's load.
    private readonly Queue<SystemSample> _systems = new();

    public PerfMonitor(IFrameSource source, ISystemLoad? load, IForeground foreground, IClock clock, string folder, Action<string> log)
    {
        _source = source;
        _load = load;
        _foreground = foreground;
        _clock = clock;
        Folder = folder;
        _log = log;
        int self = Environment.ProcessId;
        Frames = new FrameStats(pid => pid == self || string.Equals(Name(pid), "dwm", StringComparison.OrdinalIgnoreCase));
        LoadRuns();
    }

    public FrameStats Frames { get; }
    /// <summary>The phone link's seconds; the input log fills it.</summary>
    public LinkTimeline Link { get; } = new();
    /// <summary>The phone's side of the link (PHONE_STATS), sent only while Diagnostics is on; the engine fills it.</summary>
    public PhoneTimeline Phone { get; } = new();
    public string Folder { get; }
    public FrameWatchState State { get; private set; } = FrameWatchState.Off;
    public string? Error { get; private set; }

    /// <summary>The game's name, or null without one.</summary>
    public string? GameName
    {
        get
        {
            int g;
            lock (_lock) g = _game;
            return g == 0 ? null : Name(g);
        }
    }

    /// <summary>
    /// The programs other than the game and GyroPhone keeping the PC busy now ("java 45%, dotnet 12%"), or null;
    /// known while <see cref="Check"/> is on or Diagnostics is on.
    /// </summary>
    public string? Busy
    {
        get { lock (_lock) return _busy; }
    }

    /// <summary>Samples the PC's load once a second for <see cref="Busy"/>: while the Performance page is shown.</summary>
    public void Check(bool on)
    {
        lock (_lock)
        {
            if (_checking == on) return;
            _checking = on;
            if (!on) _busy = null;
            Apply();
        }
        RaiseShowsLink();
    }

    /// <summary>The Performance page is shown or a Connection overlay is on: they show the link's seconds, so the engine counts them.</summary>
    public bool ShowsLink
    {
        get { lock (_lock) return _checking || _linkShown; }
    }

    private bool _linkShown;

    /// <summary>A Connection overlay is on (or not): it shows the link's seconds.</summary>
    public void WatchLink(bool on)
    {
        lock (_lock)
        {
            if (_linkShown == on) return;
            _linkShown = on;
        }
        RaiseShowsLink();
    }

    /// <summary><see cref="ShowsLink"/> may have changed (raised on the thread that changed it).</summary>
    public event Action? ShowsLinkChanged;

    private void RaiseShowsLink()
    {
        try { ShowsLinkChanged?.Invoke(); }
        catch (Exception e) { _log($"performance link notice failed: {e.GetType().Name}: {e.Message}"); }
    }

    /// <summary>The PC's load in the last second, while checking or recording.</summary>
    public LoadSample? Load
    {
        get { lock (_lock) return _lastLoad; }
    }

    public IReadOnlyList<PerfRun> Runs
    {
        get { lock (_lock) return [.. _runs]; }
    }

    /// <summary>While Diagnostics is on: how long it has been on and the minutes it keeps; else null.</summary>
    public RecordingView? Recording
    {
        get
        {
            lock (_lock)
                return _diagSinceUs != long.MinValue ? new RecordingView("DIAG", (_clock.NowUs - _diagSinceUs) / 1e6, _diagMinutes * 60, 0) : null;
        }
    }

    public FrameView View() => Frames.View(_clock.NowUs);

    /// <summary>The way the phone's packets go now, for records ("Phone hotspot · PC Wi-Fi"), or null.</summary>
    public Func<string?>? PathNow { get; set; }

    /// <summary>The PC's side of the setup and GyroPhone's own (versions, input program, overlays), or null; called on the monitor's timer, never on an input thread.</summary>
    public Func<List<SetupItem>>? SetupNow { get; set; }

    /// <summary>Gets Diagnostics lines (the setup at the start, each change, a floor warning).</summary>
    public Action<string>? Note { get; set; }

    /// <summary>The setup line as last read while Diagnostics runs, or null.</summary>
    public string? SetupLine
    {
        get { lock (_lock) return _setup is { } s ? SetupSnapshot.Line(s) : null; }
    }

    /// <summary>Both sides' setup now (the phone's from its newest PHONE_STATS).</summary>
    public List<SetupItem> ReadSetup()
    {
        var items = new List<SetupItem>();
        if (PathNow?.Invoke() is { } path) items.Add(new("path", path));
        try
        {
            if (SetupNow?.Invoke() is { } pc) items.AddRange(pc);
        }
        catch (Exception e)
        {
            _log($"setup not read: {e.GetType().Name}: {e.Message}");
        }
        if (Phone.Latest() is { } p && _clock.NowUs - p.AtUs < 10_000_000) items.AddRange(SetupSnapshot.Phone(p));
        return items;
    }

    /// <summary>On the timer while Diagnostics runs: the setup at the start, then each change, as Diagnostics lines.</summary>
    private void CheckSetup(long now)
    {
        var items = ReadSetup();
        List<SetupItem>? before;
        lock (_lock)
        {
            before = _setup;
            _setup = items;
        }
        if (before == null)
        {
            Note?.Invoke("setup: " + SetupSnapshot.Line(items));
            return;
        }
        var changes = SetupSnapshot.Changes(before, items);
        if (changes.Count == 0) return;
        string text = string.Join(" · ", changes);
        lock (_lock)
        {
            _setupChanges.Add((now, DateTime.Now, text));
            if (_setupChanges.Count > 500) _setupChanges.RemoveAt(0);
        }
        Note?.Invoke("setup changed: " + text);
    }

    /// <summary>Watching the game's frames: State is On.</summary>
    public bool Watching => State == FrameWatchState.On;

    /// <summary>For the input log's second line while watching: " fps N jumps J worst W game NAME", else null.</summary>
    public string? SecondNote()
    {
        if (State != FrameWatchState.On) return null;
        var (n, jumps, worst, focused, pid) = Frames.LastSecond(_clock.NowUs);
        if (pid == 0) return " fps - (no game)";
        var name = Name(pid) ?? "?";
        return string.Create(System.Globalization.CultureInfo.InvariantCulture,
            $" fps {n} jumps {jumps} worst {worst:0.0} game {name}{(focused ? "" : " (background)")}");
    }

    /// <summary>Watching while an FPS overlay is on.</summary>
    public void Watch(bool on)
    {
        lock (_lock)
        {
            _watch = on;
            Apply();
        }
        RaiseShowsLink();
    }

    /// <summary>Tries again after the user was given the right (or restarted as administrator).</summary>
    public void Retry()
    {
        lock (_lock)
        {
            if (State == FrameWatchState.On) return;
            State = FrameWatchState.Off;
            Apply();
        }
    }

    private void Apply()
    {
        bool watch = _watch || DiagnosticsFrames;
        if (watch && State is FrameWatchState.Off)
        {
            State = _source.Start(Frames.Present, out var error);
            _sourceOn = State == FrameWatchState.On;
            Error = error;
            _log($"frame watch: {State}{(error != null ? $" ({error})" : "")}");
        }
        else if (!watch && State != FrameWatchState.Off)
        {
            if (_sourceOn) _source.Stop();
            _sourceOn = false;
            State = FrameWatchState.Off;
            Error = null;
            _log("frame watch: off");
        }
        // The timer runs while watching (picks the game), checking (load) or Diagnostics is on (load, path).
        bool tick = _sourceOn || _checking || _diagSinceUs != long.MinValue;
        if (tick) _timer ??= new Timer(_ => Tick(), null, DueMs(), Timeout.Infinite);
        else
        {
            _timer?.Dispose();
            _timer = null;
        }
        KeepFrames();
    }

    // The source was started (and not stopped): under _lock.
    private bool _sourceOn;

    /// <summary>A trouble the source found after its start, or its end.</summary>
    private void FollowSource()
    {
        lock (_lock)
        {
            if (!_sourceOn) return;
            var t = _source.Trouble;
            var state = t?.State ?? FrameWatchState.On;
            if (state == State && t?.Error == Error) return;
            (State, Error) = (state, t?.Error);
            _log($"frame watch: {State}{(Error != null ? $" ({Error})" : "")}");
        }
    }

    /// <summary>The game's frames are kept for the minutes Diagnostics keeps, and a minute of slack.</summary>
    private void KeepFrames() => Frames.Keep(DiagnosticsFrames ? _diagMinutes * 60_000_000L + 60_000_000L : 0);

    /// <summary>Diagnostics is on and records the game's frames.</summary>
    private bool DiagnosticsFrames => _diagSinceUs != long.MinValue && _recordFrames;

    /// <summary>
    /// Milliseconds to just after the next whole second of the clock (SecondGrid): each tick then reads the second
    /// that just ended, the same second the link, the frames and the System readings are kept by.
    /// </summary>
    private int DueMs() => (int)((1_000_000 - _clock.NowUs % 1_000_000) / 1000) + 20;

    /// <summary>What Diagnostics records besides the link: the PC's load with memory and graphics cards, and the game's frames.</summary>
    public void SetRecording(bool load, bool frames)
    {
        lock (_lock)
        {
            if (_recordLoad == load && _recordFrames == frames) return;
            _recordLoad = load;
            _recordFrames = frames;
            if (!load) _systems.Clear();
            Apply();
        }
    }

    /// <summary>Diagnostics is on and records the PC's memory and graphics cards: the System readings are wanted.</summary>
    public bool WantsSystem
    {
        get { lock (_lock) return _diagSinceUs != long.MinValue && _recordLoad; }
    }

    /// <summary>A System reading (the System overlay's monitor's thread): kept while <see cref="WantsSystem"/>.</summary>
    public void AddSystem(SystemSample sample)
    {
        lock (_lock)
        {
            if (_diagSinceUs == long.MinValue || !_recordLoad) return;
            _systems.Enqueue(sample);
            long keep = sample.AtUs - (_diagMinutes * 60L + 60) * 1_000_000L;
            while (_systems.Count > 0 && _systems.Peek().AtUs < keep) _systems.Dequeue();
        }
    }

    /// <summary>
    /// While Diagnostics is on and records what overlay <paramref name="kind"/> shows (the link for Connection, the
    /// frames for FPS, the load for System): how long it has been on, for its recording dot; else null.
    /// </summary>
    public RecordingView? RecordingOf(OverlayKind kind)
    {
        bool shown;
        lock (_lock)
            shown = _diagSinceUs != long.MinValue && kind switch
            {
                OverlayKind.Link => true,
                OverlayKind.Fps => _recordFrames,
                OverlayKind.System => _recordLoad,
                _ => false,
            };
        return shown ? Recording : null;
    }

    /// <summary>Diagnostics switched, or the minutes it keeps changed: on, the PC's load is kept each second. New minutes lose nothing kept so far.</summary>
    public void SetDiagnostics(bool on, int minutes)
    {
        lock (_lock)
        {
            _diagMinutes = minutes;
            if (on == (_diagSinceUs != long.MinValue))
            {
                KeepFrames();
                return;
            }
            _diagSinceUs = on ? _clock.NowUs : long.MinValue;
            _loadsHead = _loadsCount = 0;
            _systems.Clear();
            _setup = null;
            _setupChanges.Clear();
            _setupTick = 0;
            if (on) _load?.Sample(); // starts its count from now
            Apply();
        }
    }

    /// <summary>
    /// Diagnostics' Save: a record of the last <paramref name="minutes"/> (since Diagnostics came on at most): the link's
    /// seconds, the phone's, the PC's load and the path, added to Results. Returns it, or null while Diagnostics is off.
    /// </summary>
    public PerfRun? Save(int minutes, string name)
    {
        long end = _clock.NowUs;
        List<LoadSecond> loads = [];
        long from;
        lock (_lock)
        {
            if (_diagSinceUs == long.MinValue) return null;
            // From a whole second of the clock: the record's seconds are then the overlays' graphs' (SecondGrid).
            from = Math.Max(_diagSinceUs, end - minutes * 60_000_000L) / 1_000_000 * 1_000_000;
            int start = (_loadsHead - _loadsCount + KeepLoads) % KeepLoads;
            for (int i = 0; i < _loadsCount; i++)
            {
                var l = _loads[(start + i) % KeepLoads];
                if (l.AtUs > from && l.AtUs <= end) loads.Add(l);
            }
        }
        string path = PathNow?.Invoke() ?? "";
        var r = new PerfRecording(name, path, from, DateTime.Now.AddSeconds(-(end - from) / 1e6), 0) { Self = Name(Environment.ProcessId) };
        var linkSeconds = Link.Between(from, end + 1_100_000);
        r.Game = GameOf(loads, linkSeconds) ?? "";
        foreach (var l in loads)
        {
            r.NotePath(l.Path);
            // Read just after the second it covers (the tick is aligned to whole seconds).
            if (l.Load is { } load) r.AddLoad(load, l.AtUs - 1_000_000, l.Front);
        }
        List<SystemSample> systems;
        lock (_lock) systems = [.. _systems.Where(x => x.AtUs > from && x.AtUs <= end + 1_100_000)];
        foreach (var x in systems) r.AddSystem(x, SecondGrid.EndedBefore(x.AtUs) * 1_000_000);
        // Only its own frames: another program that drew in front for a while isn't the game.
        var pids = loads.Where(l => l.Game == r.Game).Select(l => l.GamePid).ToHashSet();
        foreach (var f in Frames.Kept(from, end, pids)) r.Add(f);
        r.NotePath(path);
        var (run, text) = r.Finish(end, linkSeconds, Phone.Between(from, end + 1_100_000));
        // The setup it was made on, its changes during the run, and whether the floor moved on the same setup.
        var setup = ReadSetup();
        string changes;
        lock (_lock) changes = string.Join("\n", _setupChanges.Where(c => c.AtUs > from && c.AtUs <= end).Select(c => $"{c.At:HH:mm:ss} {c.Text}"));
        string? warning = null;
        if (run.FloorMs > 0)
        {
            _floors ??= new FloorBook(Folder);
            warning = _floors.CheckAndKeep(SetupSnapshot.LinkKey(setup), run.FloorMs, DateTime.Now, run.Name);
        }
        if (warning != null) Note?.Invoke("WARNING: " + warning);
        var head = new System.Text.StringBuilder();
        head.Append("setup: ").Append(SetupSnapshot.Line(setup)).Append('\n');
        if (changes.Length > 0) head.Append("setup changes during the run:\n  ").Append(changes.Replace("\n", "\n  ")).Append('\n');
        if (warning != null) head.Append("WARNING: ").Append(warning).Append('\n');
        int firstLine = text.IndexOf('\n') + 1;
        text = text[..firstLine] + head + text[firstLine..];
        run = run with { Text = text, File = ReportPath, Setup = SetupSnapshot.Line(setup), SetupChanges = changes, FloorWarning = warning ?? "" };
        Keep(run);
        _log($"diagnostics saved '{run.Name}': {run.Seconds:0} s, lost {run.Lost}, late {run.Late}");
        return run;
    }

    /// <summary>
    /// The game a record is about: of the programs the frame watch followed, the one in front for the most seconds with
    /// the input moving, else in front the longest, else followed the longest. Not the one showing at Save: the game may
    /// be closed by then and a browser drawing. Null when none was followed.
    /// </summary>
    private static string? GameOf(IReadOnlyList<LoadSecond> loads, IReadOnlyList<LinkSecond> link)
    {
        // A load tick and a link second of the same second both come just after it ended.
        var moving = link.Where(PlayTags.Moving).Select(l => SecondGrid.EndedBefore(l.AtUs)).ToHashSet();
        return loads.Where(l => l.Game != null).GroupBy(l => l.Game!)
            .OrderByDescending(g => g.Count(l => l.GameInFront && moving.Contains(SecondGrid.EndedBefore(l.AtUs))))
            .ThenByDescending(g => g.Count(l => l.GameInFront))
            .ThenByDescending(g => g.Count())
            .Select(g => g.Key).FirstOrDefault();
    }

    private void Keep(PerfRun run)
    {
        List<PerfRun> kept;
        lock (_lock)
        {
            _runs.Insert(0, run);
            if (_runs.Count > MaxRuns) _runs.RemoveRange(MaxRuns, _runs.Count - MaxRuns);
            kept = [.. _runs];
        }
        try
        {
            // Only the kept records stay in the file, oldest first, so it never grows past MaxRuns.
            Directory.CreateDirectory(Folder);
            var sb = new System.Text.StringBuilder();
            for (int i = kept.Count - 1; i >= 0; i--) sb.Append(JsonSerializer.Serialize(kept[i], Json)).Append('\n');
            string jsonl = Path.Combine(Folder, "runs.jsonl"), tmp = jsonl + ".new";
            File.WriteAllText(tmp, sb.ToString());
            File.Move(tmp, jsonl, overwrite: true);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            _log($"performance record not saved: {e.GetType().Name}: {e.Message}");
        }
        WriteReport(kept);
    }

    /// <summary>results.html, the page of every kept record.</summary>
    public string ReportPath => Path.Combine(Folder, PerfReport.FileName);

    /// <summary>Writes results.html afresh from the kept records; returns its path, or null when it couldn't.</summary>
    public string? WriteReport() => WriteReport(Runs);

    private string? WriteReport(IReadOnlyList<PerfRun> runs)
    {
        try
        {
            return PerfReport.Write(Folder, runs);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Open somewhere that locks it: written again next time.
            _log($"performance results page not written: {e.GetType().Name}: {e.Message}");
            return null;
        }
    }

    private void LoadRuns()
    {
        try
        {
            var path = Path.Combine(Folder, "runs.jsonl");
            if (!File.Exists(path)) return;
            foreach (var line in File.ReadLines(path))
            {
                if (string.IsNullOrWhiteSpace(line)) continue;
                try
                {
                    if (JsonSerializer.Deserialize<PerfRun>(line, Json) is { } run) _runs.Insert(0, run);
                }
                catch (JsonException)
                {
                }
            }
            if (_runs.Count > MaxRuns) _runs.RemoveRange(MaxRuns, _runs.Count - MaxRuns);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            _log($"performance tests not read: {e.GetType().Name}");
        }
    }

    private string? Name(int pid)
    {
        lock (_names)
        {
            if (_names.TryGetValue(pid, out var n)) return n;
            n = _foreground.NameOf(pid);
            if (_names.Count > 500) _names.Clear();
            _names[pid] = n;
            return n;
        }
    }

    /// <summary>Once a second, on the timer: picks the game, samples the load, ends a timed record.</summary>
    internal void Tick()
    {
        try
        {
            FollowSource();
            long now = _clock.NowUs;
            int inFront = _foreground.ForegroundPid();
            int game = State == FrameWatchState.On ? Frames.Tick(inFront, now) : 0;
            bool checking, diag;
            lock (_lock) { checking = _checking; diag = _diagSinceUs != long.MinValue; }
            // The PC's load: only for the page or Diagnostics.
            var load = diag || checking ? _load?.Sample() : null;
            string? gameName = game != 0 ? Name(game) : null;
            // The program really in front, not the game: it can go on drawing behind a window that shows no frames.
            string? front = load != null ? Name(inFront) : null;
            var busy = load is { } ld ? PcBusy.Of(ld, gameName, front, Name(Environment.ProcessId))?.Text : null;
            lock (_lock)
            {
                _game = game;
                _lastLoad = load;
                _busy = checking ? busy : null;
            }
            if (!diag) return;
            if (_setupTick++ % SetupEvery == 0) CheckSetup(now);
            var second = new LoadSecond(now, load, front, PathNow?.Invoke(), game, gameName);
            lock (_lock)
            {
                _loads[_loadsHead] = second;
                _loadsHead = (_loadsHead + 1) % KeepLoads;
                if (_loadsCount < KeepLoads) _loadsCount++;
            }
        }
        catch (Exception e)
        {
            _log($"performance monitor tick failed: {e}");
        }
        finally
        {
            // The next tick just after the next whole second (a one-shot timer, so it never drifts off the grid).
            lock (_lock)
            {
                try
                {
                    _timer?.Change(DueMs(), Timeout.Infinite);
                }
                catch (ObjectDisposedException)
                {
                }
            }
        }
    }

    public void Dispose()
    {
        lock (_lock)
        {
            _watch = false;
            Apply();
        }
        _source.Dispose();
        _load?.Dispose();
    }
}
