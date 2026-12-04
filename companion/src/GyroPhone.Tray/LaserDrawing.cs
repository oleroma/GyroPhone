using System.Drawing;
using GyroPhone.Host;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tray;

/// <summary>
/// The laser pointer overlay (the phone's laser pointer display, ported): a see-through sphere seen
/// from a fixed angle (30° round, 30° above; with Perspective nearer parts bigger), its 15° grid and axes, the beam from
/// its centre out of the phone's back to the inside, a dot and a roll tick where it hits; Draw mode's
/// paint and Snake (<see cref="LaserTrace"/>, drawn by <see cref="PaintRenderer"/>). Far half first, then the beam, then the
/// near half (fainter, seen through the shell).
/// </summary>
internal static class LaserDrawing
{
    /// <summary>The axis letters, X, Y, Z: pitch, yaw, roll as the laser aims (facing −Z).</summary>
    private static readonly string[] AxisLetters = ["P", "Y", "R"];

    // The last GunFrameScale: its inputs and result (drawn by one thread at a time per window; a race only recomputes).
    private static string _frameKey = "";
    private static float _frameScale = 1f;

    /// <summary>LaserTrace.GunFrameScale for <paramref name="s"/>'s gun, fully hip fired and kicked, kept while its inputs stay the same.</summary>
    private static float GunFrameScale(OverlaySettings s)
    {
        var gun = s.Gun();
        float kickK = Math.Clamp(s.KickOf(gun), 0f, 3f) * 2f, hip = Math.Clamp(s.GunHipPull, 0f, 1f);
        string key = $"{gun.Key} {hip} {kickK} {s.LaserAxonometric} {s.Perspective}";
        if (key == _frameKey) return _frameScale;
        float scale = LaserTrace.GunFrameScale(LaserTrace.Aim([1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f]), s.LaserAxonometric, s.Perspective, gun, hip, kickK);
        (_frameScale, _frameKey) = (scale, key);
        return scale;
    }

    // The gun's flat items, made again each time it moves (one per drawing thread).
    [ThreadStatic] private static Gpu3D.FlatList? GunList;

    // A Draw each shot hit's corners.
    private const int HitSides = 12;

    /// <summary>The pose as the laser aims: turned by the phone, with its roll axis (<see cref="LaserTrace.Aim"/>); a trackball the way picked (<see cref="LaserTrace.Faces"/>); a game camera already aims ahead.</summary>
    public static float[] Aimed(float[] m, OverlaySettings s) => s.TurnsWith switch
    {
        OverlayTurnsWith.Phone => LaserTrace.Aim(m),
        OverlayTurnsWith.Trackball => LaserTrace.Faces(m, s.LaserFaces),
        _ => m,
    };

    /// <summary>What moves the pointer's look this picture: its paint, the ratchet, the gimbal axes turning, and the gun's aim, kick, shot, lowering and hip fire.</summary>
    public readonly record struct State(LaserTrace? Trace, long NowMs, bool Held, int Active = 0, float Aim = 0f, float Kick = 0f, long ShotAt = -1,
        float Lower = 0f, float Hip = 0f);

    /// <summary>
    /// Draws the pointer posed <paramref name="m"/> (as <see cref="Aimed"/> gives it); <paramref name="raw"/> is the pose
    /// before that, which a trackball's sphere turns by in Fixed pointer mode, so Pointer faces moves only the pointer.
    /// <paramref name="buf"/> (the window's) keeps the grid between pictures.
    /// </summary>
    public static void Draw(ICanvas g, RectangleF area, OverlaySettings s, float[] m, State state, float[]? raw = null, DrawBuffers? buf = null)
    {
        var p = new Picture(g, area, s, m, state, raw, buf);
        if (s.LaserRifle) p.DrawGunLook();
        else if (p.Crosshair) p.DrawCrosshairLook();
        else p.DrawSphereLook();
    }

    /// <summary>One picture of the pointer: what its parts share (place, size, pose, colours), and each part's drawing.</summary>
    private sealed class Picture
    {
        private readonly ICanvas g;
        private readonly RectangleF area;
        private readonly OverlaySettings s;
        private readonly float[] m;
        private readonly LaserTrace? trace;
        private readonly bool held;
        private readonly DrawBuffers? buf;
        private readonly float aim, kick, lower, hip;
        private readonly long shotAt;
        /// <summary>The sphere's radius and centre (pixels), and a line's width.</summary>
        private readonly float r, px;
        private readonly PointF c;
        /// <summary>Sphere turns: everything on it is seen from the pose, so the beam stays ahead; else null.</summary>
        private readonly float[]? turned;
        private readonly (float X, float Y, float Z) beam;
        private readonly Color grid;
        private readonly Color[] axisColors;
        /// <summary>The view's turn (shown frame to picture) for the card: the axonometric view after the sphere's turn.</summary>
        private readonly float[] viewTurn;
        private readonly float persp;
        /// <summary>Held (None) gimbal axes and those the gyro is turning now (bit 0 yaw, 1 pitch, 2 roll).</summary>
        private readonly int locks, active;
        /// <summary>The Sphere look's gimbal rings, turning with the laser's axes; null when not shown.</summary>
        private readonly (float X, float Y, float Z)[][]? gimbal;
        /// <summary>The way colours, in LaserTrace.DirectionColor's order.</summary>
        private readonly uint[] moveColors = new uint[6];
        /// <summary>The muzzle flash's age now (ms), or −1 when there is none or Muzzle flash is off.</summary>
        private readonly float flashMs;
        private readonly int flashHot, flashEnd;
        private readonly Guns.Gun gun;
        /// <summary>Kick size scales the gun's own recoil (50% is the gun as it is).</summary>
        private readonly float kickK;
        /// <summary>Where the beam hits the sphere, and its depth there.</summary>
        private readonly PointF hit;
        private readonly float hitZ;
        private readonly Color beamCol;

