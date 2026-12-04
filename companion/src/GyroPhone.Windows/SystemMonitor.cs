using System.Runtime.InteropServices;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Perf;

namespace GyroPhone.Windows;

/// <summary>
/// The System overlay's numbers, once a second on a thread of its own, only while such an overlay is on
/// (docs/spec/pc-overlays.md): processor load, memory in use, and each graphics card's load and memory, from the
/// counters Task Manager reads (by their English names, so any language works). No card is opened: the counters come
/// from Windows itself, so a sleeping dedicated card isn't woken or kept awake. Nothing here touches the input path.
/// </summary>
public sealed class SystemMonitor : IDisposable
{
    private readonly Action<string> _log;
    private readonly Func<IReadOnlyList<GpuInfo>> _cards;
    private readonly SystemHistory _history = new();
    private readonly AutoResetEvent _wake = new(false);
    private Thread? _thread;
    private volatile bool _on, _closing;

    /// <param name="cards">Lists the graphics cards (names, kinds, memory sizes) without opening them; asked now and then.</param>
    public SystemMonitor(Action<string> log, Func<IReadOnlyList<GpuInfo>> cards)
    {
        _log = log;
        _cards = cards;
    }

    public SystemView View => _history.View;

    /// <summary>
    /// A System overlay shows Top apps: each reading also lists the hungriest programs (the process table and the
    /// graphics cards' per-program counters, added only then). Off, nothing per program is read.
    /// </summary>
    public bool ShowTopApps
    {
        get => _topApps;
        set => _topApps = value;
    }

    private volatile bool _topApps;

    /// <summary>Each new reading, on this monitor's thread (Diagnostics keeps them while it records the PC's load).</summary>
    public Action<SystemSample>? Sampled { get; set; }

    /// <summary>Samples while <paramref name="on"/>; off, the thread waits and holds no counters.</summary>
    public void Watch(bool on)
    {
        if (on == _on) return;
        _on = on;
        if (on && _thread == null)
        {
            _thread = new Thread(Run) { IsBackground = true, Name = "System overlay", Priority = ThreadPriority.BelowNormal };
            _thread.Start();
        }
        _wake.Set();
    }

    private void Run()
    {
        while (!_closing)
        {
            if (!_on)
            {
                _wake.WaitOne();
                continue;
            }
            using (var q = new Counters(_log))
            {
                IReadOnlyList<GpuInfo> cards = [];
                long cardsAt = 0; // 0 = never listed
                while (_on && !_closing)
                {
                    long now = Environment.TickCount64;
                    long atUs = StopwatchClock.Instance.NowUs;
                    var s = q.Sample(ref cards, ref cardsAt, now, _cards, _log, _topApps);
                    if (s != null)
                    {
                        s = s with { AtUs = atUs };
                        _history.Add(s);
                        try
                        {
                            Sampled?.Invoke(s);
                        }
                        catch (Exception e)
                        {
                            _log($"system reading not kept: {e.GetType().Name}: {e.Message}");
                        }
                    }
                    // Just after the next whole second of the clock the overlays' graphs share (SecondGrid), however
                    // long reading took, so each reading covers one of their seconds.
                    long toNextUs = 1_000_000 - StopwatchClock.Instance.NowUs % 1_000_000;
                    _wake.WaitOne(Math.Max(50, (int)(toNextUs / 1000) + 5));
                }
            }
            _history.Clear();
        }
    }

    public void Dispose()
    {
        _closing = true;
        _on = false;
        _wake.Set();
    }

    /// <summary>One open set of counters (closed while no System overlay is on).</summary>
    private sealed class Counters : IDisposable
    {
        private IntPtr _query, _cpu, _engines, _dedicated, _shared, _procDedicated, _procShared;
        private bool _primed, _procAdded;
        private readonly Action<string> _log;
        private ProcessTable? _processes;

        public Counters(Action<string> log)
        {
            _log = log;
            if (PdhOpenQueryW(null, IntPtr.Zero, out _query) != 0)
            {
                _query = IntPtr.Zero;
                log("system overlay: performance counters unavailable");
                return;
            }
            // Processor Utility is what Task Manager shows (it counts boost clocks); older Windows has only Processor Time.
            if (PdhAddEnglishCounterW(_query, @"\Processor Information(_Total)\% Processor Utility", IntPtr.Zero, out _cpu) != 0
                && PdhAddEnglishCounterW(_query, @"\Processor(_Total)\% Processor Time", IntPtr.Zero, out _cpu) != 0)
                _cpu = IntPtr.Zero;
            if (PdhAddEnglishCounterW(_query, @"\GPU Engine(*)\Utilization Percentage", IntPtr.Zero, out _engines) != 0) _engines = IntPtr.Zero;
            if (PdhAddEnglishCounterW(_query, @"\GPU Adapter Memory(*)\Dedicated Usage", IntPtr.Zero, out _dedicated) != 0) _dedicated = IntPtr.Zero;
            if (PdhAddEnglishCounterW(_query, @"\GPU Adapter Memory(*)\Shared Usage", IntPtr.Zero, out _shared) != 0) _shared = IntPtr.Zero;
            if (_engines == IntPtr.Zero || _dedicated == IntPtr.Zero) log("system overlay: GPU counters unavailable (Windows 10 1709 or later has them)");
        }

