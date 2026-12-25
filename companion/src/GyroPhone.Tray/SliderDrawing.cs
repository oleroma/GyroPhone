using System.Drawing;
using GyroPhone.Protocol;

namespace GyroPhone.Tray;

/// <summary>
/// A Position slider's fill and handle in the looks other than Classic, as the phone's SliderPainter draws them, in
/// pad pixels round its button's middle. Drawn only when its value changes, like the rest of the screen.
/// </summary>
internal static class SliderDrawing
{
    private const int DefaultSegments = 12, MaxSegments = 30, DialTicks = 60, Waves = 3, WavePoints = 60;

    /// <summary>The dark a track is cut into.</summary>
    private static readonly Color Deep = Color.FromArgb(unchecked((int)0xE0080B0F));

    /// <summary>
    /// The slider at <paramref name="v"/> (0..1) along <paramref name="axis"/> (0 X, 1 Y, 2 distance, 3 angle) of a
    /// <paramref name="w"/> × <paramref name="h"/> button, from colour <paramref name="from"/> (empty) to <paramref name="to"/> (full).
    /// </summary>
    public static void Draw(in LookDrawing.Place at, SliderFill fill, SliderHandle handle, int axis, float w, float h, float v, Color from, Color to, int steps)
    {
        switch (axis)
        {
            case 0 or 1:
                var track = new Track(at, axis == 1, w, h, v, from, to, steps);
                track.Fill(fill);
                track.Handle(fill, handle);
                break;
            case 2: Rings(at, fill, handle, Math.Min(w, h) / 2, v, from, to, steps); break;
            default: Dial(at, fill, handle, Math.Min(w, h) / 2, v, from, to, steps); break;
        }
    }

    private static int Segments(int steps) => steps is >= 2 and <= MaxSegments ? steps : DefaultSegments;

    private static Color A(Color c, float k) => LookDrawing.Alpha(c, k);

    /// <summary>Light round a line: wide faint strokes under a narrow bright one.</summary>
    private static void NeonLine(in LookDrawing.Place at, PointF a, PointF b, Color c)
    {
        foreach (float w in (ReadOnlySpan<float>)[16f, 10f, 6f]) at.G.DrawLine(A(c, 0.16f), w * at.Dp * at.Scale, a, b, round: true);
        at.G.DrawLine(LookDrawing.Shade(c, 0.55f), 2.5f * at.Dp * at.Scale, a, b, round: true);
    }

    private static PointF[] Arc(in LookDrawing.Place at, float r, float fromTurn, float byTurn)
    {
        int n = Math.Max(2, (int)MathF.Ceiling(MathF.Abs(byTurn) * 64) + 1);
        var p = new PointF[n];
        for (int i = 0; i < n; i++)
        {
            float a = (fromTurn + byTurn * i / (n - 1)) * 2 * MathF.PI - MathF.PI / 2;
            p[i] = at.Q(r * MathF.Cos(a), r * MathF.Sin(a));
        }
        return p;
    }

    private static PointF[] Circle(in LookDrawing.Place at, float r) => Arc(at, r, 0f, 63 / 64f);

    /// <summary>A ring with a dot, over what is behind it.</summary>
    private static void Knob(in LookDrawing.Place at, float x, float y, float r, Color c)
    {
        var k = at.Moved(x, y);
        var ring = Circle(k, r);
        at.G.FillPolygon(Deep, ring);
        at.G.DrawPolygon(c, 1.5f * at.Dp * at.Scale, ring);
        at.G.DrawPolygon(A(c, 0.35f), at.Dp * at.Scale, Circle(k, r * 0.62f));
        at.G.FillPolygon(LookDrawing.Shade(c, 0.4f), Circle(k, r * 0.2f));
    }

