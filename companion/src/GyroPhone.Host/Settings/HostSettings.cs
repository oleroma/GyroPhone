using System.Text.Json.Serialization;
using GyroPhone.Protocol;

namespace GyroPhone.Host.Settings;

/// <summary>Persisted host settings (%APPDATA%\GyroPhone\settings.json). byte[] fields serialize as base64.</summary>
public sealed class HostSettings
{
    public const int CurrentVersion = 5;

    public int Version { get; set; } = CurrentVersion;
    public byte[] HostId { get; set; } = [];
    public string HostName { get; set; } = "";
    public OutputMode OutputMode { get; set; } = OutputMode.Xbox360;
    public bool StartWithWindows { get; set; }
    public TrayClickAction TrayClick { get; set; } = TrayClickAction.OpenMainWindow;
    /// <summary>"Colour" on App: the windows' accent (0xAARRGGBB), or null to follow GP's own (<see cref="AccentColour.Default"/>).</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public int? Accent { get; set; }
    /// <summary>
    /// Switch a phone on the USB cable to accessory mode and use it as a link (Windows only). Off until the user
    /// turns it on: it switches any Android device with USB debugging on the cable, not only a GyroPhone phone.
    /// </summary>
    public bool UsbDirect { get; set; }
    public List<PairedPhone> PairedPhones { get; set; } = [];
    /// <summary>The overlay windows (phone, 3D shape, attitude indicator, bubble disk), each with its own settings.</summary>
    public List<OverlaySettings> Overlays { get; set; } = [];
    /// <summary>
    /// Overlays saved as presets ("Save as preset"), offered with a ★ under Add overlay: every setting
    /// and the window's size, named by <see cref="OverlaySettings.Label"/>; not where the window was.
    /// </summary>
    public List<OverlaySettings> OverlayPresets { get; set; } = [];
    /// <summary>
    /// Overlay windows can be dragged to move and resize; off, the mouse goes through them to the game.
    /// Not saved: every start begins with Edit off, so the mouse never stops at an overlay over a game.
    /// </summary>
    [JsonIgnore]
    public bool OverlayEdit { get; set; }
    /// <summary>Every overlay window is hidden (shortcut or tray), each keeping its own Show for when this is off.</summary>
    public bool OverlaysHidden { get; set; }
    /// <summary>
    /// "All behind": every overlay that follows it (<see cref="OverlaySettings.BehindWindows"/> null) is kept behind the other
    /// windows; an overlay with its own Behind other windows keeps that.
    /// </summary>
    public bool OverlaysBehind { get; set; }