        /// <summary>The crosshair look (no sphere or beam).</summary>
        public readonly bool Crosshair;

        public Picture(ICanvas g, RectangleF area, OverlaySettings s, float[] m, State state, float[]? raw, DrawBuffers? buf)
        {
            (this.g, this.area, this.s, this.m, this.buf) = (g, area, s, m, buf);
            (trace, held, aim, kick, shotAt, lower, hip) = (state.Trace, state.Held, state.Aim, state.Kick, state.ShotAt, state.Lower, state.Hip);
            // The gun look drawn a little smaller where hip fire would push the gun out of its frame.
            r = Math.Min(area.Width, area.Height) / 2f * 0.95f * (s.LaserRifle ? GunFrameScale(s) : 1f);
            c = new PointF(area.X + area.Width / 2f, area.Y + area.Height / 2f);
            px = Math.Clamp(r * 0.006f, 1f, 3f);
            turned = !s.LaserSphereTurns ? null : s.TurnsWith == OverlayTurnsWith.Trackball && raw != null ? raw : m;
            beam = LaserTrace.Beam(m);
            Crosshair = s.LaserCrosshair && !s.LaserRifle;
            grid = Color.FromArgb(s.Color("grid"));
            axisColors = [Color.FromArgb(s.Color("x")), Color.FromArgb(s.Color("y")), Color.FromArgb(s.Color("z"))];
            viewTurn = ViewTurn(s.LaserAxonometric, turned);
            persp = s.Perspective ? LaserTrace.CameraDistance : 0f;
            locks = s.GimbalLocks;
            active = s.IsTrackball ? state.Active : 0;
            if (s.LaserGimbal && !s.LaserRifle && !Crosshair)
                gimbal = [LaserTrace.GimbalRing(0, m), LaserTrace.GimbalRing(1, m), LaserTrace.GimbalRing(2, m)];
            for (int i = 0; i < 6; i++) moveColors[i] = unchecked((uint)s.Color(OverlaySettings.LaserMoves[i]));
            flashMs = !s.MuzzleFlash || shotAt < 0 || state.NowMs - shotAt >= GyroPhone.Host.MuzzleFlash.LengthMs ? -1f : state.NowMs - shotAt;
            (flashHot, flashEnd) = (s.Color("flash"), s.Color("flash_end"));
            gun = s.Gun();
            kickK = Math.Clamp(s.KickOf(gun), 0f, 3f) * 2f;
            (hit, hitZ) = At(beam.X, beam.Y, beam.Z);
            beamCol = Color.FromArgb(s.Color("beam"));
            if (held) beamCol = Fade(beamCol, 0.35f);
        }

        private (PointF P, float Z) At(float x, float y, float z)
        {
            var v = LaserTrace.ToView(x, y, z, s.LaserAxonometric, turned);
            float k = s.Perspective ? LaserTrace.Perspective(v.Z) : 1f;
            return (new PointF(c.X + v.X * r * k, c.Y - v.Y * r * k), v.Z);
        }

        /// <summary>A point of the laser's own frame (turned by its pose) in the picture.</summary>
        private PointF Posed((float X, float Y, float Z) p) => At(m[0] * p.X + m[1] * p.Y + m[2] * p.Z, m[3] * p.X + m[4] * p.Y + m[5] * p.Z, m[6] * p.X + m[7] * p.Y + m[8] * p.Z).P;

        private static Color Fade(Color col, float k) => Color.FromArgb(Math.Clamp((int)(col.A * k), 0, 255), col);

        /// <summary>The sphere look: grid, rings, axes and paint on its far half, the beam and its spot, then the near half over them.</summary>
        public void DrawSphereLook()
        {
            var sphere = Color.FromArgb(s.Color("sphere"));
            var lit = Color.FromArgb(sphere.A, sphere.R + (int)((255 - sphere.R) * 0.35f), sphere.G + (int)((255 - sphere.G) * 0.35f), sphere.B + (int)((255 - sphere.B) * 0.35f));
            g.FillBall(new RectangleF(c.X - r, c.Y - r, 2 * r, 2 * r), new PointF(c.X - r * 0.35f, c.Y - r * 0.4f), lit, sphere);
            bool hitFront = hitZ > 0f;
            if (s.LaserGrid) Grid(false, grid);
            Rings(false);
            Axes(false);
            Paint(false);
            if (!hitFront) Spot();
            g.DrawLine(beamCol, px * 2.5f, c, hit, round: true);
            g.FillEllipse(beamCol, new RectangleF(c.X - px * 3, c.Y - px * 3, px * 6, px * 6));
            Paint(true);
            if (s.LaserGrid) Grid(true, Fade(grid, 0.6f));
            Rings(true);
            Axes(true);
            if (hitFront) Spot();
            g.DrawEllipse(grid, px * 1.5f, new RectangleF(c.X - r, c.Y - r, 2 * r, 2 * r));
        }

