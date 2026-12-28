using System.Drawing;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using GyroPhone.Host;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;
using Xunit;

namespace GyroPhone.Tray.Tests;

/// <summary>
/// The overlays draw the same as before a change: each scene below is drawn through <see cref="RecordingCanvas"/>
/// (the CPU path, as with no graphics card) and its calls' hash compared with golden/overlay-drawing.txt.
/// A scene may have more than one golden hash: the Snake's picture differs in its last bits between Linux and Windows
/// (their maths libraries round differently), so it keeps one for each. Every transcript is written to
/// build/overlay-drawing/ for diffing. With GP_RECORD_GOLDEN=1 the hashes are
/// written to build/overlay-drawing/golden.txt instead of compared: copy it over the golden file only when
/// a drawing was meant to change.
/// </summary>
public sealed class OverlayDrawingTests
{
    private static readonly Size WindowSize = new(420, 300);

    public static TheoryData<string> Scenes() => new(Scene.All.Keys);

    [Theory]
    [MemberData(nameof(Scenes))]
    public void DrawsAsBefore(string name)
    {
        var (scene, settings) = Scene.All[name]();
        var canvas = new RecordingCanvas();
        OverlayRenderer.Draw(canvas, WindowSize, scene, settings);
        // Twice: the second picture reuses what the first kept (grid points, cut controls, paint).
        OverlayRenderer.Draw(canvas, WindowSize, scene, settings);
        string transcript = canvas.Transcript;
        string compared = Scene.ByCalls.Contains(name) ? CallsAndColours(transcript) : transcript;
        string hash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(compared)))[..16];

        var outDir = Path.Combine(RepoRoot(), "build", "overlay-drawing");
        Directory.CreateDirectory(outDir);
        File.WriteAllText(Path.Combine(outDir, name + ".txt"), transcript);
        if (Environment.GetEnvironmentVariable("GP_RECORD_GOLDEN") == "1")
        {
            lock (RecordLock) File.AppendAllText(Path.Combine(outDir, "golden.txt"), $"{name} {hash}\n");
            return;
        }
        var golden = File.ReadAllLines(Path.Combine(AppContext.BaseDirectory, "golden", "overlay-drawing.txt"))
            .Select(l => l.Split(' ')).Where(p => p.Length >= 2).ToDictionary(p => p[0], p => p[1..]);
        Assert.True(golden.ContainsKey(name), $"{name} has no golden hash yet");
        Assert.True(golden[name].Contains(hash), $"{name} draws differently than before: see build/overlay-drawing/{name}.txt");
    }

    /// <summary>A control with a look lights at once, fades over its press time (each picture asking for the next), then rests as before.</summary>
    [Fact]
    public void ALookFadesAfterItsPress()
    {
        var (scene, settings) = Scene.All["phone-looks"]();
        string Picture(long at, bool pressed)
        {
            scene.NowTicks = at;
            scene.Frame.Pressed[0] = (byte)(pressed ? 1 : 0);
            var canvas = new RecordingCanvas();
            OverlayRenderer.Draw(canvas, WindowSize, scene, settings);
            return canvas.Transcript;
        }
        string rest = Picture(1000, false);
        Assert.False(scene.Animating);
        string pressed = Picture(1016, true);
        Assert.NotEqual(rest, pressed);
        Assert.True(scene.Animating); // its effect runs
        string held = Picture(1016 + 260, true);
        Assert.NotEqual(pressed, held);
        Assert.False(scene.Animating); // then a held control costs no pictures of its own
        // Not drawn while it was held: the fade still starts at the lift.
        Assert.NotEqual(rest, Picture(5000, false));
        Assert.True(scene.Animating);
        string fading = Picture(5100, false);
        Assert.True(scene.Animating);
        Assert.True(fading != held && fading != rest);
        Assert.Equal(rest, Picture(5000 + 260, false));
        Assert.False(scene.Animating);
    }

    /// <summary>A control held as the phone goes away fades on the graphics card's screen picture too, which is drawn again only when its key changes.</summary>
    [Fact]
    public void ALookFadesOnTheCardAfterThePhoneIsGone()
    {
        var (scene, settings) = Scene.All["phone-looks"]();
        object Key(long at, bool live)
        {
            scene.Buffers.Lights.Step(scene.Layout, live ? scene.Frame : null, at);
            return OverlayRenderer.ScreenKey(scene, settings, live, 100, 50);
        }
        scene.Frame.Pressed[0] = 1;
        Key(1000, true);
        var lit = Key(5000, false);
        var gone = Key(9000, false);
        Assert.NotEqual(lit, gone);
        Assert.Equal(gone, Key(9100, false));
    }

    /// <summary>A phone that sends 0 for its dp breaks no slider's shape.</summary>
    [Fact]
    public void SlidersDrawWithNoDp()
    {
        foreach (var fill in Enum.GetValues<SliderFill>())
            foreach (var handle in Enum.GetValues<SliderHandle>())
                for (int axis = 0; axis < 4; axis++)
                {
                    var canvas = new RecordingCanvas();
                    var at = new LookDrawing.Place(canvas, 100f, 100f, 200f, 200f, (u, v) => new PointF(u * 200f, v * 200f), 1f, 1f, 0f);
                    SliderDrawing.Draw(at, fill, handle, axis, 80f, 40f, 0.5f, Color.White, Color.Red, 0);
                    Assert.False(canvas.Transcript.Contains("NaN", StringComparison.Ordinal), $"{fill} {handle} {axis}");
                }
    }

    /// <summary>Every press effect that runs draws its way there, ends after the press time and asks for no more pictures.</summary>
    [Theory]
    [InlineData(PressEffect.Ripple)]
    [InlineData(PressEffect.Pulse)]
    [InlineData(PressEffect.FillUp)]
    [InlineData(PressEffect.Sweep)]
    [InlineData(PressEffect.Flash)]
    [InlineData(PressEffect.Scan)]
    [InlineData(PressEffect.LockOn)]
    [InlineData(PressEffect.Charge)]
    [InlineData(PressEffect.Arc)]
    public void APressEffectRunsOnce(PressEffect effect)
    {
        var (scene, settings) = Scene.All["phone-looks"]();
        scene.Layout = scene.Layout! with { Controls = [new(OverlayControlKind.Button, false, 0.5f, 0.5f, 0.1f, 0.2f, 1f, "A") { Skin = new(effect == PressEffect.Arc ? TouchShape.Circle : TouchShape.Chamfer, 0, new() { Press = effect, PressMs = 200 }) }] };
        var seen = new List<string>();
        foreach (int at in (ReadOnlySpan<int>)[0, 100, 150, 200, 300, 1000])
        {
            scene.NowTicks = 1000 + at;
            scene.Frame.Pressed[0] = (byte)(at is >= 100 ? 1 : 0);
            var canvas = new RecordingCanvas();
            OverlayRenderer.Draw(canvas, WindowSize, scene, settings);
            Assert.DoesNotContain("NaN", canvas.Transcript, StringComparison.Ordinal);
            Assert.Equal(at is 100 or 150 or 200, scene.Animating);
            seen.Add(canvas.Transcript);
        }
        Assert.True(seen.Distinct().Count() >= 4); // a Pulse starts as it ends: with no ring
        Assert.Equal(seen[4], seen[5]);
    }

    /// <summary>Only a round control and a wheel's slot have the Arc's bow, and only a large round one the Dial's scale.</summary>
    [Theory]
    [InlineData(TouchShape.Circle, 200f, true, true)]
    [InlineData(TouchShape.Circle, 60f, true, false)]
    [InlineData(TouchShape.Segment, 200f, true, false)]
    [InlineData(TouchShape.Square, 200f, false, false)]
    public void DialPartsStandOnlyWhereTheyShow(TouchShape shape, float size, bool bow, bool scale)
    {
        var dial = new LookGeometry(shape, 0, new() { Outline = LookOutline.Dial, Press = PressEffect.Arc }, size, size, 1f).Dial;
        Assert.Equal(bow, dial != null);
        Assert.Equal(scale, dial is { Fine.Count: > 0, Coarse.Count: > 0 });
    }

    /// <summary>A layout with sizes no pad has (nothing wide, huge, a hundredth of a pixel to the dp) still draws, soon.</summary>
    [Theory]
    [InlineData(0f, 0f, 2.75f)]
    [InlineData(8f, 8f, 0.01f)]
    [InlineData(0.001f, 8f, 655f)]
    public void ABrokenLayoutStillDraws(float w, float h, float dp)
    {
        var (scene, settings) = Scene.All["phone-looks-held"]();
        var l = scene.Layout!;
        scene.Layout = l with { Dp = dp, WidthPx = 65535, HeightPx = 65535, Controls = [.. l.Controls.Select(c => c with { W = w, H = h })] };
        var canvas = new RecordingCanvas();
        OverlayRenderer.Draw(canvas, WindowSize, scene, settings);
        Assert.DoesNotContain("NaN", canvas.Transcript, StringComparison.Ordinal);
        Assert.True(canvas.Transcript.Length < 50_000_000);
    }

    /// <summary>Each call's name, colours and number of points, without where it draws.</summary>
    private static string CallsAndColours(string transcript) => string.Join('\n', transcript.Split('\n').Select(l =>
    {
        var words = l.Split(' ');
        return $"{words[0]} {string.Join(' ', words.Where(w => w.StartsWith('#')))} {words.Count(w => w.Contains(','))}";
    }));

    [Fact]
    public void EveryGoldenSceneStillExists()
    {
        var names = File.ReadAllLines(Path.Combine(AppContext.BaseDirectory, "golden", "overlay-drawing.txt"))
            .Select(l => l.Split(' ')[0]).Where(n => n.Length > 0);
        Assert.Empty(names.Except(Scene.All.Keys));
    }

    private static readonly object RecordLock = new();

    private static string RepoRoot()
    {
        for (var d = new DirectoryInfo(AppContext.BaseDirectory); d != null; d = d.Parent)
            if (Directory.Exists(Path.Combine(d.FullName, ".git")) || File.Exists(Path.Combine(d.FullName, ".git"))) return d.FullName;
        return Path.GetTempPath();
    }
}

