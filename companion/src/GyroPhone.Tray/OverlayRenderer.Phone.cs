using System.Drawing;
using System.Runtime.InteropServices;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;

namespace GyroPhone.Tray;

internal static partial class OverlayRenderer
{
    private static void DrawPhone(in PosePicture pose, float fit = 1f) => new PhonePicture(pose, fit).Draw();

    /// <summary>
    /// One picture of the phone overlay: the slab's size and place (from the layout and the window), how it is
    /// projected and lit, and each part's drawing: the handles and the slab back to front, and its screen.
    /// </summary>
    private sealed class PhonePicture
    {
        private readonly ICanvas g;
        private readonly RectangleF area;
        private readonly OverlayScene scene;
        private readonly OverlaySettings settings;
        private readonly bool live;
        private readonly float[] m;
        private readonly OverlayFrame f;
        private readonly OverlayLayout? layout;
        private readonly Color bodyColor;
        /// <summary>The screen's width over its height (the layout's), and the slab's screen and outline sizes in slab units.</summary>
        private readonly float aspect, sw, sh, bw, bh;
        private readonly bool portrait;
        /// <summary>Controller handles on the sides, and their size (as tall as the phone's short side held landscape).</summary>
        private readonly bool handles;
        private readonly float hw, hh;
        /// <summary>Half the window's shorter side (pixels, times the fit), the projection's scale, and the window's centre.</summary>
        private readonly float half, k, cx, cy;
        private readonly HandleDrawing.View view;
        /// <summary>The screen's plane, a hair in front of the slab's face.</summary>
        private readonly float zs = Thickness / 2f + 0.001f;

        public PhonePicture(in PosePicture pose, float fit)
        {
            (g, area, scene, settings, live, m) = pose;
            bodyColor = Opaque(settings.Color("body"));
            layout = scene.Layout;
            f = scene.Frame;

            // The slab: the screen's shape (from the layout) plus a thin bezel.
            aspect = layout is { WidthPx: > 0, HeightPx: > 0 } ? (float)layout.WidthPx / layout.HeightPx : 20f / 9f;
            portrait = aspect < 1f;
            float longSide = 2.2f;
            sw = portrait ? longSide * aspect : longSide;
            sh = portrait ? longSide : longSide / aspect;
            (bw, bh) = (sw + 2 * Bezel, sh + 2 * Bezel);

            handles = settings.Handles switch
            {
                OverlayHandles.Always => true,
                OverlayHandles.Off => false,
                _ => live && f.PadAttached,
            };
            (hw, hh) = HandleDrawing.Size((portrait ? longSide * aspect : longSide / aspect) + 2 * Bezel);
            // Size: fixed, so the slab (and its handles) fits the window however it is turned. Its bounding ball (radius R)
            // seen from CameraZ in perspective spans R·C/√(C²−R²) at scale 1: that fills the window's
            // shorter side, with a hair of margin for the edges' smoothing.
            float radius = handles
                ? MathF.Sqrt(MathF.Pow(bw + 2 * hw, 2) + MathF.Pow(Math.Max(bh, hh * (1 + 2 * HandleDrawing.ShoulderDepth)), 2)
                    + MathF.Pow(Thickness + 2 * HandleDrawing.ShoulderDepth * hh, 2)) / 2f
                : MathF.Sqrt(bw * bw + bh * bh + Thickness * Thickness) / 2f;
            half = (Math.Min(area.Width, area.Height) / 2f - 2f) * fit;
            k = Math.Max(1f, half * MathF.Sqrt(CameraZ * CameraZ - radius * radius) / (CameraZ * radius));
            cx = area.X + area.Width / 2f;
            cy = area.Y + area.Height / 2f;
            view = handles ? new HandleDrawing.View(Project, Faces, Shade) : default;
        }

        private PointF Project((float X, float Y, float Z) p)
        {
            var v = Mul(m, p);
            float s = k * CameraZ / (CameraZ - v.Z);
            return new PointF(cx + v.X * s, cy - v.Y * s);
        }

        private bool Faces((float X, float Y, float Z) at, (float X, float Y, float Z) normal)
        {
            var c = Mul(m, at);
            var n = Mul(m, normal);
            return n.X * -c.X + n.Y * -c.Y + n.Z * (CameraZ - c.Z) > 0;
        }

