namespace GyroPhone.Host.Perf;

/// <summary>One frame the game showed: when, how long after the one before, and whether that was a jump.</summary>
public readonly record struct Frame(long AtUs, float Ms, bool Jump);

/// <summary>The game's frames as the Performance page shows them now.</summary>
/// <param name="Pid">The game's process, 0 when no game shows frames.</param>
/// <param name="Focused">The game is the window in front.</param>
/// <param name="Fps">Frames in the second up to the newest frame (by the frames' own times: Windows hands them over in batches).</param>
/// <param name="Low1Fps">The last minute's slowest 1% of frames, as frames per second.</param>
/// <param name="Jumps">Jumps in the last minute.</param>
/// <param name="WorstMs">The longest frame in the last minute.</param>
/// <param name="Recent">The last <see cref="FrameStats.GraphUs"/> of frames, oldest first.</param>
/// <param name="PerSecond">
/// The last <see cref="FrameStats.HistorySeconds"/> seconds up to the newest frame, oldest first: frames in each
/// (NaN before the game's first frame); empty without a game.
/// </param>
/// <param name="SlowestPerSecond">The same seconds' longest frame each, as frames per second (NaN with none).</param>
public sealed record FrameView(int Pid, bool Focused, double Fps, double Low1Fps, int Jumps, double WorstMs, Frame[] Recent,
    float[] PerSecond, float[] SlowestPerSecond)
{
    public static readonly FrameView None = new(0, false, 0, 0, 0, 0, [], [], []);
}

/// <summary>
/// Follows the frames one game shows (docs/spec/pc-companion.md, "Performance"). Every program that
/// draws with Direct3D reports each frame (<see cref="Present"/>); once a second <see cref="Tick"/> picks
/// the game: the window in front if it shows frames, else the game picked before while it still does,
/// else whichever shows the most. A frame is a jump when it takes at least <see cref="JumpFactor"/> times
/// the middle of the frames before it and at least <see cref="JumpExtraMs"/> more: one rule at any frame rate.
/// A frame after a pause of <see cref="PauseMs"/> or more (the game in the background, a loading screen)
/// starts afresh instead. A recording gets the game's frames only while it is in front, from
/// <see cref="SettleUs"/> after it came there.
/// </summary>
public sealed class FrameStats
{
    public const double JumpFactor = 2.0, JumpExtraMs = 8, PauseMs = 1000;
    /// <summary>A recording skips this long after the game comes to the front (switching windows makes its own hitches).</summary>
    public const long SettleUs = 3_000_000;
    /// <summary>The middle frame time is of this many frames before.</summary>
    public const int MiddleOf = 60;
    /// <summary>How much the graph shows.</summary>
    public const long GraphUs = 10_000_000;
    private const long KeepUs = 60_000_000;
    /// <summary>Seconds the FPS overlay's graph shows.</summary>
    public const int HistorySeconds = 60;
    /// <summary>Frames this much older than now count as stopped (more than the watcher's delivery delay).</summary>
    private const long StaleUs = 1_500_000;

    private readonly object _lock = new();
    private readonly Func<int, bool> _skip;
    private Dictionary<int, int> _counts = [], _lastCounts = [];
    private int _game;
    private bool _focused;
    private long _focusedSinceUs;
    private long _lastUs = -1;
    private readonly float[] _before = new float[MiddleOf];
    private readonly float[] _sorted = new float[MiddleOf];
    private int _beforeCount, _beforeHead;
    private readonly Queue<Frame> _frames = new();
    private PerfRecording? _recording;

    /// <param name="skip">Processes never taken for the game (the companion itself, the desktop compositor).</param>
    public FrameStats(Func<int, bool> skip) => _skip = skip;

    /// <summary>The recording that gets the focused game's frames, or null.</summary>
    public PerfRecording? Recording
    {
        get { lock (_lock) return _recording; }
        set { lock (_lock) _recording = value; }
    }

    /// <summary>Process <paramref name="pid"/> showed a frame at <paramref name="atUs"/>. Any thread (the frame watcher's).</summary>
    public void Present(int pid, long atUs)
    {
        lock (_lock)
        {
            _counts[pid] = _counts.GetValueOrDefault(pid) + 1;
            if (pid != _game) return;
            long last = _lastUs;
            _lastUs = atUs;
            if (last < 0) return;
            double ms = (atUs - last) / 1000.0;
            if (ms <= 0) return;
            if (ms >= PauseMs)
            {
                _beforeCount = 0;
                return;
            }
            var f = new Frame(atUs, (float)ms, IsJump(ms));
            Remember((float)ms);
            _frames.Enqueue(f);
            if (_focused && atUs >= _focusedSinceUs + SettleUs) _recording?.Add(f);
        }
    }

    private bool IsJump(double ms)
    {
        if (_beforeCount < MiddleOf / 2) return false;
        Array.Copy(_before, _sorted, _beforeCount);
        Array.Sort(_sorted, 0, _beforeCount);
        double mid = _sorted[_beforeCount / 2];
        return ms >= mid * JumpFactor && ms >= mid + JumpExtraMs;
    }

