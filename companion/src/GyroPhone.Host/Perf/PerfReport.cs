using System.Globalization;
using System.Net;
using System.Text;

namespace GyroPhone.Host.Perf;

/// <summary>
/// The link tests as one plain web page, <c>results.html</c> in the records folder:
/// the table of every kept record, newest first, the best value of each column marked, then each record's
/// summary, bursts of trouble and second-by-second table. Rewritten whenever a record is saved; it opens in
/// any browser and can be shared as one file.
/// </summary>
public static class PerfReport
{
    public const string FileName = "results.html";

    /// <summary>Writes the page for <paramref name="runs"/> (newest first) into <paramref name="folder"/>; returns its path.</summary>
    public static string Write(string folder, IReadOnlyList<PerfRun> runs)
    {
        Directory.CreateDirectory(folder);
        string path = Path.Combine(folder, FileName);
        File.WriteAllText(path, Html(runs), Encoding.UTF8);
        return path;
    }

    private const string Head = """
            <!doctype html>
            <html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>GyroPhone link tests</title>
            <style>
            :root { color-scheme: light dark; --bg: #f6f7f9; --fg: #1d2330; --dim: #667085; --line: #d9dde5; --card: #fff; --best: #1a73c9; --warn: #b26b00; }
            @media (prefers-color-scheme: dark) { :root { --bg: #15181e; --fg: #e8ebf1; --dim: #8d96a8; --line: #2c323d; --card: #1c2028; --best: #83cfff; --warn: #e5a50a; } }
            body { margin: 0; padding: 24px 16px; background: var(--bg); color: var(--fg); font: 15px/1.45 system-ui, "Segoe UI", sans-serif; }
            main { max-width: 1200px; margin: 0 auto; }
            h1 { font-size: 22px; margin: 0 0 4px; }
            p.sub { color: var(--dim); margin: 0 0 20px; }
            .wrap { overflow-x: auto; background: var(--card); border: 1px solid var(--line); border-radius: 8px; }
            table { border-collapse: collapse; width: 100%; font-variant-numeric: tabular-nums; }
            th, td { text-align: left; padding: 8px 10px; border-bottom: 1px solid var(--line); white-space: nowrap; }
            th { color: var(--dim); font-weight: 600; font-size: 13px; }
            tr:last-child td { border-bottom: 0; }
            td.best { color: var(--best); font-weight: 700; }
            td.warn { color: var(--warn); }
            a { color: inherit; }
            h2 { font-size: 16px; margin: 28px 0 8px; }
            .run { background: var(--card); border: 1px solid var(--line); border-radius: 8px; padding: 12px 14px; margin-bottom: 12px; }
            .run .meta { color: var(--dim); font-size: 13px; }
            .run .meta.warn { color: var(--warn); }
            .run pre { margin: 8px 0 0; overflow-x: auto; font: 12px/1.4 ui-monospace, Consolas, monospace; }
            summary { cursor: pointer; color: var(--dim); font-size: 13px; margin-top: 8px; }
            </style></head><body><main>
            <h1>GyroPhone link tests</h1>
            <p class="sub">Each record of the Performance page, newest first. The best value in each column is in colour. Lost: phone packets lost. Late: held up more than 15 ms, with the worst delay. Pauses: the phone sent nothing for a while during input. Let go: held keys let go because the phone went silent. Bursts: stretches of link trouble. Floor: half the best round trip, the fastest the link went. Over the floor: how much slower than the fastest packets every packet of the run came, middle · slowest 1% (needs no clock guess, the number to compare). Latency: phone to PC one way, typical · slowest 1% (depends on a clock guess). Hand-offs: per 10,000 packets that took over 2 ms from arrival to Windows, and the slowest. Held up: late packets that waited on the way · inside the PC · on the phone (needs Diagnostics' stall watch), and "PC busy": ones that looked held up on the way in a second the whole PC's CPU was at 95% or more, so most likely waited in the PC. ⚠: the floor moved on the same setup. Frames only with the FPS overlay on. Busy: seconds other programs used 20% of the PC or more. Playing: the same numbers over only the seconds the game was in front and the input moved (late · over the floor slowest 1% · how long), the number to compare between game sessions; the game is a guess unless the FPS overlay named it.</p>
            """;

    public static string Html(IReadOnlyList<PerfRun> runs)
    {
        var sb = new StringBuilder(Head);
        if (runs.Count == 0)
        {
            sb.Append("<p>No tests yet.</p></main></body></html>\n");
            return sb.ToString();
        }
        AppendTable(sb, runs);
        sb.Append("</tbody></table></div>\n<h2>Each test</h2>\n");
        for (int i = 0; i < runs.Count; i++) AppendRun(sb, runs[i], i);
        sb.Append("</main></body></html>\n");
        return sb.ToString();
    }