        [System.Diagnostics.CodeAnalysis.SuppressMessage("Maintainability", "CA1502:Avoid excessive complexity", Justification = "Split in the code cleanup (docs/cleanup-plan.md).")]
        public SystemSample? Sample(ref IReadOnlyList<GpuInfo> cards, ref long cardsAt, long now, Func<IReadOnlyList<GpuInfo>> list, Action<string> log, bool top)
        {
            if (_query == IntPtr.Zero) return null;
            // Top apps' per-program memory counters join the query only once they are wanted (they count from their first collect).
            if (top && !_procAdded)
            {
                _procAdded = true;
                if (PdhAddEnglishCounterW(_query, @"\GPU Process Memory(*)\Dedicated Usage", IntPtr.Zero, out _procDedicated) != 0) _procDedicated = IntPtr.Zero;
                if (PdhAddEnglishCounterW(_query, @"\GPU Process Memory(*)\Shared Usage", IntPtr.Zero, out _procShared) != 0) _procShared = IntPtr.Zero;
            }
            if (!top && _procAdded)
            {
                // Off again: nothing per program is read any more.
                _procAdded = false;
                if (_procDedicated != IntPtr.Zero) PdhRemoveCounter(_procDedicated);
                if (_procShared != IntPtr.Zero) PdhRemoveCounter(_procShared);
                _procDedicated = _procShared = IntPtr.Zero;
                _processes?.Dispose();
                _processes = null;
            }
            if (PdhCollectQueryData(_query) != 0) return null;
            if (!_primed)
            {
                _primed = true; // rates need two samples
                return null;
            }
            double cpu = _cpu != IntPtr.Zero && Single(_cpu, out double c) ? Math.Clamp(c, 0, 100) : 0;
            var (ramUsed, ramTotal) = Ram();

            var engines = _engines != IntPtr.Zero ? Array(_engines) : [];
            var loads = SystemText.Loads(engines);
            var dedicated = ByCard(_dedicated);
            var shared = ByCard(_shared);
            // The cards' names and sizes: listed again every 30 s, and at once (5 s apart at most) when an unknown card counts.
            var known = cards;
            bool unknown = dedicated.Keys.Concat(loads.Keys).Any(l => !known.Any(k => k.Luid == l));
            if (cardsAt == 0 || now - cardsAt > 30_000 || unknown && now - cardsAt > 5_000)
            {
                cardsAt = now;
                try
                {
                    var was = cards;
                    cards = list();
                    if (!was.SequenceEqual(cards))
                        log("system overlay: cards: " + (cards.Count == 0 ? "none" : string.Join(", ", cards.Select(k => $"{k.Name} ({(k.Integrated ? "integrated" : "dedicated")}, {k.Luid:x})"))));
                }
                catch (Exception e)
                {
                    log($"system overlay: graphics cards not listed: {e.GetType().Name}: {e.Message}");
                }
            }
            var gpus = new GpuStat[cards.Count];
            for (int i = 0; i < cards.Count; i++)
            {
                var k = cards[i];
                double own = dedicated.GetValueOrDefault(k.Luid), sh = shared.GetValueOrDefault(k.Luid);
                gpus[i] = k.Integrated
                    ? new GpuStat(k.Luid, k.Name, true, loads.GetValueOrDefault(k.Luid), own + sh, k.Dedicated + k.Shared)
                    : new GpuStat(k.Luid, k.Name, false, loads.GetValueOrDefault(k.Luid), own, k.Dedicated);
            }
            return new SystemSample(cpu, ramUsed, ramTotal, gpus) { Top = top ? Top(engines, cards) : null };
        }