    private void Remember(float ms)
    {
        _before[_beforeHead] = ms;
        _beforeHead = (_beforeHead + 1) % MiddleOf;
        if (_beforeCount < MiddleOf) _beforeCount++;
    }

    /// <summary>Once a second: picks the game (see the class) and drops old frames. Returns the game's process, or 0.</summary>
    public int Tick(int foregroundPid, long nowUs)
    {
        lock (_lock)
        {
            (_lastCounts, _counts) = (_counts, _lastCounts);
            _counts.Clear();
            int pick = 0, most = 0;
            if (foregroundPid != 0 && _lastCounts.ContainsKey(foregroundPid) && !_skip(foregroundPid)) pick = foregroundPid;
            else if (_game != 0 && _lastCounts.ContainsKey(_game)) pick = _game;
            else
            {
                foreach (var (pid, n) in _lastCounts)
                    if (n > most && !_skip(pid))
                    {
                        most = n;
                        pick = pid;
                    }
            }
            if (pick != _game)
            {
                _game = pick;
                _lastUs = -1;
                _beforeCount = 0;
                _frames.Clear();
            }
            bool focused = pick != 0 && pick == foregroundPid;
            if (focused && !_focused) _focusedSinceUs = nowUs;
            _focused = focused;
            while (_frames.Count > 0 && _frames.Peek().AtUs < nowUs - KeepUs) _frames.Dequeue();
            return _game;
        }
    }

    public FrameView View(long nowUs)
    {
        lock (_lock)
        {
            if (_game == 0) return FrameView.None;
            int fps = 0, jumps = 0;
            double worst = 0;
            var recent = new List<Frame>();
            var all = new List<float>(_frames.Count);
            // The second up to the newest frame; none for a game that stopped showing frames.
            long newest = _frames.Count > 0 ? _lastUs : -1;
            long secondFrom = newest >= nowUs - StaleUs ? newest - 1_000_000 : long.MaxValue;
            // The graph's seconds end at the newest frame while frames come (as the number does), else now.
            long end = newest >= nowUs - StaleUs ? newest : nowUs;
            var perSecond = new float[HistorySeconds];
            var longest = new float[HistorySeconds];
            long first = _frames.Count > 0 ? _frames.Peek().AtUs - (long)(_frames.Peek().Ms * 1000) : end;
            foreach (var f in _frames)
            {
                if (f.AtUs > secondFrom) fps++;
                if (f.AtUs > nowUs - GraphUs) recent.Add(f);
                if (f.Jump) jumps++;
                if (f.Ms > worst) worst = f.Ms;
                all.Add(f.Ms);
                long back = end - f.AtUs;
                if (back < 0 || back >= HistorySeconds * 1_000_000L) continue;
                int i = HistorySeconds - 1 - (int)(back / 1_000_000);
                perSecond[i]++;
                if (f.Ms > longest[i]) longest[i] = f.Ms;
            }
            var slowest = new float[HistorySeconds];
            for (int i = 0; i < HistorySeconds; i++)
            {
                // A second that ended before the game's first frame wasn't watched.
                long secondEnd = end - (HistorySeconds - 1 - i) * 1_000_000L;
                if (secondEnd <= first) perSecond[i] = float.NaN;
                slowest[i] = longest[i] > 0 ? 1000f / longest[i] : float.NaN;
            }
            return new FrameView(_game, _focused, fps, Low1Fps(all), jumps, worst, [.. recent], perSecond, slowest);
        }
    }

    /// <summary>
    /// The game's frames in the second up to its newest frame (by the frames' own times, as <see cref="View"/>):
    /// count, jumps, longest (ms), and whether it is in front.
    /// </summary>
    public (int Frames, int Jumps, float WorstMs, bool Focused, int Pid) LastSecond(long nowUs)
    {
        lock (_lock)
        {
            int n = 0, jumps = 0;
            float worst = 0;
            long newest = _frames.Count > 0 ? _lastUs : -1;
            long from = newest >= nowUs - StaleUs ? newest - 1_000_000 : long.MaxValue;
            foreach (var f in _frames)
            {
                if (f.AtUs <= from) continue;
                n++;
                if (f.Jump) jumps++;
                if (f.Ms > worst) worst = f.Ms;
            }
            return (n, jumps, worst, _focused, _game);
        }
    }

    /// <summary>The slowest 1% of <paramref name="ms"/> (at least one frame), as frames per second; 0 without frames.</summary>
    public static double Low1Fps(List<float> ms)
    {
        if (ms.Count == 0) return 0;
        ms.Sort();
        int n = Math.Max(1, ms.Count / 100);
        double sum = 0;
        for (int i = ms.Count - n; i < ms.Count; i++) sum += ms[i];
        return 1000.0 / (sum / n);
    }
}