        /// <summary>The crosshair look: no sphere or beam; a crosshair lying on the sphere where it aims.</summary>
        public void DrawCrosshairLook()
        {
            if (s.LaserGrid) Grid(false, grid);
            Axes(false);
            Paint(false);
            DrawCrosshair();
            Paint(true);
            if (s.LaserGrid) Grid(true, Fade(grid, 0.6f));
            Axes(true);
        }

        /// <summary>The gun look: no sphere or beam; the paint still lands where it aims.</summary>
        public void DrawGunLook()
        {
            Axes(false);
            Paint(false);
            DrawGun();
            if (aim > 0f) LaserSight();
            MuzzleFlash();
            Paint(true);
            Axes(true);
        }

        /// <summary>
        /// The grid's lines (picture x, y on the sphere), on the near half (front) or the far one: with perspective
        /// each point by its depth, ±√(1 − x² − y²). Kept (with their built shapes, by the canvas) until the
        /// lines, the window's size or Perspective change: a still sphere's grid is never built again.
        /// </summary>
        private void Grid(bool front, Color col)
        {
            if (GridOnCard(front, col)) return;
            var memo = GridPoints(front);
            g.DrawLinesSet(col, px, memo.Points, memo.Stamp);
        }

        /// <summary>On the graphics card: the grid's circles go up once, then only the view's turn. False when the card can't.</summary>
        private bool GridOnCard(bool front, Color col)
        {
            int gridLook = HashCode.Combine(col.ToArgb(), px, persp, c, r, front);
            return Gpu3D.Draw(g, area, front ? "grid-front" : "grid-back", new Gpu3D.Key(gridLook, Gpu3D.TurnOf(viewTurn), area, 0),
                (viewTurn, c, r, col, px, persp, front), static (f, st) =>
                {
                    f.Perspective = st.persp;
                    f.Lines(f.Geometry("laser:grid", GridGeo), st.viewTurn, st.c, st.r, st.col, st.px, st.front ? Gpu3D.Side.Front : Gpu3D.Side.Back);
                });
        }

        /// <summary>On the CPU: the grid's lines in the picture (made again for a turning sphere), kept in the window's buffers.</summary>
        private DrawBuffers.GridPoints GridPoints(bool front)
        {
            var gl = buf != null ? buf.GridFor(s.LaserAxonometric, turned) : LaserTrace.GridFor(s.LaserAxonometric, turned);
            var lines = front ? gl.Front : gl.Back;
            var memo = buf == null ? new DrawBuffers.GridPoints() : front ? buf.GridFront : buf.GridBack;
            if (ReferenceEquals(memo.Lines, lines) && memo.Cx == c.X && memo.Cy == c.Y && memo.R == r && memo.Perspective == s.Perspective) return memo;
            // The arrays filled again in place when the lines are as many and as long (a turning sphere's grid).
            var all = memo.Points.Length == lines.Count ? memo.Points : new PointF[lines.Count][];
            for (int n = 0; n < lines.Count; n++)
            {
                var l = lines[n];
                var pts = all[n] = all[n] is { } kept && kept.Length == l.Length ? kept : new PointF[l.Length];
                for (int i = 0; i < l.Length; i++)
                {
                    float k = 1f;
                    if (s.Perspective)
                    {
                        float z = MathF.Sqrt(Math.Max(0f, 1f - l[i].X * l[i].X - l[i].Y * l[i].Y));
                        k = LaserTrace.Perspective(front ? z : -z);
                    }
                    pts[i] = new PointF(c.X + l[i].X * r * k, c.Y - l[i].Y * r * k);
                }
            }
            (memo.Lines, memo.Cx, memo.Cy, memo.R, memo.Perspective, memo.Points) = (lines, c.X, c.Y, r, s.Perspective, all);
            memo.Stamp++;
            return memo;
        }

        /// <summary>A dashed line: every other piece of it.</summary>
        private void Dashed(Color col, float w, PointF[] pts)
        {
            float dash = px * 4f, on = 0f;
            bool draw = true;
            var run = new List<PointF> { pts[0] };
            for (int k = 1; k < pts.Length; k++)
            {
                var a = pts[k - 1];
                var b = pts[k];
                float len = MathF.Sqrt((b.X - a.X) * (b.X - a.X) + (b.Y - a.Y) * (b.Y - a.Y));
                float done = 0f;
                while (len - done > dash - on)
                {
                    done += dash - on;
                    var q = new PointF(a.X + (b.X - a.X) * done / len, a.Y + (b.Y - a.Y) * done / len);
                    if (draw) { run.Add(q); if (run.Count >= 2) g.DrawLines(col, w, run.ToArray()); }
                    run.Clear();
                    run.Add(q);
                    draw = !draw;
                    on = 0f;
                }
                on += len - done;
                run.Add(b);
            }
            if (draw && run.Count >= 2) g.DrawLines(col, w, run.ToArray());
        }

