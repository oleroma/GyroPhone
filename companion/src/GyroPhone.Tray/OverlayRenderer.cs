using System.Drawing;
using System.Numerics;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using GyroPhone.Host;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;

namespace GyroPhone.Tray;

/// <summary>What one overlay picture shows.</summary>
internal sealed class OverlayScene
{
    public readonly OverlayFrame Frame = new();
    /// <summary>How long ago <see cref="Frame"/> came (us), or -1 when none came.</summary>
    public long FrameAgeUs = -1;
    public OverlayLayout? Layout;
    /// <summary>The pad's button frames and bars (phone only), or null.</summary>
    public OverlayMarks? Marks;
    /// <summary>The turning speeds now and the highest since a curve frame showed (yaw, pitch, roll, the whole phone; deg/s, -1 none), for curve frames.</summary>
    public readonly float[] CurveSpeeds = [-1f, -1f, -1f, -1f];
    public readonly float[] CurvePeaks = new float[4];
    /// <summary>The Keys overlay's rows (Keys only), or null.</summary>
    public KeysBoard? Keys;
    public bool Connected;
    /// <summary>Moving and resizing (Edit): a frame shows the window's edges.</summary>
    public bool Arranging;
    /// <summary>The window picked in Edit: a solid frame instead of a dashed one.</summary>
    public bool Selected;
    /// <summary>The window's name, shown while arranging.</summary>
    public string Title = "";
    /// <summary>The fingers' trails (phone, with Finger trails on), and the time to fade them by (ms).</summary>
    public FingerTrails? Trails;
    /// <summary>The laser pointer's trail and paint (laser pointer only).</summary>
    public LaserTrace? Laser;
    public long NowTicks;
    /// <summary>Set by the last picture: something in it still moves on its own (the real look's springs), so draw again.</summary>
    public bool Animating;
    /// <summary>The laser pointer's fire output is held now (the rifle's muzzle flash).</summary>
    public bool Firing;
    /// <summary>The laser pointer's Aim display now, eased (0 .. 1): the crosshair shrinks and the rifle shoulders by it.</summary>
    public float Aim;
    /// <summary>The crosshair's fire kick now (CrosshairKick.State.Value).</summary>
    public float Kick;
    /// <summary>When the last Fire display shot was (CrosshairKick.State.ShotAt, ms), for its muzzle flash; −1 none.</summary>
    public long ShotAt = -1;
    /// <summary>How far the gun is lowered now (0 up .. 1 lowered when idle).</summary>
    public float Lower;
    /// <summary>Simulate spread: where the last shot landed, right and up of the aim point (radians); the crosshair and gun kick toward it.</summary>
    public float SpreadX, SpreadY;
    /// <summary>Hip fire now (0 .. 1, eased): firing without aiming, the gun pulled back toward you (times GunHipPull).</summary>
    public float Hip;
    /// <summary>This window's drawing buffers (drawn by one thread at a time, under the window's render lock).</summary>
    public readonly DrawBuffers Buffers = new();
    /// <summary>The FPS overlay: the game's frames, its name, and whether they are watched.</summary>
    public GyroPhone.Host.Perf.FrameView? Fps;
    /// <summary>The Speed graph's speeds (Speed graph only).</summary>
    public GyroPhone.Host.SpeedTrace? Speeds;
    public string? FpsGame;
    public GyroPhone.Host.Perf.FrameWatchState FpsState;
    /// <summary>FPS, Connection and System overlays: while Diagnostics records what it shows, how long it has been on (its recording dot, "● 4:12"), else null.</summary>
    public GyroPhone.Host.Perf.RecordingView? Recording;
    /// <summary>The Connection overlay: the link's last 60 seconds, oldest first.</summary>
    public IReadOnlyList<GyroPhone.Host.Perf.LinkSecond>? Link;
    /// <summary>The Connection and System overlays: the newest second their graphs show (<see cref="GyroPhone.Host.Perf.SecondGrid"/>).</summary>
    public long GridSecond;
    /// <summary>The System overlay: the PC's last 60 seconds of load.</summary>
    public GyroPhone.Host.Perf.SystemView? SystemLoad;
}

/// <summary>
/// One window's drawing buffers, made once and filled in place every picture, so drawing makes no new
/// arrays or lists per frame: point arrays of exact lengths (each filled, then drawn, before it is
/// filled again), and the shapes that only change with the layout or the window's size, kept until they do.
/// </summary>
internal sealed class DrawBuffers
{
    /// <summary><paramref name="a"/>, made again only when it isn't <paramref name="n"/> long.</summary>
    public static PointF[] Sized(ref PointF[]? a, int n) => a != null && a.Length == n ? a : a = new PointF[n];

