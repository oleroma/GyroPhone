using GyroPhone.Host.Update;

namespace GyroPhone.Tray;

/// <summary>
/// Shuts down, updates and starts again when a newer build waits next to this exe. The install hook never
/// touches a running exe: it puts the new build at "&lt;exe&gt;.new". A folder watcher notices it about 300 ms
/// after it lands (the 5 s check stays as a fallback for a missed event); then it
/// stops the watcher, starts the .new file as an <see cref="UpdateFinisher"/> and exits cleanly (release-all,
/// bye). The finisher moves itself over this exe once it has exited and starts it again, even with a phone
/// connected (Olex: always restart on update); the phone reconnects by itself. The exe is single-file and
/// reads parts of itself by path while it runs, which is why it must never be renamed or replaced under a
/// running instance. The path never changes, so the firewall rule and the Start with Windows entry stay
/// valid, and settings and pairing live in %APPDATA%\GyroPhone. Local builds (no CI version) never update.
/// Running as administrator it only says that a build waits: any program of this user can write the .new file,
/// so it isn't trusted with admin rights.
/// Runs on the UI thread.
/// </summary>
internal sealed class CompanionUpdater : IDisposable
{
    private const int TickMs = 5_000;
    /// <summary>After the folder watcher sees the .new file, how long to wait for more events (the copy finishing).</summary>
    private const int SettleMs = 300;

    private readonly string _exePath, _newPath, _oldPath;
    private readonly string _version;
    private readonly Action<string> _log;
    private readonly Func<bool> _paused;
    private readonly Action _exitForUpdate;
    private readonly System.Windows.Forms.Timer _timer;
    private readonly System.Windows.Forms.Timer _settle;
    private FileSystemWatcher? _watcher;
    private SynchronizationContext? _ui;
    private bool _restarting, _disposed;
    private string? _lastNew = "";
    /// <summary>The .new build (<see cref="UpdateFinisher.StampOf"/>) a failed update came back from: not tried again until reinstalled.</summary>
    private string? _failedStamp;

    /// <summary>The newer build next to this exe, or null: this instance is about to restart into it, unless <see cref="Waits"/>.</summary>
    public string? Pending { get; private set; }

    /// <summary>A newer build waits until the companion runs without administrator rights.</summary>
    public bool Waits => Pending != null && _admin;

    /// <summary><see cref="Pending"/> in a few words, for the version lines.</summary>
    public string? PendingText => Pending == null ? null : _admin ? $"update to {Pending} waits" : $"restarting into {Pending}";

    private readonly bool _admin = GyroPhone.Windows.ElevationProbe.IsSelfElevated;

    public event Action? Changed;

    public CompanionUpdater(string exePath, string version, Action<string> log, Action exitForUpdate, bool updateFailed, Func<bool> paused)
    {
        _exePath = exePath;
        _newPath = exePath + UpdateFinisher.NewSuffix;
        _oldPath = exePath + ".old";
        _version = version;
        _log = log;
        _exitForUpdate = exitForUpdate;
        _paused = paused;
        _timer = new System.Windows.Forms.Timer { Interval = TickMs };
        _timer.Tick += (_, _) => Tick();
        _settle = new System.Windows.Forms.Timer { Interval = SettleMs };
        _settle.Tick += (_, _) =>
        {
            _settle.Stop();
            if (!_restarting && !_disposed) Tick();
        };
        if (updateFailed) _failedStamp = UpdateFinisher.StampOf(_newPath);
    }

    public void Start()
    {
        if (UpdateInfo.BuildNumber(_version) == null)
        {
            _log($"self-restart off: {_version} is not a CI build");
            return;
        }
        _log(_admin ? $"self-restart off: running as administrator; {_version} watches {_newPath} to say when an update waits"
            : $"self-restart on: {_version} watches {_newPath}");
        if (_failedStamp != null) _log($"update to {_failedStamp} failed; not retrying it until it is installed again");
        _timer.Start();
        WatchFolder();
        // No restart yet: this runs before the message loop, where exiting would leave the process hanging.
        // The first timer tick restarts.
        Tick(restart: false);
    }