    /// <summary>A straight slider's places and colours: X (left to right) or, <paramref name="up"/>, Y (bottom to top).</summary>
    private readonly struct Track(LookDrawing.Place at, bool up, float w, float h, float v, Color from, Color to, int steps)
    {
        private readonly LookDrawing.Place _at = at;
        private ICanvas G => _at.G;
        // The phone may send anything: no dp of 0 to divide by.
        private float Dp => Math.Max(_at.Dp, 0.01f);
        private float Px => _at.Dp * _at.Scale;
        private float Long => up ? h : w;
        private float Across => up ? w : h;

        /// <summary>The point <paramref name="a"/> along it and <paramref name="t"/> across it, both 0..1.</summary>
        private PointF P(float a, float t) => up ? _at.Q((t - 0.5f) * w, (0.5f - a) * h) : _at.Q((a - 0.5f) * w, (t - 0.5f) * h);
        private PointF[] Part(float a, float b, float t0 = 0f, float t1 = 1f) => [P(a, t0), P(b, t0), P(b, t1), P(a, t1)];
        private Color On(float a) => LookDrawing.Mix(from, to, a);
        private void Whole(PointF[] part, float alpha) => G.FillGradient(part, P(0f, 0.5f), P(1f, 0.5f), A(from, alpha), A(to, alpha));
        /// <summary>The part up to the value, from one colour to another.</summary>
        private void Filled(Color a, Color b)
        {
            if (v > 0f) G.FillGradient(Part(0f, v), P(0f, 0.5f), P(Math.Max(v, 0.01f), 0.5f), a, b);
        }

        public void Fill(SliderFill fill)
        {
            switch (fill)
            {
                case SliderFill.Solid: G.FillPolygon(A(from, 0.6f), Part(0f, v)); break;
                case SliderFill.Gradient: if (v > 0f) Whole(Part(0f, v), 0.85f); break;
                case SliderFill.Track: Channel(); break;
                case SliderFill.Gauge: Gauge(); break;
                case SliderFill.Wave: Wave(); break;
                case SliderFill.Segments: Blocks(); break;
                case SliderFill.Neon:
                    Filled(LookDrawing.With(from, 0f), LookDrawing.With(On(v), 0.42f));
                    NeonLine(_at, P(v, 0f), P(v, 1f), On(v));
                    break;
            }
        }

        public void Handle(SliderFill fill, SliderHandle handle)
        {
            // The neon look is its own line, and a segment's edge already shows the value.
            if (handle == SliderHandle.Line && fill is not (SliderFill.Neon or SliderFill.Segments))
                G.DrawLine(LookDrawing.Shade(On(v), 0.4f), 2 * Px, P(v, 0f), P(v, 1f));
            if (handle != SliderHandle.Knob) return;
            float r = Math.Min(Across * 0.3f, 17 * Dp), k = Math.Min(0.5f, r * 1.15f / Long), a = Math.Clamp(v, k, 1 - k) - 0.5f;
            Knob(_at, up ? 0f : a * w, up ? -a * h : 0f, r, On(v));
        }

        private void Channel()
        {
            float half = Math.Min(0.2f, 7 * Dp / Across), end = Math.Min(0.06f, 6 * Dp / Long);
            var channel = Part(end, 1 - end, 0.5f - half, 0.5f + half);
            G.FillPolygon(Deep, channel);
            G.DrawPolygon(A(from, 0.4f), Px, channel);
            if (v > 0f) Whole(Part(end, end + (1 - 2 * end) * v, 0.5f - half * 0.55f, 0.5f + half * 0.55f), 1f);
        }

        private void Gauge()
        {
            int n = steps is >= 2 and <= MaxSegments ? steps * 2 : Math.Clamp((int)(Long / (5 * Dp)), 10, 80) / 10 * 10;
            Filled(A(from, 0.05f), LookDrawing.With(On(v), 0.3f));
            for (int i = 1; i < n; i++)
            {
                float a = i / (float)n, reach = i * 2 == n ? 0.34f : i % 5 == 0 ? 0.24f : 0.13f;
                var c = A(On(a), a <= v ? 1f : 0.28f);
                // From both sides, so the middle stays free for the label.
                G.DrawLine(c, Px, P(a, 0f), P(a, reach));
                G.DrawLine(c, Px, P(a, 1f), P(a, 1 - reach));
            }
        }

        /// <summary>Its phase goes by the value, so it lies still while the slider does.</summary>
        private void Wave()
        {
            for (int layer = 0; layer < Waves && v > 0f; layer++)
            {
                var line = new PointF[WavePoints + 1];
                for (int i = 0; i <= WavePoints; i++)
                {
                    float a = v * i / WavePoints, swing = 0.36f * MathF.Sin(MathF.PI * i / WavePoints) * (1 - layer * 0.28f);
                    line[i] = P(a, 0.5f + swing * MathF.Sin(a * Long / (9 * Dp) + v * 18f * (1 + layer * 0.5f) + layer * 1.3f));
                }
                G.DrawLines(A(On(v / 2), 1f - layer * 0.35f), (layer == 0 ? 1.75f : 1f) * Px, line);
            }
            G.DrawLine(A(from, 0.25f), Px, P(v, 0.5f), P(1f, 0.5f));
        }

        private void Blocks()
        {
            int n = Segments(steps);
            float gap = Math.Min(0.3f, 3 * Dp / (Long / n));
            for (int i = 0; i < n; i++)
                G.FillPolygon(A(On(i / (n - 1f)), v * n > i + 0.02f ? 0.9f : 0.13f), Part((i + gap / 2) / n, (i + 1 - gap / 2) / n, 0.08f, 0.92f));
        }
    }

