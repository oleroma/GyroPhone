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
    /// <summary>When it was read, on the engine's clock: just after the second it covers (<see cref="SecondGrid.EndedBefore"/>).</summary>
    public long AtUs { get; init; }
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
