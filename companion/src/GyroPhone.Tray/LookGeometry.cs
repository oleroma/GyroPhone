using System.Drawing;
using GyroPhone.Protocol;

namespace GyroPhone.Tray;

/// <summary>
/// A control's outline and the pieces its look draws, in pad pixels from its middle (y down): made once per layout
/// (<see cref="DrawBuffers"/>) and only projected for a picture. The phone's ControlPainter makes the same paths.
/// </summary>
internal sealed class LookGeometry
{
    /// <summary>A bracket's arm, of the short side; the pieces of a segmented outline.</summary>
    private const float Bracket = 0.16f;
    private const int Chunks = 6;
    /// <summary>A circle's point on the diagonal, of its radius along each side.</summary>
    private const float Diagonal = 0.7071f;
    private const int CirclePoints = 64, CornerSteps = 5;
    /// <summary>More than any real pad has: a broken layout (huge controls, a tiny dp) must not hang the drawing.</summary>
    private const int MaxDots = 1500, MaxDashes = 500, MaxLines = 400, MaxDotsAcross = 200;

    public readonly float W, H, Short, Dp;
    /// <summary>Its edge, and the line's own path inside it (a line lies within the control's size, as a border does).</summary>
    public readonly PointF[] Edge, Rim;
    /// <summary>A double outline's inner line; null for the others.</summary>
    public readonly PointF[]? Inner;
    /// <summary>The pieces of the outline drawn strong, or alone; null when the look has none.</summary>
    public readonly PointF[][]? Pieces;
    /// <summary>What the Lock on effect holds round it.</summary>
    public readonly PointF[][] Lock;
    /// <summary>Quads of the tick marks, and of the fill's pattern (lines or dots, already cut to the edge).</summary>
    public readonly List<PointF> Ticks = [], Pattern = [];
    /// <summary>A dotted outline's dots.</summary>
    public readonly PointF[] DotsAt = [];

    /// <summary>The length of the rim up to each of its points, and all of it.</summary>
    private readonly float[] _upTo;
    public readonly float Length;

    public LookGeometry(TouchShape shape, int turn, OverlayLook look, float w, float h, float dp)
    {
        // The phone may send anything: no size of 0 to divide by.
        (w, h) = (Math.Max(w, 0.01f), Math.Max(h, 0.01f));
        (W, H, Short, Dp) = (w, h, Math.Min(w, h), dp);
        float width = look.OutlineWidth * dp;
        float inset = look.Outline == LookOutline.None ? 0f : width / 2f;
        float inside = Math.Min(inset, Short / 4f);
        Edge = Shape(shape, turn, look.Rounding, w, h);
        Rim = inset == 0f ? Edge : Shape(shape, turn, look.Rounding, w - 2 * inside, h - 2 * inside);
        if (look.Outline == LookOutline.Double)
        {
            float deeper = Math.Min(width * 2.2f + inset, Short / 3f);
            Inner = Shape(shape, turn, look.Rounding, w - 2 * deeper, h - 2 * deeper);
        }
        _upTo = new float[Rim.Length + 1];
        for (int i = 0; i < Rim.Length; i++) _upTo[i + 1] = _upTo[i] + Distance(Rim[i], Rim[(i + 1) % Rim.Length]);
        Length = Math.Max(_upTo[^1], 0.001f);

        var brackets = look.Outline is LookOutline.Brackets or LookOutline.Frame || look.Press == PressEffect.LockOn
            ? Brackets(shape, turn, w - 2 * inset, h - 2 * inset) : [];
        Lock = brackets;
        Pieces = look.Outline switch
        {
            LookOutline.Brackets or LookOutline.Frame => brackets,
            LookOutline.Segmented => Even(Chunks, Math.Min(Length / Chunks * 0.3f, 5 * dp)),
            LookOutline.Dashed => Dashes(7 * dp + width, 4 * dp + width),
            _ => null,
        };
        if (look.Outline == LookOutline.Ticks) MakeTicks();
        if (look.Outline == LookOutline.Dotted)
        {
            int n = Math.Clamp((int)MathF.Round(Length / (width * 2.4f + dp)), 1, MaxDots);
            DotsAt = new PointF[n];
            for (int i = 0; i < n; i++) DotsAt[i] = At(Length * i / n).P;
        }
        switch (look.Fill)
        {
            case LookFill.Scanlines: Lines(3.5f * dp, level: true); break;
            case LookFill.Hatch: Lines(6 * dp, level: false); break;
            case LookFill.Dots: Dots(6 * dp, 1.3f * dp); break;
        }
    }

