using GyroPhone.Protocol;
using GyroPhone.Host;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Perf;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tests;

public class PerfTests
{
    private const int Game = 100, Other = 200, Self = 300;

    private static FrameStats Stats() => new(pid => pid == Self);

    /// <summary>Frames every <paramref name="ms"/> from <paramref name="t"/>; returns the time after the last.</summary>
    private static long Frames(FrameStats s, int pid, long t, int count, double ms)
    {
        for (int i = 0; i < count; i++, t += (long)(ms * 1000)) s.Present(pid, t);
        return t;
    }

    [Fact]
    public void ForegroundGameIsPickedAndSkippedProcessesNever()
    {
        var s = Stats();
        long t = Frames(s, Self, 0, 200, 5);
        Frames(s, Other, 0, 10, 100);
        Assert.Equal(Other, s.Tick(Self, t));
        Frames(s, Game, t, 100, 10);
        Frames(s, Other, t, 10, 100);
        Assert.Equal(Game, s.Tick(Game, t + 1_000_000));
        // In the background it stays the game while it shows frames.
        Frames(s, Game, t + 1_000_000, 100, 10);
        Frames(s, Other, t + 1_000_000, 10, 100);
        Assert.Equal(Game, s.Tick(Self, t + 2_000_000));
    }

    [Fact]
    public void ALongFrameIsAJumpAtAnyFrameRate()
    {
        foreach (double ms in new[] { 6.9, 11.1, 16.7, 33.3 })
        {
            var s = Stats();
            s.Present(Game, 0);
            s.Tick(Game, 0);
            long t = Frames(s, Game, 0, 100, ms);
            t += (long)(ms * 500); // one frame half as long again as the steady rhythm...
            t = Frames(s, Game, t, 1, ms);
            t += (long)(Math.Max(ms, 8) * 1000) * 2; // ...and one at least twice as long and 8 ms longer
            t = Frames(s, Game, t, 50, ms);
            var v = s.View(t);
            Assert.Equal(1, v.Jumps);
            Assert.True(v.WorstMs >= 2 * ms);
        }
    }

    [Fact]
    public void FpsGraphHasAWholeSecondEachOnTheSharedGrid()
    {
        var s = Stats();
        s.Present(Game, 0);
        s.Tick(Game, 0);
        // 5 s at 100 fps, then 5 s at 50 fps.
        long t = Frames(s, Game, 10_000, 500, 10);
        t = Frames(s, Game, t + 10_000, 250, 20);
        var v = s.View(t);
        Assert.Equal(SecondGrid.Span, v.PerSecond.Length);
        Assert.Equal(SecondGrid.Span, v.SlowestPerSecond.Length);
        // Whole seconds of the clock, the newest one 0.25 s after it ended (second 8 at 10.02 s): 50 fps, then 100 fps
        // further back, nothing up to the first frame's second.
        Assert.Equal(8, SecondGrid.Newest(t));
        Assert.Equal(50, v.PerSecond[^1]);
        Assert.Equal(100, v.PerSecond[^7]);
        Assert.True(float.IsNaN(v.PerSecond[0]));
        Assert.True(float.IsNaN(v.PerSecond[^9]));
        Assert.Equal(100, v.PerSecond[^8]);
        Assert.InRange(v.SlowestPerSecond[^1], 49, 51);
        Assert.Empty(FrameView.None.PerSecond);
    }

    [Fact]
    public void ReadingsJustAfterASecondFallInIt()
    {
        Assert.Equal(4, SecondGrid.EndedBefore(5_030_000));
        Assert.Equal(SecondGrid.Span - 1, SecondGrid.Slot(4, 4));
        Assert.Equal(0, SecondGrid.Slot(4 - SecondGrid.Span + 1, 4));
        Assert.Equal(-1, SecondGrid.Slot(5, 4));
        Assert.Equal(-1, SecondGrid.Slot(4 - SecondGrid.Span, 4));
        // Shown 0.25 s after it ended.
        Assert.Equal(3, SecondGrid.Newest(5_200_000));
        Assert.Equal(4, SecondGrid.Newest(5_250_000));
    }

