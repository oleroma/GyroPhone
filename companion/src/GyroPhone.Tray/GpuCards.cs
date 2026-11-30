using System.Runtime.InteropServices;
using GyroPhone.Host.Settings;
using Vortice.Direct3D11;
using Vortice.DXGI;

namespace GyroPhone.Tray;

/// <summary>
/// The PC's graphics cards, for the overlays' "Graphics card" (<see cref="OverlayGpu"/>): listed by Windows fastest first
/// (DXGI's high-performance order), each told integrated or dedicated by Windows' power-saving order (see <see cref="List"/>),
/// not by its name. A laptop with switchable graphics (Optimus and the like) lists both; in Eco
/// mode its dedicated card is switched off and Windows lists only the integrated one. Windows signals each change of
/// cards (<see cref="Watch"/>), so the overlays move without a restart.
/// </summary>
internal static class GpuCards
{
    /// <summary>One card: its adapter (the caller disposes it), name, id, and whether it is integrated.</summary>
    public readonly record struct Card(IDXGIAdapter1 Adapter, string Name, long Luid, bool Integrated, double Dedicated, double Shared);

    /// <summary>The cards for the System overlay (names, kinds, memory sizes), none opened; empty when they can't be listed.</summary>
    public static IReadOnlyList<GyroPhone.Host.Perf.GpuInfo> Infos()
    {
        var cards = List();
        var infos = new List<GyroPhone.Host.Perf.GpuInfo>(cards.Count);
        foreach (var c in cards)
        {
            infos.Add(new(c.Luid, c.Name, c.Integrated, c.Dedicated, c.Shared));
            c.Adapter.Dispose();
        }
        return infos;
    }

    public enum PickResult
    {
        /// <summary>The choice picked a card.</summary>
        Card,
        /// <summary>No card the choice allows.</summary>
        NoCard,
        /// <summary>The cards couldn't be listed: let Windows pick.</summary>
        Unknown,
    }

    // The last cards and pick logged (logged again only when it changes).
    private static string? _lastSeen;

    // The cards listed last (by id), for Listed.
    private static long[] _listed = [];

    /// <summary>Whether card <paramref name="luid"/> was there when the cards were last listed.</summary>
    public static bool Listed(long luid) => Array.IndexOf(Volatile.Read(ref _listed), luid) >= 0;

    // Integrated or not, by card (asking makes a small device, so once per card).
    private static readonly Dictionary<long, bool> Kinds = [];

    /// <summary>The card <paramref name="choice"/> picks now, for a window on a screen wired to card <paramref name="screen"/> (0 = not known).</summary>
    public static (Card? Card, PickResult Result) Pick(OverlayGpu choice, long screen = 0)
    {
        // Windows' choice: nothing listed, nothing asked; the device is made on the card Windows gives the companion.
        if (choice == OverlayGpu.Windows) return (null, PickResult.Unknown);
        List<Card> cards;
        try
        {
            cards = List();
        }
        catch (Exception e)
        {
            GpuDevice.Log?.Invoke($"overlay: graphics cards not listed, Windows picks: {e.GetType().Name}: {e.Message}");
            return (null, PickResult.Unknown);
        }
        if (cards.Count == 0) return (null, PickResult.Unknown);
        int i = OverlayGpuPick.Choose(choice, cards.Select(c => c.Integrated).ToList(), cards.FindIndex(c => c.Luid == screen && screen != 0));
        string seen = string.Join(", ", cards.Select(c => $"{c.Name} ({(c.Integrated ? "integrated" : "dedicated")}, {c.Luid:x})"))
            + $"; {OverlayGpuPick.Name(choice)}{(choice == OverlayGpu.ScreensCard ? $" (screen on {screen:x})" : "")} picks {(i < 0 ? "none" : cards[i].Name)}";
        if (Interlocked.Exchange(ref _lastSeen, seen) != seen) GpuDevice.Log?.Invoke("overlay: cards: " + seen);
        for (int k = 0; k < cards.Count; k++)
            if (k != i) cards[k].Adapter.Dispose();
        return i < 0 ? (null, PickResult.NoCard) : (cards[i], PickResult.Card);
    }

