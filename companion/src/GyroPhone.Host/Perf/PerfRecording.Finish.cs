using System.Globalization;
using System.Text;

namespace GyroPhone.Host.Perf;

public sealed partial class PerfRecording
{
    /// <summary>The record's row and its per-second text (the file the Results table links to).</summary>
    public (PerfRun Run, string Text) Finish(long endUs, IReadOnlyList<LinkSecond> link, IReadOnlyList<PhoneSecond>? phone = null)
    {
        lock (_lock)
        {
            var f = new Finisher(this, endUs, link, phone ?? []);
            return (f.Run, f.Text());
        }
    }

    /// <summary>
    /// One finish of the record (under its lock): the link's and phone's seconds keyed by the record's seconds, the
    /// trouble bursts, the row with its play tags, and the text written from them.
    /// </summary>
    private sealed class Finisher
    {
        private static readonly CultureInfo C = CultureInfo.InvariantCulture;

        private readonly PerfRecording r;
        private readonly IReadOnlyList<PhoneSecond> phone;
        private readonly SortedDictionary<long, PhoneSecond> phoneBySecond;
        private readonly SortedDictionary<long, LinkSecond> linkBySecond;
        private readonly List<LinkBurst> bursts;
        private readonly bool hasPhone, frames;
        private readonly string path;
        /// <summary>The seconds other programs kept the PC busy, and the program busy most often.</summary>
        private readonly List<Second> busySeconds;
        private readonly string busyTop;
        /// <summary>Each second's play tag, the game they found (null none) and whether it was a guess.</summary>
        private readonly Dictionary<long, string> tags = [];
        private readonly string? game;
        private readonly bool guessed;
        private readonly List<SystemSample> systems;

        public readonly PerfRun Run;

        public Finisher(PerfRecording r, long endUs, IReadOnlyList<LinkSecond> link, IReadOnlyList<PhoneSecond> phone)
        {
            (this.r, this.phone) = (r, phone);
            phoneBySecond = BySecond(phone, p => p.AtUs);
            hasPhone = phoneBySecond.Count > 0;
            frames = r._ms.Count > 0;
            // A link second ends about a second after its start: keyed by the nearest whole second, minus that one.
            linkBySecond = BySecond(link, l => l.AtUs);
            bursts = r.Bursts(linkBySecond);
            if (hasPhone) AddPhoneToBursts();
            path = string.Join(" → ", r._paths);
            busySeconds = r._seconds.Values.Where(x => x.Busy != null).ToList();
            busyTop = busySeconds.GroupBy(x => x.BusyTop!).OrderByDescending(g => g.Count()).Select(g => g.Key).FirstOrDefault() ?? "";
            var run = WithBusyHeld(Row(endUs, link));
            guessed = r.Game.Length == 0;
            game = guessed ? PlayTags.Guess(linkBySecond.Keys.Select(k => (FrontAt(k), MovingAt(k))), r.Self) : r.Game;
            foreach (var k in linkBySecond.Keys.Concat(r._seconds.Keys).Distinct()) tags[k] = PlayTags.Of(FrontAt(k), MovingAt(k), game);
            Run = run with
            {
                PlayGame = game ?? "",
                PlayGameGuessed = game != null && guessed,
                Playing = SliceOf(t => t == PlayTags.Play),
                GameStill = SliceOf(t => t == PlayTags.Game),
                Other = SliceOf(t => t is PlayTags.Move or PlayTags.None),
            };
            systems = r._seconds.Values.Where(x => x.System != null).Select(x => x.System!).ToList();
        }

        /// <summary>Seconds that end about a second after they start (link and phone seconds), keyed by the record's nearest whole second minus that one.</summary>
        private SortedDictionary<long, T> BySecond<T>(IEnumerable<T> seconds, Func<T, long> atUs)
        {
            var by = new SortedDictionary<long, T>();
            foreach (var s in seconds) by[Math.Max(0, (long)Math.Round((atUs(s) - r.StartUs) / 1e6) - 1)] = s;
            return by;
        }

        /// <summary>What the phone saw in each burst (and the second before it, when its trouble began).</summary>
        private void AddPhoneToBursts()
        {
            for (int i = 0; i < bursts.Count; i++)
            {
                var b = bursts[i];
                var ps = phoneBySecond.Where(x => x.Key >= b.FromS - 1 && x.Key <= b.ToS).Select(x => x.Value).ToList();
                if (ps.Count > 0)
                    bursts[i] = b with { PhoneGapMs = ps.Max(p => p.GapMaxMs), PhoneWakeMs = ps.Max(p => p.WakeLateMs), PhoneSendMs = ps.Max(p => p.SendMaxMs) };
            }
        }

