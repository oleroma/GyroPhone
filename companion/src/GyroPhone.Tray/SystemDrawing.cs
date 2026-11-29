using System.Drawing;
using GyroPhone.Host.Perf;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tray;

/// <summary>
/// The System overlay (docs/spec/pc-overlays.md): a row each for the processor, memory and every graphics card (those
/// the overlay's rows pick), each with its numbers and the last 60 seconds as a graph on the 60 s graphs' shared grid
/// (<see cref="SecondGrid"/>, so it lines up with the FPS and Connection overlays' seconds), newest on the right. Load is a
/// filled graph in the load colour, memory a line in the memory colour (memory's own row fills it). It draws only when
/// a new second comes (or its settings change), so it costs nothing between.
/// </summary>
internal static class SystemDrawing
{
    public static void Draw(ICanvas g, RectangleF area, OverlayScene scene, OverlaySettings s)
    {
        var text = Color.FromArgb(s.Color("text"));
        var load = Color.FromArgb(s.Color("load"));
        var memory = Color.FromArgb(s.Color("memory"));
        var panel = Color.FromArgb(s.Color("panel"));
        if (panel.A > 0) g.FillRectangle(panel, area);
        float pad = Math.Max(4f, Math.Min(area.Width, area.Height) * 0.04f);
        var inner = RectangleF.Inflate(area, -pad, -pad);
        var dim = Color.FromArgb(text.A * 2 / 3, text);
        // While Diagnostics records the PC's load: the recording dot and how long, in a row of its own on top.
        if (scene.Recording is { } rec)
        {
            float px = Math.Clamp(inner.Height * 0.06f, 8f, 14f);
            var head = new RectangleF(inner.X, inner.Y, inner.Width, px * 1.5f);
            g.DrawText(FpsDrawing.TestText(rec), px, true, Color.FromArgb(unchecked((int)0xFFFF5A5A)), head, TextAlign.Near, TextAlign.Center);
            inner = new RectangleF(inner.X, inner.Y + head.Height, inner.Width, inner.Height - head.Height);
        }
        var samples = scene.SystemLoad?.Samples ?? [];
        if (samples.Length == 0)
        {
            g.DrawText("Reading the PC's load…", Math.Clamp(inner.Height * 0.08f, 9f, 16f), false, dim, inner, TextAlign.Near, TextAlign.Near);
            return;
        }
        var rows = Rows(samples, s.SystemRows, scene.GridSecond, Math.Clamp(s.SystemTopApps, 0, TopApps.Kept));
        if (rows.Count == 0)
        {
            g.DrawText("No rows: pick some in Look", Math.Clamp(inner.Height * 0.08f, 9f, 16f), false, dim, inner, TextAlign.Near, TextAlign.Near);
            return;
        }
        float gap = pad * 0.75f;
        float rowH = (inner.Height - gap * (rows.Count - 1)) / rows.Count;
        for (int i = 0; i < rows.Count; i++)
        {
            var r = new RectangleF(inner.X, inner.Y + i * (rowH + gap), inner.Width, rowH);
            DrawRow(g, r, rows[i], text, dim, load, memory);
        }
    }

    /// <summary>One row: its name and numbers now, and its history (0-100 each, oldest first; NaN where it wasn't there).</summary>
    private sealed record Row(string Name, string Value, string Right, float[]? Load, float[]? Memory, bool Off)
    {
        /// <summary>Top apps: the hungriest programs on it, each a name and what it uses ("12%", "1.2 GB", "85% · 3.1 GB").</summary>
        public (string Name, string Use)[] Apps { get; init; } = [];

        /// <summary>How many Top apps lines the row's lower half holds (0: Top apps off, the graph takes it all).</summary>
        public int TopLines { get; init; }
    }

    private static List<Row> Rows(SystemSample[] samples, List<string> picked, long newest, int apps)
    {
        var top = apps > 0 ? samples[^1].Top : null;
        (string, string)[] AppsOf(AppStat[]? list, Func<AppStat, string> use) =>
            list == null ? [] : [.. list.Take(apps).Select(a => (a.Name, use(a)))];
        float[] History(SystemSample[] all, Func<SystemSample, double> pick) => SystemDrawing.History(all, pick, newest);
        var rows = new List<Row>();
        var now = samples[^1];
        if (picked.Contains("cpu"))
            rows.Add(new("CPU", $"{now.CpuPct:0}%", "", History(samples, x => x.CpuPct), null, false)
                { TopLines = apps, Apps = AppsOf(top?.Cpu, a => $"{a.Value:0}%") });
        if (picked.Contains("ram"))
            rows.Add(new("RAM", now.RamTotal > 0 ? $"{100 * now.RamUsed / now.RamTotal:0}%" : "", SystemText.Memory(now.RamUsed, now.RamTotal),
                null, History(samples, x => x.RamTotal > 0 ? 100 * x.RamUsed / x.RamTotal : double.NaN), false)
                { TopLines = apps, Apps = AppsOf(top?.Ram, a => SystemText.Bytes(a.Value)) });
        foreach (bool integrated in (bool[])[true, false])
        {
            if (!picked.Contains(integrated ? "igpu" : "dgpu")) continue;
            bool any = false;
            foreach (var card in now.Gpus)
            {
                if (card.Integrated != integrated) continue;
                any = true;
                long luid = card.Luid;
                rows.Add(new(SystemText.ShortName(card.Name), $"{card.LoadPct:0}%", SystemText.Memory(card.MemUsed, card.MemTotal),
                    History(samples, x => Of(x, luid) is { } c ? c.LoadPct : double.NaN),
                    History(samples, x => Of(x, luid) is { MemTotal: > 0 } c ? 100 * c.MemUsed / c.MemTotal : double.NaN), false)
                    { TopLines = apps, Apps = AppsOf(top?.Gpus.GetValueOrDefault(luid), a => a.Memory > 0 ? $"{a.Value:0}% · {SystemText.Bytes(a.Memory)}" : $"{a.Value:0}%") });
            }
            // A laptop's dedicated card in Eco mode isn't there at all: say so rather than leave the row out.
            if (!any) rows.Add(new(integrated ? "Integrated GPU" : "Dedicated GPU", "off", "", null, null, true));
        }
        return rows;
    }