    private static float Distance(PointF a, PointF b) => MathF.Sqrt((a.X - b.X) * (a.X - b.X) + (a.Y - b.Y) * (a.Y - b.Y));

    /// <summary><paramref name="shape"/>'s outline in a box round 0, 0, clockwise, its corners rounded by <paramref name="rounding"/> (0..1 of half its short side).</summary>
    internal static PointF[] Shape(TouchShape shape, int turn, float rounding, float w, float h)
    {
        (w, h) = (Math.Max(w, 0.01f), Math.Max(h, 0.01f));
        float shortSide = Math.Min(w, h);
        if (shape == TouchShape.Circle)
        {
            var c = new PointF[CirclePoints];
            for (int i = 0; i < c.Length; i++)
            {
                float a = i * 2 * MathF.PI / c.Length;
                c[i] = new PointF(w / 2 * MathF.Cos(a), h / 2 * MathF.Sin(a));
            }
            return c;
        }
        rounding = Math.Clamp(rounding, 0f, 1f);
        var corners = ShapeOutline.Corners(shape, turn, w / 2, h / 2);
        if (corners.Length == 0)
        {
            float r = shape == TouchShape.Pill ? shortSide / 2 : shortSide / 2 * rounding;
            if (r <= 0f) return [new(-w / 2, h / 2), new(-w / 2, -h / 2), new(w / 2, -h / 2), new(w / 2, h / 2)];
            int steps = shape == TouchShape.Pill ? 16 : 8;
            var box = new List<PointF>(4 * (steps + 1));
            // From the left side's lower end, clockwise.
            ReadOnlySpan<(float X, float Y)> middles = [(-w / 2 + r, -h / 2 + r), (w / 2 - r, -h / 2 + r), (w / 2 - r, h / 2 - r), (-w / 2 + r, h / 2 - r)];
            for (int k = 0; k < 4; k++)
                for (int i = 0; i <= steps; i++)
                {
                    float a = MathF.PI + (k + i / (float)steps) * MathF.PI / 2;
                    box.Add(new PointF(middles[k].X + r * MathF.Cos(a), middles[k].Y + r * MathF.Sin(a)));
                }
            return [.. box];
        }
        var o = new List<PointF>();
        int n = corners.Length;
        for (int i = 0; i < n; i++)
        {
            var p = new PointF(corners[i].X, corners[i].Y);
            var (before, after) = (corners[(i + n - 1) % n], corners[(i + 1) % n]);
            float la = Distance(p, new PointF(before.X, before.Y)), lb = Distance(p, new PointF(after.X, after.Y));
            // Each corner is cut back along both sides, at most to their middles, and bridged by a curve.
            float cut = Math.Min(shortSide / 2 * rounding, Math.Min(la, lb) / 2);
            if (cut <= 0f || la <= 0f || lb <= 0f)
            {
                o.Add(p);
                continue;
            }
            var from = new PointF(p.X + (before.X - p.X) / la * cut, p.Y + (before.Y - p.Y) / la * cut);
            var to = new PointF(p.X + (after.X - p.X) / lb * cut, p.Y + (after.Y - p.Y) / lb * cut);
            for (int s = 0; s <= CornerSteps; s++)
            {
                float t = s / (float)CornerSteps, u = 1 - t;
                o.Add(new PointF(u * u * from.X + 2 * u * t * p.X + t * t * to.X, u * u * from.Y + 2 * u * t * p.Y + t * t * to.Y));
            }
        }
        return [.. o];
    }