        private void Padlock(PointF p, Color col)
        {
            float k = px * 3.5f;
            g.FillRectangle(col, new RectangleF(p.X - k, p.Y - k * 0.4f, 2 * k, 1.6f * k));
            g.DrawEllipse(col, px * 1.3f, new RectangleF(p.X - k * 0.65f, p.Y - k * 1.5f, 1.3f * k, 2.2f * k));
        }

        private static readonly Color LockedColor = Color.FromArgb(0xFF, 0x8A, 0x8F, 0x98);
        /// <summary>A laser axis i (X pitch, Y yaw, Z roll) is gimbal axis GimbalOf[i].</summary>
        private static readonly int[] GimbalOf = [1, 0, 2];

        /// <summary>The laser's own axes on the near half (front) or the far one, turning with it: held ones dashed with a padlock, turning ones thicker.</summary>
        private void Axes(bool front)
        {
            if (!s.LaserAxes) return;
            for (int i = 0; i < 3; i++)
                for (int sign = 1; sign >= -1; sign -= 2)
                    AxisEnd(i, sign, front);
        }

        /// <summary>Axis <paramref name="i"/>'s <paramref name="sign"/> end (column i of the pose), with its tip and letter on the + end.</summary>
        private void AxisEnd(int i, int sign, bool front)
        {
            float ax = m[i], ay = m[3 + i], az = m[6 + i];
            bool locked = (locks & (1 << GimbalOf[i])) != 0, lit = (active & (1 << GimbalOf[i])) != 0;
            var (p, z) = At(sign * ax, sign * ay, sign * az);
            if (z > 0f != front) return;
            var a = locked ? LockedColor : axisColors[i];
            var lineCol = Fade(a, (sign > 0 ? 1f : 0.4f) * (front ? 0.7f : 1f));
            float lw = px * (lit ? 3f : 1.5f);
            if (locked) Dashed(lineCol, lw, [c, p]);
            else g.DrawLine(lineCol, lw, c, p, round: true);
            if (sign < 0) return;
            if (locked) Padlock(p, a);
            else
            {
                float rr = px * (lit ? 3.5f : 2.5f);
                g.FillEllipse(a, new RectangleF(p.X - rr, p.Y - rr, rr * 2, rr * 2));
            }
            // Its letter just beyond the tip: P (X), Y (Y), R (Z), as the laser aims.
            float k = 1f + 12f * px / r;
            var q = At(k * ax, k * ay, k * az).P;
            float size = 11f * px;
            g.DrawText(AxisLetters[i], size, true, Fade(a, front ? 0.8f : 1f), new RectangleF(q.X - size, q.Y - size, size * 2, size * 2), TextAlign.Center, TextAlign.Center);
        }

        /// <summary>Gimbal ring i's colour: its axis's (yaw Y green, pitch X red, roll Z blue).</summary>
        private static readonly int[] RingColorOf = [1, 0, 2];

        /// <summary>The gimbal rings' near (front) or far halves, coloured as their axes.</summary>
        private void Rings(bool front)
        {
            if (gimbal == null) return;
            bool onCard = RingsOnCard(front);
            for (int i = 0; i < 3; i++)
            {
                bool locked = (locks & (1 << i)) != 0;
                if (onCard && !locked) continue;
                Ring(gimbal[i], i, front);
            }
        }

        /// <summary>On the graphics card: the rings not held (dashed ones stay on the CPU), turned there with the laser's pose.</summary>
        private bool RingsOnCard(bool front)
        {
            var ringTurn = Mul(viewTurn, m);
            int ringLook = HashCode.Combine(HashCode.Combine(axisColors[0].ToArgb(), axisColors[1].ToArgb(), axisColors[2].ToArgb()), px, persp, c, r, front, locks, active);
            return Gpu3D.Draw(g, area, front ? "rings-front" : "rings-back", new Gpu3D.Key(ringLook, Gpu3D.TurnOf(ringTurn), area, 0),
                (ringTurn, c, r, px, persp, front, locks, active, axisColors), static (f, st) =>
                {
                    f.Perspective = st.persp;
                    for (int i = 0; i < 3; i++)
                    {
                        bool locked = (st.locks & (1 << i)) != 0, lit = (st.active & (1 << i)) != 0;
                        if (locked) continue;
                        var a = st.axisColors[RingColorOf[i]];
                        var col = Color.FromArgb(Math.Clamp((int)(a.A * (lit ? 1f : 0.75f) * (st.front ? 1f : 0.45f)), 0, 255), a);
                        float w = st.px * (lit ? 3.5f : st.front ? 2.5f : 1.5f);
                        int ring = i;
                        f.Lines(f.Geometry($"laser:ring{i}", b => RingGeo(b, ring)), st.ringTurn, st.c, st.r, col, w, st.front ? Gpu3D.Side.Front : Gpu3D.Side.Back);
                    }
                });
        }