    /// <summary>
    /// The hardware cards, fastest first (no software renderer). Told integrated or dedicated without opening a dedicated one:
    /// opening a card (even to ask) loads its driver into the companion, and a laptop's dedicated card then counts the
    /// companion as running on it and can't sleep. With switchable graphics, Windows' power-saving order puts the integrated
    /// one first; otherwise each card that isn't NVIDIA's is asked whether it shares the PC's memory.
    /// </summary>
    private static List<Card> List()
    {
        using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory6>();
        var found = new List<(IDXGIAdapter1 Adapter, AdapterDescription1 D, long Luid)>();
        for (uint i = 0; ; i++)
        {
            if (factory.EnumAdapterByGpuPreference(i, GpuPreference.HighPerformance, out IDXGIAdapter1? adapter).Failure || adapter == null) break;
            var d = adapter.Description1;
            // Microsoft's software renderer (Basic Render Driver) is no graphics card.
            if ((d.Flags & AdapterFlags.Software) != 0 || (d.VendorId == 0x1414 && d.DeviceId == 0x8C))
            {
                adapter.Dispose();
                continue;
            }
            found.Add((adapter, d, LuidOf(d)));
        }
        long saver = 0;
        if (found.Count >= 2)
            for (uint i = 0; ; i++)
            {
                if (factory.EnumAdapterByGpuPreference(i, GpuPreference.MinimumPower, out IDXGIAdapter1? a).Failure || a == null) break;
                using (a)
                {
                    var d = a.Description1;
                    if ((d.Flags & AdapterFlags.Software) != 0 || (d.VendorId == 0x1414 && d.DeviceId == 0x8C)) continue;
                    saver = LuidOf(d);
                    break;
                }
            }
        var cards = new List<Card>();
        foreach (var (adapter, d, luid) in found)
        {
            // With switchable graphics Windows puts the integrated card first by power and the dedicated one first by
            // speed. Where both orders agree (a laptop whose screen is wired to the dedicated card, a desktop), the order
            // says nothing: each card that isn't NVIDIA's is asked (that loads only its own driver), NVIDIA's is dedicated.
            bool hybrid = found.Count >= 2 && saver != 0 && saver != found[0].Luid;
            bool integrated = d.VendorId == NvidiaVendor ? false
                : hybrid ? luid == saver
                : AskIntegrated(adapter, luid, d);
            cards.Add(new Card(adapter, d.Description.Trim(), luid, integrated, (double)(ulong)d.DedicatedVideoMemory, (double)(ulong)d.SharedSystemMemory));
        }
        Volatile.Write(ref _listed, [.. cards.Select(c => c.Luid)]);
        return cards;
    }

    // NVIDIA makes no integrated cards for Windows PCs.
    private const uint NvidiaVendor = 0x10DE;

    /// <summary>
    /// The card Windows gives the companion now (the first it lists, which follows the per-app graphics setting), by id;
    /// 0 when not known. Lists the cards without opening any.
    /// </summary>
    public static long WindowsCard()
    {
        try
        {
            using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory1>();
            if (factory.EnumAdapters1(0, out IDXGIAdapter1? a).Failure || a == null) return 0;
            using (a) return LuidOf(a.Description1);
        }
        catch (Exception)
        {
            return 0;
        }
    }

    internal static long LuidOf(AdapterDescription1 d) => ((long)d.Luid.HighPart << 32) | d.Luid.LowPart;

