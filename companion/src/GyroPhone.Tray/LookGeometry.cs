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
    private const int CirclePoints = 64, CornerSteps = 5, HollowSteps = 12;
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

    /// <summary>The Dial outline's scale and the Arc effect's bow, just off the edge; null when the look has neither.</summary>
    public readonly DialParts? Dial;
    /// <summary>Which way the control's far side is: where a turned shape points, up for the others.</summary>
    public readonly PointF Facing;

    private readonly Track _rim;
    /// <summary>The rim's length.</summary>
    public float Length => _rim.Length;
    /// <summary>The edge curves inward somewhere (a segment's inner edge).</summary>
    private readonly bool _hollow;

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
        _rim = new Track(Rim);
        _hollow = shape == TouchShape.Segment;
        Facing = (ShapeOutline.Turns(shape) ? turn & 3 : 0) switch { 1 => new(1, 0), 2 => new(0, 1), 3 => new(-1, 0), _ => new(0, -1) };
        if (look.Outline == LookOutline.Dial || look.Press == PressEffect.Arc) Dial = new DialParts(this, shape, turn, look.Rounding);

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

    private (PointF P, PointF Along) At(float d) => _rim.At(d);

    /// <summary>The rim from <paramref name="from"/> to <paramref name="to"/> px along it (<see cref="Track.Piece"/>).</summary>
    public PointF[] Piece(float from, float to) => _rim.Piece(from, to);

    /// <summary>A closed outline measured along its length.</summary>
    private sealed class Track
    {
        private readonly PointF[] _points;
        /// <summary>The length up to each point, and all of it.</summary>
        private readonly float[] _upTo;
        public readonly float Length;

        public Track(PointF[] points)
        {
            _points = points;
            _upTo = new float[points.Length + 1];
            for (int i = 0; i < points.Length; i++) _upTo[i + 1] = _upTo[i] + Distance(points[i], points[(i + 1) % points.Length]);
            Length = Math.Max(_upTo[^1], 0.001f);
        }

        /// <summary>The point <paramref name="d"/> px along it, and its direction there.</summary>
        public (PointF P, PointF Along) At(float d)
        {
            d = Wrap(d);
            int i = Array.BinarySearch(_upTo, d);
            i = Math.Clamp(i < 0 ? ~i - 1 : i, 0, _points.Length - 1);
            var (a, b) = (_points[i], _points[(i + 1) % _points.Length]);
            float l = _upTo[i + 1] - _upTo[i];
            if (l <= 0f) return (a, new PointF(1, 0));
            float t = (d - _upTo[i]) / l;
            return (new PointF(a.X + (b.X - a.X) * t, a.Y + (b.Y - a.Y) * t), new PointF((b.X - a.X) / l, (b.Y - a.Y) / l));
        }

        private float Wrap(float d) => (d % Length + Length) % Length;

        /// <summary>The part from <paramref name="from"/> to <paramref name="to"/> px along it (past its end it goes on from the start; at most once round).</summary>
        public PointF[] Piece(float from, float to)
        {
            float a = Wrap(from), end = a + Math.Clamp(to - from, 0f, Length);
            var o = new List<PointF> { At(a).P };
            for (int k = 0; k < 2 * _points.Length; k++)
            {
                float d = _upTo[k % _points.Length] + (k < _points.Length ? 0f : Length);
                if (d > a && d < end) o.Add(_points[k % _points.Length]);
            }
            o.Add(At(end).P);
            return [.. o];
        }
    }

    /// <summary>
    /// What stands just off the edge (the phone's DialParts): a scale, all round a circle and along the far side of the
    /// others, and the far side's bow.
    /// </summary>
    internal sealed class DialParts
    {
        /// <summary>How far off the edge the bow is (dp); the scale starts just outside it. A smaller control than the other (dp) has no second hairline.</summary>
        private const float OffDp = 4.5f, InnerFromDp = 44f;
        private const int Samples = 240, MaxTicks = 400;

        private readonly Track _off;
        /// <summary>The far side's middle along the outline, and how far the bow reaches each way.</summary>
        private readonly float _far, _reach;

        /// <summary>Quads of the scale's marks: the short ones, and every fourth.</summary>
        public readonly List<PointF> Fine = [], Coarse = [];
        /// <summary>The whole bow.</summary>
        public readonly PointF[] Arc;
        /// <summary>The second hairline inside the edge.</summary>
        public readonly PointF[]? Inner;

        public DialParts(LookGeometry geo, TouchShape shape, int turn, float rounding)
        {
            float dp = geo.Dp, w = geo.W, h = geo.H;
            _off = new Track(Shape(shape, turn, rounding, w + 2 * OffDp * dp, h + 2 * OffDp * dp));
            if (geo.Short >= InnerFromDp * dp) Inner = Shape(shape, turn, rounding, w - 8 * dp, h - 8 * dp);
            var to = new PointF(geo.Facing.X * w, geo.Facing.Y * h);
            float best = float.MaxValue;
            for (int i = 0; i < Samples; i++)
            {
                float d = _off.Length * i / Samples, away = Distance(_off.At(d).P, to);
                if (away < best) (best, _far) = (away, d);
            }
            _reach = (geo.Facing.X == 0f ? w : h) * (shape == TouchShape.Segment ? 0.44f : 0.36f);
            Arc = Opened(1f);
            bool round = shape == TouchShape.Circle;
            float span = round ? _off.Length : 2 * _reach;
            // Five dp apart, a whole number of fours.
            int n = Math.Clamp((int)Math.Min(span / (5 * dp) / 4, MaxTicks / 4), 2, MaxTicks / 4) * 4;
            for (int i = 0; i < (round ? n : n + 1); i++)
            {
                var (p, t) = _off.At(_far - (round ? 0f : _reach) + span * i / n);
                float from = 1.5f * dp, end = from + (i % 4 == 0 ? 4f : 2f) * dp;
                // The outline runs clockwise (y down): outward is to its left.
                AddLine(i % 4 == 0 ? Coarse : Fine, new PointF(p.X + t.Y * from, p.Y - t.X * from), new PointF(p.X + t.Y * end, p.Y - t.X * end), dp);
            }
        }

        /// <summary>The bow opened by <paramref name="k"/> (0..1).</summary>
        public PointF[] Opened(float k) => k >= 1f && Arc != null ? Arc : _off.Piece(_far - _reach * k, _far + _reach * k);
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
        bool hollow = shape == TouchShape.Segment;
        for (int i = 0; i < n; i++)
        {
            var p = new PointF(corners[i].X, corners[i].Y);
            if (hollow && i >= n - 2)
            {
                // A segment's last two corners are its inner edge's ends, a curve toward its middle between them.
                if (i == n - 2) continue;
                var p0 = corners[i - 1];
                const float pull = (1 - ShapeOutline.SegmentHollow) / 2;
                AddCurve(o, new PointF(p0.X, p0.Y), new PointF((p0.X + p.X) * pull, (p0.Y + p.Y) * pull), p, HollowSteps);
                continue;
            }
            var (before, after) = (corners[(i + n - 1) % n], corners[(i + 1) % n]);
            float la = Distance(p, new PointF(before.X, before.Y)), lb = Distance(p, new PointF(after.X, after.Y));
            // Each corner is cut back along both sides, at most to their middles, and bridged by a curve.
            // Between a segment's ends its corners only stand for a curve.
            bool curve = hollow && i >= 2 && i <= n - 5;
            float cut = Math.Min(curve ? shortSide : shortSide / 2 * rounding, Math.Min(la, lb) / 2);
            if (cut <= 0f || la <= 0f || lb <= 0f)
            {
                o.Add(p);
                continue;
            }
            var from = new PointF(p.X + (before.X - p.X) / la * cut, p.Y + (before.Y - p.Y) / la * cut);
            var to = new PointF(p.X + (after.X - p.X) / lb * cut, p.Y + (after.Y - p.Y) / lb * cut);
            AddCurve(o, from, p, to, CornerSteps);
        }
        return [.. o];
    }

    private static void AddCurve(List<PointF> into, PointF from, PointF bend, PointF to, int steps)
    {
        for (int s = 0; s <= steps; s++)
        {
            float t = s / (float)steps, u = 1 - t;
            into.Add(new PointF(u * u * from.X + 2 * u * t * bend.X + t * t * to.X, u * u * from.Y + 2 * u * t * bend.Y + t * t * to.Y));
        }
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
            AddWithin(a, b, Dp);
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
                AddWithin(a, b, size);
            }
    }

    /// <summary>Adds what lies inside the edge of the line to the pattern.</summary>
    private void AddWithin(PointF a, PointF b, float width)
    {
        if (!_hollow)
        {
            if (CutToEdge(ref a, ref b)) AddLine(Pattern, a, b, width);
            return;
        }
        // A hollow edge can cut it in two: in and out by turns, from each crossing to the next.
        float dx = b.X - a.X, dy = b.Y - a.Y;
        var at = new List<float>();
        for (int i = 0; i < Edge.Length; i++)
        {
            var (p, q) = (Edge[i], Edge[(i + 1) % Edge.Length]);
            float sp = dx * (p.Y - a.Y) - dy * (p.X - a.X), sq = dx * (q.Y - a.Y) - dy * (q.X - a.X);
            if (sp >= 0f == sq >= 0f) continue;
            float k = sp / (sp - sq), x = p.X + (q.X - p.X) * k - a.X, y = p.Y + (q.Y - p.Y) * k - a.Y;
            at.Add((x * dx + y * dy) / (dx * dx + dy * dy));
        }
        at.Sort();
        for (int i = 0; i + 1 < at.Count; i += 2)
        {
            float t0 = Math.Max(at[i], 0f), t1 = Math.Min(at[i + 1], 1f);
            if (t1 > t0) AddLine(Pattern, new PointF(a.X + dx * t0, a.Y + dy * t0), new PointF(a.X + dx * t1, a.Y + dy * t1), width);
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