        /// <summary>On the CPU: ring <paramref name="i"/>'s runs on this half, dashed while held.</summary>
        private void Ring((float X, float Y, float Z)[] ring, int i, bool front)
        {
            bool locked = (locks & (1 << i)) != 0, lit = (active & (1 << i)) != 0;
            var col = Fade(axisColors[RingColorOf[i]], (locked ? 0.25f : lit ? 1f : 0.75f) * (front ? 1f : 0.45f));
            float w = px * (lit ? 3.5f : front ? 2.5f : 1.5f);
            var run = new List<PointF>(66);
            void Flush()
            {
                if (run.Count >= 2)
                {
                    if (locked) Dashed(col, w, run.ToArray());
                    else g.DrawLines(col, w, run.ToArray());
                }
                run.Clear();
            }
            foreach (var pt in ring)
            {
                var (p, z) = At(pt.X, pt.Y, pt.Z);
                if (z > 0f == front) run.Add(p); else Flush();
            }
            Flush();
        }

        /// <summary>Paint and Snake: drawn on the sphere's far half under the beam and its near half over it (PaintRenderer).</summary>
        private void Paint(bool front)
        {
            if (trace == null) return;
            PaintRenderer.Draw(g, trace, s, front, c, r, turned, moveColors);
            if (s.LaserShotDraw && s.LaserDraw) Hits(trace, front);
        }

        /// <summary>
        /// Draw each shot's hits on the near or far half, in the Fire colours (Fire behind on the far half), each a little
        /// disc lying on the sphere as Hit look shows it: a dot, a ring, a cross, or a bullet hole (a dark centre in a bright rim).
        /// </summary>
        private void Hits(LaserTrace t, bool front)
        {
            if (t.HitCount == 0) return;
            int look = Math.Clamp(s.LaserHitLook, 0, LaserTrace.HitLooks.Length - 1);
            var col = Color.FromArgb(s.Color(front ? "fire" : "fire_behind"));
            var dark = Color.FromArgb((int)(col.A * 0.9f), 15, 13, 10);
            var h = t.Hits;
            var disc = new PointF[HitSides];
            var hole = new PointF[HitSides];
            float w = Math.Max(px * 1.2f, 1f);
            for (int n = 0; n < t.HitCount; n++)
            {
                float x = h[n * 4], y = h[n * 4 + 1], z = h[n * 4 + 2];
                var (p0, d0) = At(x, y, z);
                if (d0 > 0f != front) continue;
                // Across the sphere there: right (round its up) and up.
                var u = MathF.Abs(y) > 0.99f ? (X: 1f, Y: 0f, Z: 0f) : LaserTrace.Unit(-z, 0f, x);
                var v = (X: y * u.Z - z * u.Y, Y: z * u.X - x * u.Z, Z: x * u.Y - y * u.X);
                float k = MathF.Tan(h[n * 4 + 3]);
                var pa = At(x + u.X * k, y + u.Y * k, z + u.Z * k).P;
                var pb = At(x + v.X * k, y + v.Y * k, z + v.Z * k).P;
                float ax = pa.X - p0.X, ay = pa.Y - p0.Y, bx = pb.X - p0.X, by = pb.Y - p0.Y;
                if (look == 2)
                {
                    g.DrawLine(col, w * 1.5f, new PointF(p0.X - ax - bx, p0.Y - ay - by), new PointF(p0.X + ax + bx, p0.Y + ay + by), true);
                    g.DrawLine(col, w * 1.5f, new PointF(p0.X - ax + bx, p0.Y - ay + by), new PointF(p0.X + ax - bx, p0.Y + ay - by), true);
                    continue;
                }
                for (int i = 0; i < HitSides; i++)
                {
                    float an = i * 2f * MathF.PI / HitSides, cs = MathF.Cos(an), sn = MathF.Sin(an);
                    disc[i] = new PointF(p0.X + ax * cs + bx * sn, p0.Y + ay * cs + by * sn);
                    hole[i] = new PointF(p0.X + (ax * cs + bx * sn) * 0.55f, p0.Y + (ay * cs + by * sn) * 0.55f);
                }
                if (look == 1) g.DrawPolygon(col, w * 1.3f, disc);
                else g.FillPolygon(col, disc);
                if (look == 3) g.FillPolygon(dark, hole);
            }
        }