        private float Shade((float X, float Y, float Z) normal)
        {
            var n = Mul(m, normal);
            float d = n.X * Light.X + n.Y * Light.Y + n.Z * Light.Z;
            return 0.4f + 0.6f * Math.Max(0f, d);
        }

        /// <summary>A point of the screen (u right, v down, 0..1) in the phone's frame.</summary>
        private (float X, float Y, float Z) OnScreen(float u, float v) => ((u - 0.5f) * sw, (0.5f - v) * sh, zs);

        /// <summary>The handles and the phone, back to front: a handle nearer than the phone goes after it.</summary>
        public void Draw()
        {
            // Controls let go of still fade: another picture is due.
            bool fading = scene.Buffers.Lights.Step(layout, live ? f : null, scene.NowTicks);
            DrawAll();
            scene.Animating |= fading;
        }

        private void DrawAll()
        {
            if (DrawRealOnCard()) return;
            if (DrawPhoneOnCard()) return;
            DrawHandles(g, inFront: false);
            if (DrawBody(g)) DrawScreen(g, Project, 1f);
            DrawHandles(g, inFront: true);
        }

        /// <summary>The handles behind the phone (<paramref name="inFront"/> false) or in front of it.</summary>
        private void DrawHandles(ICanvas cv, bool inFront)
        {
            if (!handles) return;
            for (int side = -1; side <= 1; side += 2)
                if (HandleDrawing.InFront(view, side, bw) == inFront) DrawHandle(cv, side);
        }

        private void DrawHandle(ICanvas cv, int side) => HandleDrawing.Draw(cv, view, side, bw, hw, hh, Thickness, live ? f : null,
            Opaque(settings.Color("handles")), Opaque(settings.Color("handlesLit")), Idle, Math.Clamp(k * 0.008f, 1f, 3f));

        /// <summary>
        /// The real look, through the graphics card: the phone's and controller's models lit as real ones, the screen's
        /// picture as <see cref="ScreenPanel"/>. False when the card can't (then the plain look).
        /// </summary>
        private bool DrawRealOnCard()
        {
            if (!settings.RealLook || g is not D2DCanvas d2 || d2.Gpu is not { } gpu || PhoneOnCpu || Gpu3D.LitStatus.Length > 0) return false;
            var buf = scene.Buffers;
            var st = RealLook.For(ref buf.Real, handles ? settings.HandleModel : null, sw, sh);
            scene.Animating = RealLook.Step(st, live && handles ? f : null);
            // Fixed size, so the models fit the window however they are turned (as the plain look's slab).
            float reach = RealLook.Radius(st);
            float kr = Math.Max(1f, half * MathF.Sqrt(CameraZ * CameraZ - reach * reach) / (CameraZ * reach));
            try
            {
                var panel = ScreenPanel(d2, gpu, kr);
                var body = Opaque(settings.Color("body"));
                var handleColour = Opaque(settings.Color("handles"));
                var lit = Opaque(settings.Color("handlesLit"));
                int look = HashCode.Combine(HashCode.Combine(body.ToArgb(), handleColour.ToArgb(), lit.ToArgb(), aspect, handles, settings.HandleModel),
                    kr, cx, cy, RealLook.Stamp(st), 1);
                var key = new Gpu3D.Key(look, Gpu3D.TurnOf(m), area, panel.Shown!.GetHashCode());
                return Gpu3D.Draw(g, area, "phone-real", key, 0, (fr, _) =>
                    RealLook.Draw(fr, st, m, new PointF(cx, cy), kr, CameraZ, panel, body, handleColour, lit));
            }
            catch (NotSupportedException)
            {
                PhoneOnCpu = true;
                return false;
            }
        }

