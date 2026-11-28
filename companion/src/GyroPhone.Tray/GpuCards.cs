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

    // Integrated or not, by card (asking makes a small device, so once per card).
    private static readonly Dictionary<long, bool> Kinds = [];

    /// <summary>The card <paramref name="choice"/> picks now.</summary>
    public static (Card? Card, PickResult Result) Pick(OverlayGpu choice)
    {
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
        int i = OverlayGpuPick.Choose(choice, cards.Select(c => c.Integrated).ToList());
        string seen = string.Join(", ", cards.Select(c => $"{c.Name} ({(c.Integrated ? "integrated" : "dedicated")})"))
            + $"; {OverlayGpuPick.Name(choice)} picks {(i < 0 ? "none" : cards[i].Name)}";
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
        return cards;
    }

    // NVIDIA makes no integrated cards for Windows PCs.
    private const uint NvidiaVendor = 0x10DE;

    private static long LuidOf(AdapterDescription1 d) => ((long)d.Luid.HighPart << 32) | d.Luid.LowPart;

    /// <summary>A card (never NVIDIA's): whether it shares the PC's memory (Direct3D's unified memory flag), asked once.</summary>
    private static bool AskIntegrated(IDXGIAdapter1 adapter, long luid, AdapterDescription1 d)
    {
        lock (Kinds)
            if (Kinds.TryGetValue(luid, out bool known)) return known;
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