        /// <summary>
        /// The gun's muzzle blast (MuzzleFlash): a flame plume out along the barrel and four short jets slanting out round
        /// it, as wide as its muzzle (Bore) and as long as its calibre (Flash), white, then the Flash colour, then Flash end
        /// as they shrink and fade, with a white-hot core; each shot its own lengths and turn. As the phone's muzzleFlash.
        /// </summary>
        private void MuzzleFlash()
        {
            float gl = GyroPhone.Host.MuzzleFlash.Glow(flashMs);
            if (gl <= 0f) return;
            var mz = LaserTrace.MuzzleAt(aim, kick * kickK, gun, lower, hip);
            var tip = Posed(mz);
            long step = shotAt;
            float Rnd(int i) => Math.Abs(((step * 7919L + i * 104729L) ^ (step >> 3)) % 1000L) / 1000f;
            var fireCol = Color.FromArgb(GyroPhone.Host.MuzzleFlash.Color(flashMs, flashHot, flashEnd, flashEnd & 0x00FFFFFF));
            // Bursts out at once, then shrinks back as it cools; scaled by the gun's Flash size.
            float grow = (0.55f + 0.45f * MathF.Sqrt(gl)) * s.FlashOf(gun);
            float width = gun.Bore * gun.Fit * 2.4f * r * grow;
            float glowR = width * 2.2f;
            g.FillEllipse(Fade(fireCol, 0.3f * gl), new RectangleF(tip.X - glowR, tip.Y - glowR, glowR * 2, glowR * 2));
            float len = gun.Flash * gun.Fit * grow * (0.8f + 0.4f * Rnd(0));
            float turn = Rnd(1) * 1.5708f;
            const float slant = 0.9f; // about 52° off the barrel
            var core = Color.FromArgb(Math.Clamp((int)(fireCol.A * gl), 0, 255), 255, 255, 255);
            for (int k = 0; k < 4; k++)
            {
                float a = turn + k * 1.5708f;
                Flame(mz, tip, MathF.Cos(a) * MathF.Sin(slant), MathF.Sin(a) * MathF.Sin(slant), -MathF.Cos(slant), len * (0.3f + 0.2f * Rnd(k + 2)), width * 0.6f, fireCol);
            }
            Flame(mz, tip, 0f, 0f, -1f, len, width, fireCol);
            Flame(mz, tip, 0f, 0f, -1f, len * 0.45f, width * 0.5f, core);
            float cr = width * 0.45f;
            g.FillEllipse(core, new RectangleF(tip.X - cr, tip.Y - cr, cr * 2, cr * 2));
        }

        /// <summary>One flame from the muzzle <paramref name="mz"/> (at <paramref name="tip"/> in the picture) along gun direction (dx, dy, dz), len long, w wide at its widest.</summary>
        private void Flame((float X, float Y, float Z) mz, PointF tip, float dx, float dy, float dz, float len, float w, Color col)
        {
            var d = LaserTrace.RifleAt(dx, dy, dz, 0f, kick * kickK, true, gun, lower);
            var e = Posed((mz.X + d.X * len, mz.Y + d.Y * len, mz.Z + d.Z * len));
            float fx = e.X - tip.X, fy = e.Y - tip.Y, fl = MathF.Sqrt(fx * fx + fy * fy);
            if (fl < w * 0.5f)
            {
                // Seen end on: a round burst.
                float rr = w * 0.7f;
                g.FillEllipse(col, new RectangleF(tip.X - rr, tip.Y - rr, rr * 2, rr * 2));
                return;
            }
            float nx = -fy / fl * w / 2f, ny = fx / fl * w / 2f;
            g.FillPolygon(col, [
                new PointF(tip.X + nx * 0.6f, tip.Y + ny * 0.6f),
                new PointF(tip.X + fx * 0.35f + nx * 1.3f, tip.Y + fy * 0.35f + ny * 1.3f),
                e,
                new PointF(tip.X + fx * 0.35f - nx * 1.3f, tip.Y + fy * 0.35f - ny * 1.3f),
                new PointF(tip.X - nx * 0.6f, tip.Y - ny * 0.6f),
            ]);
        }

        /// <summary>
        /// The rifle's laser sight while aiming (aim eases it in): a thin line in the Aim colour from its muzzle along
        /// the barrel to where it lands on the sphere, and a dot there with a soft halo. As the phone's laserSight.
        /// </summary>
        private void LaserSight()
        {
            var tip = Posed(LaserTrace.MuzzleAt(aim, kick * kickK, gun, lower, hip));
            var col = Color.FromArgb(s.Color("aim"));
            // Straight along the barrel: the dot kicks with it (the paint stays on the aim).
            var sh = LaserTrace.SightHit(m, aim, kick * kickK, gun, lower, hip);
            var dot = At(sh.X, sh.Y, sh.Z).P;
            g.DrawLine(Fade(col, 0.25f * aim), px * 4f, tip, dot, round: true);
            g.DrawLine(Fade(col, 0.8f * aim), px * 1.2f, tip, dot, round: true);
            float size = r * 0.025f, halo = size * 2.5f, core = size * 0.4f;
            g.FillEllipse(Fade(col, 0.3f * aim), new RectangleF(dot.X - halo, dot.Y - halo, halo * 2, halo * 2));
            g.FillEllipse(Fade(col, aim), new RectangleF(dot.X - size, dot.Y - size, size * 2, size * 2));
            g.FillEllipse(Color.FromArgb(Math.Clamp((int)(col.A * 0.9f * aim), 0, 255), 255, 255, 255), new RectangleF(dot.X - core, dot.Y - core, core * 2, core * 2));
        }