/// <summary>The scenes the drawing tests draw: each a fresh scene and settings.</summary>
internal static class Scene
{
    /// <summary>
    /// Scenes with thousands of round points, whose last bits differ between Linux and Windows somewhere: compared by
    /// their calls and colours alone. <see cref="GyroPhone.Protocol.ShapeOutline"/> has its corners checked elsewhere.
    /// </summary>
    public static readonly HashSet<string> ByCalls = ["phone-looks", "phone-looks-turned", "phone-looks-held", "phone-looks-recoloured", "phone-sliders", "phone-dial", "phone-dial-held", "phone-dial-turned", "phone-dial-mixed"];

    public static readonly Dictionary<string, Func<(OverlayScene, OverlaySettings)>> All = new()
    {
        ["phone-waiting"] = () => (new OverlayScene(), new OverlaySettings { Kind = OverlayKind.Phone }),
        ["phone-no-pad"] = () => Phone(pad: false),
        ["phone-live"] = () => Phone(),
        ["phone-dots-dark"] = () => Phone(s => { s.FingerDots = true; s.Background = OverlayBackground.Dark; }),
        ["phone-portrait-handles"] = () => Phone(s => s.Handles = OverlayHandles.Always, portrait: true),
        ["phone-handles-auto"] = () => Phone(s => s.Handles = OverlayHandles.Auto, attached: true),
        ["phone-back"] = () => Phone(s => s.Handles = OverlayHandles.Always, turn: (0f, 0f, 1f, 0f)),
        ["phone-side"] = () => Phone(turn: (0.7071f, 0f, 0.7071f, 0f)),
        ["phone-axon"] = () => Phone(s => s.Axonometric = true),
        ["phone-marks"] = () => Phone(marks: true),
        ["phone-edit"] = () => Phone(s => s.Background = OverlayBackground.Green, edit: true),
        ["phone-edit-picked"] = () => Phone(edit: true, picked: true),
        ["phone-scaled"] = () => Phone(s => { s.MotionScale = 2f; s.Rest = [0.9659f, 0.2588f, 0f, 0f]; }),
        ["phone-looks"] = () => Looks(),
        ["phone-looks-turned"] = () => Looks(turn: Tilted),
        ["phone-looks-held"] = () => Looks(held: true),
        ["phone-looks-recoloured"] = () => Looks(held: true, set: s => (s.Colors["lit"], s.Colors["latched"]) = (unchecked((int)0xFFFF0000), unchecked((int)0xFF0000FF))),
        ["phone-sliders"] = () => Looks(sliders: 0.62f),
        ["phone-dial"] = () => DialPad(),
        ["phone-dial-held"] = () => DialPad(held: true),
        ["phone-dial-turned"] = () => DialPad(held: true, turn: Tilted),
        ["phone-dial-mixed"] = DialMixed,
        ["shape"] = () => Pose(OverlayKind.Shape),
        ["shape-axon"] = () => Pose(OverlayKind.Shape, s => s.Axonometric = true),
        ["shape-cube"] = () => Pose(OverlayKind.Shape, s => s.Shape = OverlayShape.Cube),
        ["shape-gimbal"] = () => Pose(OverlayKind.Shape, s => s.Shape = OverlayShape.Gimbal),
        ["horizon"] = () => Pose(OverlayKind.Horizon),
        ["disk"] = () => Pose(OverlayKind.Disk),
        ["ring"] = () => Pose(OverlayKind.Ring),
        ["graph"] = () => Pose(OverlayKind.Graph),
        ["shape-waiting"] = () => (new OverlayScene { Connected = true }, new OverlaySettings { Kind = OverlayKind.Shape }),
        ["laser"] = () => Laser(),
        ["laser-waiting"] = () => (new OverlayScene(), new OverlaySettings { Kind = OverlayKind.Laser }),
        ["laser-flat"] = () => Laser(s => { s.Perspective = false; s.LaserAxonometric = false; s.LaserGrid = true; }),
        ["laser-held"] = () => Laser(held: true),
        ["laser-paint"] = () => Laser(s => s.LaserDraw = true, paint: true),
        ["laser-snake"] = () => Laser(s => s.LaserSnake = true, paint: true),
        ["laser-turns"] = () => Laser(s => { s.LaserSphereTurns = true; s.LaserDraw = true; }, paint: true),
        ["laser-gimbal"] = () => Laser(s => s.LaserGimbal = true),
        ["laser-camera"] = () => Laser(s => { s.TurnsWith = OverlayTurnsWith.Camera; s.LaserGimbal = true; }),
        ["laser-trackball"] = () => Laser(s => { s.TurnsWith = OverlayTurnsWith.Trackball; s.LaserGimbal = true; s.LaserSphereTurns = true; s.LaserFaces = 1; }, active: 3),
        ["laser-no-axes"] = () => Laser(s => { s.LaserAxes = false; s.LaserGrid = false; }),
        ["laser-hits"] = () => Laser(s => { s.LaserDraw = true; s.LaserShotDraw = true; }, hits: true),
        ["laser-hits-ring"] = () => Laser(s => { s.LaserDraw = true; s.LaserShotDraw = true; s.LaserHitLook = 1; }, hits: true),
        ["laser-hits-cross"] = () => Laser(s => { s.LaserDraw = true; s.LaserShotDraw = true; s.LaserHitLook = 2; }, hits: true),
        ["laser-hits-hole"] = () => Laser(s => { s.LaserDraw = true; s.LaserShotDraw = true; s.LaserHitLook = 3; }, hits: true),
        ["crosshair"] = () => Laser(s => s.LaserCrosshair = true),
        ["crosshair-firing"] = () => Laser(s => { s.LaserCrosshair = true; s.CrosshairKickLinesOnly = false; }, aim: 0.5f, kick: 0.6f, shot: true, spread: true),
        ["crosshair-plain"] = () => Laser(s => { s.LaserCrosshair = true; s.CrosshairOutline = false; s.CrosshairDot = false; }, kick: 0.4f, shot: true),
        ["crosshair-paint"] = () => Laser(s => { s.LaserCrosshair = true; s.LaserDraw = true; }, paint: true, held: true),
        ["rifle"] = () => Laser(s => s.LaserRifle = true),
        ["rifle-aim"] = () => Laser(s => s.LaserRifle = true, aim: 1f),
        ["rifle-firing"] = () => Laser(s => { s.LaserRifle = true; s.LaserDraw = true; s.LaserShotDraw = true; }, aim: 0.3f, kick: 0.8f, shot: true, spread: true, hits: true, lower: 0.2f, hip: 0.6f),
        ["rifle-lowered"] = () => Laser(s => { s.LaserRifle = true; s.LaserGun = 5; s.Perspective = false; }, lower: 1f),
        ["rifle-turns"] = () => Laser(s => { s.LaserRifle = true; s.LaserSphereTurns = true; s.LaserAxonometric = false; }),
    };