    public PointF[]? Front, Back, Quad, Island, Screen, Knob, Dot, Corner, Arc, GraphLine, GraphBackPoly;
    /// <summary>The Speed graph's buckets, read from <see cref="GyroPhone.Host.SpeedTrace"/>.</summary>
    public readonly float[] Yaw = new float[GyroPhone.Host.SpeedTrace.Capacity], Pitch = new float[GyroPhone.Host.SpeedTrace.Capacity], Roll = new float[GyroPhone.Host.SpeedTrace.Capacity];
    public readonly bool[] Held = new bool[GyroPhone.Host.SpeedTrace.Capacity];
    public readonly Rounded GraphBack = new();
    public readonly (float X, float Y)[] Round24 = new (float, float)[24], Round16 = new (float, float)[16];
    public readonly List<(float X, float Y)> ClipOut = new(64), ClipScratch = new(64);
    public readonly Rounded Outline = new(), IslandShape = new(), ScreenShape = new(), ScreenInset = new();
    /// <summary>The 3D phone's screen picture on the card (<see cref="Gpu3D"/>), and the canvas its body is listed with.</summary>
    public Gpu3D.Panel? ScreenPanel;
    public FlatCanvas? Flat;
    /// <summary>How lit each control with a look is.</summary>
    public readonly LookLights Lights = new();
    /// <summary>The real look's models and springs (<see cref="RealLook.State"/>).</summary>
    public object? Real;

    /// <summary>A rounded rectangle (<see cref="OverlayRenderer.RoundedRect"/>) made again only when its size changes.</summary>
    public sealed class Rounded
    {
        private float _w = float.NaN, _h, _r;
        private int _seg;
        private (float X, float Y)[] _pts = [];

        public (float X, float Y)[] Get(float w, float h, float r, int seg)
        {
            if (w != _w || h != _h || r != _r || seg != _seg)
            {
                (_w, _h, _r, _seg) = (w, h, r, seg);
                _pts = OverlayRenderer.RoundedRect(w, h, r, seg);
            }
            return _pts;
        }
    }

    // The screen's outline in pad coordinates (u right, v down), for cutting controls to it.
    private (float X, float Y)[]? _uvFrom;
    private float _uvW, _uvH;
    private (float X, float Y)[] _uv = [];

    /// <summary>The inset screen outline <paramref name="inset"/> (pad units of a <paramref name="sw"/> × <paramref name="sh"/> screen) in pad coordinates.</summary>
    public (float X, float Y)[] ScreenUv(float sw, float sh, float inset)
    {
        var rr = ScreenInset.Get(sw - 2 * inset, sh - 2 * inset, Math.Max(0f, Math.Min(sw, sh) * 0.09f - inset), 6);
        if (!ReferenceEquals(rr, _uvFrom) || sw != _uvW || sh != _uvH)
        {
            _uv = new (float, float)[rr.Length];
            for (int i = 0; i < rr.Length; i++) _uv[i] = (rr[i].X / sw + 0.5f, 0.5f - rr[i].Y / sh);
            (_uvFrom, _uvW, _uvH) = (rr, sw, sh);
        }
        return _uv;
    }

    // Each control's shape cut to the screen (pad coordinates; null: nothing left), and its projected points.
    private OverlayLayout? _cutLayout;
    private (float X, float Y)[]? _cutClip;
    private float _cutW, _cutH;
    public (float X, float Y)[]?[] Cuts = [];
    public PointF[]?[] Controls = [];
    /// <summary>What each control with a look is drawn from, made with <see cref="Cuts"/>; null for the others.</summary>
    public LookParts?[] Looks = [];

    /// <summary>A control's look as drawn (a stick's: its base's), its colours and shapes, and a styled stick's cap or a Deep one's hub.</summary>
    public sealed record LookParts(OverlayLook Look, LookDrawing.Colors Colors, LookGeometry Body, LookGeometry? Cap, LookDrawing.DeepStick? Deep);

    private static LookParts LookOf(OverlayLayout layout, OverlayControl c, float pxW, float pxH)
    {
        var skin = c.Skin!;
        var colors = new LookDrawing.Colors(skin.Look, layout.Accent);
        float w = c.W * pxW, h = c.H * pxH;
        bool stick = c.Kind == OverlayControlKind.Stick, deep = skin.Look.Fill == LookFill.Deep;
        var look = stick ? LookDrawing.Well(skin.Look, colors.Styled) : skin.Look;
        return new LookParts(look, colors, new LookGeometry(skin.Shape, skin.Turn, look, w, h, layout.Dp),
            stick && colors.Styled && !deep ? LookDrawing.CapGeometry(skin.Look, Math.Min(w, h), layout.Dp) : null,
            stick && deep ? new LookDrawing.DeepStick(Math.Min(w, h), layout.Dp) : null);
    }

