using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Drawing.Text;
using System.Numerics;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tray;

internal enum TextAlign { Near, Center, Far }

/// <summary>
/// What the overlay drawings draw with: flat colours, lines, polygons, ellipses, text, clips and
/// transforms, in pixels. Two backends: <see cref="D2DCanvas"/> (the graphics card, Direct2D) and
/// <see cref="GdiCanvas"/> (the CPU, GDI+), used when the graphics card can't be used.
/// Push/Pop calls nest (last pushed, first popped), clips and transforms together.
/// </summary>
internal interface ICanvas
{
    void Clear(Color color);
    void FillPolygon(Color color, PointF[] points);
    /// <summary>Fills quads (each 4 points of <paramref name="quads"/> in turn) as one shape: where they overlap it is filled once.</summary>
    void FillQuads(Color color, List<PointF> quads);
    void DrawPolygon(Color color, float width, PointF[] points, bool dashed = false);
    void DrawLine(Color color, float width, PointF a, PointF b, bool round = false);
    /// <summary>An open polyline with round joins and round caps, or flat ones with <paramref name="flat"/>.</summary>
    void DrawLines(Color color, float width, PointF[] points, bool flat = false);
    /// <summary>
    /// Each of <paramref name="lines"/> as <see cref="DrawLines"/> (round). The canvas may keep the built
    /// shapes for this array and build them again only when <paramref name="stamp"/> changes, so the
    /// arrays must not change while the stamp stays the same.
    /// </summary>
    void DrawLinesSet(Color color, float width, PointF[][] lines, long stamp);
    void FillEllipse(Color color, RectangleF r);
    void DrawEllipse(Color color, float width, RectangleF r);
    void FillRectangle(Color color, RectangleF r);
    void DrawRectangle(Color color, float width, RectangleF r, bool dashed = false);
    /// <summary>A disk lit from <paramref name="litAt"/> (colour <paramref name="lit"/>) to <paramref name="body"/> at its rim.</summary>
    void FillBall(RectangleF r, PointF litAt, Color lit, Color body);
    /// <summary>A polygon filled from colour <paramref name="ca"/> at <paramref name="a"/> to <paramref name="cb"/> at <paramref name="b"/>, even across that way and past both ends.</summary>
    void FillGradient(PointF[] points, PointF a, PointF b, Color ca, Color cb);
    /// <summary>
    /// A polygon filled by its distance from <paramref name="middle"/>, of <paramref name="r"/>: <paramref name="ca"/> up to
    /// <paramref name="from"/>, <paramref name="cb"/> at <paramref name="mid"/>, <paramref name="cc"/> from 1 on.
    /// </summary>
    void FillRadial(PointF[] points, PointF middle, float r, Color ca, Color cb, Color cc, float from, float mid);
    /// <summary>
    /// A picture of <paramref name="w"/> × <paramref name="h"/> premultiplied BGRA pixels (rows top down) scaled
    /// smoothly into <paramref name="dest"/>. The canvas keeps its own copy for each <paramref name="pixels"/> array
    /// and copies the pixels again only when <paramref name="stamp"/> changes.
    /// </summary>
    void DrawPixels(RectangleF dest, int w, int h, int[] pixels, long stamp);
    void PushClip(PointF[] polygon);
    void PushClipEllipse(RectangleF r);
    void PushClipRect(RectangleF r);
    /// <summary>Applies <paramref name="m"/> before the current transform (as GDI+ MultiplyTransform).</summary>
    void PushTransform(Matrix3x2 m);
    /// <summary>Undoes the last PushClip* or PushTransform.</summary>
    void Pop();
    /// <summary>Text in <paramref name="r"/>, one line, cut at the box's edges.</summary>
    void DrawText(string text, float px, bool bold, Color color, RectangleF r, TextAlign h, TextAlign v, bool mono = false);
    SizeF MeasureText(string text, float px, bool bold, bool mono = false);
}

/// <summary>The CPU backend: GDI+ on a Graphics (premultiplied DIB of the layered window).</summary>
internal sealed class GdiCanvas : ICanvas
{
    private readonly Graphics _g;
    private readonly Stack<GraphicsState> _states = new();
    private readonly Dictionary<(float, bool, bool), Font> _fonts;

    public GdiCanvas(Graphics g, OverlayQuality quality, Dictionary<(float, bool, bool), Font> fonts)
    {
        _g = g;
        _fonts = fonts;
        g.CompositingMode = CompositingMode.SourceOver;
        switch (quality)
        {
            case OverlayQuality.Fast:
                g.SmoothingMode = SmoothingMode.None;
                g.TextRenderingHint = TextRenderingHint.SingleBitPerPixelGridFit;
                g.CompositingQuality = CompositingQuality.HighSpeed;
                g.PixelOffsetMode = PixelOffsetMode.HighSpeed;
                break;
            case OverlayQuality.Balanced:
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = TextRenderingHint.SingleBitPerPixelGridFit;
                g.CompositingQuality = CompositingQuality.HighSpeed;
                g.PixelOffsetMode = PixelOffsetMode.HighSpeed;
                break;
            default:
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = TextRenderingHint.AntiAlias;
                g.CompositingQuality = CompositingQuality.HighQuality;
                g.PixelOffsetMode = PixelOffsetMode.Default;
                break;
        }
    }

