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
        string hash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(transcript)))[..16];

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