        /// <summary>The record's row: its frames, link, load and phone numbers.</summary>
        private PerfRun Row(long endUs, IReadOnlyList<LinkSecond> link)
        {
            double fps = r._sumMs > 0 ? r._ms.Count * 1000 / r._sumMs : 0;
            var loads = r._seconds.Values.Where(s => s.Load != null).Select(s => s.Load!.Value).ToList();
            double Avg(Func<LoadSample, double> f) => loads.Count > 0 ? loads.Average(f) : 0;
            // The middle latency weighted by packets, so a still second (50 packets) counts less than a moving one (1000).
            var p50 = link.Where(l => l.LatP50Ms >= 0).SelectMany(l => Enumerable.Repeat((double)l.LatP50Ms, Math.Clamp(l.Rx / 50, 1, 40))).ToList();
            var p99 = link.Where(l => l.LatP99Ms >= 0).Select(l => (double)l.LatP99Ms).ToList();
            double jitter = link.Count > 0 ? link.Average(l => l.JitterMs) : 0;
            var run = new PerfRun(r.Name, r.Link, r.Start, (endUs - r.StartUs) / 1e6, r.Game, r._sumMs / 1000, fps, FrameStats.Low1Fps([.. r._ms]),
                r._jumps, r._worst, link.Sum(l => l.Lost), link.Sum(l => l.Late), link.Count > 0 ? link.Max(l => l.MaxLateMs) : 0,
                link.Sum(l => l.Gaps), link.Sum(l => l.Releases), Avg(l => l.CpuPct), Avg(l => l.DriverPct), Avg(l => l.BusiestCoreDriverPct),
                null, path, Median(p50), Median(p99), jitter, bursts.Count, frames, busySeconds.Count, busyTop, null,
                hasPhone ? phone.Max(p => p.SendMaxMs) : -1, hasPhone ? phone.Max(p => p.WakeLateMs) : -1,
                hasPhone ? phone.Max(p => p.GapMaxMs) : -1, phone.Sum(p => p.Failed));
            return WithLinkNumbers(run, link, phone);
        }

        /// <summary>"On the way" in a second the PC's CPU was pinned: most likely the PC, not the network.</summary>
        private PerfRun WithBusyHeld(PerfRun run)
        {
            int busyHeld = linkBySecond.Where(x => x.Value.Air > 0 && PcPinned(x.Key)).Sum(x => x.Value.Air);
            return busyHeld > 0 ? run with { HeldAir = run.HeldAir - busyHeld, HeldPcBusy = busyHeld } : run;
        }

        private bool PcPinned(long k) => r._seconds.TryGetValue(k, out var fs) && fs.Load is { } ld && ld.CpuPct >= PerfRun.PcBusyCpuPct;

        private bool MovingAt(long k) => linkBySecond.TryGetValue(k, out var ls) && PlayTags.Moving(ls);

        private string? FrontAt(long k) => r._seconds.TryGetValue(k, out var fs) ? fs.Front : null;

        /// <summary>The link over the seconds whose play tag <paramref name="pick"/> takes, or null when there are none.</summary>
        private PlaySlice? SliceOf(Func<string, bool> pick)
        {
            var keys = linkBySecond.Keys.Where(k => pick(tags[k])).ToList();
            if (keys.Count == 0) return null;
            var loadsIn = keys.Where(k => r._seconds.TryGetValue(k, out var fs) && fs.Load != null).Select(k => r._seconds[k].Load!.Value).ToList();
            int busy = keys.Where(PcPinned).Sum(k => linkBySecond[k].Air);
            var slice = Slice(keys.Select(k => linkBySecond[k]).ToList(), loadsIn);
            return busy > 0 ? slice with { HeldAir = slice.HeldAir - busy, HeldPcBusy = busy } : slice;
        }

        public string Text()
        {
            var sb = new StringBuilder();
            WriteSummary(sb);
            WriteTrouble(sb);
            WriteLegend(sb);
            WriteSeconds(sb);
            return sb.ToString();
        }