        /// <summary>Where the beam hits: a soft glow, the dot (foreshortened toward the rim, seen edge-on there) and its roll tick.</summary>
        private void Spot()
        {
            var dotCol = Color.FromArgb(s.Color("dot"));
            if (held) dotCol = Fade(dotCol, 0.35f);
            float size = r * 0.06f * (0.5f + 0.5f * MathF.Abs(hitZ));
            g.FillEllipse(Fade(beamCol, 0.35f), new RectangleF(hit.X - size * 2, hit.Y - size * 2, size * 4, size * 4));
            g.FillEllipse(dotCol, new RectangleF(hit.X - size, hit.Y - size, size * 2, size * 2));
            if (LaserTrace.RollTick(m, beam) is { } t)
            {
                const float k = 0.22f;
                var tip = At(beam.X + t.X * k, beam.Y + t.Y * k, beam.Z + t.Z * k).P;
                g.DrawLine(dotCol, px * 2f, hit, tip, round: true);
            }
        }

        /// <summary>The gun's body: its real model or its flat faces on the graphics card, else its faces filled and outlined here, far to near.</summary>
        private void DrawGun()
        {
            var body = Color.FromArgb(s.Color("rifle"));
            float edge = Math.Max(1f, px * 0.75f);
            float k = kick * kickK;
            if (GunOnCard(body, edge, k)) return;
            foreach (var f in LaserTrace.RifleFaces(m, s.LaserAxonometric, turned, s.Perspective, aim, k, gun, lower, s.GunScope, hip))
            {
                var pts = new PointF[f.Corners.Length];
                for (int i = 0; i < pts.Length; i++) pts[i] = new PointF(c.X + f.Corners[i].X * r, c.Y - f.Corners[i].Y * r);
                g.FillPolygon(Color.FromArgb(body.A, (int)(body.R * f.Light), (int)(body.G * f.Light), (int)(body.B * f.Light)), pts);
                g.DrawPolygon(Color.FromArgb(body.A, body.R / 2, body.G / 2, body.B / 2), edge, pts);
            }
        }

        /// <summary>
        /// On the graphics card: the real gun (its model, lit as the phone's real look) where it has one, else its faces
        /// worked out here (cheap), filled and outlined there. False when the card can't.
        /// </summary>
        private bool GunOnCard(Color body, float edge, float k)
        {
            int look = HashCode.Combine(HashCode.Combine(body.ToArgb(), gun.Key, s.GunScope, s.LaserAxonometric, s.Perspective, c, r),
                HashCode.Combine(aim, k, lower, hip), turned == null ? 0 : HashCode.Combine(turned[0], turned[1], turned[2], turned[3], turned[4], turned[5], turned[6], turned[7]));
            int turnedKey = turned == null ? 0 : turned[8].GetHashCode();
            var gunState = (m, s, turned, aim, k, gun, lower, hip, c, r, body, edge);
            bool real = RealGun.Has(gun.Key) && Gpu3D.Draw(g, area, "gun-real", new Gpu3D.Key(HashCode.Combine(look, 2), Gpu3D.TurnOf(m), area, turnedKey), gunState,
                static (f, st) => RealGun.Draw(f, st.gun, st.m, st.s.LaserAxonometric, st.turned, st.s.Perspective, st.aim, st.k, st.lower, st.s.GunScope, st.hip,
                    st.c, st.r, st.body));
            return real || Gpu3D.Draw(g, area, "gun", new Gpu3D.Key(look, Gpu3D.TurnOf(m), area, turnedKey), gunState, static (f, st) =>
            {
                var list = GunList ??= new Gpu3D.FlatList();
                list.Clear();
                var outline = Color.FromArgb(st.body.A, st.body.R / 2, st.body.G / 2, st.body.B / 2);
                Span<PointF> pts = stackalloc PointF[64];
                foreach (var face in LaserTrace.RifleFaces(st.m, st.s.LaserAxonometric, st.turned, st.s.Perspective, st.aim, st.k, st.gun, st.lower, st.s.GunScope, st.hip))
                {
                    int n = Math.Min(face.Corners.Length, pts.Length);
                    for (int i = 0; i < n; i++) pts[i] = new PointF(st.c.X + face.Corners[i].X * st.r, st.c.Y - face.Corners[i].Y * st.r);
                    list.Fill(pts[..n], Color.FromArgb(st.body.A, (int)(st.body.R * face.Light), (int)(st.body.G * face.Light), (int)(st.body.B * face.Light)));
                    list.Outline(pts[..n], outline, st.edge);
                }
                f.Flat(list);
            });
        }

