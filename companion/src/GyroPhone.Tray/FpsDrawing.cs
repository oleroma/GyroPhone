using System.Drawing;
using GyroPhone.Host.Perf;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tray;

/// <summary>
/// The FPS overlay (docs/spec/pc-overlays.md): the game's frames per second big, then 1% low, jumps and the
/// worst frame of the last minute, the last 60 seconds of fps as a graph (each second's slowest frame a fainter
/// line), and the last 10 seconds of frame times as a strip with jumps as dots. Its edge lights in the jump colour
/// for a second after a jump. While Diagnostics records the game's frames, the recording dot and how long show top left ("● 4:12").
/// The link's graph is the Connection overlay's (<see cref="LinkDrawing"/>).
/// </summary>
internal static class FpsDrawing
{
    /// <summary>How often the overlay draws again without anything else changing, ms.</summary>
    public const int EveryMs = 250;

    public static void Draw(ICanvas g, RectangleF area, OverlayScene scene, OverlaySettings s)
    {
        var text = Color.FromArgb(s.Color("text"));
        var line = Color.FromArgb(s.Color("line"));
        var fpsLine = Color.FromArgb(s.Color("graph"));
        var jump = Color.FromArgb(s.Color("jump"));
        var panel = Color.FromArgb(s.Color("panel"));
        if (panel.A > 0) g.FillRectangle(panel, area);
        float pad = Math.Max(4f, Math.Min(area.Width, area.Height) * 0.05f);
        var inner = RectangleF.Inflate(area, -pad, -pad);
        var f = scene.Fps;
        string big, sub;
        bool watching = scene.FpsState == FrameWatchState.On;
        if (!watching)
        {
            big = "–";
            sub = scene.FpsState switch
            {
                FrameWatchState.NeedsPermission => "Needs the FPS helper: open Performance",
                FrameWatchState.Failed => "Can't watch frames: see Performance",
                _ => "Starting…",
            };
        }
        else if (f == null || f.Pid == 0)
        {
            big = "–";
            sub = "No game";
        }
        else
        {
            big = $"{f.Fps:0} fps";
            sub = $"1% low {f.Low1Fps:0} · {f.Jumps} jumps/min · worst {f.WorstMs:0} ms" + (f.Focused ? "" : " · in the background");
        }

        bool strip = inner.Height >= 70;
        var test = scene.Recording;
        string title = scene.FpsGame is { Length: > 0 } game && watching && f is { Pid: > 0 } ? game : "";
        // A row of its own on top for the DIAG time and the game's name, so they never run into the number.
        float headPx = Math.Clamp(inner.Height * 0.08f, 8f, 18f);
        float headH = test != null || title.Length > 0 ? headPx * 1.5f : 0f;
        var head = new RectangleF(inner.X, inner.Y, inner.Width, headH);
        if (title.Length > 0) g.DrawText(title, headPx, false, Color.FromArgb(text.A * 3 / 4, text), head, TextAlign.Far, TextAlign.Center);
        if (test != null) g.DrawText(TestText(test), headPx, true, jump, head, TextAlign.Near, TextAlign.Center);
        var body = new RectangleF(inner.X, inner.Y + headH, inner.Width, inner.Height - headH);

        float graphsH = strip ? body.Height * 0.58f : 0f;
        float textH = body.Height - graphsH;
        float bigPx = Math.Clamp(textH * 0.55f, 10f, 120f);
        float subPx = Math.Clamp(textH * 0.18f, 8f, 28f);
        g.DrawText(big, bigPx, true, text, new RectangleF(body.X, body.Y, body.Width, textH * 0.68f), TextAlign.Near, TextAlign.Far);
        g.DrawText(sub, subPx, false, text, new RectangleF(body.X, body.Y + textH * 0.68f, body.Width, textH * 0.32f), TextAlign.Near, TextAlign.Center);

        if (strip)
        {
            var graphs = new RectangleF(body.X, body.Y + textH + pad / 2, body.Width, graphsH - pad / 2);
            // The 60 s fps graph on top, the 10 s frame times under it.
            var history = new RectangleF(graphs.X, graphs.Y, graphs.Width, graphs.Height * 0.55f - pad / 4);
            var frames = new RectangleF(graphs.X, graphs.Y + graphs.Height * 0.55f + pad / 4, graphs.Width, graphs.Height * 0.45f - pad / 4);
            if (f is { PerSecond.Length: > 0 } && watching) FpsGraph(g, history, f.PerSecond, f.SlowestPerSecond, fpsLine, text);
            if (f is { Recent.Length: > 1 } && watching) Strip(g, frames, f.Recent, line, jump, text);
        }

        // A jump in the last second lights the edge.
        if (watching && f != null && JumpedLately(f.Recent))
            g.DrawRectangle(jump, Math.Max(2f, pad / 2), RectangleF.Inflate(area, -pad / 4, -pad / 4));
    }