        /// <summary>The hungriest programs now: the process table for processor and memory, the per-program GPU counters for each card.</summary>
        private TopApps? Top(List<KeyValuePair<string, double>> engines, IReadOnlyList<GpuInfo> cards)
        {
            try
            {
                _processes ??= new ProcessTable();
                var table = _processes.Read();
                if (table is not { } t) return null;
                var integrated = cards.Where(c => c.Integrated).Select(c => c.Luid).ToHashSet();
                var memory = new List<KeyValuePair<string, double>>();
                if (_procDedicated != IntPtr.Zero) memory.AddRange(Array(_procDedicated));
                // The integrated card's memory is its own plus shared, as its row counts it.
                if (_procShared != IntPtr.Zero) memory.AddRange(Array(_procShared).Where(x => integrated.Contains(SystemText.LuidOf(x.Key))));
                var procs = _processes;
                return new TopApps(t.Cpu, t.Ram, TopApps.OnCards(engines, memory, procs.NameOf));
            }
            catch (Exception e)
            {
                _log($"system overlay: top apps not read: {e.GetType().Name}: {e.Message}");
                return null;
            }
        }

        private Dictionary<long, double> ByCard(IntPtr counter)
        {
            var by = new Dictionary<long, double>();
            if (counter == IntPtr.Zero) return by;
            foreach (var (instance, v) in Array(counter))
            {
                long luid = SystemText.LuidOf(instance);
                if (luid != 0) by[luid] = by.GetValueOrDefault(luid) + v;
            }
            return by;
        }

        public void Dispose()
        {
            if (_query != IntPtr.Zero) PdhCloseQuery(_query);
            _query = IntPtr.Zero;
            _processes?.Dispose();
            _processes = null;
        }
    }

    private static (double Used, double Total) Ram()
    {
        var m = new MemoryStatusEx { Length = (uint)Marshal.SizeOf<MemoryStatusEx>() };
        if (!GlobalMemoryStatusEx(ref m)) return (0, 0);
        return (m.TotalPhys - m.AvailPhys, m.TotalPhys);
    }

    private static bool Single(IntPtr counter, out double value)
    {
        value = 0;
        if (PdhGetFormattedCounterValue(counter, FmtDouble | FmtNoCap100, out _, out var v) != 0 || v.Status != 0) return false;
        value = v.Value;
        return true;
    }

    private static unsafe List<KeyValuePair<string, double>> Array(IntPtr counter)
    {
        var list = new List<KeyValuePair<string, double>>();
        uint size = 0;
        PdhGetFormattedCounterArrayW(counter, FmtDouble | FmtNoCap100, ref size, out _, IntPtr.Zero);
        if (size == 0) return list;
        size += 16384; // programs (and so GPU engine instances) can come between the two calls
        var buf = Marshal.AllocHGlobal((int)size);
        try
        {
            if (PdhGetFormattedCounterArrayW(counter, FmtDouble | FmtNoCap100, ref size, out uint count, buf) != 0) return list;
            for (int i = 0; i < count; i++)
            {
                var item = (Item*)(buf + i * sizeof(Item));
                if (item->Value.Status != 0) continue;
                list.Add(new(Marshal.PtrToStringUni(item->Name) ?? "", item->Value.Value));
            }
        }
        finally
        {
            Marshal.FreeHGlobal(buf);
        }
        return list;
    }

    private const uint FmtDouble = 0x00000200;
    // Byte counts are far over 100: without this PDH caps them.
    private const uint FmtNoCap100 = 0x00008000;

    [StructLayout(LayoutKind.Sequential)]
    private struct FmtValue
    {
        public uint Status;
        public double Value;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct Item
    {
        public IntPtr Name;
        public FmtValue Value;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MemoryStatusEx
    {
        public uint Length;
        public uint MemoryLoad;
        public ulong TotalPhys;
        public ulong AvailPhys;
        public ulong TotalPageFile;
        public ulong AvailPageFile;
        public ulong TotalVirtual;
        public ulong AvailVirtual;
        public ulong AvailExtendedVirtual;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GlobalMemoryStatusEx(ref MemoryStatusEx buffer);

    [DllImport("pdh.dll", CharSet = CharSet.Unicode)]
    private static extern int PdhOpenQueryW(string? source, IntPtr user, out IntPtr query);

    [DllImport("pdh.dll", CharSet = CharSet.Unicode)]
    private static extern int PdhAddEnglishCounterW(IntPtr query, string path, IntPtr user, out IntPtr counter);

    [DllImport("pdh.dll")]
    private static extern int PdhCollectQueryData(IntPtr query);

    [DllImport("pdh.dll")]
    private static extern int PdhGetFormattedCounterValue(IntPtr counter, uint format, out uint type, out FmtValue value);

    [DllImport("pdh.dll", CharSet = CharSet.Unicode)]
    private static extern int PdhGetFormattedCounterArrayW(IntPtr counter, uint format, ref uint size, out uint count, IntPtr items);

    [DllImport("pdh.dll")]
    private static extern int PdhCloseQuery(IntPtr query);

    [DllImport("pdh.dll")]
    private static extern int PdhRemoveCounter(IntPtr counter);
}