    [Fact]
    public void APauseIsNotAFrame()
    {
        var s = Stats();
        s.Present(Game, 0);
        s.Tick(Game, 0);
        long t = Frames(s, Game, 0, 100, 10);
        t = Frames(s, Game, t + 3_000_000, 100, 10);
        var v = s.View(t);
        Assert.Equal(0, v.Jumps);
        Assert.True(v.WorstMs < 11);
        Assert.Equal(99, v.Fps); // the first frame after the pause only starts the count
    }

    [Fact]
    public void Low1FpsIsTheSlowestFrames()
    {
        var ms = Enumerable.Repeat(10f, 990).Concat(Enumerable.Repeat(40f, 10)).ToList();
        Assert.Equal(25, FrameStats.Low1Fps(ms), 3);
        Assert.Equal(0, FrameStats.Low1Fps([]));
    }

    [Fact]
    public void RecordingCountsOnlyTheFocusedGameAndSumsTheLink()
    {
        var s = Stats();
        var r = new PerfRecording("PC hotspot", "Wi-Fi 5 GHz", 0, DateTime.Now, 0);
        s.Recording = r;
        s.Present(Game, 0);
        s.Tick(Self, 0); // the game, but not in front
        long t = Frames(s, Game, 0, 100, 10);
        Assert.Equal(0, r.GameSeconds);
        s.Tick(Game, t);
        // The first 3 s in front settle; then 1 s counts.
        t = Frames(s, Game, t, 400, 10);
        r.AddLoad(new LoadSample(60, 1, 2, 15), 500_000);
        var link = new List<LinkSecond> { new(1_000_000, 400, 3, 5, 120, 1, 0), new(2_000_000, 400, 0, 0, 0, 0, 1) };
        var (run, text) = r.Finish(t, link);
        Assert.Equal(100, run.AvgFps, 1);
        Assert.Equal(1.0, run.GameSeconds, 2);
        Assert.Equal(3, run.Lost);
        Assert.Equal(5, run.Late);
        Assert.Equal(120, run.MaxLateMs);
        Assert.Equal(1, run.Gaps);
        Assert.Equal(1, run.Releases);
        Assert.Equal(3, run.DriverPct, 3);
        Assert.Contains("PC hotspot", text);
    }

    [Fact]
    public void InputLogSecondsReachTheTimeline()
    {
        var rec = new InputRecorder(_ => { });
        var tl = new LinkTimeline();
        rec.Timeline = tl;
        rec.SessionStarted("phone", 0);
        rec.Lost(4, 10, 500_000);
        rec.ReleasedForSilence(2, 1000, 600_000);
        rec.Second(new LinkStats(), 1_000_000);
        rec.Second(new LinkStats(), 2_000_000);
        var secs = tl.Between(0, 3_000_000);
        Assert.Equal(2, secs.Count);
        Assert.Equal(4, secs[0].Lost);
        Assert.Equal(1, secs[0].Releases);
        Assert.False(secs[1].Trouble);
    }

    private sealed class FakeClock : IClock
    {
        public long NowUs { get; set; }
    }

    private sealed class FakeSource : IFrameSource
    {
        public Action<int, long>? Present;
        public FrameWatchState Answer = FrameWatchState.On;
        public FrameTrouble? Trouble { get; set; }
        public FrameWatchState Start(Action<int, long> present, out string? error)
        {
            Present = present;
            error = null;
            return Answer;
        }
        public void Stop() => Present = null;
        public void Dispose() { }
    }

    private sealed class FakeForeground : IForeground
    {
        public int Pid = Game;
        public int ForegroundPid() => Pid;
        public string? NameOf(int pid) => pid == Game ? "Discovery" : "other";
    }

    private sealed class FakeLoad : ISystemLoad
    {
        public LoadSample? Sample() => new LoadSample(50, 1, 1, 5, [new("Discovery", 40), new("other", 3)]);
        public void Dispose() { }
    }