    private static OverlayScene Live(OverlaySettings s, (float W, float X, float Y, float Z) turn)
    {
        var scene = new OverlayScene { Connected = true, FrameAgeUs = 2_000, NowTicks = 10_000 };
        var f = scene.Frame;
        (f.Qw, f.Qx, f.Qy, f.Qz) = turn;
        f.Flags = OverlayFrame.FlagPose | OverlayFrame.FlagPadShown;
        f.Axes = 3;
        return scene;
    }

    private static readonly (float, float, float, float) Tilted = (0.9603f, 0.1830f, 0.2027f, 0.0507f);

    private static (OverlayScene, OverlaySettings) Phone(Action<OverlaySettings>? set = null, bool pad = true, bool portrait = false, bool attached = false,
        (float, float, float, float)? turn = null, bool marks = false, bool edit = false, bool picked = false)
    {
        var s = new OverlaySettings { Kind = OverlayKind.Phone, FingerDots = true };
        set?.Invoke(s);
        var scene = Live(s, turn ?? Tilted);
        var f = scene.Frame;
        if (!pad) f.Flags = OverlayFrame.FlagPose;
        scene.Layout = new OverlayLayout(7, portrait ? 1080 : 2400, portrait ? 2400 : 1080, "Shooter", "Main",
        [
            new(OverlayControlKind.Button, false, 0.2f, 0.3f, 0.12f, 0.1f, 1f, "Fire"),
            new(OverlayControlKind.Button, true, 0.8f, 0.6f, 0.1f, 0.2f, 0.8f, "Jump"),
            new(OverlayControlKind.Stick, true, 0.25f, 0.7f, 0.2f, 0.4f, 1f, "Move"),
            new(OverlayControlKind.Display, false, 0.5f, 0.5f, 0.3f, 0.3f, 1f, ""),
            new(OverlayControlKind.Corner, false, 0.97f, 0.05f, 0.1f, 0.1f, 0.5f, "Menu"),
            new(OverlayControlKind.Button, false, 1.02f, 0.5f, 0.1f, 0.1f, 1f, "Off"),
            new(OverlayControlKind.Curve, false, 0.6f, 0.25f, 0.2f, 0.2f, 1f, "Curve"),
        ]);
        f.LayoutVersion = 7;
        f.Pressed[0] = 1;
        f.Latched[0] = 2;
        f.StickCount = 1;
        f.StickIndex[0] = 2;
        (f.StickXY[0], f.StickXY[1]) = (0.5f, -0.3f);
        f.FingerCount = 2;
        (f.Fingers[0], f.Fingers[1], f.Fingers[2], f.Fingers[3]) = (0.2f, 0.3f, 0.27f, 0.68f);
        if (attached || s.Handles == OverlayHandles.Always)
        {
            f.PadFlags = OverlayFrame.PadAttachedFlag;
            f.PadButtons = OverlayFrame.PadSouth | OverlayFrame.PadR1 | OverlayFrame.PadUp;
            (f.PadL2Pull, f.PadR2Pull) = (0.3f, 1f);
            (f.PadSticks[0], f.PadSticks[1], f.PadSticks[2], f.PadSticks[3]) = (0.4f, -0.2f, -0.9f, 0.1f);
        }
        var trails = new FingerTrails();
        for (int i = 0; i < 6; i++)
        {
            (f.Fingers[0], f.Fingers[1]) = (0.2f + i * 0.02f, 0.3f + i * 0.01f);
            trails.Add(f, 9_700 + i * 50);
        }
        scene.Trails = trails;
        if (marks)
        {
            scene.Marks = new OverlayMarks(3, 7, 30f, 2.75f, unchecked((int)0xFF4CAF50),
            [
                new(0, true, false, true, [new("Fire", OverlayFrameLine.Plain), new("On", OverlayFrameLine.On)], [new(0, 0.4f, 0), new(3, 0.7f, 4)]),
                new(1, false, true, false, [new("Jump", OverlayFrameLine.Off)], []),
                new(-1, false, false, false, [new("Pad", OverlayFrameLine.Plain)], [new(1, 0.2f, 0)]),
            ])
            {
                Curves = [new(6, [(0f, 0.5f), (100f, 1f), (300f, 2f)], true, false, 0, 400f, 3f, true, 1f, false, true, false, -1)],
            };
            (scene.CurveSpeeds[0], scene.CurveSpeeds[1], scene.CurveSpeeds[2], scene.CurveSpeeds[3]) = (40f, 10f, 0f, 45f);
            (scene.CurvePeaks[0], scene.CurvePeaks[1], scene.CurvePeaks[2], scene.CurvePeaks[3]) = (120f, 30f, 5f, 130f);
        }
        scene.Arranging = edit;
        scene.Selected = picked;
        scene.Title = edit ? "Phone" : "";
        return (scene, s);
    }