    private static GpuStat? Of(SystemSample s, long luid)
    {
        foreach (var c in s.Gpus)
            if (c.Luid == luid) return c;
        return null;
    }

    /// <summary>A 0-100 value per second of the shared grid ending at <paramref name="newest"/> (<see cref="SecondGrid"/>), NaN where there is no reading.</summary>
    private static float[] History(SystemSample[] samples, Func<SystemSample, double> pick, long newest)
    {
        var h = new float[SecondGrid.Span];
        Array.Fill(h, float.NaN);
        foreach (var sample in samples)
        {
            int i = SecondGrid.Slot(SecondGrid.EndedBefore(sample.AtUs), newest);
            if (i < 0) continue;
            double v = pick(sample);
            h[i] = double.IsNaN(v) ? float.NaN : (float)Math.Clamp(v, 0, 100);
        }
        return h;
    }

    private static void DrawRow(ICanvas g, RectangleF r, Row row, Color text, Color dim, Color load, Color memory)
    {
        float headH = Math.Clamp(r.Height * (row.Off ? 1f : 0.34f), 9f, 24f);
        float px = headH * 0.78f;
        var head = new RectangleF(r.X, r.Y, r.Width, headH);
        string left = row.Value.Length > 0 ? $"{row.Name}  {row.Value}" : row.Name;
        g.DrawText(left, px, true, row.Off ? dim : text, head, TextAlign.Near, TextAlign.Center);
        if (row.Right.Length > 0) g.DrawText(row.Right, px * 0.85f, false, memory, head, TextAlign.Far, TextAlign.Center);
        if (row.Off) return;
        // Top apps on: the row's body is split in two, the graph on top and its hungriest programs below, a line each.
        float body = r.Height - headH - 2;
        float appsH = row.TopLines > 0 ? body / 2 : 0f;
        if (appsH > 0)
        {
            float lineH = Math.Min(Math.Clamp(r.Height * 0.11f, 8f, 15f), appsH / row.TopLines);
            for (int i = 0; i < Math.Min(row.TopLines, row.Apps.Length); i++)
            {
                var line = new RectangleF(r.X, r.Bottom - appsH + i * lineH, r.Width, lineH);
                g.DrawText(row.Apps[i].Name, lineH * 0.78f, false, dim, line, TextAlign.Near, TextAlign.Center);
                g.DrawText(row.Apps[i].Use, lineH * 0.78f, false, dim, line, TextAlign.Far, TextAlign.Center);
            }
        }
        var graph = new RectangleF(r.X, r.Y + headH + 2, r.Width, r.Height - headH - 2 - appsH);
        if (graph.Height < 6) return;
        g.DrawRectangle(Color.FromArgb(40, text), 1f, graph);
        // Half way, faint.
        g.DrawLine(Color.FromArgb(28, text), 1f, new PointF(graph.X, graph.Y + graph.Height / 2), new PointF(graph.Right, graph.Y + graph.Height / 2));
        if (row.Load != null) Graph(g, graph, row.Load, load, true);
        if (row.Memory != null) Graph(g, graph, row.Memory, memory, row.Load == null);
    }

    /// <summary>A 0-100 history over the shared grid's 60 seconds, each at the middle of its slot, newest at the right; filled below when <paramref name="fill"/>.</summary>
    private static void Graph(ICanvas g, RectangleF r, float[] values, Color color, bool fill)
    {
        float w = r.Width / SecondGrid.Span;
        var pts = new List<PointF>(values.Length);
        void Flush()
        {
            if (pts.Count >= 2)
            {
                if (fill)
                {
                    var area = new PointF[pts.Count + 2];
                    pts.CopyTo(area);
                    area[^2] = new PointF(pts[^1].X, r.Bottom);
                    area[^1] = new PointF(pts[0].X, r.Bottom);
                    g.FillPolygon(Color.FromArgb(color.A * 70 / 255, color), area);
                }
                g.DrawLines(color, 1.5f, [.. pts]);
            }
            pts.Clear();
        }
        for (int i = 0; i < values.Length; i++)
        {
            float v = values[i];
            if (float.IsNaN(v))
            {
                Flush();
                continue;
            }
            float x = r.X + (i + 0.5f) * w;
            pts.Add(new PointF(x, r.Bottom - r.Height * v / 100f));
        }
        Flush();
    }
}
