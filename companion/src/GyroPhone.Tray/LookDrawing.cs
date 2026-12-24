using System.Drawing;
using GyroPhone.Protocol;

namespace GyroPhone.Tray;

/// <summary>
/// Draws a control's body on the phone overlay's screen as its look says, as the phone's ControlPainter does, with the
/// same proportions (sizes in the pad's dp). A press lights it at once and a lift fades it
/// (<see cref="LookLights"/>); the effects that run while pressed show as they end up (a locked-on bracket, a filled-up
/// body), so a held control costs no pictures of its own.
/// </summary>
internal static class LookDrawing
{
    /// <summary>An outline in the control's own colour is a little quieter than its corners, and a frame's line between them quieter still.</summary>
    private const float RestAlpha = 0.75f, Faint = 0.45f;
    /// <summary>The even wash under a pattern, of the pattern's own strength.</summary>
    private const float UnderPattern = 0.25f;
    /// <summary>Controls up to this wide (dp) light up fully when pressed.</summary>
    private const float WashDp = 72f;
    private const float GlowDp = 14f, EdgeDp = 16f, LockDp = 5f, RingDp = 7f;
    private const int Halo = 7, Charges = 20, RingPieces = 3;
    /// <summary>A sink of 1 makes a pressed control this much smaller.</summary>
    private const float MaxSink = 0.2f;
    /// <summary>A stick's cap is at least this solid, and its size of the stick's.</summary>
    private const float CapAlpha = 0.3f, CapSize = 1 / 2.4f;
    /// <summary>Half the angle of the rim a pushed stick lights up, degrees.</summary>
    private const float LitSide = 32f;
    private static readonly Color RestLine = Color.FromArgb(0x66, 255, 255, 255);
    private static readonly Color Pressed = Color.FromArgb(unchecked((int)0xFF7CC4FF));

    /// <summary>How far (dp) a look may draw outside its control.</summary>
    public const float OutsideDp = GlowDp + 4f;

    /// <summary>A look's colours, worked out as the phone does.</summary>
    internal readonly struct Colors
    {
        public readonly Color Main, Second, Line, Press;
        /// <summary>It has a colour or a body of its own: a stick gets a cap, a latched control its press colour.</summary>
        public readonly bool Styled;

        public Colors(OverlayLook k, int accent)
        {
            Color? tint = k.Main is { } m ? Color.FromArgb(m) : k.OwnTint ? null : Color.FromArgb(accent);
            Main = tint ?? Color.White;
            Second = k.Second is { } s ? Color.FromArgb(s) : Shade(Main, -0.45f);
            Line = k.OutlineColor is { } l ? Color.FromArgb(l) : tint is { } t ? Alpha(t, RestAlpha) : RestLine;
            Press = k.PressColor is { } p ? Color.FromArgb(p)
                : k.OwnTint && k.OutlineColor != null ? Color.FromArgb(accent)
                : tint != null ? Shade(Main, 0.3f) : Pressed;
            Styled = tint != null || k.Depth != LookDepth.Flat || k.Fill != LookFill.None;
        }
    }

    /// <summary><paramref name="c"/> at <paramref name="k"/> times its opacity.</summary>
    internal static Color Alpha(Color c, float k) => Color.FromArgb((int)Math.Clamp(c.A * k + 0.5f, 0f, 255f), c);

    /// <summary><paramref name="c"/> with opacity <paramref name="a"/> (0..1).</summary>
    internal static Color With(Color c, float a) => Color.FromArgb((int)Math.Clamp(255 * a + 0.5f, 0f, 255f), c);

    internal static Color Mix(Color a, Color b, float t)
    {
        t = Math.Clamp(t, 0f, 1f);
        int M(int x, int y) => (int)MathF.Round(x + (y - x) * t);
        return Color.FromArgb(M(a.A, b.A), M(a.R, b.R), M(a.G, b.G), M(a.B, b.B));
    }

    /// <summary><paramref name="c"/> mixed with white (<paramref name="by"/> above 0) or black.</summary>
    internal static Color Shade(Color c, float by) => Mix(c, by >= 0 ? Color.FromArgb(c.A, 255, 255, 255) : Color.FromArgb(c.A, 0, 0, 0), MathF.Abs(by));