    private static readonly (string Name, OverlayLook Look)[] Themes =
    [
        ("Hud", new() { Fill = LookFill.Solid, FillAlpha = 0.07f, Outline = LookOutline.Frame, OutlineWidth = 1.25f, Rounding = 0.06f, Press = PressEffect.LockOn, PressGlow = 0.45f, Label = LabelStyle.Tech, Slider = SliderFill.Gauge }),
        ("Holo", new() { Fill = LookFill.Scanlines, FillAlpha = 0.3f, Outline = LookOutline.Solid, OutlineWidth = 1f, Glow = 0.28f, Press = PressEffect.Scan, PressGlow = 0.7f, Slider = SliderFill.Wave }),
        ("Reactor", new() { Fill = LookFill.Edge, FillAlpha = 0.45f, Outline = LookOutline.Segmented, Glow = 0.12f, Press = PressEffect.Charge, PressGlow = 0.8f, Hold = HoldEffect.Ring, Slider = SliderFill.Segments }),
        ("Tactical", new() { Fill = LookFill.Hatch, FillAlpha = 0.22f, Outline = LookOutline.Brackets, OutlineWidth = 1.5f, Press = PressEffect.Sweep, PressGlow = 0.3f, LabelBold = true, Slider = SliderFill.Gauge, Handle = SliderHandle.Knob }),
        ("Plasma", new() { Fill = LookFill.Edge, FillAlpha = 0.6f, Outline = LookOutline.Double, OutlineWidth = 1.25f, Rounding = 0.3f, Glow = 0.55f, Press = PressEffect.Pulse, PressGlow = 1f, Slider = SliderFill.Neon }),
        ("Grid", new() { Fill = LookFill.Dots, FillAlpha = 0.35f, Outline = LookOutline.Ticks, OutlineWidth = 1f, Press = PressEffect.Ripple, PressGlow = 0.35f, Slider = SliderFill.Solid }),
        ("Titan", new() { OwnTint = true, Main = unchecked((int)0xFF39424C), Second = unchecked((int)0xFF161B21), Fill = LookFill.Linear, FillAlpha = 0.96f, FillAngle = 60, OutlineColor = unchecked((int)0xFF5F6D7A), OutlineWidth = 1f, Rounding = 0.1f, Depth = LookDepth.Sunken, DepthAmount = 0.45f, Press = PressEffect.Sweep, PressGlow = 0.6f, Sink = 0.15f, Slider = SliderFill.Track }),
        ("Ball", new() { Main = unchecked((int)0xFFE5484D), Fill = LookFill.Radial, FillAlpha = 0.8f, Outline = LookOutline.Gradient, Depth = LookDepth.Raised, Press = PressEffect.FillUp, Slider = SliderFill.Gradient }),
        ("Glass", new() { Fill = LookFill.Solid, FillAlpha = 0.3f, Outline = LookOutline.Dashed, Depth = LookDepth.Glass, Press = PressEffect.Flash, Slider = SliderFill.Neon, Handle = SliderHandle.Knob }),
        ("Dotted", new() { Outline = LookOutline.Dotted, Slider = SliderFill.Segments }),
        ("Classic", new() { OwnTint = true, Rounding = 0.24f, Slider = SliderFill.Classic }),
    ];