    /// <summary>A second passes: the programs' frames at 100 fps in it, the input moving or not, and the monitor's tick just after it.</summary>
    private static void Second(PerfMonitor m, FakeClock clock, FakeSource src, bool moving, params int[] drawing)
    {
        long start = clock.NowUs / 1_000_000 * 1_000_000;
        for (int i = 0; i < 100; i++)
            foreach (int pid in drawing) src.Present!(pid, start + i * 10_000 + pid);
        clock.NowUs = start + 1_020_000;
        m.Link.Add(new LinkSecond(start + 1_010_000, 1000, 0, 0, 0, 0, 0) { Moving = moving ? 900 : 0 });
        m.Tick();
    }

    [Fact]
    public void AHelperThatFailsAfterTheStartIsSaid()
    {
        var src = new FakeSource();
        using var m = new PerfMonitor(src, new FakeLoad(), new FakeForeground(), new FakeClock { NowUs = 1_000_000 }, Path.GetTempPath(), _ => { });
        m.Watch(true);
        Assert.Equal(FrameWatchState.On, m.State);
        src.Trouble = new FrameTrouble(FrameWatchState.Failed, "Windows refused the FPS helper");
        m.Tick();
        Assert.Equal((FrameWatchState.Failed, "Windows refused the FPS helper"), (m.State, m.Error));
        src.Trouble = null; // it answers after all
        m.Tick();
        Assert.Equal((FrameWatchState.On, null), (m.State, m.Error));
        src.Trouble = new FrameTrouble(FrameWatchState.Failed, "x");
        m.Tick();
        m.Watch(false);
        Assert.Equal(FrameWatchState.Off, m.State);
        Assert.Null(src.Present); // stopped, though its state wasn't On
    }