    /// <summary>"Measure buttons" on Home's latency card: the phone sends PRESS_TIME.</summary>
    public bool MeasureButtons { get; set; }
    /// <summary>
    /// "Diagnostics" (Performance, off by default): every log at once, kept in memory for <see cref="DiagnosticsMinutes"/>
    /// (<see cref="DebugTrace"/>): the input log's lines, what was injected, the overlays' draw times, the link each second.
    /// </summary>
    public bool Diagnostics { get; set; }
    /// <summary>"Keep" under Diagnostics: the minutes kept and saved, <see cref="MinKeepMinutes"/> to <see cref="DebugTrace.MaxKeepMinutes"/>.</summary>
    public int DiagnosticsMinutes { get; set; } = DefaultKeepMinutes;
    public const int MinKeepMinutes = 1, DefaultKeepMinutes = 3;
    /// <summary>
    /// "Use input driver" (Performance › Keyboard and mouse, off by default): keys and mouse through the optional input driver
    /// (a virtual USB mouse and keyboard) instead of SendInput. Off by default: on Windows 11 the driver's moves are handled by
    /// dwm's input thread, which can wait up to ~20 ms behind other programs holding Windows' shared window lock, while
    /// SendInput hands them to the window in front itself (worst ~3.4 ms, 2026-11-15 trace). Without the driver it changes nothing.
    /// </summary>
    public bool UseInputDriver { get; set; }
    /// <summary>
    /// "Use the Rust input program" (Performance › Input program, on by default), the companion's own setting
    /// (companion.json): the companion starts its input process as the Rust program (companion/src/input) instead of
    /// the original C# one. Both do the same job; the C# one is kept only as the fallback. A companion.json saved
    /// before Rust was the default keeps the choice written in it.
    /// </summary>
    public bool RustInput { get; set; } = true;
    /// <summary>Diagnostics records the PC's load each second with the graphics cards and memory (the System overlay's numbers); companion side.</summary>
    public bool RecordLoad { get; set; } = true;
    /// <summary>Diagnostics records the game's frames each second (watching them even without an FPS overlay); companion side.</summary>
    public bool RecordFrames { get; set; } = true;
    /// <summary>"Graphics card" on Performance › Overlays: which card draws the overlays (<see cref="Settings.OverlayGpu"/>).</summary>
    public OverlayGpu OverlayGpu { get; set; } = OverlayGpu.Windows;
    /// <summary>"Use this PC's keys for Press a key" on the App page: off, the PC's keyboard, mouse and controller are never read for it.</summary>
    public bool PressKeyListen { get; set; } = true;
    /// <summary>"Notify when the phone listens for a key" on the App page: a tray notification each time the phone's "Press a key" opens.</summary>
    public bool PressKeyNotice { get; set; } = true;
    /// <summary>"Catch-up time" on the App page, ms: the longest a lost or late stretch of mouse motion is spread over (<see cref="CatchUpChoices"/>; 0 = off).</summary>
    public int CatchUpMs { get; set; } = (int)(MouseCatchUp.DefaultMaxUs / 1000);
    /// <summary>The "Catch-up time" choices, ms.</summary>
    public static readonly int[] CatchUpChoices = [0, 8, 16, 32];
    /// <summary>The nearest of <see cref="CatchUpChoices"/> (an edited file may hold anything).</summary>
    public static int ClampCatchUpMs(int ms) => CatchUpChoices.MinBy(c => Math.Abs(c - ms));
    /// <summary>"Hold keys through gaps" on the Performance page, ms: how long held keys, buttons and sticks stay held while the phone's packets stop (<see cref="HoldThroughGapChoices"/>).</summary>
    public int HoldThroughGapMs { get; set; } = Wire.HoldThroughGapMs;
    /// <summary>The "Hold keys through gaps" choices, ms.</summary>
    public static readonly int[] HoldThroughGapChoices = [250, 500, 1000, 2000];
    /// <summary>The nearest of <see cref="HoldThroughGapChoices"/> (an edited file may hold anything).</summary>
    public static int ClampHoldThroughGapMs(int ms) => HoldThroughGapChoices.MinBy(c => Math.Abs((long)c - ms));
    /// <summary>"Pause Wi-Fi scans while playing" on the Performance page: while a session runs with the PC a Wi-Fi client toward the phone, Windows' background scans are paused.</summary>
    public bool PauseWifiScans { get; set; } = true;
    /// <summary>The overlays' global shortcuts.</summary>
    public OverlayShortcuts OverlayShortcuts { get; set; } = new();
    /// <summary>"Fade when phone rests": every overlay fades while the phone lies still at its Level, untouched.</summary>
    public OverlayRestFade OverlayRestFade { get; set; } = new();
    /// <summary>The one phone overlay of earlier builds: read once into <see cref="Overlays"/>.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public OverlaySettings? Overlay { get; set; }