        /// <summary>
        /// Through the graphics card: the body and handles worked out here (a few dozen polygons) and drawn there; the
        /// screen drawn flat into a picture only when what is on it changes, then laid on the turned screen there.
        /// </summary>
        private bool DrawPhoneOnCard()
        {
            if (g is not D2DCanvas d2 || d2.Gpu is not { } gpu || PhoneOnCpu) return false;
            var buf = scene.Buffers;
            try
            {
                var panel = ScreenPanel(d2, gpu, k);
                int look = HashCode.Combine(HashCode.Combine(settings.Color("body"), settings.Color("handles"), settings.Color("handlesLit"), aspect, handles),
                    k, cx, cy, live ? HashCode.Combine(f.PadButtons, f.PadL2Pull, f.PadR2Pull,
                        f.PadSticks[0], f.PadSticks[1], f.PadSticks[2], f.PadSticks[3]) : 0); // the sticks move even while the pose holds still (a ratchet)
                var key = new Gpu3D.Key(look, Gpu3D.TurnOf(m), area, panel.Shown!.GetHashCode());
                return Gpu3D.Draw(g, area, "phone", key, 0, (fr, _) =>
                {
                    var fc = buf.Flat ??= new FlatCanvas();
                    fc.List.Clear();
                    DrawHandles(fc, inFront: false);
                    bool front = DrawBody(fc);
                    fr.Flat(fc.List);
                    if (front)
                    {
                        var tl = OnScreen(0f, 0f);
                        var br = OnScreen(1f, 1f);
                        fr.Panel(panel, new(tl.X, tl.Y, zs), new(br.X, tl.Y, zs), new(br.X, br.Y, zs), new(tl.X, br.Y, zs), m, new PointF(cx, cy), k, CameraZ);
                    }
                    fc.List.Clear();
                    DrawHandles(fc, inFront: true);
                    fr.Flat(fc.List);
                });
            }
            catch (NotSupportedException)
            {
                // Something only the CPU path can draw: phones keep to it.
                PhoneOnCpu = true;
                return false;
            }
        }

        /// <summary>
        /// The 3D phone's screen picture on the card, drawn again only when what it shows changes: about as many pixels as
        /// the screen shows face on at scale <paramref name="scale"/>, a quarter more for sharp labels.
        /// </summary>
        private Gpu3D.Panel ScreenPanel(D2DCanvas d2, GpuDevice gpu, float scale)
        {
            float tScale = Math.Clamp(scale * 1.25f, 8f, 2048f / Math.Max(sw, sh));
            int tw = Math.Max(8, (int)MathF.Ceiling(sw * tScale)), th = Math.Max(8, (int)MathF.Ceiling(sh * tScale));
            var screenKey = ScreenKey(scene, settings, live, tw, th);
            var panel = scene.Buffers.ScreenPanel ??= new Gpu3D.Panel();
            d2.OwnScene(panel);
            if (!Equals(panel.Shown, screenKey))
            {
                panel.Paint(gpu, tw, th, settings.Quality, 0, (cv, _) =>
                    DrawScreen(cv, p => new PointF((p.X / sw + 0.5f) * tw, (0.5f - p.Y / sh) * th), tScale / Math.Max(scale, 1f)));
                panel.Shown = screenKey;
            }
            return panel;
        }

        /// <summary>
        /// The slab: its sides, and its back (with the camera island) or its front with the bezel's camera. True when
        /// its front (the screen) faces the viewer.
        /// </summary>
        private bool DrawBody(ICanvas cv)
        {
            var buf = scene.Buffers;
            // The slab's outline (rounded rectangle) in the screen's plane.
            var outline = buf.Outline.Get(bw, bh, Math.Min(bw, bh) * 0.13f, 6);
            float zf = Thickness / 2f, zb = -Thickness / 2f;
            var front = DrawBuffers.Sized(ref buf.Front, outline.Length);
            var back = DrawBuffers.Sized(ref buf.Back, outline.Length);
            for (int i = 0; i < outline.Length; i++)
            {
                front[i] = Project((outline[i].X, outline[i].Y, zf));
                back[i] = Project((outline[i].X, outline[i].Y, zb));
            }
            DrawSides(cv, outline, front, back);
            if (!Faces((0, 0, zf), (0, 0, 1)))
            {
                DrawBack(cv, back, zb);
                return false;
            }
            cv.FillPolygon(Tint(bodyColor, Shade((0, 0, 1))), front);
            // The front camera: in the top bezel's middle (portrait) or the left one (landscape).
            var camP = Project(portrait ? OnScreen(0.5f, -Bezel / 2 / sh) : OnScreen(-Bezel / 2 / sw, 0.5f));
            float camR = Math.Max(1.2f, k * 0.012f);
            cv.FillEllipse(Color.FromArgb(0x05, 0x06, 0x08), new RectangleF(camP.X - camR, camP.Y - camR, camR * 2, camR * 2));
            return true;
        }