    [Fact]
    public void ARecordIsTheGamesPlayedNotTheProgramDrawingAtSave()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var (clock, src, front) = (new FakeClock { NowUs = 1_000_000 }, new FakeSource(), new FakeForeground());
        var m = new PerfMonitor(src, new FakeLoad(), front, clock, dir, _ => { });
        m.SetDiagnostics(true, 3);
        for (int s = 0; s < 10; s++) Second(m, clock, src, moving: true, Game);
        // The game is closed; a browser draws in front for longer than the game was played, then Save.
        front.Pid = Other;
        for (int s = 0; s < 15; s++) Second(m, clock, src, moving: false, Other);
        Assert.Equal("other", m.GameName);
        var run = m.Save(3, "x")!;
        Assert.Equal("Discovery", run.Game);
        Assert.InRange(run.GameSeconds, 4, 8); // the browser's frames aren't the game's
        Assert.Equal(0, run.BusySeconds); // nor is the game a program keeping the PC busy
        m.Dispose();
        Directory.Delete(dir, true);
    }

    [Fact]
    public void AGameBehindAWindowThatShowsNoFramesIsNotPlayed()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var (clock, src, front) = (new FakeClock { NowUs = 1_000_000 }, new FakeSource(), new FakeForeground());
        var m = new PerfMonitor(src, new FakeLoad(), front, clock, dir, _ => { });
        m.SetDiagnostics(true, 3);
        for (int s = 0; s < 6; s++) Second(m, clock, src, moving: true, Game);
        front.Pid = Other;
        m.Check(true);
        for (int s = 0; s < 4; s++) Second(m, clock, src, moving: true, Game);
        Assert.Equal("Discovery", m.GameName); // still followed while it draws
        Assert.Null(m.Busy); // and still not a program keeping the PC busy
        var run = m.Save(3, "x")!;
        Assert.Equal("Discovery", run.Game);
        Assert.Equal(6, run.Playing!.Seconds);
        Assert.Equal(4, run.Other!.Seconds);
        Assert.Equal(0, run.BusySeconds);
        m.Dispose();
        Directory.Delete(dir, true);
    }

    [Fact]
    public void RaisingKeepWhileDiagnosticsIsOnKeepsTheGamesFramesLonger()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var (clock, src) = (new FakeClock { NowUs = 1_000_000 }, new FakeSource());
        var m = new PerfMonitor(src, new FakeLoad(), new FakeForeground(), clock, dir, _ => { });
        m.SetDiagnostics(true, 1);
        Second(m, clock, src, true, Game);
        m.SetDiagnostics(true, 5);
        for (int s = 0; s < 240; s++) Second(m, clock, src, true, Game);
        Assert.InRange(m.Save(5, "x")!.GameSeconds, 230, 241);
        m.Dispose();
        Directory.Delete(dir, true);
    }

    [Fact]
    public void ANewSizeKeepsTheNewestArrivals()
    {
        var ring = new ArrivalRing();
        ring.Add(new Arrival(1, 100, 5)); // off: nothing kept
        Assert.Equal(0, ring.Count);
        ring.Resize(4);
        for (int i = 1; i <= 6; i++) ring.Add(new Arrival(i, 100, 5));
        ring.Resize(8);
        ring.Add(new Arrival(7, 100, 5));
        Assert.Equal([3, 4, 5, 6, 7], ring.Newest(ring.Count).Select(a => a.AtUs));
        ring.Resize(2);
        ring.Add(new Arrival(8, 100, 5));
        Assert.Equal([7, 8], ring.Newest(ring.Count).Select(a => a.AtUs));
        ring.Resize(0);
        Assert.Equal(0, ring.Count);
    }

    [Fact]
    public void DiagnosticsSaveKeepsARecord()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var clock = new FakeClock();
        var m = new PerfMonitor(new FakeSource(), null, new FakeForeground(), clock, dir, _ => { });
        m.PathNow = () => "Router Wi-Fi 5 GHz";
        Assert.Null(m.Save(3, "off")); // nothing kept while Diagnostics is off
        Assert.Null(m.Recording);
        m.SetDiagnostics(true, 3);
        Assert.NotNull(m.Recording);
        clock.NowUs = 6_000_000;
        m.Tick();
        var run = m.Save(3, "Router");
        Assert.NotNull(run);
        Assert.NotNull(m.Recording); // Save doesn't switch it off
        Assert.Equal(run, Assert.Single(m.Runs));
        Assert.Equal("Router Wi-Fi 5 GHz", run!.Path);
        Assert.Equal(6, run.Seconds, 1); // since it came on: less than Keep
        // One results page for every record, with this record's second-by-second text.
        Assert.Equal(Path.Combine(dir, PerfReport.FileName), run.File);
        Assert.Contains("Router", File.ReadAllText(run.File!));
        Assert.Contains("Per second", run.Text);
        // Kept for next time.
        var again = new PerfMonitor(new FakeSource(), null, new FakeForeground(), clock, dir, _ => { });
        Assert.Equal("Router", Assert.Single(again.Runs).Name);
        m.SetDiagnostics(false, 3);
        Assert.Null(m.Recording);
        Directory.Delete(dir, true);
    }

    [Fact]
    public void ASaveCoversOnlyTheKeptMinutes()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var clock = new FakeClock();
        var m = new PerfMonitor(new FakeSource(), null, new FakeForeground(), clock, dir, _ => { });
        m.SetDiagnostics(true, 1);
        clock.NowUs = 300_000_000;
        var run = m.Save(1, "x");
        Assert.Equal(60, run!.Seconds, 1);
        Directory.Delete(dir, true);
    }

    [Fact]
    public void OnlyTheNewestRecordsAreKept()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var clock = new FakeClock();
        var m = new PerfMonitor(new FakeSource(), null, new FakeForeground(), clock, dir, _ => { });
        m.SetDiagnostics(true, 3);
        for (int i = 0; i < PerfMonitor.MaxRuns + 3; i++)
        {
            clock.NowUs += 2_000_000;
            m.Save(3, $"Run {i}");
        }
        Assert.Equal(PerfMonitor.MaxRuns, m.Runs.Count);
        Assert.Equal($"Run {PerfMonitor.MaxRuns + 2}", m.Runs[0].Name);
        Assert.Equal(PerfMonitor.MaxRuns, File.ReadAllLines(Path.Combine(dir, "runs.jsonl")).Length);
        var again = new PerfMonitor(new FakeSource(), null, new FakeForeground(), clock, dir, _ => { });
        Assert.Equal(PerfMonitor.MaxRuns, again.Runs.Count);
        Assert.Equal($"Run {PerfMonitor.MaxRuns + 2}", again.Runs[0].Name);
        string page = File.ReadAllText(Path.Combine(dir, PerfReport.FileName));
        Assert.Contains($"Run {PerfMonitor.MaxRuns + 2}", page);
        Assert.DoesNotContain(">Run 0<", page);
        Directory.Delete(dir, true);
    }

    [Fact]
    public void DiagnosticsNeedNoFrameWatchAndKeepThePath()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var clock = new FakeClock();
        var src = new FakeSource { Answer = FrameWatchState.NeedsPermission };
        var m = new PerfMonitor(src, null, new FakeForeground(), clock, dir, _ => { });
        string path = "Router Wi-Fi 5 GHz";
        m.PathNow = () => path;
        m.SetRecording(load: true, frames: false);
        m.SetDiagnostics(true, 3);
        Assert.Equal(FrameWatchState.Off, m.State); // no FPS overlay and Game frames off: nothing watches the game
        Assert.Null(src.Present);
        clock.NowUs = 1_000_000;
        m.Tick();
        path = "Phone hotspot";
        clock.NowUs = 2_000_000;
        m.Tick();
        var run = m.Save(3, "x");
        Assert.False(run!.Frames);
        Assert.Equal("Router Wi-Fi 5 GHz → Phone hotspot", run.Path);
        Directory.Delete(dir, true);
    }

    [Fact]
    public void DiagnosticsWithGameFramesWatchThemAndRecordOnTheSharedSeconds()
    {
        var dir = Path.Combine(Path.GetTempPath(), "gp-perf-" + Guid.NewGuid().ToString("N"));
        var clock = new FakeClock { NowUs = 10_400_000 };
        var src = new FakeSource { Answer = FrameWatchState.On };
        var m = new PerfMonitor(src, null, new FakeForeground(), clock, dir, _ => { });
        m.SetDiagnostics(true, 3);
        Assert.Equal(FrameWatchState.On, m.State); // Game frames is on by default
        Assert.NotNull(m.RecordingOf(OverlayKind.Fps));
        Assert.NotNull(m.RecordingOf(OverlayKind.Link));
        Assert.Null(m.RecordingOf(OverlayKind.Phone));
        m.AddSystem(new SystemSample(10, 4, 16, [new GpuStat(7, "NVIDIA GeForce RTX 4070", false, 55, 2, 8)]) { AtUs = 12_010_000 });
        clock.NowUs = 13_500_000;
        var run = m.Save(3, "x");
        Assert.NotNull(run);
        // The System reading taken just after second 11 ended is that second's, written with the record's other seconds.
        Assert.Contains("ram", run!.Text);
        Assert.Contains("55/25", run.Text);
        m.SetRecording(load: false, frames: false);
        Assert.Equal(FrameWatchState.Off, m.State);
        Assert.Null(m.RecordingOf(OverlayKind.Fps));
        Assert.Null(m.RecordingOf(OverlayKind.System));
        m.Dispose();
        Directory.Delete(dir, true);
    }

    [Fact]
    public void BurstsJoinNearbySecondsAndKeepTheirTime()
    {
        var start = new DateTime(2026, 11, 11, 20, 17, 50);
        var r = new PerfRecording("t", "l", 0, start, 0);
        var link = new List<LinkSecond>();
        for (int s = 1; s <= 12; s++)
        {
            bool bad = s is 2 or 3 or 5 or 10;
            link.Add(new(s * 1_000_000L, 500, 0, bad ? 10 : 0, bad ? 100 : 0, 0, 0, 5, 9, 1));
        }
        var (run, text) = r.Finish(13_000_000, link);
        Assert.Equal(2, run.Bursts); // s1-4 (2, 3 and 5 keyed one lower) and s9
        Assert.Equal(5, run.LatP50Ms, 3);
        Assert.Equal(9, run.LatP99Ms, 3);
        Assert.Contains(":51", text); // the first burst's second of the minute
        Assert.Contains("not watched", text);
    }
}

