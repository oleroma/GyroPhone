using System.Drawing;
using GyroPhone.Protocol;

namespace GyroPhone.Tray;

/// <summary>
/// Draws a control's body on the phone overlay's screen as its look says, as the phone's ControlPainter does, with the
/// same proportions (sizes in the pad's dp). A press lights it at once and runs its effect once over the look's press
/// time, and a lift fades it (<see cref="LookLights"/>); then it stands still, so a held control costs no pictures of its own.
/// </summary>
internal static class LookDrawing
{
    /// <summary>An outline in the control's own colour is a little quieter than its corners, and a frame's line between them quieter still.</summary>
    private const float RestAlpha = 0.75f, DialAlpha = 0.5f, Faint = 0.45f;
    /// <summary>The even wash under a pattern, of the pattern's own strength.</summary>
    private const float UnderPattern = 0.25f;
    /// <summary>Controls up to this wide (dp) light up fully when pressed.</summary>
    private const float WashDp = 72f;
    /// <summary>Controls up to this wide (dp) take the full light of a Deep fill.</summary>
    private const float PourDp = 110f;
    /// <summary>The glass of a Deep fill, and its label's colour at rest.</summary>
    internal static readonly Color DeepDark = Color.FromArgb(0x07, 0x0B, 0x11), DeepLabel = Color.FromArgb(0xC6, 0xD2, 0xE0);
    private const float GlowDp = 14f, EdgeDp = 16f, LockDp = 5f, LockFromDp = 16f, RingDp = 7f, PulseDp = 22f;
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
    public static float OutsideDp(OverlayLook k) => k.Press == PressEffect.Pulse ? PulseDp : GlowDp + 4f;

    /// <summary>The press effects that move (Sparks, the light alone here, doesn't).</summary>
    public static bool Runs(PressEffect e) => e is not (PressEffect.None or PressEffect.Sparks);