        /// <summary>
        /// The crosshair, lying on the sphere where it aims: shrunk by aiming, kicked out by firing, coloured by the way
        /// the beam last moved, aiming and each shot's flash.
        /// </summary>
        private void DrawCrosshair()
        {
            const float rad = MathF.PI / 180f;
            // Aiming shrinks it to the Aim display's size.
            float ak = 1f + (Math.Clamp(s.LaserAimSize, 0.1f, 1f) - 1f) * aim;
            // Firing kicks it out (CrosshairKick): the lines alone, or evenly with their thickness and the dot.
            float kk = 1f + Math.Clamp(s.KickOf(gun), 0f, 3f) * gun.Recoil.Strength * kick;
            bool even = !s.CrosshairKickLinesOnly;
            var ch = LaserTrace.CrosshairOn(m, beam, s.CrosshairShape, s.CrosshairSize * rad * ak * kk, s.CrosshairGap * rad * ak * kk, s.CrosshairDot,
                s.CrosshairSize * rad * ak * (even ? kk : 1f));
            var color = CrosshairColor();
            float glow = GyroPhone.Host.MuzzleFlash.Glow(flashMs);
            var o = Color.FromArgb(s.Color("crosshair_outline"));
            var outline = Color.FromArgb(Math.Min(o.A, color.A), o);
            float w = Math.Clamp(s.CrosshairThickness, 0.5f, 8f) * px * (even ? Math.Max(kk, 0.2f) : 1f);
            var dot = ch.Dot is { } d ? Pts(d) : null;
            if (s.CrosshairOutline)
            {
                foreach (var l in ch.Lines) g.DrawLines(outline, w + 2f * px, Pts(l));
                if (dot != null) g.DrawPolygon(outline, 2f * px, dot);
            }
            if (glow > 0f)
            {
                // The flash's burst of light: two soft, wide strokes under the lines.
                foreach (var (wide, a) in new[] { (w + 10f * px, 0.22f), (w + 5f * px, 0.4f) })
                {
                    var gc = Fade(color, a * glow);
                    foreach (var l in ch.Lines) g.DrawLines(gc, wide, Pts(l));
                    if (dot != null) g.DrawPolygon(gc, wide, dot);
                }
            }
            foreach (var l in ch.Lines) g.DrawLines(color, w, Pts(l));
            if (dot != null) g.FillPolygon(color, dot);
        }

        /// <summary>
        /// The crosshair's colour: the way the beam last moved (it keeps the last way's when the beam stops); aiming turns
        /// it laser red; each shot flashes white, then yellow, then orange, and back; faded while the ratchet is held.
        /// </summary>
        private Color CrosshairColor()
        {
            var color = Color.FromArgb(unchecked((int)LaserTrace.DirectionColor(trace?.Moving ?? (0f, 0f, 0f), moveColors)));
            if (aim > 0f) color = Color.FromArgb(GyroPhone.Host.MuzzleFlash.Mix(color.ToArgb(), s.Color("crosshair_aim"), aim));
            if (flashMs >= 0f) color = Color.FromArgb(GyroPhone.Host.MuzzleFlash.Color(flashMs, flashHot, flashEnd, color.ToArgb()));
            if (held) color = Fade(color, 0.35f);
            return color;
        }

        /// <summary>Points on the sphere in the picture.</summary>
        private PointF[] Pts((float X, float Y, float Z)[] l)
        {
            var pts = new PointF[l.Length];
            for (int i = 0; i < l.Length; i++) pts[i] = At(l[i].X, l[i].Y, l[i].Z).P;
            return pts;
        }
    }

    /// <summary>The picture's turn of the shown frame: the axonometric view (or none) after the sphere's turn (applied transposed, as <see cref="LaserTrace.ToView"/>).</summary>
    private static float[] ViewTurn(bool axon, float[]? turned)
    {
        float[] t = turned is { } tt ? [tt[0], tt[3], tt[6], tt[1], tt[4], tt[7], tt[2], tt[5], tt[8]] : [1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f];
        return axon ? Mul(LaserTrace.View, t) : t;
    }

    /// <summary>Row-major 3×3 a · b.</summary>
    private static float[] Mul(float[] a, float[] b)
    {
        var o = new float[9];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                o[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
        return o;
    }

    /// <summary>The <see cref="LaserTrace.GridDeg"/>° grid's circles on the unit sphere (as <see cref="LaserTrace.GridFor"/> makes them).</summary>
    private static void GridGeo(Gpu3D.GeoBuilder b)
    {
        int steps = LaserTrace.GridSteps;
        void Circle(Func<double, (float X, float Y, float Z)> point)
        {
            var q = point(0);
            for (int i = 1; i <= steps; i++)
            {
                var p = point(i * 2 * Math.PI / steps);
                b.Line(q.X, q.Y, q.Z, p.X, p.Y, p.Z);
                q = p;
            }
        }
        for (int lat = -90 + LaserTrace.GridDeg; lat < 90; lat += LaserTrace.GridDeg)
        {
            float a = lat * MathF.PI / 180f;
            Circle(t => LaserTrace.Dir(a, (float)t));
        }
        for (int lon = 0; lon < 180; lon += LaserTrace.GridDeg)
        {
            float sb = MathF.Sin(lon * MathF.PI / 180f), cb = MathF.Cos(lon * MathF.PI / 180f);
            Circle(t => ((float)Math.Cos(t) * sb, (float)Math.Sin(t), -(float)Math.Cos(t) * cb));
        }
    }

    /// <summary>Gimbal ring <paramref name="i"/> in the laser's own frame (<see cref="LaserTrace.GimbalRing"/> unturned).</summary>
    private static void RingGeo(Gpu3D.GeoBuilder b, int i)
    {
        var pts = LaserTrace.GimbalRing(i, [1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f]);
        for (int j = 1; j < pts.Length; j++) b.Line(pts[j - 1].X, pts[j - 1].Y, pts[j - 1].Z, pts[j].X, pts[j].Y, pts[j].Z);
    }
}