    public void Clear(Color color) => _g.Clear(color);

    public void FillPolygon(Color color, PointF[] points)
    {
        using var b = new SolidBrush(color);
        _g.FillPolygon(b, points);
    }

    public void FillQuads(Color color, List<PointF> quads)
    {
        if (quads.Count < 4 || color.A == 0) return;
        using var path = new GraphicsPath(FillMode.Winding);
        var q = new PointF[4];
        for (int i = 0; i + 3 < quads.Count; i += 4)
        {
            q[0] = quads[i]; q[1] = quads[i + 1]; q[2] = quads[i + 2]; q[3] = quads[i + 3];
            path.AddPolygon(q);
        }
        using var b = new SolidBrush(color);
        _g.FillPath(b, path);
    }

    public void DrawPolygon(Color color, float width, PointF[] points, bool dashed = false)
    {
        using var p = new Pen(color, width) { LineJoin = LineJoin.Round };
        if (dashed) p.DashStyle = DashStyle.Dash;
        _g.DrawPolygon(p, points);
    }

    public void DrawLine(Color color, float width, PointF a, PointF b, bool round = false)
    {
        using var p = new Pen(color, width);
        if (round) p.StartCap = p.EndCap = LineCap.Round;
        _g.DrawLine(p, a, b);
    }

    public void DrawLines(Color color, float width, PointF[] points, bool flat = false)
    {
        var cap = flat ? LineCap.Flat : LineCap.Round;
        using var p = new Pen(color, width) { StartCap = cap, EndCap = cap, LineJoin = LineJoin.Round };
        _g.DrawLines(p, points);
    }

    public void DrawLinesSet(Color color, float width, PointF[][] lines, long stamp)
    {
        foreach (var l in lines) DrawLines(color, width, l);
    }

    public void FillEllipse(Color color, RectangleF r)
    {
        using var b = new SolidBrush(color);
        _g.FillEllipse(b, r);
    }

    public void DrawEllipse(Color color, float width, RectangleF r)
    {
        using var p = new Pen(color, width);
        _g.DrawEllipse(p, r);
    }

    public void FillRectangle(Color color, RectangleF r)
    {
        using var b = new SolidBrush(color);
        _g.FillRectangle(b, r);
    }

    public void DrawRectangle(Color color, float width, RectangleF r, bool dashed = false)
    {
        using var p = new Pen(color, width);
        if (dashed) p.DashStyle = DashStyle.Dash;
        _g.DrawRectangle(p, r.X, r.Y, r.Width, r.Height);
    }

    public void FillBall(RectangleF r, PointF litAt, Color lit, Color body)
    {
        // GDI+ throws "out of memory" for a path gradient over next to nothing.
        if (r.Width < 1f || r.Height < 1f) return;
        using var path = new GraphicsPath();
        path.AddEllipse(r);
        using var brush = new PathGradientBrush(path) { CenterPoint = litAt, CenterColor = lit, SurroundColors = [body] };
        _g.FillPath(brush, path);
    }

    public void FillGradient(PointF[] points, PointF a, PointF b, Color ca, Color cb)
    {
        float dx = b.X - a.X, dy = b.Y - a.Y;
        if (points.Length < 3) return;
        // GDI+ refuses a gradient with no length.
        if (dx * dx + dy * dy < 0.25f)
        {
            FillPolygon(cb, points);
            return;
        }
        // Its gradient repeats past the ends: made as long as the polygon, with the colours held outside a..b.
        float len = dx * dx + dy * dy, min = -0.01f, max = 1.01f;
        foreach (var p in points)
        {
            float t = ((p.X - a.X) * dx + (p.Y - a.Y) * dy) / len;
            (min, max) = (Math.Min(min, t - 0.01f), Math.Max(max, t + 0.01f));
        }
        using var brush = new LinearGradientBrush(new PointF(a.X + dx * min, a.Y + dy * min), new PointF(a.X + dx * max, a.Y + dy * max), ca, cb)
        {
            InterpolationColors = new ColorBlend { Colors = [ca, ca, cb, cb], Positions = [0f, -min / (max - min), (1f - min) / (max - min), 1f] },
        };
        _g.FillPolygon(brush, points);
    }