    /// <summary>Position distance: out from the middle to <paramref name="full"/> px.</summary>
    private static void Rings(in LookDrawing.Place at, SliderFill fill, SliderHandle handle, float full, float v, Color from, Color to, int steps)
    {
        var g = at.G;
        float dp = at.Dp, s = at.Scale, r = full * v;
        var end = LookDrawing.Mix(from, to, v);
        var disk = r > 0.5f ? Circle(at, r) : null;
        switch (fill)
        {
            case SliderFill.Solid: if (disk != null) g.FillPolygon(A(from, 0.6f), disk); break;
            case SliderFill.Gradient: if (disk != null) Glowing(at, disk, r, A(from, 0.85f), A(end, 0.85f)); break;
            case SliderFill.Track:
                g.FillPolygon(Deep, Circle(at, full));
                if (disk != null) g.FillPolygon(A(end, 0.35f), disk);
                break;
            case SliderFill.Gauge or SliderFill.Wave:
            {
                if (disk != null) Glowing(at, disk, r, LookDrawing.With(end, 0.02f), LookDrawing.With(end, 0.3f));
                int n = Math.Clamp((int)(full / (6 * dp)), 4, 24);
                for (int i = 1; i < n; i++)
                {
                    float a = i / (float)n;
                    // A wave's rings lean toward the value.
                    float at1 = full * (fill == SliderFill.Wave ? a * a * (1 - v) + a * v : a);
                    g.DrawPolygon(LookDrawing.With(LookDrawing.Mix(from, to, a), a <= v ? 0.75f : 0.16f), dp * s, Circle(at, at1));
                }
                break;
            }
            case SliderFill.Segments:
            {
                int n = Segments(steps);
                float w = full / n;
                for (int i = 0; i < n; i++)
                    g.DrawPolygon(A(LookDrawing.Mix(from, to, i / (n - 1f)), v * n > i + 0.02f ? 0.9f : 0.13f), w * 0.66f * s, Circle(at, w * (i + 0.5f)));
                break;
            }
            case SliderFill.Neon when disk != null:
                Glowing(at, disk, r, LookDrawing.With(end, 0f), LookDrawing.With(end, 0.4f));
                foreach (float w in (ReadOnlySpan<float>)[14f, 8f]) g.DrawPolygon(LookDrawing.With(end, 0.18f), w * dp * s, disk);
                g.DrawPolygon(LookDrawing.Shade(end, 0.55f), 2.5f * dp * s, disk);
                break;
        }
        if (handle == SliderHandle.Line && disk != null && fill is not (SliderFill.Neon or SliderFill.Segments)) g.DrawPolygon(LookDrawing.Shade(end, 0.4f), 2 * dp * s, disk);
        else if (handle == SliderHandle.Knob) Knob(at, 0f, -Math.Min(r, full * 0.86f), Math.Min(full * 0.16f, 12 * dp), end);
    }

    /// <summary>A disk of <paramref name="r"/> px from one colour in its middle to another at its rim.</summary>
    private static void Glowing(in LookDrawing.Place at, PointF[] disk, float r, Color middle, Color rim)
    {
        var o = at.Q(0f, 0f);
        float reach = r * at.Scale * 1.05f;
        at.G.PushClip(disk);
        at.G.FillBall(new RectangleF(o.X - reach, o.Y - reach, 2 * reach, 2 * reach), o, middle, rim);
        at.G.Pop();
    }