    /// <summary>Fills in what an older or hand-edited file lacks.</summary>
    /// <returns>True when an older file was brought up to date (save it).</returns>
    public bool Normalize()
    {
        bool migrated = false;
        if (Version < 2)
        {
            // Logs and metrics run only when switched on.
            Diagnostics = false;
            migrated = true;
        }
        bool splitFps = Version < 3;
        bool behindFollows = Version < 4;
        if (Version < 5)
        {
            // The overlays follow Windows' graphics settings (Olex, 2026-11-29): the card picked there, and no other.
            OverlayGpu = OverlayGpu.Windows;
            migrated = true;
        }
        Version = CurrentVersion;
        PairedPhones ??= [];
        CatchUpMs = ClampCatchUpMs(CatchUpMs);
        HoldThroughGapMs = ClampHoldThroughGapMs(HoldThroughGapMs);
        DiagnosticsMinutes = Math.Clamp(DiagnosticsMinutes, MinKeepMinutes, DebugTrace.MaxKeepMinutes);
        Overlays ??= [];
        OverlayPresets ??= [];
        OverlayPresets.RemoveAll(o => o == null);
        foreach (var p in OverlayPresets)
        {
            if (string.IsNullOrEmpty(p.Id)) p.Id = OverlaySettings.NewId();
            p.Colors ??= [];
            p.MigrateOld();
        }
        OverlayShortcuts ??= new();
        OverlayShortcuts.Normalize();
        OverlayRestFade ??= new();
        OverlayRestFade.Normalize();
        if (Overlay != null)
        {
            if (Overlays.Count == 0) Overlays.Add(Overlay);
            Overlay = null;
        }
        Overlays.RemoveAll(o => o == null);
        if (Overlays.Count == 0) Overlays.Add(new OverlaySettings());
        var ids = new HashSet<string>();
        foreach (var o in Overlays)
        {
            if (string.IsNullOrEmpty(o.Id) || !ids.Add(o.Id))
            {
                o.Id = OverlaySettings.NewId();
                ids.Add(o.Id);
            }
            o.Colors ??= [];
            o.MigrateOld();
        }
        if (splitFps && AddConnectionOverlays()) migrated = true;
        if (behindFollows)
        {
            FollowAllBehind();
            migrated = true;
        }
        return migrated;
    }

    /// <summary>
    /// Earlier builds had no "All behind" setting, only each overlay's own switch (All behind flipped them all).
    /// Every overlay stays as it was: All behind starts on when every overlay was behind, else off, and only the
    /// overlays (and presets) that differ from it keep a setting of their own.
    /// </summary>
    private void FollowAllBehind()
    {
        OverlaysBehind = Overlays.Count > 0 && Overlays.All(o => o.BehindWindows == true);
        foreach (var o in Overlays.Concat(OverlayPresets))
            if (o.BehindOf(false) == OverlaysBehind) o.BehindWindows = null;
    }

    /// <summary>
    /// Earlier builds' FPS overlay also showed the link's graph (while Diagnostics was on); it is the Connection
    /// overlay's now. Each FPS overlay gets one just under it, as wide, shown as it is. Returns whether any was added.
    /// </summary>
    private bool AddConnectionOverlays()
    {
        var fps = Overlays.Where(o => o.Kind == OverlayKind.Fps).ToList();
        foreach (var f in fps)
        {
            var c = new OverlaySettings
            {
                Kind = OverlayKind.Link,
                Shown = f.Shown,
                Background = f.Background,
                BehindWindows = f.BehindWindows,
                Opacity = f.Opacity,
                Width = f.Width,
                Height = 110,
                X = f.X,
                Y = f.Placed ? f.Y + f.Height + 8 : -1,
            };
            if (f.Colors.TryGetValue("panel", out var panel)) c.Colors["panel"] = panel;
            if (f.Colors.TryGetValue("text", out var text)) c.Colors["text"] = text;
            Overlays.Insert(Overlays.IndexOf(f) + 1, c);
        }
        return fps.Count > 0;
    }

    public static HostSettings CreateDefault(string hostName)
    {
        var id = new byte[Wire.IdSize];
        System.Security.Cryptography.RandomNumberGenerator.Fill(id);
        var s = new HostSettings { HostId = id, HostName = hostName };
        s.Normalize();
        return s;
    }
}

/// <summary>What an overlay shortcut does.</summary>
public enum OverlayAction
{
    LevelAll,
    HideAll,
    Edit,
    BehindAll,
}