    /// <summary>Every theme and shape once, and sticks in two looks: at rest, held (some latched), or with sliders.</summary>
    private static (OverlayScene, OverlaySettings) Looks(bool held = false, float sliders = 0f, (float, float, float, float)? turn = null, Action<OverlaySettings>? set = null)
    {
        var s = new OverlaySettings { Kind = OverlayKind.Phone, FingerDots = false };
        set?.Invoke(s);
        var scene = Live(s, turn ?? (1f, 0f, 0f, 0f));
        var controls = new List<OverlayControl>();
        for (int i = 0; i < Themes.Length; i++)
            controls.Add(new(OverlayControlKind.Button, false, 0.1f + i % 6 * 0.16f, i < 6 ? 0.2f : 0.52f, sliders > 0f && i % 2 == 0 ? 0.14f : 0.11f, 0.24f, i == 10 ? 0.5f : 1f, Themes[i].Name)
            {
                Skin = new((TouchShape)((i + 1) % 11), i % 4, Themes[i].Look),
            });
        foreach (int k in (ReadOnlySpan<int>)[0, 10])
            controls.Add(new(OverlayControlKind.Stick, true, k == 0 ? 0.2f : 0.5f, 0.82f, 0.135f, 0.3f, 1f, "") { Skin = new(TouchShape.Circle, 0, Themes[k].Look) });
        // Off the screen's edge in part: cut there.
        controls.Add(new(OverlayControlKind.Corner, false, 0.99f, 0.85f, 0.1f, 0.2f, 1f, "Menu") { Skin = new(TouchShape.Chamfer, 0, Themes[4].Look) });
        scene.Layout = new OverlayLayout(9, 2400, 1080, "Shooter", "", controls) { Dp = 2.75f, Accent = unchecked((int)0xFF35E0D0) };
        var f = scene.Frame;
        f.LayoutVersion = 9;
        if (held)
        {
            (f.Pressed[0], f.Pressed[1]) = (0xFF, 0x1B);
            f.Latched[1] = 0x04;
            (f.StickCount, f.StickIndex[0], f.StickXY[0], f.StickXY[1]) = (1, 11, 0.6f, -0.5f);
        }
        if (sliders > 0f)
            scene.Marks = new OverlayMarks(1, 9, 30f, 2.75f, unchecked((int)0xFF35E0D0),
                [.. Enumerable.Range(0, Themes.Length).Select(i => new OverlayMark(i, false, false, false, [], [new((byte)(i < 6 ? i % 2 : i % 4), sliders, i == 2 ? 8 : 0)]))]);
        return (scene, s);
    }