    /// <summary>"● 1:12": the recording dot, Diagnostics records what the overlay shows, for how long.</summary>
    internal static string TestText(RecordingView r)
    {
        double elapsed = Math.Max(0, r.Elapsed);
        return $"● {(int)elapsed / 60}:{(int)elapsed % 60:00}";
    }

    private static bool JumpedLately(Frame[] frames)
    {
        if (frames.Length == 0) return false;
        long from = frames[^1].AtUs - 1_000_000;
        for (int i = frames.Length - 1; i >= 0 && frames[i].AtUs > from; i--)
            if (frames[i].Jump) return true;
        return false;
    }

    /// <summary>
    /// The last 60 seconds of fps on the shared grid (<see cref="SecondGrid"/>), newest at the right edge, as the System overlay's graphs: filled under the fps, each
    /// second's slowest frame (as fps) a fainter line below it. The scale fits the minute's best second (at least 60),
    /// with a faint guide at 60 fps and the top's value written in the corner.
    /// </summary>
    private static void FpsGraph(ICanvas g, RectangleF r, float[] fps, float[] slowest, Color color, Color text)
    {
        if (r.Height < 8 || fps.Length < 2) return;
        float top = 60f;
        foreach (float v in fps)
            if (!float.IsNaN(v) && v > top) top = v;
        // A round top: 60, 90, 120, 150… so the scale doesn't wobble with every second.
        top = MathF.Ceiling(top * 1.05f / 30f) * 30f;
        g.DrawRectangle(Color.FromArgb(40, text), 1f, r);
        float Y(float v) => r.Bottom - r.Height * Math.Clamp(v / top, 0f, 1f);
        if (top > 60f) g.DrawLine(Color.FromArgb(28, text), 1f, new PointF(r.X, Y(60f)), new PointF(r.Right, Y(60f)));
        Series(g, r, slowest, Y, Color.FromArgb(color.A * 110 / 255, color), false);
        Series(g, r, fps, Y, color, true);
        float label = Math.Clamp(r.Height * 0.28f, 7f, 12f);
        g.DrawText($"{top:0}", label, false, Color.FromArgb(text.A / 2, text), RectangleF.Inflate(r, -2, -1), TextAlign.Far, TextAlign.Near);
    }

    /// <summary>One line of <see cref="FpsGraph"/>, broken where a second is NaN; filled below when <paramref name="fill"/>.</summary>
    private static void Series(ICanvas g, RectangleF r, float[] values, Func<float, float> y, Color color, bool fill)
    {
        // Each second at the middle of its slot on the shared grid, as the Connection overlay's bars.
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
                g.DrawLines(color, fill ? 1.5f : 1f, [.. pts]);
            }
            pts.Clear();
        }
        for (int i = 0; i < values.Length; i++)
        {
            if (float.IsNaN(values[i]))
            {
                Flush();
                continue;
            }
            pts.Add(new PointF(r.X + (i + 0.5f) * w, y(values[i])));
        }
        Flush();
    }

    /// <summary>The frames as a line: the longest frame in each pixel column, so every hitch shows at any width.</summary>
    private static void Strip(ICanvas g, RectangleF r, Frame[] frames, Color line, Color jump, Color text)
    {
        int cols = Math.Max(2, (int)r.Width);
        long to = frames[^1].AtUs, from = to - FrameStats.GraphUs;
        var worst = new float[cols];
        var jumped = new bool[cols];
        float max = 33f;
        foreach (var fr in frames)
        {
            if (fr.AtUs < from) continue;
            int c = (int)Math.Clamp((fr.AtUs - from) * (cols - 1) / FrameStats.GraphUs, 0, cols - 1);
            if (fr.Ms > worst[c]) worst[c] = fr.Ms;
            if (fr.Jump) jumped[c] = true;
            if (fr.Ms > max) max = fr.Ms;
        }
        max = Math.Min(200f, max * 1.15f);
        float Y(float ms) => r.Bottom - 1 - (r.Height - 2) * Math.Clamp(ms / max, 0f, 1f);
        // Guide at 60 fps.
        if (16.7f < max) g.DrawLine(Color.FromArgb(60, text), 1f, new PointF(r.X, Y(16.7f)), new PointF(r.Right, Y(16.7f)));
        var pts = new List<PointF>(cols);
        for (int c = 0; c < cols; c++)
            if (worst[c] > 0) pts.Add(new PointF(r.X + c * r.Width / (cols - 1), Y(worst[c])));
        if (pts.Count > 1) g.DrawLines(line, 1.5f, [.. pts]);
        for (int c = 0; c < cols; c++)
            if (jumped[c])
            {
                float x = r.X + c * r.Width / (cols - 1), y = Y(worst[c]);
                g.FillEllipse(jump, new RectangleF(x - 3, y - 3, 6, 6));
            }
    }
}