    /// <summary>
    /// One control's drawing place: pad pixels from its middle to the picture (<paramref name="project"/> takes pad
    /// fractions), line widths by <see cref="Scale"/>, everything at <paramref name="opacity"/>.
    /// </summary>
    internal readonly struct Place(ICanvas g, float midX, float midY, float pxW, float pxH, Func<float, float, PointF> project, float scale, float opacity, float dp)
    {
        public readonly ICanvas G = g;
        public readonly float Scale = scale, Opacity = opacity, Dp = dp;

        public PointF Q(float x, float y) => project((midX + x) / pxW, (midY + y) / pxH);
        public PointF Q(PointF p) => Q(p.X, p.Y);

        /// <summary><paramref name="pts"/> projected, first <paramref name="kx"/> × <paramref name="ky"/> as large round the middle.</summary>
        public PointF[] To(IReadOnlyList<PointF> pts, float kx = 1f, float ky = 1f)
        {
            var o = new PointF[pts.Count];
            for (int i = 0; i < o.Length; i++) o[i] = Q(pts[i].X * kx, pts[i].Y * ky);
            return o;
        }

        /// <summary>This place moved by (x, y) pad pixels.</summary>
        public Place Moved(float x, float y) => new(G, midX + x, midY + y, pxW, pxH, project, Scale, Opacity, Dp);

        public Color C(Color c) => Alpha(c, Opacity);
    }

    /// <summary>
    /// The body of <paramref name="geo"/>: at rest, <paramref name="held"/> (pressed or latched) in <paramref name="lit"/>,
    /// or fading after it (<paramref name="light"/> 1..0).
    /// </summary>
    public static void Body(in Place at, LookGeometry geo, OverlayLook k, in Colors c, Color lit, float light, bool held)
    {
        var (g, dp, s) = (at.G, at.Dp, at.Scale);
        float width = k.OutlineWidth * dp, k1 = 1f - k.Sink * MaxSink * light;
        var place = at;
        PointF[] To(IReadOnlyList<PointF> pts) => place.To(pts, k1, k1);
        void Lines(PointF[][] pieces, Color color, float w)
        {
            foreach (var p in pieces) g.DrawLines(place.C(color), w * s, To(p), flat: true);
        }
        var edge = To(geo.Edge);
        var rim = ReferenceEquals(geo.Rim, geo.Edge) ? edge : To(geo.Rim);

        if (k.Depth == LookDepth.Raised) Shadow(at, geo, k.DepthAmount, k.DepthAmount * (1f - 0.6f * light), k1);
        float glow = k.Glow * (1 - light) + Math.Max(k.Glow, k.PressGlow) * light;
        if (glow > 0.01f) Glow(at, edge, Mix(c.Line, lit, light), glow, Math.Min(geo.Short * 0.28f, GlowDp * dp), 0.17f);

        Fill(at, geo, edge, k, c, k1);
        if (k.Fill == LookFill.Edge)
        {
            g.PushClip(edge);
            Glow(at, edge, light > 0f ? Mix(c.Main, lit, light) : c.Main, k.FillAlpha * (1 + light), Math.Min(geo.Short * 0.34f, EdgeDp * dp), 0.22f);
            g.Pop();
        }
        Depth(at, geo, edge, k, k1);

        if (light > 0f)
        {
            // A large control lights up less, so a stick held for minutes doesn't glare.
            float area = Math.Min(1f, WashDp * dp / geo.Short);
            float wash = area * (k.Press == PressEffect.FillUp ? 0.10f : 0.25f) + (k.Fill is LookFill.None or LookFill.Edge ? 0f : 0.12f * area);
            g.FillPolygon(at.C(Alpha(lit, light * wash)), edge);
            if (k.Press == PressEffect.FillUp && geo.Band(geo.H / 2 - geo.H * light, geo.H / 2) is { Length: > 0 } band)
                g.FillGradient(To(band), at.Q(0, geo.H / 2 - geo.H * light), at.Q(0, geo.H / 2), at.C(With(lit, 0.75f)), at.C(With(lit, 0.25f)));
        }

        Outline(at, geo, rim, k, c, light > 0f ? Mix(c.Line, lit, light) : null, held, Lines);
        if (geo.Inner is { } inner) g.DrawPolygon(at.C(Alpha(light > 0f ? Mix(c.Line, lit, light) : c.Line, 0.6f)), Math.Max(dp, width * 0.5f) * s, To(inner));

        if (light <= 0f) return;
        // The effects as they end up: they stay while it is held and fade after.
        PointF[] Out(PointF[] p, float away) => place.To(p, k1 * (1 + 2 * away / geo.W), k1 * (1 + 2 * away / geo.H));
        switch (k.Press)
        {
            case PressEffect.LockOn:
                foreach (var p in geo.Lock) g.DrawLines(at.C(Alpha(lit, light)), 2 * dp * s, Out(p, LockDp * dp), flat: true);
                break;
            case PressEffect.Charge:
                for (int i = 0; i < Charges; i++)
                    g.DrawLines(at.C(Alpha(lit, light)), (width + 0.8f * dp) * s, To(geo.Piece(geo.Length * (i + 0.12f) / Charges, geo.Length * (i + 0.88f) / Charges)), flat: true);
                break;
            case PressEffect.Sweep:
                g.DrawPolygon(at.C(With(lit, light)), (width + 1.5f * dp) * s, rim);
                break;
        }
        if (held && k.Hold == HoldEffect.Ring)
            for (int i = 0; i < RingPieces; i++)
                g.DrawLines(at.C(Alpha(lit, 0.8f)), 1.5f * dp * s, Out(geo.Piece(geo.Length * i / RingPieces, geo.Length * (i + 0.55f) / RingPieces), RingDp * dp));
    }