        /// <summary>The slab's sides facing the viewer: visible faces of a convex solid never overlap, so their order does not matter.</summary>
        private void DrawSides(ICanvas cv, (float X, float Y)[] outline, PointF[] front, PointF[] back)
        {
            var quad = DrawBuffers.Sized(ref scene.Buffers.Quad, 4);
            for (int i = 0; i < outline.Length; i++)
            {
                int j = (i + 1) % outline.Length;
                var a = outline[i];
                var b = outline[j];
                var n = Normalize(b.Y - a.Y, a.X - b.X, 0f); // outward for a counter-clockwise outline
                var mid = ((a.X + b.X) / 2, (a.Y + b.Y) / 2, 0f);
                if (!Faces(mid, n)) continue;
                var side = Tint(bodyColor, Shade(n) * 0.85f);
                (quad[0], quad[1], quad[2], quad[3]) = (front[i], front[j], back[j], back[i]);
                cv.FillPolygon(side, quad);
                cv.DrawPolygon(side, 1f, quad); // hides hairline gaps between neighbours
            }
        }

        /// <summary>The slab's back: the body and a camera island, top left as seen from behind the phone held upright.</summary>
        private void DrawBack(ICanvas cv, PointF[] back, float zb)
        {
            var buf = scene.Buffers;
            cv.FillPolygon(Tint(bodyColor, Shade((0, 0, -1))), back);
            float cs = Math.Min(bw, bh) * 0.32f;
            float ix = bw / 2 - cs * 0.8f;
            float iy = bh / 2 - cs * 0.8f;
            var islandShape = buf.IslandShape.Get(cs, cs, cs * 0.3f, 4);
            var island = DrawBuffers.Sized(ref buf.Island, islandShape.Length);
            for (int i = 0; i < islandShape.Length; i++) island[i] = Project((islandShape[i].X + ix, islandShape[i].Y + iy, zb - 0.002f));
            cv.FillPolygon(Tint(Color.FromArgb(0x3A, 0x3F, 0x48), Shade((0, 0, -1))), island);
        }

        /// <summary>
        /// The screen and what is on it, drawn on <paramref name="cv"/> through <paramref name="project"/> (a point of the
        /// screen in the phone's frame to the picture), its strokes <paramref name="q"/> times as wide as on the window
        /// (the card's screen picture is drawn finer).
        /// </summary>
        private void DrawScreen(ICanvas cv, Func<(float X, float Y, float Z), PointF> project, float q) =>
            new ScreenPicture(this, cv, project, q).Draw();

        /// <summary>One drawing of the phone's screen: its outline, controls, labels, frames, curves, trails, finger dots and note.</summary>
        private sealed class ScreenPicture
        {
            /// <summary>The pad's label size and the smallest it shrinks to (sp, at the usual font size), and its text colour on a styled control.</summary>
            private const float LabelSp = 14f, MinLabelSp = 7f;
            private static readonly Color StyledText = Color.FromArgb(0xE2, 0xE8, 0xED);
            private static readonly OverlaySettings DefaultColors = new() { Kind = OverlayKind.Phone };

            private readonly PhonePicture p;
            private readonly ICanvas g;
            private readonly Func<(float X, float Y, float Z), PointF> project;
            private readonly float q;
            private readonly DrawBuffers buf;
            private readonly OverlayFrame f;
            private readonly OverlayLayout? layout;
            private readonly bool live;
            /// <summary>One delegate for every label this picture: a pad point (u, v) to the picture.</summary>
            private readonly Func<float, float, PointF> padToPicture;
            private readonly PointF[] screen;
            private readonly float penWidth;
            /// <summary>The screen's outline in pad coordinates, a little inside its edge.</summary>
            private readonly (float X, float Y)[] screenUv;
            /// <summary>The pad area's pixel size and the labels' size.</summary>
            private readonly float pxW, pxH, fontPx;
            /// <summary>The pad's button frames and bars, when they are for this layout: one per control at most, and the pad's own.</summary>
            private readonly OverlayMarks? marks;
            private readonly OverlayMark?[]? markOf;
            private readonly OverlayMark? padMark;