        /// <summary>The summary: path, link, play tags, the link's split, latency, hand-offs, frames, phone and PC.</summary>
        private void WriteSummary(StringBuilder sb)
        {
            var run = Run;
            sb.AppendLine(C, $"GyroPhone link test '{r.Name}', {r.Start:yyyy-MM-dd HH:mm:ss}, {run.Seconds:0} s");
            sb.AppendLine(C, $"path: {(path.Length > 0 ? path : r.Link)}");
            sb.AppendLine(C, $"link: lost {run.Lost}, late {run.Late} (worst {run.MaxLateMs:0} ms), phone pauses {run.Gaps}, let go {run.Releases}, trouble bursts {bursts.Count}");
            WritePlayTags(sb);
            WriteLinkDetail(sb);
            if (frames)
                sb.AppendLine(C, $"game {r.Game}, in front {run.GameSeconds:0} s: avg {run.AvgFps:0.0} fps, 1% low {run.Low1Fps:0.0} fps, " +
                    $"jumps {run.Jumps} ({run.JumpsPerMin:0.0}/min), worst frame {run.WorstMs:0.0} ms");
            else sb.AppendLine("game frames: not watched (the FPS overlay was off)");
            if (hasPhone)
                sb.AppendLine(C, $"phone: longest send {run.PhoneSendMaxMs:0.0} ms ({phone.Sum(p => p.SlowSends)} took 2 ms or more), failed sends {run.PhoneFailed}, " +
                    $"send thread woke up to {run.PhoneWakeLateMs:0.0} ms late, longest gap between its STATEs {run.PhoneGapMaxMs:0} ms");
            else sb.AppendLine("phone: no numbers (a phone app without PHONE_STATS, or no session)");
            sb.AppendLine(C, $"PC: CPU {run.CpuPct:0}%, driver time {run.DriverPct:0.0}%, busiest core driver time {run.BusiestCoreDriverPct:0.0}%");
            WriteSystem(sb);
            if (busySeconds.Count > 0)
                sb.AppendLine(C, $"WARNING: the PC was busy with other programs (together {PcBusy.Pct:0}% of the PC or more) for {busySeconds.Count} s, mostly {busyTop}. A build, scan or update can cause hitches: see the busy column.");
            sb.AppendLine();
        }

        private void WritePlayTags(StringBuilder sb)
        {
            if (game == null)
            {
                sb.AppendLine("play tags: no game found (no program other than the desktop and GyroPhone was in front while the input moved)");
                return;
            }
            sb.Append("play tags: game ").Append(game)
              .AppendLine(guessed ? " (a guess: in front most while the input moved; the FPS overlay names it for sure)" : " (the FPS overlay's)");
            if (Run.Playing != null) sb.AppendLine(SliceLine("playing (game in front, input moving)", Run.Playing));
            if (Run.GameStill != null) sb.AppendLine(SliceLine("game in front, input still", Run.GameStill));
            if (Run.Other != null) sb.AppendLine(SliceLine("everything else", Run.Other));
        }

        /// <summary>The link's split over the floor, its latency, hand-offs, where late packets waited and the stall watch.</summary>
        private void WriteLinkDetail(StringBuilder sb)
        {
            var run = Run;
            if (run.FloorMs >= 0 || run.OverP50Ms >= 0)
                sb.AppendLine(C, $"link split: floor (half the best round trip) {Ms2(run.FloorMs)} ms, round trip typical {Ms2(run.RttTypMs)} ms; " +
                    $"over the floor, every packet: {Ms2(run.OverP50Ms)} / {Ms2(run.OverP99Ms)} / {Ms2(run.OverP999Ms)} ms (middle / slowest 1% / 0.1%), " +
                    $"slowest 1% moving {Ms2(run.MovingOverP99Ms)} ms, still {Ms2(run.StillOverP99Ms)} ms; 3-15 ms over: {run.Late3} of {run.Packets} packets");
            if (run.LatP50Ms >= 0)
                sb.Append(C, $"latency (one way, needs the clock guess): typical {run.LatP50Ms:0.0} ms, slowest 1% {run.LatP99Ms:0.0} ms, jitter {run.JitterMs:0.0} ms")
                  .AppendLine(run.NegLat > 0 ? $", {run.NegLat} below zero (the clock guess was off)" : "");
            if (run.HandOffMaxMs >= 0)
                sb.AppendLine(C, $"hand-off to Windows: slowest {run.HandOffMaxMs:0.0} ms, over 2 ms {run.SlowHandOffs} ({Per10k(run.SlowHandOffs, run.Packets)} per 10k packets), longest engine lock wait {run.LockWaitMaxMs:0.0} ms");
            if (run.Late > 0)
            {
                sb.Append(C, $"late packets held up: on the way {run.HeldAir}, inside the PC {run.HeldPc}, phone paused {run.HeldPhone}");
                if (run.HeldPcBusy > 0) sb.Append(C, $", PC busy (CPU {PerfRun.PcBusyCpuPct:0}%+, most likely waited in the PC) {run.HeldPcBusy}");
                sb.AppendLine();
            }
            if (run.StallMaxMs >= 0)
                sb.AppendLine(C, $"PC stall watch: latest wake {run.StallMaxMs:0.0} ms, {run.Stalls} wakes 2 ms or more late");
        }