    /// <summary>The phone's built-in look (ButtonLook.BUILT_IN).</summary>
    private static readonly OverlayLook DialLook = new()
    {
        Fill = LookFill.Deep, Outline = LookOutline.Dial, OutlineWidth = 1f, Rounding = 0.3f, Press = PressEffect.Arc, PressMs = 200, PressGlow = 0.1f, Slider = SliderFill.Gauge,
    };

    /// <summary>The phone's Dial controller (BuiltinProfiles.dialWorkspace) on an 860 × 390 dp pad: at rest, or LT, A, → and both sticks held.</summary>
    private static (OverlayScene, OverlaySettings) DialPad(bool held = false, (float, float, float, float)? turn = null)
    {
        const float wide = 860f / 390f, aspect = 0.497f;
        var s = new OverlaySettings { Kind = OverlayKind.Phone, FingerDots = false };
        var scene = Live(s, turn ?? (1f, 0f, 0f, 0f));
        var controls = new List<OverlayControl>();
        // Sizes are shares of the height.
        void Add(string label, float x, float y, float w, float h, TouchShape shape, int quarter = 0, OverlayControlKind kind = OverlayControlKind.Button) =>
            controls.Add(new(kind, shape == TouchShape.Circle, x, y, w / wide, h, 1f, label) { Skin = new(shape, quarter, DialLook) });
        void Wheel(string labels, float x, float y, float r)
        {
            for (int t = 0; t < 4; t++)
            {
                float away = r * 0.665f * (t is 0 or 3 ? -1 : 1), side = r * 1.4142f;
                if (t % 2 == 0) Add(labels[t].ToString(), x, y + away, side, side * aspect, TouchShape.Segment, t);
                else Add(labels[t].ToString(), x + away / wide, y, side * aspect, side, TouchShape.Segment, t);
            }
        }
        Add("LS", 0.155f, 0.60f, 0.44f, 0.44f, TouchShape.Circle, kind: OverlayControlKind.Stick);
        Add("RS", 0.63f, 0.70f, 0.32f, 0.32f, TouchShape.Circle, kind: OverlayControlKind.Stick);
        Wheel("↑→↓←", 0.37f, 0.70f, 0.175f);
        Wheel("YBAX", 0.855f, 0.55f, 0.25f);
        Add("LT", 0.075f, 0.24f, 0.20f, 0.10f, TouchShape.Square);
        Add("LB", 0.185f, 0.24f, 0.20f, 0.10f, TouchShape.Square);
        Add("RB", 0.815f, 0.21f, 0.20f, 0.10f, TouchShape.Square);
        Add("RT", 0.925f, 0.21f, 0.20f, 0.10f, TouchShape.Square);
        Add("View", 0.44f, 0.13f, 0.12f, 0.12f, TouchShape.Circle);
        Add("Menu", 0.56f, 0.13f, 0.12f, 0.12f, TouchShape.Circle);
        Add("Gyro", 0.50f, 0.36f, 0.18f, 0.18f, TouchShape.Circle);
        Add("L3", 0.275f, 0.36f, 0.11f, 0.11f, TouchShape.Circle);
        Add("R3", 0.505f, 0.88f, 0.11f, 0.11f, TouchShape.Circle);
        scene.Layout = new OverlayLayout(9, 1720, 780, "Dial controller", "", controls) { Dp = 2f, Accent = unchecked((int)0xFF63C7DC) };
        var f = scene.Frame;
        f.LayoutVersion = 9;
        if (held)
        {
            // →, A and LT.
            foreach (int i in (ReadOnlySpan<int>)[3, 8, 10]) f.Pressed[i / 8] |= (byte)(1 << i % 8);
            (f.StickCount, f.StickIndex[0], f.StickIndex[1]) = (2, 0, 1);
            (f.StickXY[0], f.StickXY[1], f.StickXY[2], f.StickXY[3]) = (0.6f, -0.6f, -0.2f, 0.1f);
        }
        return (scene, s);
    }

