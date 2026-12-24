namespace GyroPhone.Protocol;

// The phone's enums of the same names, in its order: the wire carries their ordinals (overlay-looks-v1.json pins them).
public enum TouchShape : byte { Circle, Square, Pill, Hexagon, Octagon, Diamond, Arrow, Triangle, Shield, Slant, Chamfer, Segment }
public enum LookFill : byte { None, Solid, Linear, Radial, Edge, Scanlines, Hatch, Dots, Deep }
public enum LookOutline : byte { None, Solid, Brackets, Frame, Segmented, Ticks, Double, Gradient, Dashed, Dotted, Dial }
public enum LookDepth : byte { Flat, Raised, Sunken, Glass }
public enum PressEffect : byte { None, Ripple, Pulse, FillUp, Sweep, Sparks, Flash, Scan, LockOn, Charge, Arc }
public enum HoldEffect : byte { Steady, Breathe, Orbit, Ring }
public enum LabelStyle : byte { Plain, Tech }
public enum SliderFill : byte { Classic, Solid, Gradient, Gauge, Track, Wave, Segments, Neon }
public enum SliderHandle : byte { Line, Knob, None }

/// <summary>
/// How a control looks on the pad, every level resolved (the phone's ButtonLook). Colours are ARGB, null when the look
/// names none. Sizes in dp; fractions 0..1. <see cref="OwnTint"/>: <see cref="Main"/> is its own colour (null: plain
/// white lines); else a null <see cref="Main"/> is the app's accent.
/// </summary>
public sealed record OverlayLook
{
    public bool OwnTint { get; init; }
    public int? Main { get; init; }
    public int? Second { get; init; }
    public int? OutlineColor { get; init; }
    public int? PressColor { get; init; }
    public int? LabelColor { get; init; }
    public int? SliderColor { get; init; }
    public int? SliderColor2 { get; init; }
    public LookFill Fill { get; init; }
    public float FillAlpha { get; init; } = 1f;
    public int FillAngle { get; init; } = 90;
    public LookOutline Outline { get; init; } = LookOutline.Solid;
    public float OutlineWidth { get; init; } = 2f;
    public float Rounding { get; init; }
    public LookDepth Depth { get; init; }
    public float DepthAmount { get; init; } = 0.5f;
    public float Glow { get; init; }
    public PressEffect Press { get; init; }
    public int PressMs { get; init; } = 260;
    public float PressGlow { get; init; }
    public float Sink { get; init; }
    public HoldEffect Hold { get; init; }
    public LabelStyle Label { get; init; }
    public float LabelScale { get; init; } = 1f;
    public bool LabelBold { get; init; }
    public SliderFill Slider { get; init; }
    public SliderHandle Handle { get; init; }
    public bool SliderTicks { get; init; } = true;
}

/// <summary>A control's shape, its quarter turns, and its look.</summary>
public sealed record OverlaySkin(TouchShape Shape, int Turn, OverlayLook Look);

/// <summary>
/// The looks' part of a layout blob, after its controls (the phone's OverlayLooks has its bytes). An older phone sends
/// none; what this PC doesn't know in it (a newer version, a new shape or fill) is drawn as the closest thing it does.
/// </summary>
public static class OverlayLooks
{
    public const byte Section = 0x4C;
    private const byte Version = 1;
    private const byte NoLook = 0xFF;
    /// <summary>A look's bytes before its colours.</summary>
    private const int LookHead = 21;

    private const int Bold = 1, Ticks = 2, Own = 4, ColorsFrom = 3;

    /// <summary>
    /// The looks at the end of a layout blob for its <paramref name="count"/> controls, or null when there are none or
    /// they don't read: the layout itself still counts, drawn without them.
    /// </summary>
    public static (float Dp, int Accent, OverlaySkin?[] Skins)? Decode(ReadOnlySpan<byte> b, int count)
    {
        if (b.Length < 9 || b[0] != Section || b[1] != Version) return null;
        float dp = Le.U16(b, 2) / 100f;
        int accent = (int)Le.U32(b, 4);
        var looks = new OverlayLook[b[8]];
        int p = 9;
        for (int i = 0; i < looks.Length; i++)
        {
            if (p >= b.Length) return null;
            int n = b[p++];
            if (p + n > b.Length || DecodeLook(b.Slice(p, n)) is not { } look) return null;
            looks[i] = look;
            p += n;
        }
        if (dp <= 0f || p + 2 * count > b.Length) return null;
        var skins = new OverlaySkin?[count];
        for (int i = 0; i < count; i++, p += 2)
        {
            if (b[p + 1] == NoLook || b[p + 1] >= looks.Length) continue;
            skins[i] = new OverlaySkin(Known((TouchShape)(b[p] & 63), TouchShape.Square), b[p] >> 6, looks[b[p + 1]]);
        }
        return (dp, accent, skins);
    }

    private static T Known<T>(T v, T otherwise) where T : struct, Enum => Enum.IsDefined(v) ? v : otherwise;

