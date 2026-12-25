using System.Drawing;
using System.Globalization;
using System.Numerics;
using System.Security.Cryptography;
using System.Text;

namespace GyroPhone.Tray.Tests;

/// <summary>
/// A canvas that draws nothing and writes down every call, one line each, numbers rounded to hundredths: two
/// drawings that make the same calls draw the same picture. Cache stamps (DrawLinesSet, DrawPixels) are left out,
/// and a picture's pixels are written as their hash.
/// </summary>
internal sealed class RecordingCanvas : ICanvas
{
    private readonly StringBuilder _log = new();

    public string Transcript => _log.ToString();

    private void Line(string call, params object[] args)
    {
        _log.Append(call);
        foreach (var a in args)
        {
            _log.Append(' ');
            Write(a);
        }
        _log.Append('\n');
    }

    private void Write(object a)
    {
        switch (a)
        {
            case Color c: _log.Append('#').Append(c.ToArgb().ToString("X8", CultureInfo.InvariantCulture)); break;
            case float f: _log.Append(Num(f)); break;
            case PointF p: _log.Append(Num(p.X)).Append(',').Append(Num(p.Y)); break;
            case RectangleF r: _log.Append('[').Append(Num(r.X)).Append(',').Append(Num(r.Y)).Append(' ').Append(Num(r.Width)).Append('x').Append(Num(r.Height)).Append(']'); break;
            case PointF[] pts:
                _log.Append('(');
                for (int i = 0; i < pts.Length; i++)
                {
                    if (i > 0) _log.Append(' ');
                    Write(pts[i]);
                }
                _log.Append(')');
                break;
            case IEnumerable<PointF> list: Write(list.ToArray()); break;
            case Matrix3x2 m: _log.Append('<').Append(string.Join(",", new[] { m.M11, m.M12, m.M21, m.M22, m.M31, m.M32 }.Select(Num))).Append('>'); break;
            case string s: _log.Append('"').Append(s).Append('"'); break;
            case IFormattable x: _log.Append(x.ToString(null, CultureInfo.InvariantCulture)); break;
            default: _log.Append(a); break;
        }
    }

    private static string Num(float f) => MathF.Round(f, 2) is var r && r == 0f ? "0" : r.ToString("0.##", CultureInfo.InvariantCulture);

    public void Clear(Color color) => Line(nameof(Clear), color);
    public void FillPolygon(Color color, PointF[] points) => Line(nameof(FillPolygon), color, points);
    public void FillQuads(Color color, List<PointF> quads) => Line(nameof(FillQuads), color, quads);
    public void DrawPolygon(Color color, float width, PointF[] points, bool dashed = false) => Line(nameof(DrawPolygon), color, width, points, dashed);
    public void DrawLine(Color color, float width, PointF a, PointF b, bool round = false) => Line(nameof(DrawLine), color, width, a, b, round);
    public void DrawLines(Color color, float width, PointF[] points, bool flat = false) => Line(nameof(DrawLines), color, width, points, flat);

    public void DrawLinesSet(Color color, float width, PointF[][] lines, long stamp)
    {
        Line(nameof(DrawLinesSet), color, width, lines.Length);
        foreach (var l in lines) Line(" line", l);
    }

    public void FillEllipse(Color color, RectangleF r) => Line(nameof(FillEllipse), color, r);
    public void DrawEllipse(Color color, float width, RectangleF r) => Line(nameof(DrawEllipse), color, width, r);
    public void FillRectangle(Color color, RectangleF r) => Line(nameof(FillRectangle), color, r);
    public void DrawRectangle(Color color, float width, RectangleF r, bool dashed = false) => Line(nameof(DrawRectangle), color, width, r, dashed);
    public void FillBall(RectangleF r, PointF litAt, Color lit, Color body) => Line(nameof(FillBall), r, litAt, lit, body);
    public void FillGradient(PointF[] points, PointF a, PointF b, Color ca, Color cb) => Line(nameof(FillGradient), points, a, b, ca, cb);
    public void FillRadial(PointF[] points, PointF middle, float r, Color ca, Color cb, Color cc, float from, float mid) => Line(nameof(FillRadial), points, middle, r, ca, cb, cc, from, mid);

    public void DrawPixels(RectangleF dest, int w, int h, int[] pixels, long stamp)
    {
        var bytes = new byte[pixels.Length * 4];
        Buffer.BlockCopy(pixels, 0, bytes, 0, bytes.Length);
        Line(nameof(DrawPixels), dest, w, h, Convert.ToHexString(SHA256.HashData(bytes))[..16]);
    }

    public void PushClip(PointF[] polygon) => Line(nameof(PushClip), polygon);
    public void PushClipEllipse(RectangleF r) => Line(nameof(PushClipEllipse), r);
    public void PushClipRect(RectangleF r) => Line(nameof(PushClipRect), r);
    public void PushTransform(Matrix3x2 m) => Line(nameof(PushTransform), m);
    public void Pop() => Line(nameof(Pop));
    public void DrawText(string text, float px, bool bold, Color color, RectangleF r, TextAlign h, TextAlign v, bool mono = false) => Line(nameof(DrawText), text, px, bold, color, r, h, mono ? $"{v} mono" : v);

    /// <summary>A fixed width per letter, so the layout around text doesn't depend on fonts.</summary>
    public SizeF MeasureText(string text, float px, bool bold, bool mono = false) => new(text.Length * px * (bold ? 0.6f : 0.55f), px * 1.2f);
}