            public ScreenPicture(PhonePicture p, ICanvas g, Func<(float X, float Y, float Z), PointF> project, float q)
            {
                (this.p, this.g, this.project, this.q) = (p, g, project, q);
                (buf, f, layout, live) = (p.scene.Buffers, p.f, p.layout, p.live);
                padToPicture = P;
                var screenShape = buf.ScreenShape.Get(p.sw, p.sh, Math.Min(p.sw, p.sh) * 0.09f, 6);
                screen = DrawBuffers.Sized(ref buf.Screen, screenShape.Length);
                for (int i = 0; i < screenShape.Length; i++) screen[i] = project((screenShape[i].X, screenShape[i].Y, p.zs));

                // Control shapes are cut to the screen here, in pad coordinates, before projecting: a
                // whole-pixel clip made outlines along the screen's edge flicker as its projected edge moved
                // by fractions of a pixel. Cut a little inside the edge, so a whole stroke fits on the screen.
                float pen = Math.Clamp(p.k * 0.008f, 1f, 3f);
                float inset = (pen / 2f + 1.5f) / Math.Max(p.k, 1f);
                penWidth = pen * q;
                screenUv = buf.ScreenUv(p.sw, p.sh, inset);

                pxW = layout is { WidthPx: > 0 } ? layout.WidthPx : 2400;
                pxH = layout is { HeightPx: > 0 } ? layout.HeightPx : 1080;
                fontPx = Math.Min(pxW, pxH) * LabelSize;

                marks = live && layout != null && p.scene.Marks is { } ms && ms.LayoutVersion == layout.Version && ms.Marks.Count > 0 ? ms : null;
                if (marks == null) return;
                markOf = new OverlayMark?[layout!.Controls.Count];
                foreach (var mk in marks.Marks)
                    if (mk.Control < 0) padMark = mk;
                    else if (mk.Control < markOf.Length) markOf[mk.Control] = mk;
            }

            private PointF P(float u, float v) => project(p.OnScreen(u, v));

            /// <summary>Pad-space points (u, v) projected into an array of their own length, kept in buffers.</summary>
            private PointF[] ProjectInto(ref PointF[]? into, ReadOnlySpan<(float X, float Y)> pad)
            {
                var pts = DrawBuffers.Sized(ref into, pad.Length);
                for (int i = 0; i < pad.Length; i++) pts[i] = P(pad[i].X, pad[i].Y);
                return pts;
            }

            public void Draw()
            {
                g.FillPolygon(Opaque(p.settings.Color("screen")), screen);
                DrawFramesBehind();
                DrawControls();
                // Labels, trails and dots: cut by the screen's outline (text can't be cut by hand).
                g.PushClip(screen);
                DrawLabels();
                DrawCurves();
                DrawFramesOver();
                DrawTrails();
                DrawFingerDots();
                DrawNote();
                g.Pop();
            }

            /// <summary>The frames outside their buttons lie behind the buttons, as on the pad.</summary>
            private void DrawFramesBehind()
            {
                if (marks == null) return;
                g.PushClip(screen);
                for (int i = 0; i < markOf!.Length; i++)
                    if (markOf[i] is { Inside: false, Lines.Count: > 0 } mk) MarkDrawing.Frame(g, mk, marks, BoxOf(layout!.Controls[i], pxW, pxH), true, pxW, pxH, padToPicture);
                g.Pop();
            }

            /// <summary>Each control's outline cut to the screen (the same until the layout or the window's size changes), lit while pressed or latched.</summary>
            private void DrawControls()
            {
                if (layout == null) return;
                var cuts = buf.ControlCuts(layout, pxW, pxH, screenUv);
                for (int i = 0; i < layout.Controls.Count; i++)
                {
                    if (cuts[i] is not { } cut)
                    {
                        // Off the screen: no outline for its bars either.
                        buf.Controls[i] = null;
                        continue;
                    }
                    var pts = ProjectInto(ref buf.Controls[i], cut);
                    if (buf.Looks[i] is { } look) DrawLooked(i, look);
                    else DrawControl(i, pts);
                }
            }