    /// <summary>Position angle: clockwise from the top, as a gauge round the rim.</summary>
    private static void Dial(in LookDrawing.Place place, SliderFill fill, SliderHandle handle, float full, float v, Color from, Color to, int steps)
    {
        var at = place;
        var g = at.G;
        float dp = at.Dp, s = at.Scale, band = full * 0.26f;
        Color On(float a) => LookDrawing.Mix(from, to, a);
        var end = On(v);
        PointF Out(float turn, float r) => at.Q(r * MathF.Cos(turn * 2 * MathF.PI - MathF.PI / 2), r * MathF.Sin(turn * 2 * MathF.PI - MathF.PI / 2));
        // Round it in steps, each in the colour at its place (there is no sweeping gradient).
        void Sweep(Func<float, Color> color)
        {
            int n = (int)MathF.Ceiling(v * 36);
            for (int i = 0; i < n; i++)
            {
                float a = i / 36f, by = Math.Min(1 / 36f, v - a);
                if (by > 0f) g.FillPolygon(color(a), [at.Q(0, 0), .. Arc(at, full, a, by)]);
            }
        }
        switch (fill)
        {
            case SliderFill.Solid: if (v > 0f) g.FillPolygon(A(from, 0.6f), [at.Q(0, 0), .. Arc(at, full, 0f, v)]); break;
            case SliderFill.Gradient: Sweep(a => A(On(a), 0.85f)); break;
            case SliderFill.Track:
            {
                float r = full - 9 * dp;
                g.DrawPolygon(Deep, 12 * dp * s, Circle(at, r));
                g.DrawPolygon(A(from, 0.4f), dp * s, Circle(at, r - 6 * dp));
                g.DrawPolygon(A(from, 0.4f), dp * s, Circle(at, r + 6 * dp));
                int n = (int)MathF.Ceiling(v * 36);
                for (int i = 0; i < n; i++) g.DrawLines(On(i / 36f), 6 * dp * s, Arc(at, r, i / 36f, Math.Max(0.001f, Math.Min(1 / 36f, v - i / 36f))), flat: true);
                break;
            }
            case SliderFill.Gauge or SliderFill.Wave:
            {
                Sweep(a => LookDrawing.With(On(a), 0.03f + 0.27f * a));
                int n = steps is >= 2 and <= MaxSegments ? steps : DialTicks;
                for (int i = 0; i < n; i++)
                {
                    float a = i / (float)n, swing = fill == SliderFill.Wave ? 0.5f + 0.5f * MathF.Sin(a * 40f + v * 18f) : i % 5 == 0 ? 1f : 0.4f;
                    g.DrawLine(A(On(a), a <= v ? 1f : 0.28f), 1.25f * dp * s, Out(a, full - 3 * dp - band * swing), Out(a, full - 3 * dp));
                }
                break;
            }
            case SliderFill.Segments:
            {
                int n = Segments(steps) * (steps == 0 ? 2 : 1);
                for (int i = 0; i < n; i++)
                    g.DrawLines(A(On(i / (n - 1f)), v * n > i + 0.02f ? 0.95f : 0.14f), band * s, Arc(at, full - band * 0.7f, (i + 0.15f) / n, 0.7f / n), flat: true);
                break;
            }
            case SliderFill.Neon when v > 0f:
            {
                var arc = Arc(at, full - 8 * dp, 0f, v);
                foreach (float w in (ReadOnlySpan<float>)[14f, 8f]) g.DrawLines(A(end, 0.18f), w * dp * s, arc);
                g.DrawLines(LookDrawing.Shade(end, 0.55f), 2.5f * dp * s, arc);
                break;
            }
        }
        if (handle == SliderHandle.Line)
        {
            if (fill == SliderFill.Neon) NeonLine(at, Out(v, full * 0.35f), Out(v, full - 8 * dp), end);
            else g.DrawLine(LookDrawing.Shade(end, 0.4f), 2 * dp * s, Out(v, full * 0.3f), Out(v, full));
        }
        else if (handle == SliderHandle.Knob)
        {
            float a = v * 2 * MathF.PI - MathF.PI / 2, r = full - band * 0.75f;
            Knob(at, r * MathF.Cos(a), r * MathF.Sin(a), band * 0.55f, end);
        }
    }
}