    /// <summary>The rim's point <paramref name="d"/> px along it, and its direction there.</summary>
    private (PointF P, PointF Along) At(float d)
    {
        d = Wrap(d);
        int i = Array.BinarySearch(_upTo, d);
        i = Math.Clamp(i < 0 ? ~i - 1 : i, 0, Rim.Length - 1);
        var (a, b) = (Rim[i], Rim[(i + 1) % Rim.Length]);
        float l = _upTo[i + 1] - _upTo[i];
        if (l <= 0f) return (a, new PointF(1, 0));
        float t = (d - _upTo[i]) / l;
        return (new PointF(a.X + (b.X - a.X) * t, a.Y + (b.Y - a.Y) * t), new PointF((b.X - a.X) / l, (b.Y - a.Y) / l));
    }

    private float Wrap(float d) => (d % Length + Length) % Length;

    /// <summary>The rim from <paramref name="from"/> to <paramref name="to"/> px along it (past its end it goes on from the start; at most once round).</summary>
    public PointF[] Piece(float from, float to)
    {
        float a = Wrap(from), end = a + Math.Clamp(to - from, 0f, Length);
        var o = new List<PointF> { At(a).P };
        for (int k = 0; k < 2 * Rim.Length; k++)
        {
            float d = _upTo[k % Rim.Length] + (k < Rim.Length ? 0f : Length);
            if (d > a && d < end) o.Add(Rim[k % Rim.Length]);
        }
        o.Add(At(end).P);
        return [.. o];
    }

    /// <summary>Pieces of the rim round each corner, or at four points on the diagonals of a shape that has none.</summary>
    private PointF[][] Brackets(TouchShape shape, int turn, float w, float h)
    {
        var at = ShapeOutline.Corners(shape, turn, w / 2, h / 2);
        if (at.Length == 0)
        {
            float s = Math.Min(w, h) / 2;
            var (x, y) = shape switch
            {
                TouchShape.Circle => (w / 2 * Diagonal, h / 2 * Diagonal),
                TouchShape.Pill => (w / 2 - s * (1 - Diagonal), h / 2 - s * (1 - Diagonal)),
                _ => (w / 2, h / 2),
            };
            at = [(-x, -y), (x, -y), (x, y), (-x, y)];
        }
        float reach = Math.Min(Length / at.Length * 0.3f, Math.Max(6 * Dp, Short * Bracket));
        // How far along the outline each point is: the nearest of evenly spaced samples.
        int steps = Math.Clamp((int)(Length / Dp), 24, 1200);
        var near = new float[at.Length];
        var where = new float[at.Length];
        Array.Fill(near, float.MaxValue);
        for (int i = 0; i < steps; i++)
        {
            float d = Length * i / steps;
            var p = At(d).P;
            for (int k = 0; k < at.Length; k++)
            {
                float away = Distance(p, new PointF(at[k].X, at[k].Y));
                if (away < near[k]) (near[k], where[k]) = (away, d);
            }
        }
        return [.. where.Select(d => Piece(d - reach, d + reach))];
    }

    /// <summary>The rim in <paramref name="n"/> even pieces, <paramref name="gap"/> px between them.</summary>
    private PointF[][] Even(int n, float gap)
    {
        var o = new PointF[n][];
        for (int i = 0; i < n; i++) o[i] = Piece(Length * i / n + gap / 2, Length * (i + 1) / n - gap / 2);
        return o;
    }

    private PointF[][] Dashes(float on, float off)
    {
        int n = Math.Clamp((int)MathF.Round(Length / (on + off)), 1, MaxDashes);
        return Even(n, Length / n * off / (on + off));
    }

    /// <summary>Short marks inward all round, every fourth longer.</summary>
    private void MakeTicks()
    {
        int n = Math.Clamp((int)(Length / (5 * Dp)), 8, 120) / 4 * 4;
        for (int i = 0; i < n; i++)
        {
            var (p, t) = At(Length * i / n);
            float l = i % 4 == 0 ? 5 * Dp : 2.5f * Dp;
            // The outline runs clockwise (y down): inward is to its right.
            AddLine(Ticks, p, new PointF(p.X - t.Y * l, p.Y + t.X * l), Dp);
        }
    }