            private void DrawControl(int i, PointF[] pts)
            {
                var c = layout!.Controls[i];
                bool pressed = live && f.IsPressed(i);
                bool latched = live && !pressed && f.IsLatched(i);
                float op = Math.Clamp(c.Opacity, 0f, 1f);
                if (c.Kind == OverlayControlKind.Display)
                {
                    g.DrawPolygon(Color.FromArgb((int)(40 * op), 255, 255, 255), 1f, pts, dashed: true);
                    return;
                }
                var tint = pressed ? Opaque(p.settings.Color("lit")) : latched ? Opaque(p.settings.Color("latched")) : Idle;
                if (pressed || latched) g.FillPolygon(Color.FromArgb((int)(0.25f * 255 * op), tint), pts);
                g.DrawPolygon(Color.FromArgb((int)(tint.A * op), tint), penWidth, pts);
                if (c.Kind == OverlayControlKind.Stick) DrawKnob(i, c, Color.FromArgb((int)(0.6f * tint.A * op), tint));
            }

            /// <summary>
            /// A control in its own look, lit in its press colour (a latched one without colours of its own in green, as
            /// on the pad) unless this overlay's Pressed or Latched colour was changed.
            /// </summary>
            private void DrawLooked(int i, DrawBuffers.LookParts look)
            {
                var c = layout!.Controls[i];
                bool latched = live && !f.IsPressed(i) && f.IsLatched(i), held = latched || live && f.IsPressed(i);
                var lit = latched ? Picked("latched") ?? (look.Colors.Styled || look.Look.PressColor != null ? look.Colors.Press : Opaque(p.settings.Color("latched")))
                    : Picked("lit") ?? look.Colors.Press;
                float scale = PadAffine(c.X, c.Y, pxW, pxH, padToPicture) is { } m ? MathF.Sqrt(MathF.Abs(m.GetDeterminant())) : 0f;
                if (scale <= 0f) return; // edge on
                var at = new LookDrawing.Place(g, c.X * pxW, c.Y * pxH, pxW, pxH, padToPicture, scale, Math.Clamp(c.Opacity, 0f, 1f), layout.Dp);
                // Its light and lines may reach past the screen's edge.
                bool cut = !Within(c, LookDrawing.OutsideDp(look.Look) * layout.Dp);
                if (cut) g.PushClip(screen);
                float light = buf.Lights[i];
                LookDrawing.Body(at, look.Body, look.Look, look.Colors, lit, light, held, buf.Lights.Progress(i));
                if (c.Kind == OverlayControlKind.Stick)
                {
                    if (look.Deep is { } deep)
                    {
                        var (x, y) = KnobOf(i);
                        LookDrawing.DeepKnob(at, deep, look.Colors, x, y);
                    }
                    else if (look.Cap is { } cap)
                    {
                        var (x, y) = KnobOf(i);
                        LookDrawing.StickCap(at, cap, c.Skin!.Look, look.Colors, lit, Math.Min(c.W * pxW, c.H * pxH), x, y);
                    }
                    else DrawKnob(i, c, LookDrawing.Alpha(at.C(held ? lit : Idle), 0.6f));
                }
                if (cut) g.Pop();
            }

            /// <summary>This overlay's colour <paramref name="key"/> when it was changed from its default, else null: the pad's own then.</summary>
            private Color? Picked(string key) =>
                p.settings.Color(key) is var c && c != DefaultColors.Color(key) ? Opaque(c) : null;

            /// <summary>Control <paramref name="c"/> with <paramref name="margin"/> pad pixels round it lies wholly on the screen.</summary>
            private bool Within(OverlayControl c, float margin)
            {
                float x = c.W / 2 + margin / pxW, y = c.H / 2 + margin / pxH;
                // The screen's corners are round: near one, cut.
                float r = Math.Min(pxW, pxH) * 0.09f;
                bool cornerX = c.X - x < r / pxW || c.X + x > 1 - r / pxW, cornerY = c.Y - y < r / pxH || c.Y + y > 1 - r / pxH;
                return c.X - x >= 0f && c.X + x <= 1f && c.Y - y >= 0f && c.Y + y <= 1f && !(cornerX && cornerY);
            }