    /// <summary>A card (never NVIDIA's): whether it shares the PC's memory (Direct3D's unified memory flag), asked once.</summary>
    private static bool AskIntegrated(IDXGIAdapter1 adapter, long luid, AdapterDescription1 d)
    {
        lock (Kinds)
            if (Kinds.TryGetValue(luid, out bool known)) return known;
        // Windows' choice opens no card but the one Windows gives (not even to ask): told by its own memory instead.
        if (GpuDevice.Choice == OverlayGpu.Windows) return (long)d.DedicatedVideoMemory <= 512L * 1024 * 1024;
        bool integrated;
        try
        {
            D3D11.D3D11CreateDevice(adapter, Vortice.Direct3D.DriverType.Unknown, DeviceCreationFlags.None,
                [Vortice.Direct3D.FeatureLevel.Level_11_0, Vortice.Direct3D.FeatureLevel.Level_10_1, Vortice.Direct3D.FeatureLevel.Level_10_0],
                out var probe).CheckError();
            using (probe)
            {
                var o = probe!.CheckFeatureSupport<FeatureDataD3D11Options2>(Vortice.Direct3D11.Feature.D3D11Options2);
                integrated = o.UnifiedMemoryArchitecture;
            }
        }
        catch (Exception)
        {
            // Not answered: a card with little memory of its own is the integrated one.
            integrated = (long)d.DedicatedVideoMemory <= 512L * 1024 * 1024;
        }
        lock (Kinds) Kinds[luid] = integrated;
        return integrated;
    }

    // The card each screen is wired to, by monitor (found again after a card or screen change).
    private static readonly Dictionary<IntPtr, long> Screens = [];

    /// <summary>Forgets which card each screen is on (cards or screens changed).</summary>
    public static void ForgetScreens()
    {
        lock (Screens) Screens.Clear();
    }

    /// <summary>
    /// The card the screen showing <paramref name="hwnd"/> (most of it) is wired to, by its id, or 0 when not known. Asks
    /// Windows' display setup (the card that scans the screen out), not DXGI, which on a laptop with switchable graphics can
    /// list a screen under the card the program runs on. No card is opened.
    /// </summary>
    public static long ScreenOf(IntPtr hwnd)
    {
        if (hwnd == IntPtr.Zero) return 0;
        IntPtr monitor = MonitorFromWindow(hwnd, MonitorDefaultToNearest);
        if (monitor == IntPtr.Zero) return 0;
        lock (Screens)
            if (Screens.TryGetValue(monitor, out long known)) return known;
        long luid = 0;
        try
        {
            luid = AdapterOfMonitor(monitor);
        }
        catch (Exception e)
        {
            GpuDevice.Log?.Invoke($"overlay: the screen's graphics card not found: {e.GetType().Name}: {e.Message}");
        }
        lock (Screens) Screens[monitor] = luid;
        GpuDevice.Log?.Invoke($"overlay: screen {monitor:x} is on card {luid:x}");
        return luid;
    }

    // The display setup's source for the monitor's GDI name (\\.\DISPLAY2): its adapter's id.
    private static long AdapterOfMonitor(IntPtr monitor)
    {
        var mi = new MonitorInfoEx { Size = (uint)Marshal.SizeOf<MonitorInfoEx>() };
        if (!GetMonitorInfoW(monitor, ref mi)) return 0;
        if (GetDisplayConfigBufferSizes(QdcOnlyActivePaths, out uint np, out uint nm) != 0 || np == 0) return 0;
        var paths = new PathInfo[np];
        var modes = new ModeInfo[nm];
        if (QueryDisplayConfig(QdcOnlyActivePaths, ref np, paths, ref nm, modes, IntPtr.Zero) != 0) return 0;
        for (int i = 0; i < np; i++)
        {
            var name = new SourceName
            {
                Type = DeviceInfoGetSourceName,
                Size = (uint)Marshal.SizeOf<SourceName>(),
                AdapterLow = paths[i].SourceAdapterLow,
                AdapterHigh = paths[i].SourceAdapterHigh,
                Id = paths[i].SourceId,
            };
            if (DisplayConfigGetDeviceInfo(ref name) != 0) continue;
            if (string.Equals(name.GdiName, mi.Device, StringComparison.OrdinalIgnoreCase))
                return ((long)paths[i].SourceAdapterHigh << 32) | paths[i].SourceAdapterLow;
        }
        return 0;
    }