    /// <summary>Each control's outline in <paramref name="layout"/> cut to <paramref name="clip"/>: made again only when the layout or the screen's outline changes.</summary>
    public (float X, float Y)[]?[] ControlCuts(OverlayLayout layout, float pxW, float pxH, (float X, float Y)[] clip)
    {
        if (ReferenceEquals(layout, _cutLayout) && ReferenceEquals(clip, _cutClip) && pxW == _cutW && pxH == _cutH && Cuts.Length == layout.Controls.Count)
            return Cuts;
        var cuts = new (float X, float Y)[]?[layout.Controls.Count];
        var looks = new LookParts?[cuts.Length];
        for (int i = 0; i < cuts.Length; i++)
        {
            var c = layout.Controls[i];
            var shape = c.Skin != null ? OverlayRenderer.EdgeOf(looks[i] = LookOf(layout, c, pxW, pxH), c, pxW, pxH) : c.Round ? OverlayRenderer.Ellipse(c.X, c.Y, c.W / 2, c.H / 2, 32) : OverlayRenderer.RoundedBox(c, pxW, pxH);
            var cut = OverlayRenderer.ClipConvex(shape, clip);
            cuts[i] = cut.Length < 3 ? null : cut;
        }
        (Cuts, Looks, Controls) = (cuts, looks, new PointF[]?[cuts.Length]);
        (_cutLayout, _cutClip, _cutW, _cutH) = (layout, clip, pxW, pxH);
        return Cuts;
    }

    /// <summary>The laser pointer's 15° grid as window points (near or far half), made again only when its lines, place or size change.</summary>
    public sealed class GridPoints
    {
        public object? Lines;
        public float Cx, Cy, R;
        public bool Perspective;
        public PointF[][] Points = [];
        public long Stamp;
    }

    public readonly GridPoints GridFront = new(), GridBack = new();

    // The grid turned with the sphere (Sphere turns), for the pose it was made for.
    private readonly float[] _turnedFor = new float[9];
    private bool _turnedAxon, _turnedMade;
    private (List<(float X, float Y)[]> Front, List<(float X, float Y)[]> Back) _turned;

    /// <summary><see cref="LaserTrace.GridFor"/>, made again only when the pose it turns with changes.</summary>
    public (List<(float X, float Y)[]> Front, List<(float X, float Y)[]> Back) GridFor(bool axon, float[]? turned)
    {
        if (turned == null) return LaserTrace.GridFor(axon);
        if (!_turnedMade || axon != _turnedAxon || !turned.AsSpan().SequenceEqual(_turnedFor))
        {
            _turned = LaserTrace.GridFor(axon, turned);
            turned.AsSpan(0, 9).CopyTo(_turnedFor);
            (_turnedAxon, _turnedMade) = (axon, true);
        }
        return _turned;
    }
}

/// <summary>
/// Draws an overlay window: its background (and its edges while arranging), then what it shows. The
/// phone: a rounded slab in perspective, turned by its pose, seen from the player's side, with the
/// layout on its screen: each control's outline and label, lit while pressed or latched, stick
/// knobs where the thumb holds them, finger dots and trails. The other kinds: <see cref="ShapeDrawing"/>,
/// <see cref="DialDrawing"/>. Plain GDI+ (every point projected), no 3D library.
/// </summary>
internal static partial class OverlayRenderer
{
    private static readonly Color Idle = Color.FromArgb(0x66, 255, 255, 255);

    /// <summary>Camera distance, in slab units (the slab's long side is about 2.2).</summary>
    private const float CameraZ = 5.5f;
    private const float Thickness = 0.09f;
    private const float Bezel = 0.035f;
    /// <summary>Label size as a fraction of the screen's short side (about 14 sp on the phone).</summary>
    private const float LabelSize = 0.04f;

    // Light from the upper left, toward the screen.
    private static readonly (float X, float Y, float Z) Light = Normalize(-0.35f, 0.55f, 1f);

    public static void Draw(ICanvas g, Size size, OverlayScene scene, OverlaySettings settings)
    {
        scene.Animating = false;
        switch (settings.Background)
        {
            case OverlayBackground.Green: g.Clear(Color.FromArgb(0, 255, 0)); break;
            case OverlayBackground.Dark: g.Clear(Color.FromArgb(0x18, 0x1A, 0x1E)); break;
            default: g.Clear(Color.Transparent); break;
        }
        // Edit: a dim wash under the picture, and the frame and caption over it (a stat overlay's panel never hides them).
        if (scene.Arranging) g.FillRectangle(Color.FromArgb(70, 20, 22, 26), new RectangleF(0, 0, size.Width, size.Height));
        DrawContent(g, size, scene, settings);
        if (scene.Arranging) DrawEditFrame(g, size, scene);
    }