            /// <summary>Where stick <paramref name="i"/>'s knob is held, each axis -1..1 (y down).</summary>
            private (float X, float Y) KnobOf(int i)
            {
                if (live)
                    for (int s = 0; s < f.StickCount; s++)
                        if (f.StickIndex[s] == i) return (f.StickXY[s * 2], f.StickXY[s * 2 + 1]);
                return (0f, 0f);
            }

            /// <summary>A stick's knob where the thumb holds it, cut to the screen.</summary>
            private void DrawKnob(int i, OverlayControl c, Color color)
            {
                var (knobX, knobY) = KnobOf(i);
                float kx = c.X + knobX * 0.6f * c.W / 2, ky = c.Y + knobY * 0.6f * c.H / 2;
                EllipseInto(buf.Round24, kx, ky, c.W / 5, c.H / 5);
                ClipConvex(buf.Round24, screenUv, buf.ClipOut, buf.ClipScratch);
                if (buf.ClipOut.Count >= 3) g.FillPolygon(color, ProjectInto(ref buf.Knob, CollectionsMarshal.AsSpan(buf.ClipOut)));
            }

            /// <summary>The controls' labels (a frame in a button's middle takes its label's place) and the layer's name in a pill.</summary>
            private void DrawLabels()
            {
                if (layout == null) return;
                for (int i = 0; i < layout.Controls.Count; i++)
                {
                    var c = layout.Controls[i];
                    if (c.Kind is OverlayControlKind.Display or OverlayControlKind.Curve || c.Label.Length == 0) continue;
                    if (markOf?[i] is { Inside: true, Lines.Count: > 0 }) continue;
                    float op = Math.Clamp(c.Opacity, 0f, 1f);
                    if (buf.Looks[i] is { } look)
                    {
                        DrawLookedLabel(i, c, look, op);
                        continue;
                    }
                    DrawLabel(g, c.Label, c.X, c.Y, c.W * pxW, fontPx, pxW, pxH, padToPicture, Color.FromArgb((int)(255 * Math.Max(op, 0.5f)), 255, 255, 255));
                }
                if (layout.Layer.Length > 0)
                    DrawLabel(g, layout.Layer, 0.5f, 0.05f, pxW * 0.6f, fontPx, pxW, pxH, padToPicture, Color.FromArgb(230, 255, 255, 255), pill: true);
            }

            /// <summary>A label in its control's look, smaller until it fits the shape. Tech: letters of one width, thin spaces between
            /// them. On a Deep fill it is white and bold while held, and on a Deep stick it moves with the hub.</summary>
            private void DrawLookedLabel(int i, OverlayControl c, DrawBuffers.LookParts look, float op)
            {
                var k = look.Look;
                bool deep = k.Fill == LookFill.Deep, held = deep && live && (f.IsPressed(i) || f.IsLatched(i)), bold = k.LabelBold || held;
                bool tech = k.Label == LabelStyle.Tech;
                string text = tech ? string.Join('\u200A', c.Label.EnumerateRunes()) : c.Label;
                float width = c.W * pxW - 2 * LookDrawing.LabelInset(c.Skin!.Shape, c.W * pxW, layout!.Dp);
                float px = LabelSp * layout.Dp * k.LabelScale, wide = g.MeasureText(text, px, bold, tech).Width;
                if (wide <= 0f) return;
                if (wide > width) px = Math.Max(Math.Min(px, MinLabelSp * layout.Dp), px * Math.Max(width, 0f) / wide);
                var color = k.LabelColor is { } own ? Color.FromArgb(own) : held ? Color.White : deep ? LookDrawing.DeepLabel : look.Colors.Styled ? StyledText : Color.White;
                var (x, y) = (c.X, c.Y);
                if (look.Deep is { } stick)
                {
                    var (kx, ky) = KnobOf(i);
                    (x, y) = (x + kx * 0.6f * stick.R / pxW, y + ky * 0.6f * stick.R / pxH);
                }
                // The box is wider than the text: it never ends in "…" by a hair.
                DrawLabel(g, text, x, y, width + 2 * px, px, pxW, pxH, padToPicture, LookDrawing.Alpha(color, Math.Max(op, 0.5f)), bold: bold, mono: tech);
            }