    private const uint MonitorDefaultToNearest = 2;
    private const uint QdcOnlyActivePaths = 2;
    private const uint DeviceInfoGetSourceName = 1;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct MonitorInfoEx
    {
        public uint Size;
        public int ML, MT, MR, MB, WL, WT, WR, WB;
        public uint Flags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string Device;
    }

    // DISPLAYCONFIG_PATH_INFO: source (adapter, id, mode, status), target (adapter, id, mode, output, rotation, scaling,
    // refresh num/den, scan line order, available, status), flags: 72 bytes.
    [StructLayout(LayoutKind.Sequential)]
    private struct PathInfo
    {
        public uint SourceAdapterLow;
        public int SourceAdapterHigh;
        public uint SourceId, SourceMode, SourceStatus;
        public uint TargetAdapterLow;
        public int TargetAdapterHigh;
        public uint TargetId, TargetMode, Output, Rotation, Scaling, RefreshNum, RefreshDen, ScanLine;
        public int Available;
        public uint TargetStatus, Flags;
    }

    // DISPLAYCONFIG_MODE_INFO: 64 bytes, not read.
    [StructLayout(LayoutKind.Sequential, Size = 64)]
    private struct ModeInfo
    {
        public uint InfoType;
    }

    // DISPLAYCONFIG_SOURCE_DEVICE_NAME: header (type, size, adapter, id), then the GDI name.
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct SourceName
    {
        public uint Type, Size, AdapterLow;
        public int AdapterHigh;
        public uint Id;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string GdiName;
    }

    [DllImport("user32.dll")]
    private static extern IntPtr MonitorFromWindow(IntPtr hwnd, uint flags);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetMonitorInfoW(IntPtr monitor, ref MonitorInfoEx info);

    [DllImport("user32.dll")]
    private static extern int GetDisplayConfigBufferSizes(uint flags, out uint paths, out uint modes);

    [DllImport("user32.dll")]
    private static extern int QueryDisplayConfig(uint flags, ref uint paths, [Out] PathInfo[] pathArray, ref uint modes, [Out] ModeInfo[] modeArray, IntPtr topology);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int DisplayConfigGetDeviceInfo(ref SourceName info);

    // Watching for cards turned on and off: Windows signals the event, a pool thread calls back.
    private static IDXGIFactory7? _watchFactory;
    private static AutoResetEvent? _changed;
    private static RegisteredWaitHandle? _wait;

    /// <summary>Calls <paramref name="changed"/> (on a pool thread) each time a card is turned on or off; once set up, later calls do nothing.</summary>
    public static void Watch(Action changed)
    {
        lock (Kinds)
        {
            if (_watchFactory != null) return;
            try
            {
                _watchFactory = DXGI.CreateDXGIFactory2<IDXGIFactory7>(false);
                _changed = new AutoResetEvent(false);
                _watchFactory.RegisterAdaptersChangedEvent(_changed.SafeWaitHandle.DangerousGetHandle());
                // Several signals come close together for one change: settle for a moment, then look once.
                _wait = ThreadPool.RegisterWaitForSingleObject(_changed, (_, _) =>
                {
                    Thread.Sleep(500);
                    _changed?.Reset();
                    try
                    {
                        changed();
                    }
                    catch (Exception e)
                    {
                        GpuDevice.Log?.Invoke($"overlay: checking the graphics cards failed: {e.GetType().Name}: {e.Message}");
                    }
                }, null, Timeout.Infinite, false);
            }
            catch (Exception e)
            {
                // Windows before 10 1803 has no such signal: the overlays move only when the card they are on is lost.
                GpuDevice.Log?.Invoke($"overlay: graphics card changes not watched: {e.GetType().Name}: {e.Message}");
                _watchFactory?.Dispose();
                _watchFactory = null;
            }
        }
    }
}