    /// <summary>The best value of each column over the runs (the most fps, the fewest lost, ...), and whether there are several runs to mark it in.</summary>
    private sealed record Bests(double Fps, double Low, double Jumps, int Lost, int Late, int Gaps, int Bursts, double Over, double Hand, double Lat, bool Many)
    {
        public static Bests Of(IReadOnlyList<PerfRun> runs)
        {
            var withFrames = runs.Where(r => r.Frames && r.GameSeconds > 0).ToList();
            var over = runs.Where(r => r.OverP99Ms >= 0).ToList();
            var hand = runs.Where(r => r.HandOffMaxMs >= 0 && r.Packets > 0).ToList();
            var lat = runs.Where(r => r.LatP50Ms >= 0).ToList();
            return new Bests(
                withFrames.Count > 0 ? withFrames.Max(r => r.AvgFps) : 0, withFrames.Count > 0 ? withFrames.Max(r => r.Low1Fps) : 0,
                withFrames.Count > 0 ? withFrames.Min(r => r.JumpsPerMin) : 0,
                runs.Min(r => r.Lost), runs.Min(r => r.Late), runs.Min(r => r.Gaps), runs.Min(r => r.Bursts),
                over.Count > 0 ? over.Min(r => r.OverP99Ms) : 0, hand.Count > 0 ? hand.Min(PerfReport.SlowPer10k) : 0, lat.Count > 0 ? lat.Min(PerfReport.Lat) : 0,
                runs.Count > 1);
        }
    }

