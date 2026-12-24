using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using GyroPhone.Host;
using GyroPhone.Host.Perf;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;
using Frame = GyroPhone.Host.Perf.Frame;

namespace GyroPhone.Ui;

/// <summary>
/// Performance (docs/spec/pc-companion.md, "Performance"): everything measured, and only while this page is on
/// screen. The phone link live (the way its packets go, packets, latency with a graph, trouble marks, Measure
/// buttons), and Diagnostics (one switch for every log, here and on the phone; a Save adds a record to Results). The
/// game's frames show only while an FPS overlay is on: it is the only thing that watches them.
/// </summary>
internal sealed class PerformancePage : Page
{
    private readonly ICompanion _app;
    private readonly StackPanel _root = new();
    private readonly Border _permission;
    private readonly TextBlock _permissionText;
    private readonly Button _setUp;
    private readonly TextBlock _linkBig, _linkSub, _latBig, _latSub, _gameSub;
    private readonly Sparkline _latGraph = new() { Margin = new Thickness(0, 8, 0, 0) };
    private readonly FrameGraph _graph = new() { Margin = new Thickness(0, 10, 0, 4) };
    private readonly CheckBox _measureButtons;
    private readonly CheckBox _diag, _recordLoad, _recordFrames;
    private readonly SliderRow _keep;
    private readonly Button _save;
    private readonly Seg<int> _catchUp;
    private readonly Seg<int> _holdGap;
    private readonly CheckBox _pauseScans;
    private readonly CheckBox _useInputDriver;
    private readonly CheckBox _rustInput;
    private readonly TextBlock _programSub;
    private readonly TextBlock _routeSub;
    private readonly Seg<OverlayGpu> _overlayGpu;
    private readonly TextBlock _overlayGpuSub;
    private readonly TextBlock _logPath;
    private readonly TextBlock _buttonsSub;
    private readonly TextBlock _busyLine, _diagSub, _abSub;
    private readonly Button _abInput, _abOverlays, _abStop;
    private readonly SliderRow _abMinutes;
    private int _abEvery = GyroPhone.Host.Perf.AbTest.DefaultMinutes;
    private const long SavedTextMs = 10_000;
    /// <summary>The Saves already told of (-1 before the first look), and when the last one was.</summary>
    private int _savedSeen = -1;
    private long _savedAt = -SavedTextMs;
    private readonly StackPanel _results = new();
    private string _resultsKey = "\0";
    private bool _setUpFailed, _wasConnected, _shown;
    private long _sampledAt;

    public override FrameworkElement View => _root;