/// <summary>
/// The overlays' global shortcuts, as "Ctrl+Alt+R" (modifiers Ctrl, Alt, Shift, Win, then one key);
/// empty = none.
/// </summary>
public sealed class OverlayShortcuts
{
    public const string DefaultLevelAll = "Ctrl+Alt+R";
    public const string DefaultHideAll = "Ctrl+Alt+O";
    public const string DefaultEdit = "Ctrl+Alt+E";
    public const string DefaultBehindAll = "Ctrl+Alt+B";

    public string? LevelAll { get; set; } = DefaultLevelAll;
    public string? HideAll { get; set; } = DefaultHideAll;
    public string? Edit { get; set; } = DefaultEdit;
    public string? BehindAll { get; set; } = DefaultBehindAll;

    public static IReadOnlyList<OverlayAction> All { get; } = [OverlayAction.LevelAll, OverlayAction.HideAll, OverlayAction.Edit, OverlayAction.BehindAll];

    public static string ActionName(OverlayAction a) => a switch
    {
        OverlayAction.LevelAll => "Level all",
        OverlayAction.HideAll => "Hide or show all overlays",
        OverlayAction.BehindAll => "All behind on or off",
        _ => "Edit on or off",
    };

    public string Get(OverlayAction a) => (a switch
    {
        OverlayAction.LevelAll => LevelAll,
        OverlayAction.HideAll => HideAll,
        OverlayAction.BehindAll => BehindAll,
        _ => Edit,
    }) ?? "";

    public void Set(OverlayAction a, string keys)
    {
        switch (a)
        {
            case OverlayAction.LevelAll: LevelAll = keys; break;
            case OverlayAction.HideAll: HideAll = keys; break;
            case OverlayAction.BehindAll: BehindAll = keys; break;
            default: Edit = keys; break;
        }
    }

    /// <summary>A file without them gets the defaults (an empty one stays cleared).</summary>
    public void Normalize()
    {
        LevelAll ??= DefaultLevelAll;
        HideAll ??= DefaultHideAll;
        Edit ??= DefaultEdit;
        BehindAll ??= DefaultBehindAll;
    }
}

/// <summary>What a left click on the tray icon does.</summary>
public enum TrayClickAction
{
    OpenMainWindow,
    PairNewPhone,
}

/// <summary>
/// "Fade when phone rests" (all overlays): the phone lies at an overlay's Level tilt (within
/// <see cref="FlatWithinDeg"/>), turns slower than <see cref="StillBelowDps"/> and gets no input,
/// all for <see cref="QuietMs"/>: that overlay fades to <see cref="FadeTo"/> of its opacity over
/// <see cref="FadeMs"/>, and comes back at once on any input or movement.
/// </summary>
public sealed class OverlayRestFade
{
    public bool On { get; set; } = true;
    public float FlatWithinDeg { get; set; } = 10f;
    public float StillBelowDps { get; set; } = 0.5f;
    public int QuietMs { get; set; } = 3000;
    /// <summary>The opacity faded to, as a share of the overlay's own (0.05..1).</summary>
    public float FadeTo { get; set; } = 0.3f;
    public int FadeMs { get; set; } = 500;
    /// <summary>Also fade when no OVERLAY came for <see cref="QuietMs"/> (screen off, app closed, link stopped).</summary>
    public bool WhenSilent { get; set; } = true;

    public void CopyFrom(OverlayRestFade o)
    {
        On = o.On; FlatWithinDeg = o.FlatWithinDeg; StillBelowDps = o.StillBelowDps; QuietMs = o.QuietMs;
        FadeTo = o.FadeTo; FadeMs = o.FadeMs; WhenSilent = o.WhenSilent;
    }