public class LinkPathTests
{
    private static LinkInfo Info(byte path, byte flags = 0, byte band = 5, ushort mhz = 5180) => new(0, 0, 500, -50, band, 866, mhz, flags, path);

    [Fact]
    public void PathsAreNamedAsTheSetups()
    {
        Assert.Equal("Phone hotspot", LinkPaths.Setup(Info(LinkPath.Hotspot), null));
        Assert.Equal("Router", LinkPaths.Setup(Info(LinkPath.Wifi), new PcAdapter("Ethernet", false)));
        Assert.Equal("PC hotspot", LinkPaths.Setup(Info(LinkPath.Wifi), new PcAdapter("Local Area Connection* 10", true)));
        Assert.Equal("Wired (USB)", LinkPaths.Setup(Info(LinkPath.UsbDirect, LinkInfoFlags.Usb | LinkInfoFlags.UsbDirect), null));
        Assert.Equal("Ethernet", LinkPaths.Setup(Info(LinkPath.Ethernet, LinkInfoFlags.Ethernet), null));
        Assert.Null(LinkPaths.Setup(Info(LinkPath.Unknown), null));
        Assert.Equal("Router Wi-Fi 5 GHz ch 36 · PC Ethernet", LinkPaths.Describe(Info(LinkPath.Wifi), new PcAdapter("Ethernet", false)));
        Assert.Equal("Phone hotspot", LinkPaths.Describe(Info(LinkPath.Hotspot), null));
    }
}