    /// <summary>Restarts now if a new build is waiting.</summary>
    public void TryRestart()
    {
        var pending = Pending;
        if (pending == null || _admin || _restarting || _disposed) return;
        _restarting = true;
        _timer.Stop();
        _log($"new build {pending} at {_newPath}, restarting");
        // Starting the 190 MB .new file waits for the antivirus to check it (about 4 s). That happens on the
        // thread pool, so this build keeps serving the phone and drawing overlays meanwhile; it exits only
        // once the finisher runs, and the finisher's move keeps the checked file, so the gap is short.
        var ui = _ui ?? SynchronizationContext.Current;
        var clock = System.Diagnostics.Stopwatch.StartNew();
        Task.Run(() => UpdateFinisher.Launch(_newPath, tray: true, _paused(), _log)).ContinueWith(t =>
        {
            void Done(object? _)
            {
                if (_disposed) return;
                if (t.IsCompletedSuccessfully && t.Result)
                {
                    _log($"update: finisher started in {clock.ElapsedMilliseconds} ms, exiting");
                    _exitForUpdate();
                    return;
                }
                // Keep running this build; the update is tried again when .new changes.
                _failedStamp = UpdateFinisher.StampOf(_newPath);
                _restarting = false;
                Pending = null;
                Changed?.Invoke();
                _timer.Start();
            }
            if (ui != null) ui.Post(Done, null);
            else Done(null);
        }, TaskScheduler.Default);
    }

    private void Tick(bool restart = true)
    {
        if (!_admin && File.Exists(_oldPath)) TryDelete(_oldPath); // left by builds that swapped the running exe
        string? onDisk = NewVersion();
        if (onDisk != _lastNew)
        {
            _lastNew = onDisk;
            if (onDisk != null) _log($"self-restart: {_newPath} is {onDisk}");
        }
        if (onDisk != null && string.Equals(onDisk, _version, StringComparison.OrdinalIgnoreCase))
        {
            if (!_admin) TryDelete(_newPath); // the finisher this build came from; it may still be exiting
            onDisk = null;
        }
        string? pending = UpdateInfo.IsReplaced(_version, onDisk)
            && (_failedStamp == null || UpdateFinisher.StampOf(_newPath) != _failedStamp) ? onDisk : null;
        if (pending != Pending)
        {
            Pending = pending;
            if (pending != null) _log($"new build {pending} installed, {(_admin ? "waiting until this runs without administrator rights" : "restarting")}");
            Changed?.Invoke();
        }
        if (restart) TryRestart();
    }

    /// <summary>
    /// Watches the exe's folder for the .new file, so an install is noticed at once. The events arrive on
    /// the thread pool and are posted to the UI thread, where a short settle timer runs the check.
    /// </summary>
    private void WatchFolder()
    {
        _ui = SynchronizationContext.Current;
        var dir = Path.GetDirectoryName(_newPath);
        if (_ui == null || string.IsNullOrEmpty(dir))
        {
            _log($"self-restart: folder watch off; checking every {TickMs / 1000} s");
            return;
        }
        try
        {
            var w = new FileSystemWatcher(dir, Path.GetFileName(_newPath))
            {
                NotifyFilter = NotifyFilters.FileName | NotifyFilters.LastWrite | NotifyFilters.Size,
                IncludeSubdirectories = false,
            };
            w.Created += (_, _) => Kick();
            w.Changed += (_, _) => Kick();
            w.Renamed += (_, _) => Kick();
            w.EnableRaisingEvents = true;
            _watcher = w;
        }
        catch (Exception e) when (e is ArgumentException or IOException or PlatformNotSupportedException)
        {
            _log($"self-restart: folder watch off ({e.GetType().Name}); checking every {TickMs / 1000} s");
        }
    }

    /// <summary>A folder event (thread pool): run the check on the UI thread once the events settle.</summary>
    private void Kick() => _ui?.Post(_ =>
    {
        if (_disposed) return;
        _settle.Stop();
        _settle.Start();
    }, null);

    /// <summary>The version of the waiting .new build, or null when there is none (or it can't be read yet).</summary>
    private string? NewVersion() => UpdateFinisher.VersionOf(_newPath);

    private static void TryDelete(string path)
    {
        try
        {
            File.Delete(path);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // still running; retried on a later tick
        }
    }

    public void Dispose()
    {
        _disposed = true;
        _watcher?.Dispose();
        _timer.Dispose();
        _settle.Dispose();
    }
}