    /// <summary>The Dial's parts each with other ones: a segment under every pattern and outline, a dial on other shapes, an own colour, a changed press colour.</summary>
    private static (OverlayScene, OverlaySettings) DialMixed()
    {
        var (scene, s) = Looks();
        var controls = new List<OverlayControl>();
        for (int i = 0; i < Themes.Length; i++)
            controls.Add(new(OverlayControlKind.Button, false, 0.1f + i % 6 * 0.16f, i < 6 ? 0.2f : 0.52f, 0.12f, 0.16f, 1f, Themes[i].Name) { Skin = new(TouchShape.Segment, i % 4, Themes[i].Look) });
        (TouchShape Shape, OverlayLook Look)[] dials =
        [
            (TouchShape.Pill, DialLook with { Fill = LookFill.None }), (TouchShape.Triangle, DialLook with { Press = PressEffect.FillUp }),
            (TouchShape.Arrow, DialLook with { PressColor = unchecked((int)0xFFFFCC00), Outline = LookOutline.Solid }), (TouchShape.Hexagon, DialLook with { OwnTint = true, Sink = 0.5f }),
            (TouchShape.Square, DialLook with { OwnTint = true, Main = unchecked((int)0xFFE5484D), Depth = LookDepth.Glass }),
        ];
        for (int i = 0; i < dials.Length; i++)
            controls.Add(new(OverlayControlKind.Button, false, 0.1f + i * 0.16f, 0.82f, 0.1f, 0.18f, 1f, "D") { Skin = new(dials[i].Shape, i % 4, dials[i].Look) });
        scene.Layout = scene.Layout! with { Controls = controls };
        (scene.Frame.Pressed[0], scene.Frame.Pressed[1]) = (0xF0, 0xFF);
        return (scene, s);
    }