    /// <summary>Edit's frame round the window (solid amber when picked) and its caption, drawn over everything the overlay shows.</summary>
    private static void DrawEditFrame(ICanvas g, Size size, OverlayScene scene)
    {
        // Picked: solid amber (as the phone's edit selection); the others dashed blue.
        var edge = scene.Selected ? Color.FromArgb(240, 255, 183, 77) : Color.FromArgb(200, 124, 196, 255);
        g.DrawRectangle(edge, scene.Selected ? 3 : 2, new RectangleF(1.5f, 1.5f, size.Width - 3, size.Height - 3), dashed: !scene.Selected);
        var corner = DrawBuffers.Sized(ref scene.Buffers.Corner, 3);
        corner[0] = new(size.Width - 2, size.Height - 18);
        corner[1] = new(size.Width - 2, size.Height - 2);
        corner[2] = new(size.Width - 18, size.Height - 2);
        g.FillPolygon(edge, corner);
        var name = scene.Title.Length > 0 ? scene.Title + " · " : "";
        g.DrawText(scene.Selected ? $"{name}drag to move · click to pick the one under it" : $"{name}click to pick · drag to move",
            11f, false, Color.FromArgb(230, 255, 255, 255), new RectangleF(0, size.Height - 17, size.Width, 16), TextAlign.Center, TextAlign.Near);
    }

    /// <summary>What the overlay shows: a stat panel, or the phone's pose in its kind's look.</summary>
    private static void DrawContent(ICanvas g, Size size, OverlayScene scene, OverlaySettings settings)
    {
        // The same area with Edit on or off, so nothing changes size when it's toggled (the caption lies over it).
        var whole = new RectangleF(0, 0, size.Width, size.Height);
        switch (settings.Kind)
        {
            case OverlayKind.Fps: FpsDrawing.Draw(g, whole, scene, settings); return;
            case OverlayKind.Link: LinkDrawing.Draw(g, whole, scene, settings); return;
            case OverlayKind.System: SystemDrawing.Draw(g, whole, scene, settings); return;
            case OverlayKind.Keys: KeysDrawing.Draw(g, whole, scene, settings); return;
            default: DrawPose(g, whole, scene, settings); return;
        }
    }

    /// <summary>The phone's pose in the overlay's look, with a note under it while there is no phone or no data.</summary>
    private static void DrawPose(ICanvas g, RectangleF area, OverlayScene scene, OverlaySettings settings)
    {
        bool live = scene.Connected && scene.FrameAgeUs is >= 0 and < 1_500_000;
        var raw = live ? Shown(scene.Frame, settings) : (1f, 0f, 0f, 0f);
        var m = Matrix3(raw);
        // Axonometric: seen from 30° round and 30° above, with the world's axes, as the laser pointer is.
        bool axon = settings.Axonometric && settings.Kind is OverlayKind.Phone or OverlayKind.Shape;
        if (axon) m = LaserTrace.Axonometric(m);
        string? note = !scene.Connected ? "Waiting for the phone" : !live ? "Waiting for the phone's data" : null;
        var pose = new PosePicture(g, area, scene, settings, live, m);
        switch (settings.Kind)
        {
            case OverlayKind.Phone:
                // The phone writes its own note on its screen.
                if (axon) WorldAxes(g, area, false, 0.62f);
                DrawPhone(pose, axon ? 0.8f : 1f);
                if (axon) WorldAxes(g, area, true, 0.62f);
                return;
            case OverlayKind.Shape: DrawShape(pose, axon); break;
            case OverlayKind.Horizon: DialDrawing.DrawHorizon(g, area, settings, m, m); break;
            case OverlayKind.Laser: DrawLaser(pose); break;
            case OverlayKind.Ring: GaugeDrawing.DrawRing(g, area, settings, live ? scene.Frame.Axes : 0, scene.Buffers); break;
            case OverlayKind.Graph: GaugeDrawing.DrawGraph(g, area, settings, scene.Speeds, scene.Buffers); break;
            default: DialDrawing.DrawDisk(g, area, settings, m, m); break;
        }
        if (note != null) DrawNote(g, area, note);
    }

    /// <summary>
    /// One picture of the phone's pose: the canvas <paramref name="G"/>, the <paramref name="Area"/> it fills, the scene
    /// and settings it shows, whether the phone is <paramref name="Live"/>, and its turn <paramref name="M"/> as drawn.
    /// </summary>
    private readonly record struct PosePicture(ICanvas G, RectangleF Area, OverlayScene Scene, OverlaySettings Settings, bool Live, float[] M);

    /// <summary>The shape; axonometric, drawn smaller, as the world's axes poke out of it.</summary>
    private static void DrawShape(in PosePicture p, bool axon)
    {
        var (g, area, scene, settings, live, m) = p;
        int axes = live ? scene.Frame.Axes : 0;
        if (!axon)
        {
            ShapeDrawing.Draw(g, area, settings, m, axes);
            return;
        }
        var inner = RectangleF.Inflate(area, -area.Width * 0.09f, -area.Height * 0.09f);
        WorldAxes(g, area, false, 0.5f);
        ShapeDrawing.Draw(g, inner, settings, m, axes);
        WorldAxes(g, area, true, 0.5f);
    }