    /// <summary>The outline: <paramref name="solid"/> while lit, else the look's own line.</summary>
    private static void Outline(in Place at, LookGeometry geo, PointF[] rim, OverlayLook k, in Colors c, Color? solid, bool held, Action<PointF[][], Color, float> lines)
    {
        var (g, dp, s) = (at.G, at.Dp, at.Scale);
        float width = k.OutlineWidth * dp;
        var line = solid ?? c.Line;
        void Faintly(in Place p) => g.DrawPolygon(p.C(Alpha(line, Faint)), Math.Max(dp, width * 0.6f) * s, rim);
        switch (k.Outline)
        {
            case LookOutline.None:
                if (held) g.DrawPolygon(at.C(line), 2 * dp * s, rim);
                break;
            case LookOutline.Frame:
                Faintly(at);
                lines(geo.Pieces!, solid ?? c.Main, width * 1.5f);
                break;
            case LookOutline.Brackets or LookOutline.Segmented:
                lines(geo.Pieces!, solid ?? c.Main, width);
                break;
            case LookOutline.Ticks:
                Faintly(at);
                g.FillQuads(at.C(solid ?? c.Main), [.. at.To(geo.Ticks)]);
                break;
            case LookOutline.Dashed:
                lines(geo.Pieces!, line, width);
                break;
            case LookOutline.Dotted:
                foreach (var d in geo.DotsAt)
                {
                    var q = at.Q(d);
                    float r = width / 2 * s;
                    g.FillEllipse(at.C(line), new RectangleF(q.X - r, q.Y - r, 2 * r, 2 * r));
                }
                break;
            case LookOutline.Gradient when solid == null:
                // In even pieces, each in the gradient's colour at its place.
                const int n = 32;
                float a = k.FillAngle * MathF.PI / 180, dx = MathF.Cos(a), dy = MathF.Sin(a);
                float reach = (MathF.Abs(dx) * geo.W + MathF.Abs(dy) * geo.H) / 2;
                for (int i = 0; i < n; i++)
                {
                    var p = geo.Piece(geo.Length * i / n, geo.Length * (i + 1.02f) / n);
                    var mid = p[p.Length / 2];
                    g.DrawLines(at.C(Mix(c.Line, c.Second, ((mid.X * dx + mid.Y * dy) / reach + 1) / 2)), width * s, at.To(p), flat: true);
                }
                break;
            default:
                g.DrawPolygon(at.C(line), width * s, rim);
                break;
        }
    }