    private static (OverlayScene, OverlaySettings) Pose(OverlayKind kind, Action<OverlaySettings>? set = null)
    {
        var s = new OverlaySettings { Kind = kind };
        set?.Invoke(s);
        return (Live(s, Tilted), s);
    }

    private static (OverlayScene, OverlaySettings) Laser(Action<OverlaySettings>? set = null, bool held = false, bool paint = false, bool hits = false,
        float aim = 0f, float kick = 0f, bool shot = false, bool spread = false, float lower = 0f, float hip = 0f, int active = 0)
    {
        var s = new OverlaySettings { Kind = OverlayKind.Laser };
        set?.Invoke(s);
        var scene = Live(s, Tilted);
        var f = scene.Frame;
        if (held) f.Flags |= OverlayFrame.FlagRatchetHeld;
        f.PoseActive = active;
        var trace = new LaserTrace();
        if (paint)
        {
            // A sweep right and up, then a hold, as fed tick by tick.
            for (int i = 0; i < 40; i++)
            {
                float a = i * 0.02f, b = i * 0.01f;
                var d = LaserTrace.Unit(MathF.Sin(a), MathF.Sin(b), -MathF.Cos(a) * MathF.Cos(b));
                trace.Add(d.X, d.Y, d.Z, 9_000 + i * 16, false, new LaserTrace.Style { Draw = s.LaserDraw, BrushDeg = 3f, SnakeDeg = s.LaserSnake ? s.LaserSnakeDeg : 0f }, fire: i is > 10 and < 20, aim: i > 30);
            }
        }
        if (hits)
        {
            trace.AddHit(0.1f, 0.05f, -0.99f, 0.02f);
            trace.AddHit(-0.2f, 0.1f, -0.97f, 0.03f);
            trace.AddHit(0.3f, -0.1f, 0.95f, 0.02f);
        }
        scene.Laser = trace;
        scene.Aim = aim;
        scene.Kick = kick;
        scene.ShotAt = shot ? scene.NowTicks - 40 : -1;
        if (spread) (scene.SpreadX, scene.SpreadY) = (0.02f, -0.01f);
        scene.Lower = lower;
        scene.Hip = hip;
        scene.Firing = shot;
        return (scene, s);
    }
}