    public void Normalize()
    {
        FlatWithinDeg = Math.Clamp(float.IsFinite(FlatWithinDeg) ? FlatWithinDeg : 10f, 1f, 90f);
        StillBelowDps = Math.Clamp(float.IsFinite(StillBelowDps) ? StillBelowDps : 0.5f, 0.05f, 10f);
        QuietMs = Math.Clamp(QuietMs, 500, 60_000);
        FadeTo = Math.Clamp(float.IsFinite(FadeTo) ? FadeTo : 0.3f, 0.05f, 1f);
        FadeMs = Math.Clamp(FadeMs, 0, 5000);
    }
}

public sealed class PairedPhone
{
    public byte[] PhoneId { get; set; } = [];
    public string Name { get; set; } = "";
    /// <summary>pairKey wrapped by the IKeyProtector.</summary>
    public byte[] ProtectedKey { get; set; } = [];
    public DateTime PairedUtc { get; set; }
    public DateTime LastSeenUtc { get; set; }
}

[JsonSourceGenerationOptions(WriteIndented = true, UseStringEnumConverter = true)]
[JsonSerializable(typeof(HostSettings))]
[JsonSerializable(typeof(OverlaySettings))]
internal sealed partial class HostSettingsJson : JsonSerializerContext;

/// <summary>
/// "Graphics card" for the overlays (Performance › Overlays): which card draws them on a PC with two, such as a laptop with
/// switchable graphics. A choice that allows no card present (an "only" one) hides the overlays until that card is back.
/// </summary>
public enum OverlayGpu
{
    /// <summary>The integrated card (the power-saving one), or the dedicated one on a PC without it.</summary>
    Integrated,
    IntegratedOnly,
    /// <summary>The dedicated card, or the integrated one while it is off (a laptop's Eco mode).</summary>
    DedicatedElseIntegrated,
    DedicatedOnly,
    /// <summary>
    /// Each overlay on the card its screen is wired to, so Windows never copies its pictures from one card to the other;
    /// a dedicated card is used only while an overlay is on a screen it drives (it is on for that screen anyway).
    /// Where the screen's card isn't known, as Integrated.
    /// </summary>
    ScreensCard,
    /// <summary>
    /// The card Windows gives the companion (Settings › System › Display › Graphics, per app), the way any program that
    /// doesn't choose gets it. No card is listed or opened to choose, so no other card's driver loads. The default.
    /// </summary>
    Windows,
}

/// <summary>Picks the card for <see cref="OverlayGpu"/>.</summary>
public static class OverlayGpuPick
{
    /// <summary>
    /// The card to draw on: an index into <paramref name="integrated"/> (each card there, fastest first, says whether it is
    /// integrated), or −1 when the choice allows none of them.
    /// </summary>
    /// <param name="screen">The card the overlay's screen is wired to (an index there), or −1 when not known; only Screen's card uses it.</param>
    public static int Choose(OverlayGpu choice, IReadOnlyList<bool> integrated, int screen = -1)
    {
        if (choice == OverlayGpu.ScreensCard && screen >= 0 && screen < integrated.Count) return screen;
        int firstIntegrated = -1, firstDedicated = -1;
        for (int i = 0; i < integrated.Count; i++)
        {
            if (integrated[i]) { if (firstIntegrated < 0) firstIntegrated = i; }
            else if (firstDedicated < 0) firstDedicated = i;
        }
        return choice switch
        {
            OverlayGpu.IntegratedOnly => firstIntegrated,
            OverlayGpu.DedicatedOnly => firstDedicated,
            OverlayGpu.DedicatedElseIntegrated => firstDedicated >= 0 ? firstDedicated : firstIntegrated,
            _ => firstIntegrated >= 0 ? firstIntegrated : firstDedicated,
        };
    }

    /// <summary>The choice's name as the settings show it.</summary>
    public static string Name(OverlayGpu choice) => choice switch
    {
        OverlayGpu.IntegratedOnly => "Integrated only",
        OverlayGpu.DedicatedElseIntegrated => "Dedicated, else integrated",
        OverlayGpu.DedicatedOnly => "Dedicated only",
        OverlayGpu.ScreensCard => "Screen's card",
        OverlayGpu.Windows => "Windows' choice",
        _ => "Integrated",
    };
}