    private static void Fill(in Place at, LookGeometry geo, PointF[] edge, OverlayLook k, in Colors c, float sunk)
    {
        var g = at.G;
        float a = k.FillAlpha;
        switch (k.Fill)
        {
            case LookFill.Solid: g.FillPolygon(at.C(With(c.Main, a)), edge); break;
            case LookFill.Linear:
            {
                float r = k.FillAngle * MathF.PI / 180, dx = MathF.Cos(r), dy = MathF.Sin(r);
                float reach = (MathF.Abs(dx) * geo.W + MathF.Abs(dy) * geo.H) / 2;
                g.FillGradient(edge, at.Q(-dx * reach, -dy * reach), at.Q(dx * reach, dy * reach), at.C(With(c.Main, a)), at.C(With(c.Second, a)));
                break;
            }
            case LookFill.Radial:
            {
                // Lit from the upper left; the ball reaches past every corner.
                float r = Math.Max(geo.W, geo.H) * 0.95f * at.Scale;
                var lit = at.Q(-geo.W * 0.08f, -geo.H * 0.16f);
                g.PushClip(edge);
                g.FillBall(new RectangleF(lit.X - r, lit.Y - r, 2 * r, 2 * r), lit, at.C(With(Shade(c.Main, 0.18f), a)), at.C(With(c.Second, a)));
                g.Pop();
                break;
            }
            case LookFill.Scanlines or LookFill.Hatch or LookFill.Dots:
                g.FillPolygon(at.C(With(c.Main, a * UnderPattern)), edge);
                g.FillQuads(at.C(With(c.Main, a)), [.. at.To(geo.Pattern, sunk, sunk)]);
                break;
        }
    }

    /// <summary>How the body stands out: light and dark from top to bottom, and a bevel along its edge.</summary>
    private static void Depth(in Place at, LookGeometry geo, PointF[] edge, OverlayLook k, float sunk)
    {
        if (k.Depth == LookDepth.Flat) return;
        var place = at;
        float d = k.DepthAmount, h = geo.H;
        void Band(float from, float to, Color a, Color b)
        {
            if (geo.Band((from - 0.5f) * h, (to - 0.5f) * h) is { Length: > 0 } p)
                place.G.FillGradient(place.To(p, sunk, sunk), place.Q(0, (from - 0.5f) * h * sunk), place.Q(0, (to - 0.5f) * h * sunk), place.C(a), place.C(b));
        }
        static Color W(float a) => With(Color.White, a);
        static Color B(float a) => With(Color.Black, a);
        switch (k.Depth)
        {
            case LookDepth.Raised:
                Band(0f, 0.45f, W(0.26f * d), W(0f));
                Band(0.45f, 1f, B(0f), B(0.38f * d));
                break;
            case LookDepth.Sunken:
                Band(0f, 0.4f, B(0.55f * d), B(0.12f * d));
                Band(0.4f, 1f, B(0.12f * d), W(0.10f * d));
                break;
            default:
                Band(0f, 0.48f, W(0.34f * d), W(0.05f * d));
                Band(0.55f, 1f, W(0f), W(0.24f * d));
                break;
        }
        // The bevel, half of it cut off by the edge: its upper part one way, its lower the other.
        bool sunken = k.Depth == LookDepth.Sunken;
        float w = Math.Max(2.5f * at.Dp, geo.Short * 0.05f) * at.Scale;
        at.G.PushClip(edge);
        const int pieces = 24;
        for (int i = 0; i < pieces; i++)
        {
            var p = geo.Piece(geo.Length * i / pieces, geo.Length * (i + 1.02f) / pieces);
            float y = Math.Clamp(p[p.Length / 2].Y / h * 2, -1f, 1f);
            var color = y < 0 ? sunken ? B(-0.8f * d * y) : W(-0.75f * d * y) : sunken ? W(0.4f * d * y) : B(0.6f * d * y);
            if (color.A > 0) at.G.DrawLines(at.C(color), w, at.To(p, sunk, sunk), flat: true);
        }
        at.G.Pop();
    }

    /// <summary>A soft dark copy under the control, as if it stood off the pad.</summary>
    private static void Shadow(in Place at, LookGeometry geo, float deep, float off, float sunk)
    {
        var under = at.Moved(0, geo.Short * 0.045f * off).To(geo.Edge, sunk, sunk);
        at.G.FillPolygon(at.C(With(Color.Black, 0.4f * deep)), under);
        for (int i = Halo; i >= 1; i--) at.G.DrawPolygon(at.C(With(Color.Black, 0.075f * deep)), i * geo.Short * 0.02f * deep * at.Scale, under);
    }

    /// <summary>Light round the edge: wide faint lines under narrow bright ones (cut by the edge: light along its inside).</summary>
    private static void Glow(in Place at, PointF[] edge, Color c, float k, float reach, float strength)
    {
        for (int i = Halo; i >= 1; i--)
        {
            float f = i / (float)Halo;
            at.G.DrawPolygon(at.C(Alpha(c, k * strength * (1.15f - f))), reach * f * 2 * at.Scale, edge);
        }
    }