            /// <summary>Curve frames' graphs, as the pad draws them.</summary>
            private void DrawCurves()
            {
                if (!live || layout == null || p.scene.Marks is not { Curves.Count: > 0 } cm || cm.LayoutVersion != layout.Version) return;
                foreach (var cv in cm.Curves)
                    if (cv.Control < layout.Controls.Count && layout.Controls[cv.Control] is { Kind: OverlayControlKind.Curve } cc && buf.Controls[cv.Control] != null)
                        CurveDrawing.Draw(g, cv, BoxOf(cc, pxW, pxH), cm.Dp, pxW, pxH, padToPicture, p.scene.CurveSpeeds, p.scene.CurvePeaks, cc.Opacity);
            }

            /// <summary>Over the buttons, as the pad's sliders: the bars (cut by their button), sliders icons and the frames inside.</summary>
            private void DrawFramesOver()
            {
                if (marks == null) return;
                var whole = new RectangleF(0, 0, pxW, pxH);
                if (padMark != null) MarkDrawing.Over(g, padMark, marks, whole, false, pxW, pxH, padToPicture, null);
                for (int i = 0; i < markOf!.Length; i++)
                    if (markOf[i] is { } mk && buf.Controls[i] is { } outline)
                        MarkDrawing.Over(g, mk, marks, BoxOf(layout!.Controls[i], pxW, pxH), true, pxW, pxH, padToPicture, outline, layout.Controls[i].Skin?.Look);
            }

            /// <summary>The fingers' trails, each fading along its length: older points fainter and thinner.</summary>
            private void DrawTrails()
            {
                if (!live || p.scene.Trails is not { } trails) return;
                var fingerColor = Color.FromArgb(p.settings.Color("fingers"));
                float width = Math.Clamp(p.k * 0.02f, 1.5f, 6f) * q;
                foreach (var t in trails.All)
                {
                    var pts = t.Points;
                    for (int i = 1; i < pts.Count; i++)
                    {
                        float life = 1f - Math.Clamp((p.scene.NowTicks - pts[i].T) / (float)FingerTrails.LifeMs, 0f, 1f);
                        if (life <= 0f) continue;
                        g.DrawLine(Color.FromArgb((int)(fingerColor.A * 0.8f * life), fingerColor), width * (0.4f + 0.6f * life),
                            P(pts[i - 1].U, pts[i - 1].V), P(pts[i].U, pts[i].V), round: true);
                    }
                }
            }

            /// <summary>A dot under each finger on the pad (Finger dots).</summary>
            private void DrawFingerDots()
            {
                if (!live || !p.settings.FingerDots) return;
                var fingerColor = Color.FromArgb(p.settings.Color("fingers"));
                var dot = Color.FromArgb((int)(fingerColor.A * 0.6f), fingerColor);
                float r = 0.035f;
                for (int i = 0; i < f.FingerCount; i++)
                {
                    EllipseInto(buf.Round16, f.Fingers[i * 2], f.Fingers[i * 2 + 1], r * pxH / pxW, r);
                    g.FillPolygon(dot, ProjectInto(ref buf.Dot, buf.Round16));
                }
            }

            /// <summary>Why the screen shows nothing yet (no phone, no data, the pad closed, no layout), dimming it.</summary>
            private void DrawNote()
            {
                string? note = !p.scene.Connected ? "Waiting for the phone"
                    : !live ? "Waiting for the phone's overlay data"
                    : !f.PadShown ? "The pad is not open"
                    : layout == null ? "Getting the layout" : null;
                if (note == null) return;
                g.FillPolygon(Color.FromArgb(150, 0, 0, 0), screen);
                DrawLabel(g, note, 0.5f, 0.5f, pxW * 0.9f, fontPx * 1.3f, pxW, pxH, padToPicture, Color.FromArgb(230, 255, 255, 255));
            }
        }
    }
}