    /// <summary>The laser pointer, posed as it aims; the crosshair and gun kick toward where the shot landed and spring back with the kick.</summary>
    private static void DrawLaser(in PosePicture p)
    {
        var (g, area, scene, settings, live, m) = p;
        var aimed = LaserDrawing.Aimed(m, settings);
        if (live && (settings.LaserCrosshair || settings.LaserRifle) && scene.ShotAt >= 0 && scene.Kick != 0f && (scene.SpreadX != 0f || scene.SpreadY != 0f))
        {
            var b = LaserTrace.Beam(aimed);
            aimed = LaserTrace.TurnToward(aimed, b, LaserTrace.ShotPoint(aimed, b, scene.SpreadX, scene.SpreadY), Math.Clamp(scene.Kick, -0.5f, 1.5f));
        }
        var state = new LaserDrawing.State(scene.Laser, scene.NowTicks, live && scene.Frame.RatchetHeld, live ? scene.Frame.PoseActive : 0, live ? scene.Aim : 0f,
            live ? scene.Kick : 0f, live ? scene.ShotAt : -1, live ? scene.Lower : 0f, live ? scene.Hip * Math.Clamp(settings.GunHipPull, 0f, 1f) : 0f);
        LaserDrawing.Draw(g, area, settings, aimed, state, m, scene.Buffers);
    }

    // By turn, as the gimbal's rings: right is the pitch axis (green), up roll (blue), toward you yaw (red).
    private static readonly Color[] WorldAxisColors = [Color.FromArgb(0xFF, 0x5A, 0xDB, 0x6E), Color.FromArgb(0xFF, 0x5A, 0xA8, 0xFF), Color.FromArgb(0xFF, 0xFF, 0x5A, 0x5A)];

    /// <summary>
    /// The world's axes in the axonometric view (pitch right green, roll up blue, yaw toward you red), reaching
    /// <paramref name="reach"/> of the area's shorter side from its centre: the halves behind the
    /// middle (<paramref name="front"/> false) or in front of it.
    /// </summary>
    private static void WorldAxes(ICanvas g, RectangleF area, bool front, float reach)
    {
        float len = Math.Min(area.Width, area.Height) * reach;
        var c = new PointF(area.X + area.Width / 2f, area.Y + area.Height / 2f);
        float w = Math.Clamp(len * 0.012f, 1f, 3f);
        for (int i = 0; i < 3; i++)
            for (int sign = 1; sign >= -1; sign -= 2)
            {
                var v = LaserTrace.ToView(i == 0 ? sign : 0, i == 1 ? sign : 0, i == 2 ? sign : 0);
                if (v.Z > 0f != front) continue;
                var col = Color.FromArgb(sign > 0 ? 230 : 90, WorldAxisColors[i]);
                var p = new PointF(c.X + v.X * len, c.Y - v.Y * len);
                g.DrawLine(col, w, c, p, round: true);
                if (sign > 0) g.FillEllipse(col, new RectangleF(p.X - w * 2, p.Y - w * 2, w * 4, w * 4));
            }
    }

    /// <summary>A short line under the drawing (no phone or no data).</summary>
    private static void DrawNote(ICanvas g, RectangleF area, string text)
    {
        float px = Math.Max(9f, area.Height * 0.045f);
        var r = new RectangleF(area.X, area.Y, area.Width, area.Height - 4);
        g.DrawText(text, px, true, Color.FromArgb(160, 0, 0, 0), new RectangleF(r.X + 1, r.Y + 1, r.Width, r.Height), TextAlign.Center, TextAlign.Far);
        g.DrawText(text, px, true, Color.FromArgb(230, 255, 255, 255), r, TextAlign.Center, TextAlign.Far);
    }

    // A phone drawing the card can't do (FlatCanvas threw): phones are drawn on the CPU from then on.
    private static bool PhoneOnCpu;