    /// <summary>The line <paramref name="a"/>..<paramref name="b"/> as a quad <paramref name="width"/> px wide.</summary>
    private static void AddLine(List<PointF> into, PointF a, PointF b, float width)
    {
        float l = Distance(a, b);
        if (l <= 0f) return;
        float nx = -(b.Y - a.Y) / l * width / 2, ny = (b.X - a.X) / l * width / 2;
        into.Add(new PointF(a.X + nx, a.Y + ny));
        into.Add(new PointF(b.X + nx, b.Y + ny));
        into.Add(new PointF(b.X - nx, b.Y - ny));
        into.Add(new PointF(a.X - nx, a.Y - ny));
    }

    /// <summary>Lines <paramref name="gap"/> px apart across the control, level or leaning at 45°, cut to its edge.</summary>
    private void Lines(float gap, bool level)
    {
        gap = Math.Max(gap, (level ? H : W + H) / MaxLines);
        for (float y = gap / 2; y < (level ? H : W + H); y += gap)
        {
            var a = level ? new PointF(-W / 2, y - H / 2) : new PointF(y - W / 2, -H / 2);
            var b = level ? new PointF(W / 2, y - H / 2) : new PointF(y - H - W / 2, H / 2);
            if (CutToEdge(ref a, ref b)) AddLine(Pattern, a, b, Dp);
        }
    }

    private void Dots(float gap, float size)
    {
        gap = Math.Max(gap, Math.Max(W, H) / MaxDotsAcross);
        int nx = (int)(W / 2 / gap), ny = (int)(H / 2 / gap);
        for (int y = -ny; y <= ny; y++)
            for (int x = -nx; x <= nx; x++)
            {
                var (a, b) = (new PointF(x * gap - size / 2, y * gap), new PointF(x * gap + size / 2, y * gap));
                if (CutToEdge(ref a, ref b)) AddLine(Pattern, a, b, size);
            }
    }

    /// <summary>Cuts the line to what lies inside the (convex, clockwise) edge; false when nothing does.</summary>
    private bool CutToEdge(ref PointF a, ref PointF b)
    {
        float t0 = 0f, t1 = 1f, dx = b.X - a.X, dy = b.Y - a.Y;
        for (int i = 0; i < Edge.Length; i++)
        {
            var (p, q) = (Edge[i], Edge[(i + 1) % Edge.Length]);
            float ex = q.X - p.X, ey = q.Y - p.Y;
            // Inside: at or above 0.
            float at = ex * (a.Y - p.Y) - ey * (a.X - p.X), by = ex * dy - ey * dx;
            if (MathF.Abs(by) < 1e-6f)
            {
                if (at < 0f) return false;
                continue;
            }
            float t = -at / by;
            if (by > 0f) t0 = Math.Max(t0, t);
            else t1 = Math.Min(t1, t);
        }
        if (t1 <= t0) return false;
        (a, b) = (new PointF(a.X + dx * t0, a.Y + dy * t0), new PointF(a.X + dx * t1, a.Y + dy * t1));
        return true;
    }

    /// <summary>The part of the edge between heights <paramref name="top"/> and <paramref name="bottom"/> (px from the middle); empty when there is none.</summary>
    public PointF[] Band(float top, float bottom)
    {
        var o = new List<PointF>(Edge);
        foreach (var (y, below) in new[] { (top, true), (bottom, false) })
        {
            var from = o;
            o = new List<PointF>(from.Count + 2);
            for (int i = 0; i < from.Count; i++)
            {
                var (p, q) = (from[i], from[(i + 1) % from.Count]);
                bool inP = below ? p.Y >= y : p.Y <= y, inQ = below ? q.Y >= y : q.Y <= y;
                if (inP) o.Add(p);
                if (inP != inQ) o.Add(new PointF(p.X + (q.X - p.X) * (y - p.Y) / (q.Y - p.Y), y));
            }
        }
        return o.Count < 3 ? [] : [.. o];
    }
}