        /// <summary>The PC's memory on average and each graphics card's load and memory.</summary>
        private void WriteSystem(StringBuilder sb)
        {
            if (systems.Count == 0)
            {
                sb.AppendLine("PC memory and graphics cards: not recorded (Diagnostics' PC load was off)");
                return;
            }
            sb.Append(C, $"PC memory: {systems.Where(x => x.RamTotal > 0).Select(x => 100 * x.RamUsed / x.RamTotal).DefaultIfEmpty(0).Average():0}% on average");
            foreach (var (luid, name) in r._cards)
            {
                var g = systems.SelectMany(x => x.Gpus).Where(x => x.Luid == luid).ToList();
                sb.Append(C, $"; {name}: load {g.Average(x => x.LoadPct):0}% (most {g.Max(x => x.LoadPct):0}%), memory {SystemText.Memory(g.Max(x => x.MemUsed), g[0].MemTotal)} at most");
            }
            sb.AppendLine();
        }

        /// <summary>The trouble bursts' table.</summary>
        private void WriteTrouble(StringBuilder sb)
        {
            if (bursts.Count == 0)
            {
                sb.AppendLine("Link trouble: none.").AppendLine();
                return;
            }
            sb.AppendLine("Link trouble (at = clock time, :ss = second of the minute, to spot a repeating pattern):");
            sb.AppendLine("  at        :ss  from_s  secs  lost  late maxlate_ms pauses let_go game_jumps ph_gap_ms ph_wake_ms ph_send_ms  pc_busy");
            foreach (var b in bursts)
                sb.AppendLine(C, $"  {b.At:HH:mm:ss}  :{b.At:ss} {b.FromS,7} {b.Seconds,5} {b.Lost,5} {b.Late,5} {b.MaxLateMs,10:0} {b.Gaps,6} {b.Releases,6} {(frames ? b.Jumps.ToString(C) : "-"),10} " +
                    $"{Ms(b.PhoneGapMs, "0"),9} {Ms(b.PhoneWakeMs, "0.0"),10} {Ms(b.PhoneSendMs, "0.0"),10}  {(b.Busy.Length > 0 ? b.Busy : "-")}");
            sb.AppendLine();
        }

        /// <summary>What the per-second table's columns mean.</summary>
        private void WriteLegend(StringBuilder sb)
        {
            sb.AppendLine("Per second. fps: while the game was in front, with the FPS overlay on (a second it was in front only partly has few frames).");
            if (hasPhone)
                sb.AppendLine("phone: STATEs and packets it sent, failed and slow (2 ms+) sends, longest send, how late its send thread woke, longest gap between STATEs, packets the whole phone sent.");
            sb.AppendLine("tag: play = the game in front and the input moving, game = in front and still, move = moving with another program in front.");
            sb.AppendLine("over: over the floor, middle / slowest 1%, ms. l3: packets 3-15 ms over. hand: slowest hand-off, ms; slow: over 2 ms. stall: the PC stall watch's latest wake, ms.");
            if (systems.Count > 0)
                sb.AppendLine("ram: memory in use, %. Then each graphics card: load % / memory in use, % of its own.");
            sb.AppendLine("Every column of a row is the same whole second of the PC's clock (the overlays' 60 s graphs show the same seconds).");
        }