    public PerformancePage(ICompanion app, Window owner, ImageSource? icon)
    {
        _app = app;
        _root.Children.Add(Parts.PageTitle("Performance"));
        var intro = Parts.Text("The phone link live and Diagnostics. " +
            "Measured only while this page is open (and while Diagnostics is on).", "Sub");
        intro.Margin = new Thickness(0, 0, 0, 14);
        _root.Children.Add(intro);

        // Permission banner (the FPS overlay's frame watch)
        var pg = new Grid();
        pg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        pg.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _permissionText = Parts.Text("");
        _permissionText.SetResourceReference(TextBlock.ForegroundProperty, "WarnTextBrush");
        _permissionText.VerticalAlignment = VerticalAlignment.Center;
        _permissionText.FontSize = 13.5;
        pg.Children.Add(_permissionText);
        _setUp = Parts.Button("Set up FPS helper", SetUp, "WarnButton");
        _setUp.Margin = new Thickness(12, 0, 0, 0);
        _setUp.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(_setUp, 1);
        pg.Children.Add(_setUp);
        _permission = new Border { Style = Parts.Style("Banner"), Child = pg, MinHeight = 44, Margin = new Thickness(0, 0, 0, 14) };
        _root.Children.Add(_permission);

        // Link
        var (link, lb) = Parts.Card("Link");
        _linkBig = Parts.Text("", "Big");
        _linkSub = Parts.Text("", "Sub");
        lb.Children.Add(_linkBig);
        lb.Children.Add(_linkSub);
        var latRow = new WrapPanel { Margin = new Thickness(0, 12, 0, 0) };
        _latBig = Parts.Text("", "Value", 24);
        _latBig.Margin = new Thickness(0, 0, 10, 0);
        _latSub = Parts.Text("", "Sub");
        _latSub.VerticalAlignment = VerticalAlignment.Bottom;
        _latSub.Margin = new Thickness(0, 0, 0, 3);
        latRow.Children.Add(_latBig);
        latRow.Children.Add(_latSub);
        lb.Children.Add(latRow);
        lb.Children.Add(_latGraph);
        var latLegend = Parts.Text("Latency while this page is open: middle (p50) bright, slowest 1% (p99) faint.", "Sub");
        latLegend.FontSize = 11.5;
        lb.Children.Add(latLegend);
        lb.Children.Add(_graph);
        var legend = Parts.Text("Last 10 seconds. Orange marks: the link lost or held up packets, the phone paused, or held keys were let go, in that second. " +
            "With the FPS overlay on, also the game's frame times (higher is slower), jumps as red dots.", "Sub");
        legend.FontSize = 11.5;
        lb.Children.Add(legend);
        _gameSub = Parts.Text("", "Sub");
        _gameSub.Margin = new Thickness(0, 8, 0, 0);
        lb.Children.Add(_gameSub);
        _measureButtons = Parts.Toggle("Measure buttons", app.ToggleMeasureButtons,
            "Times each press from the phone seeing your touch or controller button to the game getting it.");
        _measureButtons.Margin = new Thickness(0, 10, 0, 0);
        lb.Children.Add(_measureButtons);
        _buttonsSub = Parts.Text("", "Sub");
        lb.Children.Add(_buttonsSub);
        _root.Children.Add(link);

        // Diagnostics: one switch for every log, on both sides
        var (diag, gb) = Parts.Card("Diagnostics");
        _diag = Parts.Toggle("Diagnostics", app.ToggleDiagnostics,
            "Logs everything at once, here and on the phone (they switch together): each press and what it sent, the link each second, " +
            "the PC's load, the ratchet and the overlays' draw times. Kept in memory for the last Keep minutes; nothing is written until you Save. " +
            "The input path only stores numbers, the text is made on a side thread, so it doesn't change what it measures. A red dot on the phone's pad shows it's on.");
        gb.Children.Add(_diag);
        _keep = new SliderRow("Keep", HostSettings.MinKeepMinutes, DebugTrace.MaxKeepMinutes, 1, v => $"{v:0} min", v => app.SetDiagnosticsMinutes((int)v));
        gb.Children.Add(_keep.View);
        var recordTitle = Parts.Text("Record", "CardTitle");
        recordTitle.Margin = new Thickness(0, 10, 0, 0);
        gb.Children.Add(recordTitle);
        gb.Children.Add(Parts.Text("The link, the phone's numbers and each press are always recorded. Every second of a record is the same whole second " +
            "of the PC's clock for all of them, the same seconds the FPS, Connection and System overlays' graphs show. An overlay shows a red dot while what it shows is recorded.", "Sub"));
        _recordLoad = Parts.Toggle("PC load", app.ToggleRecordLoad,
            "The processor, memory and each graphics card's load and memory every second, as the System overlay shows them. " +
            "Read from Windows' own counters on a low-priority thread, about a millisecond a second; nothing on the input path.");
        gb.Children.Add(_recordLoad);
        _recordFrames = Parts.Toggle("Game frames", app.ToggleRecordFrames,
            "The game's frames per second, its slowest frames and jumps every second, as the FPS overlay shows them, even with no FPS overlay open. " +
            "Watches the game's frames through the FPS helper (Windows' own event tracing, which costs the game a little); nothing on the input path.");
        gb.Children.Add(_recordFrames);
        _busyLine = Parts.Text("", "Sub");
        _busyLine.SetResourceReference(TextBlock.ForegroundProperty, "WarnTextBrush");
        _busyLine.Margin = new Thickness(0, 6, 0, 0);
        gb.Children.Add(_busyLine);
        _save = Parts.Button("Save", app.SaveDiagnostics, "Accent", "");
        var saveRow = Parts.Row(_save, Parts.Button("Open debug folder", app.OpenDebugFolder, glyph: ""));
        saveRow.Margin = new Thickness(0, 10, 0, 0);
        gb.Children.Add(saveRow);
        _diagSub = Parts.Text("", "Sub");
        _diagSub.Margin = new Thickness(0, 6, 0, 0);
        gb.Children.Add(_diagSub);

        // A/B test: one thing switched back and forth in the same session, each phase marked in the log
        var abTitle = Parts.Text("A/B test", "CardTitle");
        abTitle.Margin = new Thickness(0, 14, 0, 0);
        gb.Children.Add(abTitle);
        gb.Children.Add(Parts.Text("Switches one thing back and forth every few minutes while you play, and marks each switch in the log, " +
            "so both are measured on the same day, Wi-Fi and game. Play for at least 4 phases, then Save; tools/diag/gpdiag.py ab " +
            "compares A with B. Stop puts it back as it was. Switching the input program restarts it: anything held is let go for a moment.", "Sub"));
        _abMinutes = new SliderRow("Switch every", GyroPhone.Host.Perf.AbTest.MinMinutes, GyroPhone.Host.Perf.AbTest.MaxMinutes, 1,
            v => $"{v:0} min", v => _abEvery = (int)v);
        _abMinutes.Set(_abEvery);
        gb.Children.Add(_abMinutes.View);
        _abInput = Parts.Button("A/B input program", () => app.StartAbTest(GyroPhone.Host.Perf.AbTest.Thing.InputProgram, _abEvery));
        _abOverlays = Parts.Button("A/B overlays", () => app.StartAbTest(GyroPhone.Host.Perf.AbTest.Thing.Overlays, _abEvery));
        _abStop = Parts.Button("Stop A/B", app.StopAbTest);
        var abRow = Parts.Row(_abInput, _abOverlays, _abStop);
        abRow.Margin = new Thickness(0, 6, 0, 0);
        gb.Children.Add(abRow);
        _abSub = Parts.Text("", "Sub");
        _abSub.Margin = new Thickness(0, 6, 0, 0);
        gb.Children.Add(_abSub);
        _root.Children.Add(diag);

        // Results
        var (res, sb) = Parts.Card("Results");
        sb.Children.Add(_results);
        var openRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 10, 0, 0) };
        openRow.Children.Add(Parts.Button("Open results", app.OpenPerfResults));
        var open = Parts.Button("Open folder", app.OpenPerfFolder, glyph: "");
        open.Margin = new Thickness(8, 0, 0, 0);
        openRow.Children.Add(open);
        sb.Children.Add(openRow);
        _root.Children.Add(res);

        // Speed settings
        var (mouse, mb) = Parts.Card("Mouse");
        mb.Children.Add(Parts.Text("Catch-up time"));
        _catchUp = new Seg<int>(app.SetCatchUpMs, false, ("Off", 0), ("8 ms", 8), ("16 ms", 16), ("32 ms", 32));
        _catchUp.View.Margin = new Thickness(0, 8, 0, 4);
        mb.Children.Add(_catchUp.View);
        mb.Children.Add(Parts.Text("When Wi-Fi loses or holds up a stretch of gyro or mouse movement, it is played out over up to this long instead of landing as one jump. New movement always goes out at once. Off: the old one-step jump.", "Hint"));
        _root.Children.Add(mouse);

        // Link gaps: riding out a Wi-Fi pause, and keeping Windows' own Wi-Fi scans out of play
        var (gaps, gb2) = Parts.Card("Link gaps");
        gb2.Children.Add(Parts.Text("Hold keys through gaps"));
        _holdGap = new Seg<int>(app.SetHoldThroughGapMs, false, ("0.25 s", 250), ("0.5 s", 500), ("1 s", 1000), ("2 s", 2000));
        _holdGap.View.Margin = new Thickness(0, 8, 0, 4);
        gb2.Children.Add(_holdGap.View);
        gb2.Children.Add(Parts.Text("When the phone's packets stop for a moment (a router pausing its Wi-Fi, say), held keys, buttons and sticks " +
            "stay held this long before they are let go, so a short pause doesn't drop a held sprint or aim, or flip a game's toggle twice. " +
            "The aim moved during a gap over 0.25 s is dropped either way, never landed as one jump. Longer: also held this long when the phone really stops.", "Hint"));
        _pauseScans = Parts.Toggle("Pause Wi-Fi scans while playing", app.TogglePauseWifiScans,
            "Only when this PC reaches the phone over its own Wi-Fi (not a cable to the router, and not its Mobile hotspot): while the phone is connected, " +
            "Windows' background Wi-Fi scans are paused, which on many Wi-Fi cards hold up packets for 50 to 150 ms. Windows takes it back when the phone " +
            "disconnects or GP closes.");
        _pauseScans.Margin = new Thickness(0, 10, 0, 0);
        gb2.Children.Add(_pauseScans);
        _root.Children.Add(gaps);

        // Keyboard and mouse: SendInput or the optional input driver
        var (km, kb) = Parts.Card("Keyboard and mouse");
        _routeSub = Parts.Text("", "Sub");
        kb.Children.Add(_routeSub);
        _useInputDriver = Parts.Toggle("Use input driver", app.ToggleUseInputDriver,
            "Sends keys and mouse through the input driver's virtual USB mouse and keyboard instead of SendInput. Off by default: " +
            "Windows can hold the driver's moves up to ~20 ms while other programs are busy, SendInput's at most a few ms. " +
            "Switching lets go of every held key and button.");
        _useInputDriver.Margin = new Thickness(0, 10, 0, 0);
        kb.Children.Add(_useInputDriver);
        var test = Parts.Button("Delivery test", app.OpenDeliveryTest);
        test.Margin = new Thickness(0, 12, 0, 0);
        test.HorizontalAlignment = HorizontalAlignment.Left;
        kb.Children.Add(test);
        kb.Children.Add(Parts.Text("Opens a window that reads the mouse the way a game in front does. Wave the phone over it for " +
            "about a minute: it shows how many of GyroPhone's moves reach it in over 2 ms, next to Diagnostics' background " +
            "delivery probe for the same moves. Runs only while the window is open, and only counts while it is in front.", "Hint"));
        _root.Children.Add(km);

        // Input program: the original (C#) input process or the Rust one
        var (program, pb) = Parts.Card("Input program");
        _programSub = Parts.Text("", "Sub");
        pb.Children.Add(_programSub);
        _rustInput = Parts.Toggle("Use the Rust input program", app.ToggleRustInput,
            "The input program is the part that takes the phone's packets and turns them into keys, mouse and gamepad. " +
            "On: the new one written in Rust does it. Off: the original one. Both do exactly the same, so you can compare them. " +
            "Switching restarts it: everything held is let go and the phone reconnects within a second or two. " +
            "If the Rust one can't start or keeps stopping, GP goes back to the original by itself.");
        _rustInput.Margin = new Thickness(0, 10, 0, 0);
        pb.Children.Add(_rustInput);
        _root.Children.Add(program);

        // Overlays: which graphics card draws them
        var (ovl, ob) = Parts.Card("Overlays");
        ob.Children.Add(Parts.Text("Graphics card"));
        _overlayGpu = new Seg<OverlayGpu>(app.SetOverlayGpu, true,
            (OverlayGpuPick.Name(OverlayGpu.Windows), OverlayGpu.Windows),
            (OverlayGpuPick.Name(OverlayGpu.ScreensCard), OverlayGpu.ScreensCard),
            (OverlayGpuPick.Name(OverlayGpu.Integrated), OverlayGpu.Integrated),
            (OverlayGpuPick.Name(OverlayGpu.IntegratedOnly), OverlayGpu.IntegratedOnly),
            (OverlayGpuPick.Name(OverlayGpu.DedicatedElseIntegrated), OverlayGpu.DedicatedElseIntegrated),
            (OverlayGpuPick.Name(OverlayGpu.DedicatedOnly), OverlayGpu.DedicatedOnly));
        _overlayGpu.View.Margin = new Thickness(0, 8, 0, 4);
        ob.Children.Add(_overlayGpu.View);
        _overlayGpuSub = Parts.Text("", "Sub");
        ob.Children.Add(_overlayGpuSub);
        ob.Children.Add(Parts.Text("Which graphics card draws the overlays on a PC with two, such as a laptop with switchable graphics. " +
            "Windows' choice (the default) uses the card Windows gives GP in its own graphics settings (Settings › System › Display › " +
            "Graphics, GyroPhoneCompanion.exe), and GP loads no other card's driver, so a dedicated card left out doesn't count GP as " +
            "running on it. Changing it there takes effect when GP starts again. " +
            "Screen's card draws each overlay on the card its screen is wired to, so Windows never copies its pictures " +
            "from one card to the other: on a laptop, overlays on its own screen use the integrated card, and the dedicated card " +
            "only draws overlays on a monitor plugged into it (it is on for that monitor anyway). " +
            "Integrated leaves the dedicated card to the game, wherever the overlays are; a PC without an integrated one uses its dedicated card. " +
            "When a laptop's Eco mode switches the dedicated card off, Dedicated, else integrated moves the overlays to the integrated one " +
            "and back when it is on again; with an Only choice the overlays hide until their card is there. The overlays move at once.", "Hint"));
        _root.Children.Add(ovl);

        // The companion's own log
        var (debug, db) = Parts.Card("Log");
        _logPath = Parts.Text("", "Value", 12);
        _logPath.TextWrapping = TextWrapping.Wrap;
        db.Children.Add(_logPath);
        db.Children.Add(Parts.Row(Parts.Button("Open log folder", app.OpenLogFolder, glyph: "")));
        _root.Children.Add(debug);
    }

    public override void Shown(bool on)
    {
        _shown = on;
        _app.Perf.Check(on);
    }

    private void SetUp()
    {
        bool done = _app.SetUpFpsHelper();
        _setUpFailed = !done;
        if (done) _app.Perf.Retry();
        _app.Log($"performance page: FPS helper set up {(done ? "done" : "not done")}");
    }

    [System.Diagnostics.CodeAnalysis.SuppressMessage("Maintainability", "CA1502:Avoid excessive complexity", Justification = "Split in the code cleanup (docs/cleanup-plan.md).")]
    public override void Refresh(CompanionView v)
    {
        Parts.SetChecked(_diag, v.Diagnostics);
        Parts.SetChecked(_recordLoad, v.RecordLoad);
        Parts.SetChecked(_recordFrames, v.RecordFrames);
        _keep.Set(v.DiagnosticsMinutes);
        _catchUp.Set(v.CatchUpMs);
        _holdGap.Set(v.HoldThroughGapMs);
        Parts.SetChecked(_pauseScans, v.PauseWifiScans);
        Parts.SetChecked(_useInputDriver, v.UseInputDriver);
        Parts.Show(_useInputDriver, v.InputDriver != InputDriverState.NotInstalled);
        _routeSub.Text = v.InputDriver switch
        {
            InputDriverState.Ready when v.UseInputDriver =>
                "Through the input driver: a virtual USB mouse and keyboard (Use input driver is on).",
            InputDriverState.Ready => "Through SendInput. The input driver is installed and ready if you turn on Use input driver.",
            InputDriverState.NotPlugged when v.UseInputDriver =>
                "Through SendInput: the input driver is installed but its mouse and keyboard aren't plugged yet (tried every 5 s; see the log).",
            _ => "Through SendInput.",
        };
        Parts.SetChecked(_rustInput, v.RustInput == RustInputState.On);
        _rustInput.IsEnabled = v.RustInput != RustInputState.NotInBuild;
        _programSub.Text = v.RustInputNote
            ?? (v.RustInput == RustInputState.NotInBuild ? "The original input program runs. This build was made without the Rust one."
                : v.InputProgram == null ? "Starting…"
                : $"Running now: the {(v.InputProgram == "Rust" ? "Rust" : "original")} input program.");
        _overlayGpu.Set(v.OverlayGpu);
        _overlayGpuSub.Text = v.OverlayGpuInUse == null
            ? $"Overlays hidden: no {(v.OverlayGpu == OverlayGpu.DedicatedOnly ? "dedicated" : "integrated")} card is on now."
            : v.OverlayGpuInUse.Length == 0 ? "No overlay is drawing yet." : $"Drawing on {v.OverlayGpuInUse}.";
        _logPath.Text = $"Log: {v.LogPath}";
        var p = _app.Perf;
        var s = v.Status;
        var path = s.Connected ? _app.LinkPath() : null;

        // Permission: only matters while an FPS overlay asks for frames.
        bool needs = p.State is FrameWatchState.NeedsPermission or FrameWatchState.Failed;
        Parts.Show(_permission, needs);
        if (needs)
        {
            _permissionText.Text = p.State == FrameWatchState.Failed
                ? $"The FPS overlay can't watch frames: {p.Error}."
                : _setUpFailed
                    ? "The FPS helper wasn't set up (the admin prompt was declined, or a step failed: see the log). Try again?"
                    : p.Error != null
                        ? $"The FPS overlay needs its helper set up again: {p.Error}. \"Set up FPS helper\" asks once for admin rights."
                        : "The FPS overlay needs a small helper that watches the game's frames. \"Set up FPS helper\" asks once for admin rights; " +
                          "after that Windows starts it at sign-in and GyroPhone never asks again.";
            Parts.Show(_setUp, p.State == FrameWatchState.NeedsPermission);
        }

        // Link
        if (s.PhoneLink is { } l && s.Connected)
        {
            _linkBig.Text = path?.Text ?? LinkName(v);
            bool wire = l.Path is LinkPath.UsbTether or LinkPath.UsbDirect or LinkPath.Ethernet or LinkPath.Hotspot ||
                (l.Flags & (LinkInfoFlags.Usb | LinkInfoFlags.Ethernet)) != 0;
            var parts = new List<string> { $"{s.RxPerSec:N0}/s received", $"loss {s.LossPermille / 10.0:0.0}%" };
            if (!wire) parts.Add($"{l.RssiDbm} dBm · {l.LinkMbps:N0} Mbps");
            parts.Add($"phone sends {l.SendRateHz:N0} Hz");
            parts.Add($"round trip {l.RttMinUs / 1000.0:0.0} ms");
            if (!wire) parts.Add((l.Flags & LinkInfoFlags.LowLatencyLockHeld) != 0 ? "low-latency Wi‑Fi on" : "low-latency Wi‑Fi off");
            _linkSub.Text = string.Join(" · ", parts);
        }
        else if (s.Connected)
        {
            _linkBig.Text = "Connected";
            _linkSub.Text = $"{s.RxPerSec:N0}/s received · loss {s.LossPermille / 10.0:0.0}%";
        }
        else
        {
            _linkBig.Text = "No phone";
            _linkSub.Text = v.UsbDirect ? $"USB cable: {v.UsbDirectText}" : "Waiting for the phone.";
        }
        bool known = s.Connected && s.LatP50Us != HostStatus.Unknown;
        if (known)
        {
            _latBig.Text = $"{s.LatP50Us / 1000.0:0.0} ms";
            _latSub.Text = $"latency p50 · p99 {Ms(s.LatP99Us)} · jitter {s.JitterUs / 1000.0:0.00} ms";
            long t = Environment.TickCount64;
            if (_shown && t - _sampledAt >= 450)
            {
                _sampledAt = t;
                _latGraph.Add(s.LatP50Us / 1000.0, s.LatP99Us == HostStatus.Unknown ? s.LatP50Us / 1000.0 : s.LatP99Us / 1000.0);
            }
        }
        else
        {
            _latBig.Text = "—";
            _latSub.Text = s.Connected ? "latency: measuring…" : "latency: no phone";
        }
        if (s.Connected && !_wasConnected) _latGraph.Clear();
        _wasConnected = s.Connected;
        Parts.SetChecked(_measureButtons, v.MeasureButtons);
        Parts.Show(_buttonsSub, v.MeasureButtons);
        if (v.MeasureButtons)
            _buttonsSub.Text = !s.Connected ? "Buttons: no phone"
                : v.Buttons is { } b ? $"Buttons: {b.TotalUs / 1000.0:0.0} ms, phone part {b.PhoneUs / 1000.0:0.0} ms (middle of {b.Count} · last {b.LastUs / 1000.0:0.0} ms)"
                : "Buttons: press something on the phone…";

        // The game: only through the FPS overlay.
        var f = p.View();
        if (!p.Watching) _gameSub.Text = "Game frames: off. Add the FPS overlay (Overlays → Add overlay → FPS) to watch them; it's the only thing that does.";
        else if (f.Pid == 0 || p.GameName == null) _gameSub.Text = "Game frames (FPS overlay on): no game showing frames.";
        else _gameSub.Text = $"Game frames (FPS overlay on): {p.GameName} · {f.Fps:0} fps · 1% low {f.Low1Fps:0} · {f.Jumps} jumps in the last minute · worst {f.WorstMs:0} ms" +
            (f.Focused ? "" : " · in the background");
        long now = f.Recent.Length > 0 ? Math.Max(f.Recent[^1].AtUs, NowUs()) : NowUs();
        _graph.Set(p.Watching ? f.Recent : Array.Empty<Frame>(), p.Link.Between(now - FrameStats.GraphUs - 1_000_000, now + 1_000_000), now);

        // Diagnostics
        var r = p.Recording;
        _save.IsEnabled = v.Diagnostics;
        if (_savedSeen >= 0 && v.DiagnosticsSaved != _savedSeen) _savedAt = Environment.TickCount64;
        _savedSeen = v.DiagnosticsSaved;
        if (!v.Diagnostics)
            _diagSub.Text = "Off: nothing is logged.";
        else if (Environment.TickCount64 - _savedAt < SavedTextMs)
            _diagSub.Text = "Saved: this PC's side is at the top of Results and in the debug folder, the phone's in its Download folder.";
        else if (r != null)
            _diagSub.Text = $"On for {Clock(r.Elapsed)}, keeping the last {v.DiagnosticsMinutes} min.";
        bool abOn = v.AbTest != null;
        _abInput.IsEnabled = v.Diagnostics && !abOn && v.RustInput != RustInputState.NotInBuild;
        _abOverlays.IsEnabled = v.Diagnostics && !abOn;
        _abStop.IsEnabled = abOn;
        _abSub.Text = v.AbTest ?? (v.Diagnostics ? "Not running." : "Turn Diagnostics on to run one.");
        // Other programs busy (a build, a scan, an update) spoil what's measured: say so.
        var busy = v.Diagnostics ? p.Busy : null;
        Parts.Show(_busyLine, busy != null);
        if (busy != null)
            _busyLine.Text = $"⚠ The PC is busy: {busy}. A build, scan or update can cause hitches the link would be blamed for. Saved records mark busy seconds.";

        // Results
        var runs = p.Runs;
        var key = string.Join("|", runs.Select(x => x.Start.Ticks));
        if (key != _resultsKey)
        {
            _resultsKey = key;
            BuildResults(runs);
        }
    }

    private static string Ms(uint us) => us == HostStatus.Unknown ? "–" : $"{us / 1000.0:0.0} ms";

    private static long NowUs() => (long)(System.Diagnostics.Stopwatch.GetTimestamp() * (1_000_000.0 / System.Diagnostics.Stopwatch.Frequency));

    private static string Clock(double s) => $"{(int)s / 60}:{(int)s % 60:00}";

    /// <summary>The link the phone uses now, from LINK_INFO alone (without the PC's side).</summary>
    internal static string LinkName(CompanionView v)
    {
        var s = v.Status;
        if (s.PhoneLink is { } l) return LinkPaths.Phone(l, null);
        return s.Connected ? "Connected" : "No phone";
    }

    [System.Diagnostics.CodeAnalysis.SuppressMessage("Maintainability", "CA1502:Avoid excessive complexity", Justification = "Split in the code cleanup (docs/cleanup-plan.md).")]
    private void BuildResults(IReadOnlyList<PerfRun> runs)
    {
        _results.Children.Clear();
        if (runs.Count == 0)
        {
            _results.Children.Add(Parts.Text("No tests yet.", "Sub"));
            return;
        }
        string[] heads = ["Name", "When", "Path", "Lost", "Late", "Pauses", "Let go", "Bursts", "Latency", "Jitter", "Avg fps", "1% low", "Jumps/min", "Worst frame", "CPU", "Driver"];
        string[] tips =
        [
            "Click a name to open the results page in your browser: every test, each with its bursts of link trouble and second-by-second table.", "",
            "The way the phone's packets went, detected (→ when it changed during the test).",
            "Phone packets lost.", "Phone packets held up on the way (more than 15 ms late), and the worst delay.",
            "Times the phone sent nothing for a while during input.", "Times held keys and buttons were let go because the phone went silent.",
            "Stretches of link trouble (seconds in a row with lost or late packets, pauses or let-go keys).",
            "Phone-to-PC latency: typical (middle) · slowest 1%.", "How much the latency varied.",
            "Average frames per second (only with the FPS overlay on).", "The slowest 1% of frames, as frames per second.",
            "Frames at least twice as long as the ones before them, per minute.", "The longest frame.",
            "All processors' busy time. ⚠ busy: seconds other programs (a build, a scan, an update) used 20% of the PC or more.", "Time the processors spent in drivers (network, Wi-Fi, USB), and the busiest single processor's.",
        ];
        var g = new Grid();
        for (int c = 0; c < heads.Length; c++)
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        for (int c = 0; c < heads.Length; c++)
        {
            var h = Parts.Text(heads[c], "Sub");
            h.FontWeight = FontWeights.SemiBold;
            if (tips[c].Length > 0) h.ToolTip = tips[c];
            Cell(g, h, 0, c);
        }
        // The best value in each column is in the accent colour.
        var withFrames = runs.Where(r => r.Frames && r.GameSeconds > 0).ToList();
        double bestFps = withFrames.Count > 0 ? withFrames.Max(r => r.AvgFps) : 0, bestLow = withFrames.Count > 0 ? withFrames.Max(r => r.Low1Fps) : 0;
        double bestJumps = withFrames.Count > 0 ? withFrames.Min(r => r.JumpsPerMin) : 0;
        int bestLost = runs.Min(r => r.Lost), bestLate = runs.Min(r => r.Late), bestGaps = runs.Min(r => r.Gaps), bestBursts = runs.Min(r => r.Bursts);
        var lat = runs.Where(r => r.LatP50Ms >= 0).ToList();
        double bestLat = lat.Count > 0 ? lat.Min(r => r.LatP99Ms >= 0 ? r.LatP99Ms : r.LatP50Ms) : 0;
        bool many = runs.Count > 1;
        for (int i = 0; i < runs.Count; i++)
        {
            var r = runs[i];
            g.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            int row = i + 1;
            var name = Parts.Text(r.Name);
            name.ToolTip = (r.Path.Length > 0 ? r.Path : r.Link) + "\nClick to open the results page.";
            name.Cursor = System.Windows.Input.Cursors.Hand;
            name.TextDecorations = TextDecorations.Underline;
            name.MouseLeftButtonUp += (_, _) => _app.OpenPerfResults();
            bool fr = r.Frames && r.GameSeconds > 0;
            Cell(g, name, row, 0);
            Cell(g, Parts.Text(r.Start.ToString("d MMM HH:mm"), "Sub"), row, 1);
            Cell(g, Parts.Text(r.Path.Length > 0 ? r.Path : r.Link + " (typed)", "Sub"), row, 2);
            Cell(g, Num($"{r.Lost}", many && r.Lost <= bestLost), row, 3);
            Cell(g, Num(r.Late > 0 ? $"{r.Late} (≤{r.MaxLateMs:0} ms)" : "0", many && r.Late <= bestLate), row, 4);
            Cell(g, Num($"{r.Gaps}", many && r.Gaps <= bestGaps), row, 5);
            Cell(g, Num($"{r.Releases}", false), row, 6);
            Cell(g, Num($"{r.Bursts}", many && r.Bursts <= bestBursts), row, 7);
            Cell(g, Num(r.LatP50Ms >= 0 ? $"{r.LatP50Ms:0.0} · {r.LatP99Ms:0.0} ms" : "–",
                many && r.LatP50Ms >= 0 && (r.LatP99Ms >= 0 ? r.LatP99Ms : r.LatP50Ms) <= bestLat), row, 8);
            Cell(g, Num(r.LatP50Ms >= 0 ? $"{r.JitterMs:0.0} ms" : "–", false), row, 9);
            Cell(g, Num(fr ? $"{r.AvgFps:0}" : "–", many && fr && r.AvgFps >= bestFps), row, 10);
            Cell(g, Num(fr ? $"{r.Low1Fps:0}" : "–", many && fr && r.Low1Fps >= bestLow), row, 11);
            Cell(g, Num(fr ? $"{r.JumpsPerMin:0.0}" : "–", many && fr && r.JumpsPerMin <= bestJumps), row, 12);
            Cell(g, Num(fr ? $"{r.WorstMs:0} ms" : "–", false), row, 13);
            var cpu = Num(r.BusySeconds > 0 ? $"{r.CpuPct:0}% ⚠ busy {r.BusySeconds} s" : $"{r.CpuPct:0}%", false);
            if (r.BusySeconds > 0)
            {
                // Other programs (a build, a scan) kept the PC busy: this test isn't a fair one.
                cpu.SetResourceReference(TextBlock.ForegroundProperty, "WarnTextBrush");
                cpu.ToolTip = $"Other programs kept the PC busy for {r.BusySeconds} s, mostly {r.BusyTop}. Their hitches may not be the link's.";
            }
            Cell(g, cpu, row, 14);
            Cell(g, Num($"{r.DriverPct:0.0}% · {r.BusiestCoreDriverPct:0}%", false), row, 15);
        }
        _results.Children.Add(new ScrollViewer
        {
            Content = g,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
            VerticalScrollBarVisibility = ScrollBarVisibility.Disabled,
        });
    }

    private static TextBlock Num(string text, bool best)
    {
        var t = Parts.Text(text, "Value", 12.5);
        if (best)
        {
            t.SetResourceReference(TextBlock.ForegroundProperty, "AccentBrush");
            t.FontWeight = FontWeights.SemiBold;
        }
        return t;
    }

    private static void Cell(Grid g, FrameworkElement e, int row, int col)
    {
        e.Margin = new Thickness(0, 3, 18, 3);
        if (e is TextBlock t) t.TextWrapping = TextWrapping.NoWrap;
        Grid.SetRow(e, row);
        Grid.SetColumn(e, col);
        g.Children.Add(e);
    }
}