    /// <summary>The table of every run, a row each, the best value of each column marked.</summary>
    private static void AppendTable(StringBuilder sb, IReadOnlyList<PerfRun> runs)
    {
        var best = Bests.Of(runs);
        sb.Append("<div class=\"wrap\"><table><thead><tr><th>Name</th><th>When</th><th>Path</th><th>Playing</th><th>Lost</th><th>Late</th><th>Pauses</th><th>Let go</th><th>Bursts</th><th>Floor</th><th>Over the floor</th><th>Hand-offs</th><th>Held up</th><th>Latency</th><th>Jitter</th><th>Avg fps</th><th>1% low</th><th>Jumps/min</th><th>Worst frame</th><th>CPU</th><th>Driver</th></tr></thead><tbody>\n");
        for (int i = 0; i < runs.Count; i++)
        {
            string Td(string text, bool isBest = false, string? cls = null) =>
                $"<td{(isBest && best.Many ? " class=\"best\"" : cls != null ? $" class=\"{cls}\"" : "")}>{E(text)}</td>";
            var r = runs[i];
            sb.Append(Ci, $"<tr><td><a href=\"#run{i}\">{E(r.Name)}</a></td>")
              .Append(Td(r.Start.ToString("d MMM HH:mm", Ci)))
              .Append(Td(PathOf(r)))
              .Append(Td(PlayingCell(r)));
            AppendLinkCells(sb, r, best, Td);
            AppendFrameAndLoadCells(sb, r, best, Td);
            sb.Append("</tr>\n");
        }
    }

    private static readonly CultureInfo Ci = CultureInfo.InvariantCulture;

    private static string PlayingCell(PerfRun r) => r.Playing is { } pl
        ? string.Format(Ci, "late {0} · {1} · {2:0} s", pl.Late, pl.OverP99Ms >= 0 ? pl.OverP99Ms.ToString("0.00", Ci) + " ms" : "–", pl.Seconds)
        : "–";

    /// <summary>A row's link cells: lost, late, pauses, let go, bursts, floor, over the floor, hand-offs, held up, latency and jitter.</summary>
    private static void AppendLinkCells(StringBuilder sb, PerfRun r, Bests best, Func<string, bool, string?, string> td)
    {
        sb.Append(td(r.Lost.ToString(Ci), r.Lost <= best.Lost, null))
          .Append(td(r.Late > 0 ? string.Format(Ci, "{0} (≤{1:0} ms)", r.Late, r.MaxLateMs) : "0", r.Late <= best.Late, null))
          .Append(td(r.Gaps.ToString(Ci), r.Gaps <= best.Gaps, null))
          .Append(td(r.Releases.ToString(Ci), false, null))
          .Append(td(r.Bursts.ToString(Ci), r.Bursts <= best.Bursts, null))
          .Append(td(r.FloorMs >= 0 ? string.Format(Ci, "{0:0.00} ms{1}", r.FloorMs, r.FloorWarning.Length > 0 ? " ⚠" : "") : "–",
              false, r.FloorWarning.Length > 0 ? "warn" : null))
          .Append(td(r.OverP99Ms >= 0 ? string.Format(Ci, "{0:0.00} · {1:0.00} ms", r.OverP50Ms, r.OverP99Ms) : "–", r.OverP99Ms >= 0 && r.OverP99Ms <= best.Over, null))
          .Append(td(r.HandOffMaxMs >= 0 && r.Packets > 0 ? string.Format(Ci, "{0:0.0} · ≤{1:0.0} ms", SlowPer10k(r), r.HandOffMaxMs) : "–",
              r.HandOffMaxMs >= 0 && r.Packets > 0 && SlowPer10k(r) <= best.Hand, null))
          .Append(td(HeldUpCell(r), false, null))
          .Append(td(r.LatP50Ms >= 0 ? string.Format(Ci, "{0:0.0} · {1:0.0} ms", r.LatP50Ms, r.LatP99Ms) : "–", r.LatP50Ms >= 0 && Lat(r) <= best.Lat, null))
          .Append(td(r.LatP50Ms >= 0 ? string.Format(Ci, "{0:0.0} ms", r.JitterMs) : "–", false, null));
    }

    private static string HeldUpCell(PerfRun r) => r.Late > 0 && r.HeldAir + r.HeldPc + r.HeldPhone + r.HeldPcBusy > 0
        ? string.Format(Ci, "{0} · {1} · {2}", r.HeldAir, r.HeldPc, r.HeldPhone) + (r.HeldPcBusy > 0 ? string.Format(Ci, " · PC busy {0}", r.HeldPcBusy) : "")
        : "–";

    /// <summary>A row's game frames (only with the FPS overlay on) and the PC's load.</summary>
    private static void AppendFrameAndLoadCells(StringBuilder sb, PerfRun r, Bests best, Func<string, bool, string?, string> td)
    {
        bool fr = r.Frames && r.GameSeconds > 0;
        sb.Append(td(fr ? r.AvgFps.ToString("0", Ci) : "–", fr && r.AvgFps >= best.Fps, null))
          .Append(td(fr ? r.Low1Fps.ToString("0", Ci) : "–", fr && r.Low1Fps >= best.Low, null))
          .Append(td(fr ? r.JumpsPerMin.ToString("0.0", Ci) : "–", fr && r.JumpsPerMin <= best.Jumps, null))
          .Append(td(fr ? r.WorstMs.ToString("0", Ci) + " ms" : "–", false, null))
          .Append(td(r.BusySeconds > 0 ? string.Format(Ci, "{0:0}% ⚠ busy {1} s", r.CpuPct, r.BusySeconds) : string.Format(Ci, "{0:0}%", r.CpuPct),
              false, r.BusySeconds > 0 ? "warn" : null))
          .Append(td(string.Format(Ci, "{0:0.0}% · {1:0}%", r.DriverPct, r.BusiestCoreDriverPct), false, null));
    }

    /// <summary>One run's card: its name, when, path, warnings, setup, game and second-by-second text.</summary>
    private static void AppendRun(StringBuilder sb, PerfRun r, int i)
    {
        sb.Append(Ci, $"<div class=\"run\" id=\"run{i}\"><div><b>{E(r.Name)}</b></div>")
          .Append(Ci, $"<div class=\"meta\">{E(r.Start.ToString("yyyy-MM-dd HH:mm:ss", Ci))} · {r.Seconds:0} s · {E(PathOf(r))}</div>\n");
        if (r.FloorWarning.Length > 0) sb.Append("<div class=\"meta warn\">⚠ ").Append(E(r.FloorWarning)).Append("</div>\n");
        if (r.Setup.Length > 0) sb.Append("<div class=\"meta\">Setup: ").Append(E(r.Setup)).Append("</div>\n");
        if (r.PlayGame.Length > 0)
            sb.Append("<div class=\"meta\">Game: ").Append(E(r.PlayGame)).Append(r.PlayGameGuessed ? " (a guess)" : "")
              .Append(Ci, $" · playing {r.Playing?.Seconds ?? 0} s · in front, still {r.GameStill?.Seconds ?? 0} s · else {r.Other?.Seconds ?? 0} s</div>\n");
        string? text = TextOf(r);
        if (text != null)
            sb.Append("<details><summary>Second by second</summary><pre>").Append(E(text.TrimEnd())).Append("</pre></details>\n");
        sb.Append("</div>\n");
    }

    private static double SlowPer10k(PerfRun r) => r.Packets > 0 ? r.SlowHandOffs * 10_000.0 / r.Packets : 0;

    private static double Lat(PerfRun r) => r.LatP99Ms >= 0 ? r.LatP99Ms : r.LatP50Ms;

    private static string PathOf(PerfRun r) => r.Path.Length > 0 ? r.Path : r.Link + " (typed)";

    /// <summary>The record's second-by-second text: kept in the record, or in the text file older versions wrote.</summary>
    private static string? TextOf(PerfRun r)
    {
        if (r.Text != null) return r.Text;
        try
        {
            if (r.File is { } f && f.EndsWith(".txt", StringComparison.OrdinalIgnoreCase) && File.Exists(f)) return File.ReadAllText(f);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
        }
        return null;
    }

    private static string E(string s) => WebUtility.HtmlEncode(s);
}