        /// <summary>The per-second table: its head, then a row for each second with any numbers.</summary>
        private void WriteSeconds(StringBuilder sb)
        {
            var cardHead = new StringBuilder();
            if (systems.Count > 0)
            {
                cardHead.Append(" | ram");
                foreach (var (_, name) in r._cards) cardHead.Append(' ').Append(Head(name));
            }
            sb.AppendLine("  s  :ss  tag |   rx lost late maxlate_ms gaps rel  lat_ms p99_ms jitter  floor over50 over99  l3  hand slow stall |" +
                (hasPhone ? " states  pkts fail slow send_ms wake_ms gap_ms  ph_tx |" : "") + "  frames   fps  worst_ms jumps |  cpu  dpc  int core_drv" + cardHead + " | busy");
            long last = Math.Max(r._seconds.Count > 0 ? r._seconds.Keys.Max() : 0, linkBySecond.Count > 0 ? linkBySecond.Keys.Max() : 0);
            for (long k = 0; k <= last; k++)
            {
                r._seconds.TryGetValue(k, out var s);
                bool hasLink = linkBySecond.TryGetValue(k, out var l);
                if (s == null && !hasLink) continue;
                sb.Append(C, $"{k,3}  :{r.Start.AddSeconds(k):ss} {(tags.TryGetValue(k, out var tag) ? tag : PlayTags.None),4} | ");
                WriteLinkCells(sb, hasLink ? l : null);
                sb.Append(" | ");
                if (hasPhone)
                {
                    WritePhoneCells(sb, k);
                    sb.Append(" | ");
                }
                WriteFrameAndLoadCells(sb, s);
                if (systems.Count > 0) WriteSystemCells(sb, s?.System);
                if (s?.Busy != null) sb.Append(" | ").Append(s.Busy);
                sb.AppendLine();
            }
        }

        private static void WriteLinkCells(StringBuilder sb, LinkSecond? second)
        {
            if (second is not { } l)
            {
                sb.Append("   -    -    -          -    -   -       -      -      -      -      -      -   -     -    -     -");
                return;
            }
            sb.Append(C, $"{l.Rx,4} {l.Lost,4} {l.Late,4} {l.MaxLateMs,10:0} {l.Gaps,4} {l.Releases,3} ");
            sb.Append(l.LatP50Ms >= 0 ? l.LatP50Ms.ToString("0.0", C).PadLeft(7) : "      -").Append(' ');
            sb.Append(l.LatP99Ms >= 0 ? l.LatP99Ms.ToString("0.0", C).PadLeft(6) : "     -").Append(' ');
            sb.Append(l.JitterMs.ToString("0.0", C).PadLeft(6)).Append(' ');
            sb.Append(Col(l.FloorMs, "0.00", 6)).Append(' ').Append(Col(l.OverP50Ms, "0.0", 6)).Append(' ').Append(Col(l.OverP99Ms, "0.0", 6));
            sb.Append(C, $" {l.Late3,3} ").Append(Col(l.HandOffMaxMs, "0.0", 5)).Append(C, $" {l.SlowHandOffs,4} ").Append(Col(l.StallMaxMs, "0.0", 5));
        }

        private void WritePhoneCells(StringBuilder sb, long k)
        {
            if (phoneBySecond.TryGetValue(k, out var ph))
                sb.Append(C, $"{ph.States,6} {ph.Packets,5} {ph.Failed,4} {ph.SlowSends,4} {ph.SendMaxMs,7:0.0} {ph.WakeLateMs,7:0.0} {ph.GapMaxMs,6:0} {ph.PhoneTx,6}");
            else sb.Append("     -     -    -    -       -       -      -      -");
        }

        private static void WriteFrameAndLoadCells(StringBuilder sb, Second? s)
        {
            if (s != null && s.Frames > 0)
                sb.Append(C, $"{s.Frames,7} {s.Frames * 1000 / s.SumMs,5:0} {s.WorstMs,9:0.0} {s.Jumps,5}");
            else sb.Append("      -     -         -     -");
            sb.Append(" | ");
            if (s?.Load is { } ld) sb.Append(C, $"{ld.CpuPct,4:0} {ld.DpcPct,4:0.0} {ld.InterruptPct,4:0.0} {ld.BusiestCoreDriverPct,8:0.0}");
            else sb.Append("   -    -    -        -");
        }

        /// <summary>The second's memory in use and each graphics card's load / memory, % (− where it has no reading).</summary>
        private void WriteSystemCells(StringBuilder sb, SystemSample? sys)
        {
            sb.Append(" | ");
            sb.Append(sys is { RamTotal: > 0 } ? (100 * sys.RamUsed / sys.RamTotal).ToString("0", C).PadLeft(3) : "  -");
            foreach (var (luid, name) in r._cards)
            {
                var g = sys?.Gpus.FirstOrDefault(x => x.Luid == luid);
                string cell = g is { } gs && sys!.Gpus.Any(x => x.Luid == luid)
                    ? $"{gs.LoadPct:0}/{(gs.MemTotal > 0 ? (100 * gs.MemUsed / gs.MemTotal).ToString("0", C) : "-")}"
                    : "-";
                sb.Append(' ').Append(cell.PadLeft(Head(name).Length));
            }
        }
    }
}