/// <summary>The last 10 seconds of frame times as a line, jumps as red dots, link trouble as orange marks under it.</summary>
internal sealed class FrameGraph : FrameworkElement
{
    private Frame[] _frames = [];
    private List<LinkSecond> _link = [];
    private long _nowUs;

    public void Set(Frame[] frames, List<LinkSecond> link, long nowUs)
    {
        _frames = frames;
        _link = link;
        _nowUs = nowUs;
        InvalidateVisual();
    }

    protected override Size MeasureOverride(Size availableSize) => new(0, 110);

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth, h = ActualHeight, plot = h - 10;
        if (w <= 0) return;
        var line = (Brush)FindResource("LineBrush");
        var faint = (Brush)FindResource("FaintBrush");
        dc.DrawRectangle(Brushes.Transparent, null, new Rect(0, 0, w, h));
        dc.DrawLine(new Pen(line, 1), new Point(0, plot - 0.5), new Point(w, plot - 0.5));
        long from = _nowUs - FrameStats.GraphUs;
        double X(long us) => (us - from) * w / FrameStats.GraphUs;

        // Scale: at least 33 ms, room for the longest frame up to 200 ms.
        double max = 33;
        foreach (var f in _frames) max = Math.Max(max, f.Ms);
        max = Math.Min(200, max * 1.15);
        double Y(double ms) => plot - 2 - (plot - 6) * Math.Clamp(ms / max, 0, 1);

