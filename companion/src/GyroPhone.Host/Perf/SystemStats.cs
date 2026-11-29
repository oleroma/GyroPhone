using System.Globalization;

namespace GyroPhone.Host.Perf;

/// <summary>One graphics card's second: how busy its busiest engine was and how much of its memory is used.</summary>
/// <param name="Luid">Windows' id for the card (as DXGI and the GPU counters give it).</param>
/// <param name="MemUsed">Bytes in use: the dedicated card's own memory; the integrated card's own and shared memory.</param>
/// <param name="MemTotal">Bytes it can use, the same way (0 = not known).</param>
public readonly record struct GpuStat(long Luid, string Name, bool Integrated, double LoadPct, double MemUsed, double MemTotal);

/// <summary>One second of the PC's load (the System overlay, docs/spec/pc-overlays.md).</summary>
public sealed record SystemSample(double CpuPct, double RamUsed, double RamTotal, GpuStat[] Gpus)
{
    /// <summary>The hungriest programs that second, only while a System overlay shows Top apps; else null.</summary>
    public TopApps? Top { get; init; }

    /// <summary>When it was read, on the engine's clock: just after the second it covers (<see cref="SecondGrid.EndedBefore"/>).</summary>
    public long AtUs { get; init; }
}

/// <summary>One program (all its processes together) in a Top apps list: its name and its share or bytes.</summary>
/// <param name="Value">CPU: % of the whole processor; RAM: bytes of its own memory in use; a graphics card: its load %.</param>
/// <param name="Memory">A graphics card: its memory on that card, bytes; else 0.</param>
public readonly record struct AppStat(string Name, double Value, double Memory = 0);

/// <summary>The hungriest programs: on the processor, by memory, and on each graphics card (by its id), most first.</summary>
public sealed record TopApps(AppStat[] Cpu, AppStat[] Ram, IReadOnlyDictionary<long, AppStat[]> Gpus)
{
    /// <summary>How many of each are kept (an overlay shows up to this many).</summary>
    public const int Kept = 5;

    /// <summary>The <see cref="Kept"/> biggest of <paramref name="byName"/>, most first, leaving out those under <paramref name="floor"/>.</summary>
    public static AppStat[] Most(IEnumerable<AppStat> byName, double floor = 0) =>
        [.. byName.Where(a => a.Value > floor || a.Memory > floor).OrderByDescending(a => a.Value).ThenByDescending(a => a.Memory).Take(Kept)];

    /// <summary>
    /// Each card's programs from GPU Engine instances (load per engine) and GPU Process Memory instances (bytes), both
    /// named "pid_1234_luid_…": a program's load on a card is its busiest engine there, as Task Manager shows it, summed
    /// over its processes; <paramref name="nameOf"/> names a process (null: gone, left out).
    /// </summary>
    public static Dictionary<long, AppStat[]> OnCards(IEnumerable<KeyValuePair<string, double>> engines,
        IEnumerable<KeyValuePair<string, double>> memory, Func<int, string?> nameOf)
    {
        var load = new Dictionary<(long Luid, int Pid, string Engine), double>();
        foreach (var (instance, v) in engines)
        {
            long luid = SystemText.LuidOf(instance);
            int pid = SystemText.PidOf(instance);
            if (luid == 0 || pid <= 0) continue;
            var key = (luid, pid, SystemText.EngineOf(instance));
            load[key] = load.GetValueOrDefault(key) + v;
        }
        var perPid = new Dictionary<(long Luid, int Pid), (double Load, double Mem)>();
        foreach (var ((luid, pid, _), v) in load)
        {
            var k = (luid, pid);
            var cur = perPid.GetValueOrDefault(k);
            perPid[k] = (Math.Max(cur.Load, v), cur.Mem);
        }
        foreach (var (instance, v) in memory)
        {
            long luid = SystemText.LuidOf(instance);
            int pid = SystemText.PidOf(instance);
            if (luid == 0 || pid <= 0) continue;
            var k = (luid, pid);
            var cur = perPid.GetValueOrDefault(k);
            perPid[k] = (cur.Load, cur.Mem + v);
        }
        var byName = new Dictionary<(long Luid, string Name), (double Load, double Mem)>();
        foreach (var ((luid, pid), (l, m)) in perPid)
        {
            if (nameOf(pid) is not { Length: > 0 } name) continue;
            var k = (luid, name);
            var cur = byName.GetValueOrDefault(k);
            byName[k] = (cur.Load + l, cur.Mem + m);
        }
        var cards = new Dictionary<long, AppStat[]>();
        foreach (var g in byName.GroupBy(x => x.Key.Luid))
            cards[g.Key] = Most(g.Select(x => new AppStat(x.Key.Name, Math.Min(100, x.Value.Load), x.Value.Mem)), 0.05);
        return cards;
    }
}

/// <summary>A graphics card as Windows lists it: no card is opened to know this.</summary>
public readonly record struct GpuInfo(long Luid, string Name, bool Integrated, double Dedicated, double Shared);

/// <summary>The last <see cref="Span"/> seconds, oldest first, and a number that grows with each new second.</summary>
public sealed record SystemView(SystemSample[] Samples, int Version)
{
    public const int Span = 60;
}

/// <summary>The newest <see cref="SystemView.Span"/> samples (thread-safe: one writer, any readers).</summary>
public sealed class SystemHistory
{
    private readonly Queue<SystemSample> _samples = new();
    private SystemView _view = new([], 0);