    /// <summary>What the 3D phone's screen shows now, to draw its picture again only when that changes.</summary>
    internal static object ScreenKey(OverlayScene scene, OverlaySettings s, bool live, int tw, int th)
    {
        var f = scene.Frame;
        var h = new HashCode();
        h.Add(tw); h.Add(th); h.Add(live); h.Add(scene.Connected);
        h.Add(s.Color("screen")); h.Add(s.Color("lit")); h.Add(s.Color("latched")); h.Add(s.Color("fingers")); h.Add(s.FingerDots);
        var layout = scene.Layout;
        h.Add(layout == null ? 0 : RuntimeHelpers.GetHashCode(layout));
        // Also when not live: what was held as the link went still fades.
        if (layout != null)
            for (int i = 0; i < layout.Controls.Count; i++)
            {
                h.Add(scene.Buffers.Lights[i]);
                h.Add(scene.Buffers.Lights.Progress(i));
            }
        if (live)
        {
            h.Add(scene.Marks == null ? 0 : RuntimeHelpers.GetHashCode(scene.Marks));
            if (scene.Marks is { Curves.Count: > 0 })
                for (int i = 0; i < 4; i++) { h.Add(MathF.Round(scene.CurveSpeeds[i])); h.Add(MathF.Round(scene.CurvePeaks[i])); }
            h.Add(f.PadShown);
            if (layout != null)
                for (int i = 0; i < layout.Controls.Count; i++)
                    h.Add((f.IsPressed(i) ? 1 : 0) | (f.IsLatched(i) ? 2 : 0));
            for (int i = 0; i < f.StickCount; i++) { h.Add(f.StickIndex[i]); h.Add(f.StickXY[i * 2]); h.Add(f.StickXY[i * 2 + 1]); }
            if (s.FingerDots)
                for (int i = 0; i < f.FingerCount * 2; i++) h.Add(f.Fingers[i]);
            // Trails fade with time: while any shows, every frame differs.
            if (scene.Trails is { } trails)
                foreach (var t in trails.All)
                    if (t.Points.Count > 0 && scene.NowTicks - t.Points[^1].T < FingerTrails.LifeMs) { h.Add(scene.NowTicks); break; }
        }
        return h.ToHashCode();
    }

    /// <summary>The pose shown as a row-major matrix (phone frame to the player's view), as <see cref="Draw"/> shows it.</summary>
    public static float[] PoseMatrix(OverlayFrame f, OverlaySettings s) => Matrix3(Shown(f, s));

    /// <summary>The pose shown: the window's pose, from the levelled one (if any), its turn scaled.</summary>
    private static (float W, float X, float Y, float Z) Shown(OverlayFrame f, OverlaySettings s)
    {
        var q = (f.Qw, f.Qx, f.Qy, f.Qz);
        // Seen from the resting grip: held that way it shows face-on, and the phone's own yaw, pitch
        // and roll show as the same turns about the PC screen's axes.
        // Kept only with gravity: without it Level restarts the pose, so a grip left from gravity is ignored.
        // In World or Player space (the phone's real pose) there is no grip.
        if (s.Gravity && !s.FollowsCamera && !f.RealWorld && s.Rest is { Length: 4 } c) q = MulQ((c[0], -c[1], -c[2], -c[3]), q);
        // Following the camera it turns by Spin (or as far as the game's camera): no turn amount on top.
        float scale = s.FollowsCamera ? 1f : Math.Clamp(s.MotionScale, 0.25f, 4f);
        if (MathF.Abs(scale - 1f) < 0.001f) return q;
        if (q.Item1 < 0) q = (-q.Item1, -q.Item2, -q.Item3, -q.Item4); // the short way round
        float w = Math.Clamp(q.Item1, -1f, 1f);
        float angle = 2f * MathF.Acos(w);
        float sn = MathF.Sqrt(Math.Max(0f, 1f - w * w));
        if (sn < 1e-5f) return (1, 0, 0, 0);
        float a = Math.Min(angle * scale, MathF.PI) / 2f;
        float r = MathF.Sin(a) / sn;
        return (MathF.Cos(a), q.Item2 * r, q.Item3 * r, q.Item4 * r);
    }

    private static Color Opaque(int argb) => Color.FromArgb(255, Color.FromArgb(argb));

    private static (float, float, float, float) MulQ((float W, float X, float Y, float Z) a, (float W, float X, float Y, float Z) b) => (
        a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z,
        a.W * b.X + a.X * b.W + a.Y * b.Z - a.Z * b.Y,
        a.W * b.Y - a.X * b.Z + a.Y * b.W + a.Z * b.X,
        a.W * b.Z + a.X * b.Y - a.Y * b.X + a.Z * b.W);