    public void FillRadial(PointF[] points, PointF middle, float r, Color ca, Color cb, Color cc, float from, float mid)
    {
        if (points.Length < 3 || ca.A == 0 && cb.A == 0 && cc.A == 0) return;
        // GDI+ paints nothing outside the gradient's circle: made to reach past every point, the last colour held from r on.
        float reach = Math.Max(r, 1f);
        foreach (var p in points) reach = Math.Max(reach, MathF.Sqrt((p.X - middle.X) * (p.X - middle.X) + (p.Y - middle.Y) * (p.Y - middle.Y)));
        reach = reach * 1.05f + 1f;
        float k = Math.Max(r, 0.01f) / reach;
        using var path = new GraphicsPath();
        path.AddEllipse(middle.X - reach, middle.Y - reach, 2 * reach, 2 * reach);
        using var brush = new PathGradientBrush(path)
        {
            CenterPoint = middle,
            // From the circle (0) in to its middle (1).
            InterpolationColors = new ColorBlend { Colors = [cc, cc, cb, ca, ca], Positions = [0f, 1f - k, 1f - mid * k, 1f - from * k, 1f] },
        };
        _g.FillPolygon(brush, points);
    }

    private sealed class Picture { public Bitmap? Bitmap; public long Stamp = long.MinValue; }
    private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<int[], Picture> Pictures = new();

    public void DrawPixels(RectangleF dest, int w, int h, int[] pixels, long stamp)
    {
        var pic = Pictures.GetOrCreateValue(pixels);
        if (pic.Bitmap == null || pic.Bitmap.Width != w || pic.Bitmap.Height != h)
        {
            pic.Bitmap?.Dispose();
            pic.Bitmap = new Bitmap(w, h, PixelFormat.Format32bppPArgb);
            pic.Stamp = long.MinValue;
        }
        if (pic.Stamp != stamp)
        {
            var data = pic.Bitmap.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.WriteOnly, PixelFormat.Format32bppPArgb);
            try
            {
                for (int y = 0; y < h; y++) System.Runtime.InteropServices.Marshal.Copy(pixels, y * w, data.Scan0 + y * data.Stride, w);
            }
            finally { pic.Bitmap.UnlockBits(data); }
            pic.Stamp = stamp;
        }
        var mode = _g.InterpolationMode;
        var offset = _g.PixelOffsetMode;
        _g.InterpolationMode = InterpolationMode.Bilinear;
        _g.PixelOffsetMode = PixelOffsetMode.Half;
        using var attrs = new ImageAttributes();
        attrs.SetWrapMode(WrapMode.TileFlipXY);
        _g.DrawImage(pic.Bitmap, [dest.Location, new PointF(dest.Right, dest.Top), new PointF(dest.Left, dest.Bottom)],
            new RectangleF(0, 0, w, h), GraphicsUnit.Pixel, attrs);
        _g.InterpolationMode = mode;
        _g.PixelOffsetMode = offset;
    }

    public void PushClip(PointF[] polygon)
    {
        _states.Push(_g.Save());
        using var path = new GraphicsPath();
        path.AddPolygon(polygon);
        _g.SetClip(path, CombineMode.Intersect);
    }

    public void PushClipEllipse(RectangleF r)
    {
        _states.Push(_g.Save());
        using var path = new GraphicsPath();
        path.AddEllipse(r);
        _g.SetClip(path, CombineMode.Intersect);
    }

    public void PushClipRect(RectangleF r)
    {
        _states.Push(_g.Save());
        _g.SetClip(r, CombineMode.Intersect);
    }

    public void PushTransform(Matrix3x2 m)
    {
        _states.Push(_g.Save());
        using var gm = new Matrix(m.M11, m.M12, m.M21, m.M22, m.M31, m.M32);
        _g.MultiplyTransform(gm);
    }

    public void Pop()
    {
        if (_states.Count > 0) _g.Restore(_states.Pop());
    }

    private Font FontOf(float px, bool bold, bool mono)
    {
        px = MathF.Max(1f, MathF.Round(px * 4f) / 4f);
        if (_fonts.TryGetValue((px, bold, mono), out var f)) return f;
        if (_fonts.Count >= 32)
        {
            foreach (var old in _fonts.Values) old.Dispose();
            _fonts.Clear();
        }
        var style = bold ? FontStyle.Bold : FontStyle.Regular;
        return _fonts[(px, bold, mono)] = mono ? new Font("Consolas", px, style, GraphicsUnit.Pixel) : new Font(FontFamily.GenericSansSerif, px, style, GraphicsUnit.Pixel);
    }

    private static StringAlignment Align(TextAlign a) =>
        a == TextAlign.Near ? StringAlignment.Near : a == TextAlign.Far ? StringAlignment.Far : StringAlignment.Center;

    public void DrawText(string text, float px, bool bold, Color color, RectangleF r, TextAlign h, TextAlign v, bool mono = false)
    {
        using var fmt = new StringFormat
        {
            Alignment = Align(h),
            LineAlignment = Align(v),
            Trimming = StringTrimming.EllipsisCharacter,
            FormatFlags = StringFormatFlags.NoWrap,
        };
        using var b = new SolidBrush(color);
        _g.DrawString(text, FontOf(px, bold, mono), b, r, fmt);
    }

    public SizeF MeasureText(string text, float px, bool bold, bool mono = false) => _g.MeasureString(text, FontOf(px, bold, mono));
}