public class FpsCountTests
{
    [Fact]
    public void FpsCountsByTheFramesOwnTimesNotDelivery()
    {
        var s = new FrameStats(_ => false);
        s.Present(7, 0);
        s.Tick(7, 0);
        long t = 0;
        for (int i = 0; i < 300; i++) s.Present(7, t += 10_000); // 3 s at 100 fps
        // Windows delivered them late: now is 0.8 s past the newest frame.
        var v = s.View(t + 800_000);
        Assert.Equal(100, v.Fps, 0);
        Assert.Equal(100, s.LastSecond(t + 800_000).Frames);
        // Stopped showing frames: 0.
        Assert.Equal(0, s.View(t + 2_000_000).Fps);
    }
}

public class PcBusyTests
{
    private static LoadSample Load(params (string, double)[] top) =>
        new(60, 1, 1, 5, [.. top.Select(t => new ProgramLoad(t.Item1, t.Item2))]);

    [Fact]
    public void GameAndGyroPhoneDontCount()
    {
        Assert.Null(PcBusy.Of(Load(("Discovery", 55), ("GyroPhoneCompanion", 6), ("dwm", 4), ("chrome", 3)), "Discovery", "GyroPhoneCompanion"));
    }

    [Fact]
    public void AProgramsProcessesCountTogetherOverEveryProcessor()
    {
        // As Windows gives them on 16 processors: % of one, a build on ten of them, its processes numbered or not.
        KeyValuePair<string, double>[] processes =
            [new("_Total", 1600), new("Idle", 1000), new("java", 300), new("java", 200), new("Java#1", 100), new("chrome", 32), new("quiet", 0)];
        var top = ProgramLoad.Busiest(processes, 16);
        Assert.Equal([new("java", 37.5), new("chrome", 2)], top);
        Assert.Equal("java 38%, chrome 2%", PcBusy.Of(new LoadSample(40, 1, 1, 5, top), "Discovery")!.Value.Text);
    }

    [Fact]
    public void ABuildIsNamed()
    {
        var b = PcBusy.Of(Load(("Discovery", 40), ("java", 31), ("dotnet", 9), ("chrome", 1)), "discovery", "GyroPhoneCompanion");
        Assert.NotNull(b);
        Assert.Equal("java 31%, dotnet 9%", b.Value.Text);
        Assert.Equal("java", b.Value.Top);
    }

    [Fact]
    public void RecordMarksBusySeconds()
    {
        var r = new PerfRecording("Phone hotspot", "Wi-Fi", 0, DateTime.Now, 0) { Self = "GyroPhoneCompanion" };
        r.AddLoad(Load(("Discovery", 40), ("java", 30)), 500_000, "Discovery");
        r.AddLoad(Load(("Discovery", 40), ("chrome", 3)), 1_500_000, "Discovery");
        var link = new List<LinkSecond> { new(1_000_000, 400, 5, 0, 0, 0, 0), new(2_000_000, 400, 0, 0, 0, 0, 0) };
        var (run, text) = r.Finish(2_000_000, link);
        Assert.Equal(1, run.BusySeconds);
        Assert.Equal("java", run.BusyTop);
        Assert.Contains("WARNING: the PC was busy", text);
        Assert.Contains("java 30%", text);
    }

