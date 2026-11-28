using GyroPhone.Host.Settings;
using Vortice.Direct3D11;
using Vortice.DXGI;

namespace GyroPhone.Tray;

/// <summary>
/// The PC's graphics cards, for the overlays' "Graphics card" (<see cref="OverlayGpu"/>): listed by Windows fastest first
/// (DXGI's high-performance order), each told integrated or dedicated by whether it shares the PC's memory (Direct3D's
/// unified memory flag), not by its name. A laptop with switchable graphics (Optimus and the like) lists both; in Eco
/// mode its dedicated card is switched off and Windows lists only the integrated one. Windows signals each change of
/// cards (<see cref="Watch"/>), so the overlays move without a restart.
/// </summary>
internal static class GpuCards
{
    /// <summary>One card: its adapter (the caller disposes it), name, id, and whether it is integrated.</summary>
    public readonly record struct Card(IDXGIAdapter1 Adapter, string Name, long Luid, bool Integrated);

    public enum PickResult
    {
        /// <summary>The choice picked a card.</summary>
        Card,
        /// <summary>No card the choice allows.</summary>
        NoCard,
        /// <summary>The cards couldn't be listed: let Windows pick.</summary>
        Unknown,
    }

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
        for (int k = 0; k < cards.Count; k++)
            if (k != i) cards[k].Adapter.Dispose();
        return i < 0 ? (null, PickResult.NoCard) : (cards[i], PickResult.Card);
    }

    /// <summary>The hardware cards, fastest first (no software renderer).</summary>
    private static List<Card> List()
    {
        using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory6>();
        var cards = new List<Card>();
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
            long luid = ((long)d.Luid.HighPart << 32) | d.Luid.LowPart;
            cards.Add(new Card(adapter, d.Description.Trim(), luid, IsIntegrated(adapter, luid, d)));
        }
        return cards;
    }

    private static bool IsIntegrated(IDXGIAdapter1 adapter, long luid, AdapterDescription1 d)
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
            integrated = (long)d.DedicatedVideoMemory < 512L * 1024 * 1024;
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