    private static float[] Matrix3((float W, float X, float Y, float Z) q)
    {
        var (w, x, y, z) = q;
        return
        [
            1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y),
            2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x),
            2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y),
        ];
    }

    private static (float X, float Y, float Z) Mul(float[] m, (float X, float Y, float Z) p) => (
        m[0] * p.X + m[1] * p.Y + m[2] * p.Z,
        m[3] * p.X + m[4] * p.Y + m[5] * p.Z,
        m[6] * p.X + m[7] * p.Y + m[8] * p.Z);

    private static (float X, float Y, float Z) Normalize(float x, float y, float z)
    {
        float l = MathF.Sqrt(x * x + y * y + z * z);
        return l == 0 ? (0, 0, 1) : (x / l, y / l, z / l);
    }

    private static Color Tint(Color c, float k) =>
        Color.FromArgb(c.A, Math.Clamp((int)(c.R * k), 0, 255), Math.Clamp((int)(c.G * k), 0, 255), Math.Clamp((int)(c.B * k), 0, 255));

    /// <summary>A rounded rectangle centred on 0, counter-clockwise (y up), with <paramref name="seg"/> segments per corner.</summary>
    internal static (float X, float Y)[] RoundedRect(float w, float h, float r, int seg)
    {
        var pts = new (float, float)[4 * (seg + 1)];
        float hx = w / 2 - r, hy = h / 2 - r;
        int n = 0;
        for (int k = 0; k < 4; k++)
        {
            // The corners counter-clockwise from the bottom right.
            float ccx = k is 0 or 1 ? hx : -hx, ccy = k is 1 or 2 ? hy : -hy, start = -MathF.PI / 2 + k * MathF.PI / 2;
            for (int i = 0; i <= seg; i++)
            {
                float a = start + i * (MathF.PI / 2) / seg;
                pts[n++] = (ccx + r * MathF.Cos(a), ccy + r * MathF.Sin(a));
            }
        }
        return pts;
    }

    /// <summary>
    /// <paramref name="shape"/> cut to convex polygon <paramref name="clip"/> (Sutherland–Hodgman);
    /// either winding. Empty when nothing is left. <paramref name="shape"/> itself when it lies wholly
    /// inside (most controls): nothing is allocated then.
    /// </summary>
    internal static (float X, float Y)[] ClipConvex((float X, float Y)[] shape, (float X, float Y)[] clip)
    {
        if (Inside(shape, clip, ClipSign(clip))) return shape;
        var output = new List<(float X, float Y)>(shape.Length * 2);
        ClipConvex(shape, clip, output, new List<(float X, float Y)>(shape.Length * 2));
        return output.ToArray();
    }

    /// <summary>As above, into <paramref name="into"/> (with <paramref name="scratch"/>, both kept by the caller): no new arrays.</summary>
    internal static void ClipConvex(ReadOnlySpan<(float X, float Y)> shape, (float X, float Y)[] clip, List<(float X, float Y)> into, List<(float X, float Y)> scratch)
    {
        float sign = ClipSign(clip);
        // Two lists used in turn, one edge after another.
        var output = into;
        var input = scratch;
        output.Clear();
        foreach (var p in shape) output.Add(p);
        if (Inside(shape, clip, sign)) return;
        for (int e = 0; e < clip.Length && output.Count > 0; e++)
        {
            var a = clip[e];
            var b = clip[(e + 1) % clip.Length];
            float Side((float X, float Y) p) => sign * ((b.X - a.X) * (p.Y - a.Y) - (b.Y - a.Y) * (p.X - a.X));
            (input, output) = (output, input);
            output.Clear();
            for (int i = 0; i < input.Count; i++)
            {
                var cur = input[i];
                var prev = input[(i + input.Count - 1) % input.Count];
                float sc = Side(cur), sp = Side(prev);
                if (sc >= 0)
                {
                    if (sp < 0) output.Add(Cross(prev, cur, sp, sc));
                    output.Add(cur);
                }
                else if (sp >= 0)
                {
                    output.Add(Cross(prev, cur, sp, sc));
                }
            }
        }
        // The result is in whichever list was written last: into it goes.
        if (!ReferenceEquals(output, into))
        {
            into.Clear();
            into.AddRange(output);
        }

        static (float X, float Y) Cross((float X, float Y) p, (float X, float Y) q, float sp, float sq)
        {
            float t = sp / (sp - sq);
            return (p.X + (q.X - p.X) * t, p.Y + (q.Y - p.Y) * t);
        }
    }

    /// <summary>1 for a counter-clockwise <paramref name="clip"/> (y up), −1 for a clockwise one.</summary>
    private static float ClipSign((float X, float Y)[] clip)
    {
        float area = 0;
        for (int i = 0; i < clip.Length; i++)
        {
            var a = clip[i];
            var b = clip[(i + 1) % clip.Length];
            area += a.X * b.Y - b.X * a.Y;
        }
        return area >= 0 ? 1f : -1f;
    }

    /// <summary>Every point of <paramref name="shape"/> is inside convex <paramref name="clip"/>.</summary>
    private static bool Inside(ReadOnlySpan<(float X, float Y)> shape, (float X, float Y)[] clip, float sign)
    {
        for (int e = 0; e < clip.Length; e++)
        {
            var a = clip[e];
            var b = clip[(e + 1) % clip.Length];
            foreach (var p in shape)
                if (sign * ((b.X - a.X) * (p.Y - a.Y) - (b.Y - a.Y) * (p.X - a.X)) < 0) return false;
        }
        return true;
    }

    /// <summary>An ellipse in pad coordinates (u right, v down).</summary>
    internal static (float X, float Y)[] Ellipse(float u, float v, float ru, float rv, int n)
    {
        var pts = new (float, float)[n];
        EllipseInto(pts, u, v, ru, rv);
        return pts;
    }

    /// <summary>An ellipse in pad coordinates, as many points as <paramref name="pts"/> holds, filled in place.</summary>
    private static void EllipseInto((float X, float Y)[] pts, float u, float v, float ru, float rv)
    {
        int n = pts.Length;
        for (int i = 0; i < n; i++)
        {
            float a = i * 2 * MathF.PI / n;
            pts[i] = (u + ru * MathF.Cos(a), v + rv * MathF.Sin(a));
        }
    }

    /// <summary>A square control's rounded box (corners 12% of its width, as on the phone) in pad coordinates.</summary>
    internal static (float X, float Y)[] RoundedBox(OverlayControl c, float pxW, float pxH)
    {
        float w = c.W * pxW, h = c.H * pxH;
        float r = Math.Min(w, h) * 0.12f;
        var pts = RoundedRect(w, h, r, 4);
        for (int i = 0; i < pts.Length; i++) pts[i] = (c.X + pts[i].X / pxW, c.Y + pts[i].Y / pxH);
        return pts;
    }

    /// <summary>The edge of control <paramref name="c"/>'s look in pad coordinates.</summary>
    internal static (float X, float Y)[] EdgeOf(DrawBuffers.LookParts look, OverlayControl c, float pxW, float pxH)
    {
        var edge = look.Body.Edge;
        var pts = new (float X, float Y)[edge.Length];
        for (int i = 0; i < pts.Length; i++) pts[i] = (c.X + edge[i].X / pxW, c.Y + edge[i].Y / pxH);
        return pts;
    }

    /// <summary>Control <paramref name="c"/>'s box in pad pixels.</summary>
    internal static RectangleF BoxOf(OverlayControl c, float pxW, float pxH)
    {
        float w = c.W * pxW, h = c.H * pxH;
        return new RectangleF(c.X * pxW - w / 2, c.Y * pxH - h / 2, w, h);
    }

    /// <summary>
    /// The affine transform the projection has around pad point (u, v), taking pad pixels (x right, y down, the
    /// point at 0, 0) to the picture; null when the screen is seen edge on there.
    /// </summary>
    internal static Matrix3x2? PadAffine(float u, float v, float pxW, float pxH, Func<float, float, PointF> project)
    {
        var p0 = project(u, v);
        var px = project(u + 1f / pxW * 100f, v);
        var py = project(u, v + 1f / pxH * 100f);
        float ax = (px.X - p0.X) / 100f, ay = (px.Y - p0.Y) / 100f;
        float bx = (py.X - p0.X) / 100f, by = (py.Y - p0.Y) / 100f;
        if (MathF.Abs(ax * by - ay * bx) < 1e-6f) return null;
        return new Matrix3x2(ax, ay, bx, by, p0.X, p0.Y);
    }

    /// <summary>
    /// Text lying on the screen, centred at pad point (u, v): drawn in pad pixels under the affine
    /// transform that the projection has around that point.
    /// </summary>
    private static void DrawLabel(ICanvas g, string text, float u, float v, float maxWidthPx, float fontPx,
        float pxW, float pxH, Func<float, float, PointF> project, Color color, bool pill = false, bool bold = true, bool mono = false)
    {
        var p0 = project(u, v);
        var px = project(u + 1f / pxW * 100f, v);
        var py = project(u, v + 1f / pxH * 100f);
        float ax = (px.X - p0.X) / 100f, ay = (px.Y - p0.Y) / 100f;
        float bx = (py.X - p0.X) / 100f, by = (py.Y - p0.Y) / 100f;
        // Edge on: too thin to read.
        if (MathF.Abs(ax * by - ay * bx) * fontPx * fontPx < 6f) return;
        g.PushTransform(new Matrix3x2(ax, ay, bx, by, p0.X, p0.Y));
        float w = Math.Max(fontPx, maxWidthPx - fontPx * 0.4f);
        var rect = new RectangleF(-w / 2, -fontPx, w, fontPx * 2);
        if (pill)
        {
            var size = g.MeasureText(text, fontPx, true);
            float tw = Math.Min(size.Width, w);
            g.FillRectangle(Color.FromArgb(0xE0, 0x1E, 0x23, 0x2B), new RectangleF(-tw / 2 - fontPx * 0.5f, -fontPx * 0.75f, tw + fontPx, fontPx * 1.5f));
        }
        g.DrawText(text, fontPx, bold, color, rect, TextAlign.Center, TextAlign.Center, mono);
        g.Pop();
    }
}