    /// <summary>A look's colours, worked out as the phone does.</summary>
    internal readonly struct Colors
    {
        public readonly Color Main, Second, Line, Press;
        /// <summary>The main colour, or the app's accent when it has none: a Deep stick's hub.</summary>
        public readonly Color Hub;
        /// <summary>It has a colour or a body of its own: a stick gets a cap, a latched control its press colour.</summary>
        public readonly bool Styled;

        public Colors(OverlayLook k, int accent)
        {
            Color? tint = k.Main is { } m ? Color.FromArgb(m) : k.OwnTint ? null : Color.FromArgb(accent);
            Main = tint ?? Color.White;
            Hub = tint ?? Color.FromArgb(accent);
            Second = k.Second is { } s ? Color.FromArgb(s) : Shade(Main, -0.45f);
            Line = k.OutlineColor is { } l ? Color.FromArgb(l) : tint is { } t ? Alpha(t, k.Outline == LookOutline.Dial ? DialAlpha : RestAlpha) : RestLine;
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
    /// or fading after it (<paramref name="light"/> 1..0). <paramref name="run"/>: how far its press effect is (0..1).
    /// </summary>
    public static void Body(in Place at, LookGeometry geo, OverlayLook k, in Colors c, Color lit, float light, bool held, float run = 1f)
    {
        float eased = Eased(run);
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

        if (light > 0f) Wash(at, geo, edge, k, c, lit, light, held && run < 1f, eased, k1);
        Inside(at, geo, edge, k.Press, lit, run, eased, held, k1);

        Outline(at, geo, rim, k, c, light > 0f ? Mix(c.Line, lit, light) : null, held, Lines);
        if (geo.Inner is { } inner) g.DrawPolygon(at.C(Alpha(light > 0f ? Mix(c.Line, lit, light) : c.Line, 0.6f)), Math.Max(dp, width * 0.5f) * s, To(inner));
        if (k.Outline == LookOutline.Dial && geo.Dial is { } dial)
        {
            var color = light > 0f ? Mix(c.Main, lit, light) : c.Main;
            if (dial.Inner is { } hair) g.DrawPolygon(at.C(Alpha(color, 0.16f + 0.14f * light)), dp * s, To(hair));
            g.FillQuads(at.C(Alpha(color, 0.26f + 0.2f * light)), [.. To(dial.Fine)]);
            g.FillQuads(at.C(Alpha(color, 0.55f + 0.35f * light)), [.. To(dial.Coarse)]);
        }
        Over(at, geo, rim, k, lit, light, held, run, k1);
    }

    /// <summary>The effects on or outside the edge, over the outline.</summary>
    private static void Over(in Place at, LookGeometry geo, PointF[] rim, OverlayLook k, Color lit, float light, bool held, float run, float k1)
    {
        var (g, dp, s) = (at.G, at.Dp, at.Scale);
        var place = at;
        float width = k.OutlineWidth * dp, eased = Eased(run);
        PointF[] To(IReadOnlyList<PointF> pts) => place.To(pts, k1, k1);
        PointF[] Out(PointF[] p, float away) => place.To(p, k1 * (1 + 2 * away / geo.W), k1 * (1 + 2 * away / geo.H));
        // Two rings going out, the second a little later; they go on after a short tap.
        if (k.Press == PressEffect.Pulse && run < 1f)
            for (int i = 0; i < 2; i++)
            {
                float p = run * 1.25f - i * 0.25f, left = 1 - p;
                if (p is <= 0f or >= 1f) continue;
                g.DrawPolygon(at.C(With(lit, 0.8f * left)), (2.5f * left + 0.5f) * dp * s, Out(geo.Edge, PulseDp * 0.9f * dp * (1 - left * left)));
            }
        if (light <= 0f) return;
        // These stay where they end up while it is held, and fade after.
        switch (k.Press)
        {
            case PressEffect.LockOn:
                float away = LockFromDp - (LockFromDp - LockDp) * eased, seen = held ? Math.Min(1f, run * 3) : light;
                foreach (var p in geo.Lock) g.DrawLines(at.C(Alpha(lit, seen)), 2 * dp * s, Out(p, away * dp), flat: true);
                break;
            case PressEffect.Arc when geo.Dial is { } dial:
                // Half open at once, so a press's first picture already shows it.
                g.DrawLines(at.C(Alpha(lit, held ? 1f : light)), 2 * dp * s, To(dial.Opened(held ? 1f - 0.5f * (1 - run) * (1 - run) : 1f)), flat: true);
                break;
            case PressEffect.Charge:
                float lead = run * (Charges + 4);
                for (int i = 0; i < Charges && lead > i; i++)
                {
                    // Each flares as it lights, then settles.
                    float flare = run < 1f ? Math.Max(0f, 1 - (lead - i) / 4) : 0f;
                    g.DrawLines(at.C(Alpha(Shade(lit, 0.6f * flare), light)), (width + (0.8f + 2 * flare) * dp) * s, To(geo.Piece(geo.Length * (i + 0.12f) / Charges, geo.Length * (i + 0.88f) / Charges)), flat: true);
                }
                break;
            case PressEffect.Sweep when held && run < 1f:
                if (run > 0f) g.DrawLines(at.C(With(lit, 1f)), (width + 1.5f * dp) * s, To(geo.Piece(0f, geo.Length * (1 - (1 - run) * (1 - run)))));
                break;
            case PressEffect.Sweep:
                g.DrawPolygon(at.C(With(lit, light)), (width + 1.5f * dp) * s, rim);
                break;
        }
        if (held && k.Hold == HoldEffect.Ring)
            for (int i = 0; i < RingPieces; i++)
                g.DrawLines(at.C(Alpha(lit, 0.8f)), 1.5f * dp * s, Out(geo.Piece(geo.Length * i / RingPieces, geo.Length * (i + 0.55f) / RingPieces), RingDp * dp));
    }

    private static float Eased(float run) => 1 - (1 - run) * (1 - run) * (1 - run);

    /// <summary>The body in the light of a press; Fill up brings its own, as high as it has come.</summary>
    private static void Wash(in Place at, LookGeometry geo, PointF[] edge, OverlayLook k, in Colors c, Color lit, float light, bool running, float eased, float sunk)
    {
        // A large control lights up less, so a stick held for minutes doesn't glare.
        float area = Math.Min(1f, WashDp * at.Dp / geo.Short);
        bool faint = k.Press == PressEffect.FillUp || k.Press == PressEffect.Ripple && running;
        float wash = area * (faint ? 0.10f : 0.25f) + (k.Fill is LookFill.None or LookFill.Edge ? 0f : 0.12f * area);
        if (k.Fill == LookFill.Deep) Pour(at, geo, edge, k.PressColor == null && lit == c.Press ? Shade(c.Main, 0.1f) : lit, light * Math.Min(1f, PourDp * at.Dp / geo.Short));
        else at.G.FillPolygon(at.C(Alpha(lit, light * wash)), edge);
        float level = eased * light;
        if (k.Press == PressEffect.FillUp && geo.Band(geo.H / 2 - geo.H * level, geo.H / 2) is { Length: > 0 } band)
            at.G.FillGradient(at.To(band, sunk, sunk), at.Q(0, geo.H / 2 - geo.H * level), at.Q(0, geo.H / 2), at.C(With(lit, 0.75f)), at.C(With(lit, 0.25f)));
    }

    /// <summary>A Deep fill lit: light from the far side, dark at the near one, as on a wheel's slot.</summary>
    private static void Pour(in Place at, LookGeometry geo, PointF[] edge, Color lit, float light)
    {
        float along = geo.Facing.X == 0f ? geo.H : geo.W;
        at.G.FillRadial(edge, at.Q(-geo.Facing.X * along * 0.62f, -geo.Facing.Y * along * 0.62f), along * 1.14f * at.Scale,
            at.C(With(lit, 0.10f * light)), at.C(With(lit, 0.34f * light)), at.C(With(lit, 0.80f * light)), 0.30f, 0.62f);
    }

    /// <summary>The effects within the edge, under the outline: they run on after a short tap.</summary>
    private static void Inside(in Place at, LookGeometry geo, PointF[] edge, PressEffect effect, Color lit, float run, float eased, bool held, float sunk)
    {
        var g = at.G;
        switch (effect)
        {
            case PressEffect.Ripple:
            {
                // From the middle (the PC doesn't know where the finger is); its rim is brightest.
                float a = 0.62f * (1 - run) + (held ? 0.12f : 0f), r = MathF.Sqrt(geo.W * geo.W + geo.H * geo.H) / 2 * 1.15f * eased * at.Scale;
                if (a <= 0.01f || r < 0.5f) break;
                var mid = at.Q(0, 0);
                g.PushClip(edge);
                g.FillBall(new RectangleF(mid.X - r, mid.Y - r, 2 * r, 2 * r), mid, at.C(With(lit, a * 0.35f)), at.C(With(lit, a)));
                g.Pop();
                break;
            }
            case PressEffect.Flash when run < 1f:
                g.FillPolygon(at.C(With(Color.White, 0.85f * (1 - run) * (1 - run))), edge);
                break;
            case PressEffect.Scan when run < 1f:
            {
                float high = geo.H * 0.45f, top = -geo.H / 2 - high + (geo.H + high) * run;
                if (geo.Band(top, top + high) is { Length: > 0 } band)
                    g.FillGradient(at.To(band, sunk, sunk), at.Q(0, top), at.Q(0, top + high), at.C(With(lit, 0f)), at.C(With(lit, 0.6f)));
                break;
            }
        }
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
            case LookFill.Deep:
                g.FillRadial(edge, at.Q(-geo.Facing.X * geo.Short * 0.12f, -geo.Facing.Y * geo.Short * 0.12f), Math.Max(geo.W, geo.H) * 0.6f * at.Scale,
                    at.C(With(DeepDark, a)), at.C(With(Mix(DeepDark, c.Main, 0.05f), a)), at.C(With(Mix(DeepDark, c.Main, 0.19f), a)), 0f, 0.6f);
                break;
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

    /// <summary>
    /// A Deep stick's shapes, pushed straight up (pad pixels from the stick's middle, or the hub's): a hub with a small
    /// reticle and a pointer, and the slot of the ring that lights up on the side it is pushed to.
    /// </summary>
    internal sealed class DeepStick
    {
        /// <summary>The hub's radius of the stick's, and the degrees of ring a push lights.</summary>
        private const float HubSize = 0.4f, SlotDegrees = 62f;
        private const int ArcSteps = 10, HubPoints = 48;

        public readonly float R, Hub;
        public readonly PointF[] Rim, Ring, Slot, Pointer;
        /// <summary>The reticle's four marks, as quads.</summary>
        public readonly PointF[] Marks = new PointF[16];

        public DeepStick(float size, float dp)
        {
            R = Math.Max(size, 0.01f) / 2;
            Hub = R * HubSize;
            Rim = LookGeometry.Shape(TouchShape.Circle, 0, 0f, 2 * Hub, 2 * Hub);
            Ring = LookGeometry.Shape(TouchShape.Circle, 0, 0f, 2 * (Hub - 4 * dp), 2 * (Hub - 4 * dp));
            Pointer = [new(0, -Hub - 1.5f * dp), new(4 * dp, -Hub + 5 * dp), new(-4 * dp, -Hub + 5 * dp)];
            for (int i = 0; i < 4; i++)
            {
                var (sin, cos) = i switch { 0 => (0f, 1f), 1 => (1f, 0f), 2 => (0f, -1f), _ => (-1f, 0f) };
                ReadOnlySpan<(float X, float Y)> mark = [(-dp / 2, -Hub + 4 * dp), (dp / 2, -Hub + 4 * dp), (dp / 2, -Hub + 9 * dp), (-dp / 2, -Hub + 9 * dp)];
                for (int j = 0; j < 4; j++) Marks[4 * i + j] = new PointF(mark[j].X * cos - mark[j].Y * sin, mark[j].X * sin + mark[j].Y * cos);
            }

            // The slot at the top of the ring (the phone's WheelPainter.segmentPath): even gaps beside it, its outer corners cut.
            float inner = Hub + 6 * dp, outer = Math.Max(R - 7 * dp, inner + 0.01f), gap = 4 * dp, corner = Math.Min(5 * dp, (outer - inner) / 2);
            float Half(float r) => Math.Max(0f, SlotDegrees * MathF.PI / 360 - MathF.Asin(Math.Min(1f, gap / 2 / r)));
            static PointF At(float r, float a) => new(r * MathF.Sin(a), -r * MathF.Cos(a));
            float top = Math.Max(0f, Half(outer) - corner / outer), side = Half(outer - corner), into = Half(inner);
            var slot = new List<PointF> { At(outer - corner, -side) };
            for (int i = 0; i <= ArcSteps; i++) slot.Add(At(outer, top * (2f * i / ArcSteps - 1)));
            slot.Add(At(outer - corner, side));
            for (int i = 0; i <= ArcSteps; i++) slot.Add(At(inner, into * (1 - 2f * i / ArcSteps)));
            Slot = [.. slot];
        }
    }

    /// <summary>A Deep stick's hub where the thumb holds it (<paramref name="x"/>, <paramref name="y"/> -1..1), and the lit slot behind it (the phone's DeepKnob).</summary>
    public static void DeepKnob(in Place at, DeepStick stick, in Colors c, float x, float y)
    {
        float length = MathF.Sqrt(x * x + y * y), push = Math.Min(1f, length);
        bool pushed = push > 0.04f;
        // From straight up to the way it is pushed.
        var (sin, cos) = pushed ? (x / length, -y / length) : (0f, 1f);
        static PointF[] Turned(in Place p, PointF[] pts, float sin, float cos)
        {
            var o = new PointF[pts.Length];
            for (int i = 0; i < o.Length; i++) o[i] = p.Q(pts[i].X * cos - pts[i].Y * sin, pts[i].X * sin + pts[i].Y * cos);
            return o;
        }
        var (g, dp, s) = (at.G, at.Dp, at.Scale);
        var bright = Shade(c.Hub, 0.35f);
        if (pushed)
        {
            var slot = Turned(at, stick.Slot, sin, cos);
            g.FillRadial(slot, at.Q(0, 0), stick.R * s, at.C(With(c.Hub, 0.06f * push)), at.C(With(c.Hub, 0.34f * push)), at.C(With(c.Hub, 0.62f * push)), 0.4f, 0.7f);
            g.DrawPolygon(at.C(With(bright, push)), 1.5f * dp * s, slot);
        }
        var hub = at.Moved(x * 0.6f * stick.R, y * 0.6f * stick.R);
        var rim = hub.To(stick.Rim);
        g.FillRadial(rim, hub.Q(0, 0), stick.Hub * s, at.C(DeepDark), at.C(Mix(DeepDark, With(c.Hub, 1f), 0.08f)), at.C(Mix(DeepDark, With(c.Hub, 1f), 0.3f)), 0f, 0.7f);
        g.DrawPolygon(at.C(pushed ? bright : Alpha(c.Hub, 0.7f)), 1.25f * dp * s, rim);
        g.DrawPolygon(at.C(Alpha(c.Hub, 0.22f)), dp * s, hub.To(stick.Ring));
        g.FillQuads(at.C(Alpha(c.Hub, 0.6f)), [.. hub.To(stick.Marks)]);
        if (pushed) g.FillPolygon(at.C(bright), Turned(hub, stick.Pointer, sin, cos));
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
/// How lit each control with a look is (1 while pressed or latched, then fading over its press time) and how far its
/// press effect has run, worked out once a picture. Controls without a look don't fade, as before.
/// </summary>
internal sealed class LookLights
{
    private OverlayLayout? _layout;
    private float[] _light = [];
    private long[] _heldAt = [], _pressedAt = [];
    private float[] _progress = [];
    private bool[] _held = [];

    public float this[int i] => i < _light.Length ? _light[i] : 0f;

    /// <summary>How far control <paramref name="i"/>'s press effect has run (0..1; 1 when none runs).</summary>
    public float Progress(int i) => i < _progress.Length ? _progress[i] : 1f;

    /// <summary>Works them out at <paramref name="now"/> (ms); true while any still fades or runs its effect, so another picture is due.</summary>
    public bool Step(OverlayLayout? layout, OverlayFrame? f, long now)
    {
        int n = layout?.Controls.Count ?? 0;
        bool fresh = !ReferenceEquals(layout, _layout) || _light.Length != n;
        if (fresh)
        {
            (_layout, _light, _heldAt, _pressedAt, _progress, _held) = (layout, new float[n], new long[n], new long[n], new float[n], new bool[n]);
            Array.Fill(_heldAt, long.MinValue);
            Array.Fill(_pressedAt, long.MinValue);
            Array.Fill(_progress, 1f);
        }
        bool fading = false;
        for (int i = 0; i < n; i++)
        {
            if (layout!.Controls[i].Skin is not { } skin) continue;
            var k = skin.Look;
            bool held = f != null && (f.IsPressed(i) || f.IsLatched(i));
            // Held already in a new layout (a layer's button): its effect has run.
            if (held && !_held[i] && !fresh) _pressedAt[i] = now;
            // The fade starts with the first picture after the lift: a held control may not have been drawn for a while.
            if (held || _held[i]) _heldAt[i] = now;
            _held[i] = held;
            _progress[i] = LookDrawing.Runs(k.Press) && _pressedAt[i] != long.MinValue ? Math.Clamp((now - _pressedAt[i]) / (float)k.PressMs, 0f, 1f) : 1f;
            fading |= _progress[i] < 1f;
            if (held)
            {
                _light[i] = 1f;
                continue;
            }
            // As on the phone, a look with nothing that moves goes out at once.
            bool fades = k.Press != PressEffect.None || k.PressGlow > 0f || k.Sink > 0f || k.Hold != HoldEffect.Steady;
            float left = fades && _heldAt[i] != long.MinValue ? Math.Clamp(1f - (now - _heldAt[i]) / (float)k.PressMs, 0f, 1f) : 0f;
            _light[i] = left * left;
            fading |= left > 0f;
        }
        return fading;
    }
}