    [Fact]
    public void LatePacketsInASecondThePcIsPinnedAreTheBusyPcs()
    {
        var r = new PerfRecording("Router", "Wi-Fi", 0, DateTime.Now, 0);
        r.AddLoad(new LoadSample(98, 1, 1, 5), 500_000);
        r.AddLoad(new LoadSample(50, 1, 1, 5), 1_500_000);
        var link = new List<LinkSecond>
        {
            new(1_000_000, 400, 0, 30, 40, 0, 0) { Air = 30 },
            new(2_000_000, 400, 0, 4, 20, 0, 0) { Air = 3, Phone = 1 },
        };
        var (run, text) = r.Finish(2_000_000, link);
        Assert.Equal(30, run.HeldPcBusy);
        Assert.Equal(3, run.HeldAir);
        Assert.Equal(1, run.HeldPhone);
        Assert.Contains("on the way 3, inside the PC 0, phone paused 1, PC busy (CPU 95%+, most likely waited in the PC) 30", text);
        Assert.Contains(System.Net.WebUtility.HtmlEncode("3 · 0 · 1 · PC busy 30"), PerfReport.Html([run]));
    }

    [Fact]
    public void PlayTagsSplitTheGameSessionFromTheRest()
    {
        var r = new PerfRecording("Router", "Wi-Fi", 0, DateTime.Now, 0) { Self = "GyroPhoneCompanion" };
        string[] front = ["Game", "Game", "chrome", "Game", "explorer"];
        for (int i = 0; i < front.Length; i++) r.AddLoad(new LoadSample(50 + i * 10, 1, 1, 5), i * 1_000_000 + 500_000, front[i]);
        LinkSecond S(int i, int moving, int late) => new LinkSecond((i + 1) * 1_000_000L, 400, 0, late, late > 0 ? 20 : 0, 0, 0) { Moving = moving };
        var link = new List<LinkSecond> { S(0, 400, 5), S(1, 0, 2), S(2, 400, 1), S(3, 300, 0), S(4, 400, 0) };
        var (run, text) = r.Finish(5_000_000, link);
        Assert.Equal("Game", run.PlayGame);
        Assert.True(run.PlayGameGuessed);
        Assert.Equal(2, run.Playing!.Seconds);
        Assert.Equal(5, run.Playing.Late);
        Assert.Equal(1, run.GameStill!.Seconds);
        Assert.Equal(2, run.GameStill.Late);
        Assert.Equal(2, run.Other!.Seconds);
        Assert.Equal(1, run.Other.Late);
        Assert.Equal(65, run.Playing.CpuPct, 3);
        Assert.Contains("play tags: game Game (a guess", text);
        Assert.Contains("playing (game in front, input moving) 2 s: lost 0, late 5", text);
        Assert.Contains("play |", text);
        Assert.Contains("move |", text);
        Assert.Contains("<td>late 5 ", PerfReport.Html([run]));
    }

    [Fact]
    public void PlayTagsUseTheFpsOverlaysGameAndFindNoneWithoutOne()
    {
        var r = new PerfRecording("Router", "Wi-Fi", 0, DateTime.Now, 0) { Game = "RealGame" };
        r.AddLoad(new LoadSample(50, 1, 1, 5), 500_000, "chrome");
        var link = new List<LinkSecond> { new(1_000_000, 400, 0, 0, 0, 0, 0) { Moving = 400 } };
        var (run, text) = r.Finish(1_000_000, link);
        Assert.Equal("RealGame", run.PlayGame);
        Assert.False(run.PlayGameGuessed);
        Assert.Null(run.Playing);
        Assert.Contains("(the FPS overlay's)", text);

        var idle = new PerfRecording("Router", "Wi-Fi", 0, DateTime.Now, 0) { Self = "GyroPhoneCompanion" };
        idle.AddLoad(new LoadSample(50, 1, 1, 5), 500_000, "GyroPhoneCompanion");
        var (run2, text2) = idle.Finish(1_000_000, link);
        Assert.Equal("", run2.PlayGame);
        Assert.Contains("play tags: no game found", text2);
    }
}
