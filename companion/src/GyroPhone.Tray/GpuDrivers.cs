using System.Runtime.InteropServices;

namespace GyroPhone.Tray;

/// <summary>
/// Logs when a dedicated card's driver (NVIDIA's) turns up in the companion, and after which step, so a step that loads it
/// can be found from the log alone. Each look asks Windows for a handful of already-loaded files by name (no loading, no
/// waiting), on the UI thread at start and from a 5 s timer on a pool thread; never on the input path.
/// </summary>
internal static class GpuDrivers
{
    // NVIDIA's user-mode driver files: the loader, the Direct3D 10-12 and 9 drivers, NVAPI, its capture hook.
    private static readonly string[] Nvidia = ["nvldumdx.dll", "nvwgf2umx.dll", "nvd3dumx.dll", "nvapi64.dll", "nvspcap64.dll", "nvdlistx.dll"];

    public static Action<string>? Log;

    private static readonly object Gate = new();
    private static readonly HashSet<string> Seen = [];
    private static string _lastStep = "start";
    private static System.Threading.Timer? _timer;

    /// <summary>A step just ran: logs any NVIDIA driver file that wasn't there before, naming the step.</summary>
    public static void After(string step) => Look(step, true);

    private static void Look(string step, bool named)
    {
        lock (Gate)
        {
            var fresh = new List<string>();
            foreach (var f in Nvidia)
                if (!Seen.Contains(f) && GetModuleHandleW(f) != IntPtr.Zero)
                {
                    Seen.Add(f);
                    fresh.Add(f);
                }
            if (fresh.Count > 0)
                Log?.Invoke($"gpu drivers: NVIDIA's {string.Join(", ", fresh)} loaded into the companion, by {step} (after {_lastStep})");
            if (named) _lastStep = step;
        }
    }

    /// <summary>Looks every 5 s too, for loads no step names.</summary>
    public static void Watch() => _timer ??= new System.Threading.Timer(_ => Look("something in the last 5 s", false), null, 5000, 5000);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr GetModuleHandleW(string name);
}