    private static OverlayLook? DecodeLook(ReadOnlySpan<byte> b)
    {
        if (b.Length < LookHead) return null;
        int flags = Le.U16(b, 0);
        var colors = new int?[7];
        int p = LookHead;
        for (int i = 0; i < colors.Length; i++)
        {
            if ((flags & (1 << (ColorsFrom + i))) == 0) continue;
            if (p + 4 > b.Length) return null;
            colors[i] = (int)Le.U32(b, p);
            p += 4;
        }
        return new OverlayLook
        {
            OwnTint = (flags & Own) != 0,
            LabelBold = (flags & Bold) != 0,
            SliderTicks = (flags & Ticks) != 0,
            Fill = Known((LookFill)b[2], LookFill.Solid),
            Outline = Known((LookOutline)b[3], LookOutline.Solid),
            Depth = Known((LookDepth)b[4], LookDepth.Flat),
            Press = Known((PressEffect)b[5], PressEffect.None),
            Hold = Known((HoldEffect)b[6], HoldEffect.Steady),
            Label = Known((LabelStyle)b[7], LabelStyle.Plain),
            Slider = Known((SliderFill)b[8], SliderFill.Solid),
            Handle = Known((SliderHandle)b[9], SliderHandle.Line),
            FillAlpha = b[10] / 255f,
            Rounding = b[11] / 255f,
            DepthAmount = b[12] / 255f,
            Glow = b[13] / 255f,
            PressGlow = b[14] / 255f,
            Sink = b[15] / 255f,
            FillAngle = Le.U16(b, 16),
            OutlineWidth = b[18] / 20f,
            PressMs = Math.Max(1, (int)b[19]) * 10,
            LabelScale = Math.Max(b[20] / 100f, 0.1f),
            Main = colors[0], Second = colors[1], OutlineColor = colors[2], PressColor = colors[3],
            LabelColor = colors[4], SliderColor = colors[5], SliderColor2 = colors[6],
        };
    }
}

/// <summary>
/// The corners of the shapes with straight sides (the phone's ShapeOutline; overlay-looks-v1.json checks both). All
/// convex, clockwise from the top; a segment's inner edge, its last side, is drawn hollow (<see cref="SegmentHollow"/>). Each corner is four numbers: its place in -1..1 of the shape's rectangle (x, y),
/// then how far it is moved from there (x, y) in half short sides, so a cut corner keeps its 45° however long it is.
/// </summary>
public static class ShapeOutline
{
    private const int Stride = 4;
    private const float Cut = 0.58f, Chamfer = 0.5f, Lean = 0.55f;

    private const float SegmentInner = 0.42f;
    /// <summary>How far toward the shape's middle the curve of a segment's inner edge is pulled.</summary>
    public const float SegmentHollow = 0.7f;

    /// <summary>Pointing up; empty for the shapes with no corners of their own.</summary>
    private static float[] Upright(TouchShape shape) => shape switch
    {
        TouchShape.Hexagon => [-1, -1, 0.5f, 0, 1, -1, -0.5f, 0, 1, 0, 0, 0, 1, 1, -0.5f, 0, -1, 1, 0.5f, 0, -1, 0, 0, 0],
        TouchShape.Octagon =>
        [
            -1, -1, Cut, 0, 1, -1, -Cut, 0, 1, -1, 0, Cut, 1, 1, 0, -Cut,
            1, 1, -Cut, 0, -1, 1, Cut, 0, -1, 1, 0, -Cut, -1, -1, 0, Cut,
        ],
        TouchShape.Diamond => [0, -1, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, -1, 0, 0, 0],
        TouchShape.Arrow => [0, -1, 0, 0, 1, -1, 0, 0.7f, 1, 1, 0, 0, -1, 1, 0, 0, -1, -1, 0, 0.7f],
        TouchShape.Triangle => [0, -1, 0, 0, 1, 1, 0, 0, -1, 1, 0, 0],
        TouchShape.Shield => [-1, -1, 0, 0, 1, -1, 0, 0, 1, 0.2f, 0, 0, 0.55f, 0.75f, 0, 0, 0, 1, 0, 0, -0.55f, 0.75f, 0, 0, -1, 0.2f, 0, 0],
        TouchShape.Slant => [-1, -1, Lean, 0, 1, -1, 0, 0, 1, 1, -Lean, 0, -1, 1, 0, 0],
        TouchShape.Chamfer =>
        [
            -1, -1, Chamfer, 0, 1, -1, 0, 0, 1, 1, 0, -Chamfer, 1, 1, -Chamfer, 0, -1, 1, 0, 0, -1, -1, 0, Chamfer,
        ],
        TouchShape.Segment =>
        [
            -0.94f, -0.046f, 0, 0, -0.909f, -0.334f, 0, 0, -0.598f, -0.733f, 0, 0, -0.294f, -0.938f, 0, 0, 0, -1, 0, 0,
            0.294f, -0.938f, 0, 0, 0.598f, -0.733f, 0, 0, 0.909f, -0.334f, 0, 0, 0.94f, -0.046f, 0, 0,
            SegmentInner, 1, 0, 0, -SegmentInner, 1, 0, 0,
        ],
        _ => [],
    };

    /// <summary>The shapes that can be turned.</summary>
    public static bool Turns(TouchShape s) => s is not (TouchShape.Circle or TouchShape.Square or TouchShape.Pill or TouchShape.Octagon or TouchShape.Diamond);

    /// <summary><paramref name="shape"/>'s corners after <paramref name="turn"/> quarter turns, from its middle, for a box of 2 <paramref name="half"/> × 2 <paramref name="halfH"/>; empty when it has none of its own.</summary>
    public static (float X, float Y)[] Corners(TouchShape shape, int turn, float half, float halfH)
    {
        var p = Upright(shape);
        for (int t = Turns(shape) ? turn & 3 : 0; t > 0; t--)
            for (int i = 0; i < p.Length; i += 2) (p[i], p[i + 1]) = (-p[i + 1], p[i]);
        float s = Math.Min(half, halfH);
        var corners = new (float X, float Y)[p.Length / Stride];
        for (int i = 0; i < corners.Length; i++)
        {
            int c = i * Stride;
            corners[i] = (p[c] * half + p[c + 2] * s, p[c + 1] * halfH + p[c + 3] * s);
        }
        return corners;
    }
}