    /// <summary>A stick's base: a darker well its cap stands in (as the phone's ShownLook.well).</summary>
    public static OverlayLook Well(OverlayLook k, bool styled) => !styled ? k : k with
    {
        Depth = k.Depth == LookDepth.Flat ? LookDepth.Flat : LookDepth.Sunken,
        FillAlpha = k.FillAlpha * 0.35f, Sink = 0f,
        Press = k.Press is PressEffect.Pulse or PressEffect.Sweep ? k.Press : PressEffect.None,
    };

    /// <summary>A stick's cap, in the look's own material.</summary>
    public static OverlayLook Cap(OverlayLook k) => k with
    {
        Fill = k.Fill == LookFill.None ? LookFill.Solid : k.Fill, FillAlpha = Math.Max(k.FillAlpha, CapAlpha),
        Outline = LookOutline.Solid, Glow = 0f, PressGlow = 0f, Sink = 0f, Press = PressEffect.None,
    };

    public static LookGeometry CapGeometry(OverlayLook k, float size, float dp) => new(TouchShape.Circle, 0, Cap(k), size * CapSize, size * CapSize, dp);

    /// <summary>A styled stick's cap where the thumb holds it (<paramref name="x"/>, <paramref name="y"/> -1..1), the rim lit on the side it is pushed to.</summary>
    public static void StickCap(in Place at, LookGeometry cap, OverlayLook k, in Colors c, Color lit, float size, float x, float y)
    {
        float push = Math.Min(1f, MathF.Sqrt(x * x + y * y));
        if (push > 0.02f)
        {
            float w = size * 0.045f, r = (size - w) / 2, mid = MathF.Atan2(y, x), side = LitSide * MathF.PI / 180;
            var arc = new PointF[13];
            for (int i = 0; i < arc.Length; i++)
            {
                float a = mid - side + 2 * side * i / (arc.Length - 1);
                arc[i] = at.Q(r * MathF.Cos(a), r * MathF.Sin(a));
            }
            at.G.DrawLines(at.C(With(lit, push)), w * at.Scale, arc);
        }
        Body(at.Moved(x * 0.6f * size / 2, y * 0.6f * size / 2), cap, Cap(k), c, lit, 0f, false);
    }

    /// <summary>How far from its sides a control's label stays (the phone's labelInset), pad pixels.</summary>
    public static float LabelInset(TouchShape shape, float width, float dp) => shape switch
    {
        TouchShape.Circle => width * 0.15f + 2 * dp,
        TouchShape.Diamond or TouchShape.Triangle => width * 0.24f,
        TouchShape.Hexagon or TouchShape.Slant or TouchShape.Pill => width * 0.12f + 2 * dp,
        _ => 4 * dp,
    };
}

/// <summary>
/// How lit each control with a look is (1 while pressed or latched, then fading over its press time), worked out once
/// a picture. Controls without a look don't fade, as before.
/// </summary>
internal sealed class LookLights
{
    private OverlayLayout? _layout;
    private float[] _light = [];
    private long[] _heldAt = [];

    public float this[int i] => i < _light.Length ? _light[i] : 0f;

    /// <summary>Works them out at <paramref name="now"/> (ms); true while any still fades, so another picture is due.</summary>
    public bool Step(OverlayLayout? layout, OverlayFrame? f, long now)
    {
        int n = layout?.Controls.Count ?? 0;
        if (!ReferenceEquals(layout, _layout) || _light.Length != n)
        {
            (_layout, _light, _heldAt) = (layout, new float[n], new long[n]);
            Array.Fill(_heldAt, long.MinValue);
        }
        bool fading = false;
        for (int i = 0; i < n; i++)
        {
            if (layout!.Controls[i].Skin is not { } skin) continue;
            if (f != null && (f.IsPressed(i) || f.IsLatched(i)))
            {
                (_light[i], _heldAt[i]) = (1f, now);
                continue;
            }
            // As on the phone, a look with nothing that moves goes out at once.
            var k = skin.Look;
            bool fades = k.Press != PressEffect.None || k.PressGlow > 0f || k.Sink > 0f || k.Hold != HoldEffect.Steady;
            float left = fades && _heldAt[i] != long.MinValue ? Math.Clamp(1f - (now - _heldAt[i]) / (float)k.PressMs, 0f, 1f) : 0f;
            _light[i] = left * left;
            fading |= left > 0f;
        }
        return fading;
    }
}
