using System.Drawing;
using GyroPhone.Host.Perf;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tray;

/// <summary>
/// The Connection overlay (docs/spec/pc-overlays.md): the phone link's latency now on top ("1.8 ms · p99 4 · late 0"),
/// and its last 60 seconds as a bar each on the 60 s graphs' shared grid (<see cref="SecondGrid"/>), newest on the right, as high as that second's latest packet's delay (0 to
/// 100 ms). A second with lost packets, a phone pause or let-go keys is a full bar in the jump colour; a clean one a
/// stub. While Diagnostics is on (it always records the link), the recording dot and how long show top right ("● 4:12"). It draws twice a second.
/// </summary>
internal static class LinkDrawing
{
    /// <summary>How often the overlay draws again without anything else changing, ms.</summary>
    public const int EveryMs = 500;

    public static void Draw(ICanvas g, RectangleF area, OverlayScene scene, OverlaySettings s)
    {
        var text = Color.FromArgb(s.Color("text"));
        var line = Color.FromArgb(s.Color("line"));
        var jump = Color.FromArgb(s.Color("jump"));
        var panel = Color.FromArgb(s.Color("panel"));
        if (panel.A > 0) g.FillRectangle(panel, area);
        float pad = Math.Max(4f, Math.Min(area.Width, area.Height) * 0.05f);
        var inner = RectangleF.Inflate(area, -pad, -pad);
        var dim = Color.FromArgb(text.A * 2 / 3, text);
        var seconds = scene.Link ?? [];
        var test = scene.Recording;

        float headH = Math.Clamp(inner.Height * 0.2f, 10f, 26f);
        float px = headH * 0.75f;
        var head = new RectangleF(inner.X, inner.Y, inner.Width, headH);
        if (test != null) g.DrawText(FpsDrawing.TestText(test), px * 0.8f, true, jump, head, TextAlign.Far, TextAlign.Center);
        if (seconds.Count == 0)
        {
            g.DrawText("Link: waiting for the phone", px, false, dim, head, TextAlign.Near, TextAlign.Center);
            return;
        }
        var last = seconds[^1];
        string now = last.LatP50Ms >= 0
            ? string.Create(System.Globalization.CultureInfo.InvariantCulture, $"Link {last.LatP50Ms:0.0} ms · p99 {last.LatP99Ms:0} · late {last.Late}")
            : $"Link · late {last.Late}";
        g.DrawText(now, px, true, text, head, TextAlign.Near, TextAlign.Center);

        var r = new RectangleF(inner.X, inner.Y + headH + pad / 2, inner.Width, inner.Height - headH - pad / 2);
        if (r.Height < 8) return;
        g.DrawRectangle(Color.FromArgb(40, text), 1f, r);
        // Half way (50 ms), faint.
        g.DrawLine(Color.FromArgb(28, text), 1f, new PointF(r.X, r.Y + r.Height / 2), new PointF(r.Right, r.Y + r.Height / 2));
        float w = r.Width / SecondGrid.Span;
        foreach (var sec in seconds)
        {
            int slot = SecondGrid.Slot(SecondGrid.EndedBefore(sec.AtUs), scene.GridSecond);
            if (slot < 0) continue;
            float x = r.X + slot * w;
            bool bad = sec.Lost > 0 || sec.Gaps > 0 || sec.Releases > 0;
            float k = bad ? 1f : Math.Clamp(sec.MaxLateMs / 100f, 0f, 1f);
            if (!bad && sec.Late == 0) k = 0.04f; // a clean second: a stub
            float h = (r.Height - 2) * k;
            g.FillRectangle(bad ? jump : sec.Late > 0 ? line : Color.FromArgb(90, line), new RectangleF(x + w * 0.15f, r.Bottom - 1 - h, w * 0.7f, h));
        }
        float label = Math.Clamp(r.Height * 0.2f, 7f, 11f);
        g.DrawText("100 ms", label, false, Color.FromArgb(text.A / 2, text), RectangleF.Inflate(r, -2, -1), TextAlign.Far, TextAlign.Near);
    }
}