        // Guides at 60 and 30 fps.
        var guide = new Pen(line, 1) { DashStyle = DashStyles.Dash };
        foreach (double ms in new[] { 16.7, 33.3 })
            if (ms < max)
            {
                dc.DrawLine(guide, new Point(0, Y(ms)), new Point(w, Y(ms)));
                var label = new FormattedText($"{1000 / ms:0} fps", System.Globalization.CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                    new Typeface("Segoe UI"), 10, faint, VisualTreeHelper.GetDpi(this).PixelsPerDip);
                dc.DrawText(label, new Point(2, Y(ms) - 13));
            }

        if (_frames.Length > 1)
        {
            var geo = new StreamGeometry();
            using (var g = geo.Open())
            {
                g.BeginFigure(new Point(X(_frames[0].AtUs), Y(_frames[0].Ms)), false, false);
                for (int i = 1; i < _frames.Length; i++) g.LineTo(new Point(X(_frames[i].AtUs), Y(_frames[i].Ms)), true, true);
            }
            geo.Freeze();
            dc.DrawGeometry(null, new Pen((Brush)FindResource("AccentBrush"), 1.4) { LineJoin = PenLineJoin.Round }, geo);
            var danger = (Brush)FindResource("DangerBrush");
            foreach (var f in _frames)
                if (f.Jump) dc.DrawEllipse(danger, null, new Point(X(f.AtUs), Y(f.Ms)), 3.5, 3.5);
        }

        var warn = (Brush)FindResource("WarnBrush");
        foreach (var s in _link)
            if (s.Trouble)
            {
                double x1 = Math.Max(0, X(s.AtUs - 1_000_000)), x2 = Math.Min(w, X(s.AtUs));
                if (x2 > x1) dc.DrawRectangle(warn, null, new Rect(x1, h - 6, Math.Max(2, x2 - x1 - 1), 5));
            }
    }
}