    public void Add(SystemSample s)
    {
        lock (_samples)
        {
            _samples.Enqueue(s);
            while (_samples.Count > SystemView.Span) _samples.Dequeue();
            _view = new SystemView([.. _samples], _view.Version + 1);
        }
    }

    /// <summary>Forgets the samples (the overlay went away: an old graph would show a gap as flat).</summary>
    public void Clear()
    {
        lock (_samples)
        {
            _samples.Clear();
            _view = new SystemView([], _view.Version + 1);
        }
    }

    public SystemView View => Volatile.Read(ref _view);
}

/// <summary>Reading Windows' GPU counter names and writing the overlay's numbers.</summary>
public static class SystemText
{
    /// <summary>
    /// The card id in a GPU counter's instance name ("pid_1234_luid_0x00000000_0x0000D1A3_phys_0_eng_0_engtype_3D",
    /// "luid_0x00000000_0x0000D1A3_phys_0"), or 0.
    /// </summary>
    public static long LuidOf(string instance)
    {
        int at = instance.IndexOf("luid_0x", StringComparison.OrdinalIgnoreCase);
        if (at < 0) return 0;
        var parts = instance[(at + 5)..].Split('_');
        if (parts.Length < 2 || !Hex(parts[0], out uint high) || !Hex(parts[1], out uint low)) return 0;
        return ((long)high << 32) | low;
    }

    /// <summary>The process id in a GPU counter's instance name ("pid_1234_luid_…" = 1234), or 0.</summary>
    public static int PidOf(string instance)
    {
        if (!instance.StartsWith("pid_", StringComparison.OrdinalIgnoreCase)) return 0;
        int end = instance.IndexOf('_', 4);
        return int.TryParse(end < 0 ? instance[4..] : instance[4..end], NumberStyles.None, CultureInfo.InvariantCulture, out int pid) ? pid : 0;
    }

    /// <summary>"1.2 GB", "340 MB".</summary>
    public static string Bytes(double bytes)
    {
        const double Mb = 1024.0 * 1024, Gb = Mb * 1024;
        return bytes >= Gb ? (bytes / Gb).ToString(bytes / Gb < 10 ? "0.0" : "0", CultureInfo.InvariantCulture) + " GB"
            : (bytes / Mb).ToString("0", CultureInfo.InvariantCulture) + " MB";
    }

    /// <summary>The engine of a GPU Engine instance ("…_phys_0_eng_3_…" = "0_3"), or "".</summary>
    public static string EngineOf(string instance)
    {
        int p = instance.IndexOf("_phys_", StringComparison.OrdinalIgnoreCase);
        int e = instance.IndexOf("_eng_", StringComparison.OrdinalIgnoreCase);
        if (p < 0 || e < p) return "";
        string phys = instance[(p + 6)..e];
        string rest = instance[(e + 5)..];
        int end = rest.IndexOf('_');
        return phys + "_" + (end < 0 ? rest : rest[..end]);
    }

    private static bool Hex(string s, out uint v) =>
        uint.TryParse(s.StartsWith("0x", StringComparison.OrdinalIgnoreCase) ? s[2..] : s, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out v);

    /// <summary>
    /// A card's load as Task Manager shows it: each engine's use summed over the programs on it, the busiest engine (0-100).
    /// </summary>
    public static Dictionary<long, double> Loads(IEnumerable<KeyValuePair<string, double>> engines)
    {
        var byEngine = new Dictionary<(long, string), double>();
        foreach (var (instance, v) in engines)
        {
            long luid = LuidOf(instance);
            if (luid == 0) continue;
            var key = (luid, EngineOf(instance));
            byEngine[key] = byEngine.GetValueOrDefault(key) + v;
        }
        var loads = new Dictionary<long, double>();
        foreach (var ((luid, _), v) in byEngine)
            loads[luid] = Math.Min(100, Math.Max(loads.GetValueOrDefault(luid), v));
        return loads;
    }

    /// <summary>A short card name for a row: "AMD Radeon(TM) 780M Graphics" = "Radeon 780M", "NVIDIA GeForce RTX 5060 Laptop GPU" = "RTX 5060 Laptop".</summary>
    public static string ShortName(string name)
    {
        var s = name.Replace("(TM)", "").Replace("(R)", "").Replace("™", "").Replace("®", "");
        foreach (var w in (string[])["NVIDIA ", "GeForce ", "AMD ", "Intel ", "Graphics", " GPU"])
            s = s.Replace(w, " ", StringComparison.OrdinalIgnoreCase);
        s = string.Join(' ', s.Split(' ', StringSplitOptions.RemoveEmptyEntries));
        return s.Length > 0 ? s : name.Trim();
    }

    /// <summary>"12.3 / 31.6 GB" (or "12.3 GB" when the total isn't known).</summary>
    public static string Memory(double used, double total)
    {
        const double Gb = 1024.0 * 1024 * 1024;
        string u = (used / Gb).ToString(used / Gb < 10 ? "0.0" : "0", CultureInfo.InvariantCulture);
        if (total <= 0) return u + " GB";
        string t = (total / Gb).ToString(total / Gb < 10 ? "0.0" : "0", CultureInfo.InvariantCulture);
        return $"{u} / {t} GB";
    }
}
