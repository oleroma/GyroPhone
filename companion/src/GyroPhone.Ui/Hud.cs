using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace GyroPhone.Ui;

/// <summary>
/// The drawn parts of GP's look (docs/spec/phone-design.md) that WPF has none of. They draw only when something
/// about them changes: no animation, nothing while the window is idle. Public for Styles.xaml.
/// </summary>
internal static class Hud
{
    internal static DependencyProperty Brush<T>(string name) => Property<T, Brush?>(name, null);

    /// <summary>A hairline as thick as WPF draws a 1 px border at this screen's scale: whole pixels, so it stays sharp at 125 % and 150 %.</summary>
    internal static double Hairline(Visual v)
    {
        double scale = VisualTreeHelper.GetDpi(v).DpiScaleX;
        return Math.Max(1, Math.Round(scale)) / scale;
    }

    internal static DependencyProperty Property<T, TValue>(string name, TValue value, FrameworkPropertyMetadataOptions also = FrameworkPropertyMetadataOptions.None) =>
        DependencyProperty.Register(name, typeof(TValue), typeof(T),
            new FrameworkPropertyMetadata(value, FrameworkPropertyMetadataOptions.AffectsRender | also));

    internal static Pen Pen(Brush brush, double width)
    {
        var pen = new Pen(brush, width);
        if (pen.CanFreeze) pen.Freeze();
        return pen;
    }

    /// <summary>A box <paramref name="w"/> by <paramref name="h"/> with its top left and bottom right corners cut, its outline inside; null: no room for one.</summary>
    internal static StreamGeometry? CutBox(double w, double h, double cut, double line)
    {
        double half = line / 2, r = w - half, b = h - half;
        if (!(r > half && b > half)) return null; // also for NaN
        cut = Math.Clamp(cut, 0, Math.Min(r, b) / 2);
        var shape = new StreamGeometry();
        using (var g = shape.Open())
        {
            g.BeginFigure(new Point(half + cut, half), true, true);
            g.PolyLineTo([new(r, half), new(r, b - cut), new(r - cut, b), new(half, b), new(half, half + cut)], true, false);
        }
        shape.Freeze();
        return shape;
    }

    /// <summary>The point <paramref name="r"/> from <paramref name="middle"/> at <paramref name="degrees"/>, clockwise from the right.</summary>
    internal static Point At(Point middle, double r, double degrees)
    {
        var (sin, cos) = Math.SinCos(degrees * Math.PI / 180);
        return new Point(middle.X + r * cos, middle.Y + r * sin);
    }

    /// <summary>An open arc of less than a full turn, clockwise.</summary>
    internal static StreamGeometry Arc(Point middle, double r, double from, double sweep)
    {
        var arc = new StreamGeometry();
        using (var g = arc.Open())
        {
            g.BeginFigure(At(middle, r, from), false, false);
            g.ArcTo(At(middle, r, from + sweep), new Size(r, r), 0, sweep > 180, SweepDirection.Clockwise, true, false);
        }
        arc.Freeze();
        return arc;
    }

    /// <summary>Marks going out from radius <paramref name="r"/>, one at each of <paramref name="degrees"/>.</summary>
    internal static StreamGeometry Marks(Point middle, double r, double length, IEnumerable<double> degrees)
    {
        var marks = new StreamGeometry();
        using (var g = marks.Open())
        {
            foreach (double a in degrees)
            {
                g.BeginFigure(At(middle, r, a), false, false);
                g.LineTo(At(middle, r + length, a), true, false);
            }
        }
        marks.Freeze();
        return marks;
    }
}

/// <summary>
/// A pane of glass, its top left and bottom right corners cut: buttons, chips, fields, swatches. With an
/// <see cref="Arc"/> it is lit: a bright line stands just off its top edge, outside the box.
/// </summary>
public sealed class CutBorder : Decorator
{
    public static readonly DependencyProperty BackgroundProperty = Hud.Brush<CutBorder>(nameof(Background));
    public static readonly DependencyProperty BorderBrushProperty = Hud.Brush<CutBorder>(nameof(BorderBrush));
    public static readonly DependencyProperty ArcProperty = Hud.Brush<CutBorder>(nameof(Arc));
    public static readonly DependencyProperty CutProperty = Hud.Property<CutBorder, double>(nameof(Cut), 6);
    public static readonly DependencyProperty PaddingProperty =
        Hud.Property<CutBorder, Thickness>(nameof(Padding), default, FrameworkPropertyMetadataOptions.AffectsMeasure);

    private const double Line = 1;
    private const double ArcHeight = 2, ArcGap = 2, ArcInset = 14, ArcInsetShare = 0.18;

    public Brush? Arc { get => (Brush?)GetValue(ArcProperty); set => SetValue(ArcProperty, value); }
    public Brush? Background { get => (Brush?)GetValue(BackgroundProperty); set => SetValue(BackgroundProperty, value); }
    public Brush? BorderBrush { get => (Brush?)GetValue(BorderBrushProperty); set => SetValue(BorderBrushProperty, value); }
    public double Cut { get => (double)GetValue(CutProperty); set => SetValue(CutProperty, value); }
    public Thickness Padding { get => (Thickness)GetValue(PaddingProperty); set => SetValue(PaddingProperty, value); }

    protected override Size MeasureOverride(Size constraint)
    {
        double w = Padding.Left + Padding.Right + 2 * Line, h = Padding.Top + Padding.Bottom + 2 * Line;
        if (Child is not { } child) return new Size(w, h);
        child.Measure(new Size(Math.Max(0, constraint.Width - w), Math.Max(0, constraint.Height - h)));
        return new Size(child.DesiredSize.Width + w, child.DesiredSize.Height + h);
    }

    protected override Size ArrangeOverride(Size arrangeSize)
    {
        double left = Padding.Left + Line, top = Padding.Top + Line;
        Child?.Arrange(new Rect(left, top,
            Math.Max(0, arrangeSize.Width - left - Padding.Right - Line), Math.Max(0, arrangeSize.Height - top - Padding.Bottom - Line)));
        return arrangeSize;
    }

    protected override void OnRender(DrawingContext drawingContext)
    {
        double line = Hud.Hairline(this), w = ActualWidth;
        if (Hud.CutBox(w, ActualHeight, Cut, line) is not { } shape) return;
        drawingContext.DrawGeometry(Background, BorderBrush is { } edge ? Hud.Pen(edge, line) : null, shape);
        if (Arc is not { } arc) return;
        double inset = Math.Min(w * ArcInsetShare, ArcInset);
        drawingContext.DrawRectangle(arc, null, new Rect(inset, -ArcGap - ArcHeight, w - 2 * inset, ArcHeight));
    }
}

/// <summary>A card: a panel of glass, two opposite corners cut, brightest at the top, the light catching one end of its top edge.</summary>
public sealed class HudPanel : Border
{
    public static readonly DependencyProperty ShineProperty = Hud.Brush<HudPanel>(nameof(Shine));

    private const double Cut = 10, ShineHeight = 1.5;

    public Brush? Shine { get => (Brush?)GetValue(ShineProperty); set => SetValue(ShineProperty, value); }

    public HudPanel() => SetResourceReference(ShineProperty, "ShineBrush");

    // Not the base's: a Border has no cut corners.
    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth, line = Hud.Hairline(this);
        if (Hud.CutBox(w, ActualHeight, Cut, line) is not { } shape) return;
        dc.DrawGeometry(Background, BorderBrush is { } edge ? Hud.Pen(edge, line) : null, shape);
        if (Shine is { } shine && w > 2 * Cut) dc.DrawRectangle(shine, null, new Rect(Cut, 0, w - Cut, ShineHeight));
    }
}

/// <summary>
/// Behind a window's page: the accent's light from the top right, and the rings and marks of one large dial going off
/// that corner. The shapes are made once and only moved, so sizing a window makes nothing new.
/// </summary>
internal sealed class DialBackdrop : FrameworkElement
{
    private static readonly DependencyProperty GlowProperty = Hud.Brush<DialBackdrop>("Glow");
    private static readonly DependencyProperty FaintProperty = Hud.Brush<DialBackdrop>("Faint");
    private static readonly DependencyProperty LineProperty = Hud.Brush<DialBackdrop>("Line");
    private static readonly DependencyProperty BrightProperty = Hud.Brush<DialBackdrop>("Bright");

    /// <summary>The dial's radius, and how far its middle is in from the right and down from the top.</summary>
    private const double Radius = 230, FromRight = 70, FromTop = 60;
    private const double GlowWidth = 620, GlowHeight = 460;
    private const int Marks = 120, LongEvery = 6;

    private static readonly Geometry Fine = MarksOf(false), Coarse = MarksOf(true),
        Lit = Hud.Arc(default, Radius * 1.24, 96, 70), Next = Hud.Arc(default, Radius * 1.24, 176, 60),
        Wide = Hud.Arc(default, Radius * 1.62, 70, 150), Widest = Hud.Arc(default, Radius * 2.1, 100, 90);

    public DialBackdrop()
    {
        IsHitTestVisible = false;
        ClipToBounds = true;
        SetResourceReference(GlowProperty, "PageGlowBrush");
        SetResourceReference(FaintProperty, "DialFaintBrush");
        SetResourceReference(LineProperty, "DialLineBrush");
        SetResourceReference(BrightProperty, "DialBrightBrush");
    }

    private static StreamGeometry MarksOf(bool coarse) =>
        Hud.Marks(default, Radius * 1.06, coarse ? 9 : 4,
            Enumerable.Range(0, Marks).Where(i => i % LongEvery == 0 == coarse).Select(i => 360.0 * i / Marks));

    /// <summary><paramref name="content"/> with the dial behind it: what a window shows.</summary>
    public static Grid Behind(UIElement content)
    {
        var g = new Grid();
        g.Children.Add(new DialBackdrop());
        g.Children.Add(content);
        return g;
    }

    protected override void OnRender(DrawingContext drawingContext)
    {
        if (GetValue(GlowProperty) is not Brush glow || GetValue(FaintProperty) is not Brush faint
            || GetValue(LineProperty) is not Brush line || GetValue(BrightProperty) is not Brush bright) return;
        double hair = Hud.Hairline(this);
        Pen faintPen = Hud.Pen(faint, hair), linePen = Hud.Pen(line, hair);
        var move = new TranslateTransform(ActualWidth - FromRight, FromTop);
        move.Freeze();
        drawingContext.PushTransform(move);
        drawingContext.DrawEllipse(glow, null, default, GlowWidth, GlowHeight);
        drawingContext.DrawEllipse(null, linePen, default, Radius, Radius);
        drawingContext.DrawGeometry(null, faintPen, Fine);
        drawingContext.DrawGeometry(null, linePen, Coarse);
        drawingContext.DrawGeometry(null, Hud.Pen(bright, 2), Lit);
        drawingContext.DrawGeometry(null, faintPen, Next);
        drawingContext.DrawGeometry(null, faintPen, Wide);
        drawingContext.DrawGeometry(null, faintPen, Widest);
        drawingContext.Pop();
    }
}

/// <summary>A small hub, as a stick's or a wheel's: a ring round dark glass, with a bright core while it is lit. Handles, switches, state marks.</summary>
public sealed class Hub : FrameworkElement
{
    public static readonly DependencyProperty FillProperty = Hud.Brush<Hub>(nameof(Fill));
    public static readonly DependencyProperty RingProperty = Hud.Brush<Hub>(nameof(Ring));
    public static readonly DependencyProperty CoreProperty = Hud.Brush<Hub>(nameof(Core));

    private const double RingWidth = 1.5, CoreShare = 0.4;

    public Brush? Fill { get => (Brush?)GetValue(FillProperty); set => SetValue(FillProperty, value); }
    public Brush? Ring { get => (Brush?)GetValue(RingProperty); set => SetValue(RingProperty, value); }
    public Brush? Core { get => (Brush?)GetValue(CoreProperty); set => SetValue(CoreProperty, value); }

    public Hub() => SetResourceReference(FillProperty, "GlassBrush");

    protected override void OnRender(DrawingContext drawingContext)
    {
        double r = (Math.Min(ActualWidth, ActualHeight) - RingWidth) / 2;
        if (!(r > 0)) return;
        var middle = new Point(ActualWidth / 2, ActualHeight / 2);
        drawingContext.DrawEllipse(Fill, Ring is { } ring ? Hud.Pen(ring, RingWidth) : null, middle, r, r);
        if (Core is { } core) drawingContext.DrawEllipse(core, null, middle, r * CoreShare, r * CoreShare);
    }
}

/// <summary>
/// The delay as a dial, a slot of the phone's wheel bent round it: lit from the start up to the delay, a line standing off
/// it, and a fine line on to the slowest 1%. The marks past it fade out. The number stands in the middle, as text of its own.
/// </summary>
internal sealed class DelayDial : FrameworkElement
{
    private static readonly DependencyProperty DelayProperty = Hud.Property<DelayDial, double>("Delay", double.NaN);
    private static readonly DependencyProperty SlowProperty = Hud.Property<DelayDial, double>("Slow", double.NaN);
    private static readonly DependencyProperty GlassProperty = Hud.Brush<DelayDial>("Glass");
    private static readonly DependencyProperty LitProperty = Hud.Brush<DelayDial>("Lit");
    private static readonly DependencyProperty AccentProperty = Hud.Brush<DelayDial>("Accent");
    private static readonly DependencyProperty EdgeProperty = Hud.Brush<DelayDial>("Edge");
    private static readonly DependencyProperty FaintProperty = Hud.Brush<DelayDial>("Faint");
    private static readonly DependencyProperty LineProperty = Hud.Brush<DelayDial>("Line");
    private static readonly DependencyProperty BrightProperty = Hud.Brush<DelayDial>("Bright");

    /// <summary>Its side, and its glass ring's radii.</summary>
    internal const double Side = 156, Outer = 62;
    private const double Inner = 46, ArcRadius = 66, MarkRadius = 70;
    internal const double InnerShare = Inner / Outer;
    internal static readonly Point Middle = new(Side / 2, Side / 2);

    /// <summary>From the lower left clockwise to the lower right; a mark each half ms, a long one each 5 ms.</summary>
    private const double From = 135, Sweep = 270, ScaleMs = 20;
    private const int Marks = 40, LongEvery = 10, NearMarks = 4, MidMarks = 14;
    private const double LeastSweep = 1;

    public DelayDial()
    {
        Width = Height = Side;
        SetResourceReference(GlassProperty, "GlassBrush");
        SetResourceReference(LitProperty, "DialLitBrush");
        SetResourceReference(AccentProperty, "AccentBrush");
        SetResourceReference(EdgeProperty, "AccentHoverBrush");
        SetResourceReference(FaintProperty, "DialFaintBrush");
        SetResourceReference(LineProperty, "DialLineBrush");
        SetResourceReference(BrightProperty, "DialBrightBrush");
    }

    /// <summary>Shows the typical delay and the slowest 1%, in ms (null: not known).</summary>
    public void Set(double? delayMs, double? slowMs)
    {
        SetValue(DelayProperty, delayMs ?? double.NaN);
        SetValue(SlowProperty, slowMs ?? double.NaN);
    }

    private static double SweepOf(double ms) => double.IsNaN(ms) ? 0 : Math.Clamp(ms / ScaleMs, 0, 1) * Sweep;

    private static StreamGeometry Slot(double sweep)
    {
        var slot = new StreamGeometry();
        using (var g = slot.Open())
        {
            g.BeginFigure(Hud.At(Middle, Inner, From), true, true);
            g.LineTo(Hud.At(Middle, Outer, From), true, false);
            g.ArcTo(Hud.At(Middle, Outer, From + sweep), new Size(Outer, Outer), 0, sweep > 180, SweepDirection.Clockwise, true, false);
            g.LineTo(Hud.At(Middle, Inner, From + sweep), true, false);
            g.ArcTo(Hud.At(Middle, Inner, From), new Size(Inner, Inner), 0, sweep > 180, SweepDirection.Counterclockwise, true, false);
        }
        slot.Freeze();
        return slot;
    }

    protected override void OnRender(DrawingContext drawingContext)
    {
        if (GetValue(GlassProperty) is not Brush glass || GetValue(LitProperty) is not Brush lit || GetValue(AccentProperty) is not Brush accent
            || GetValue(EdgeProperty) is not Brush edge || GetValue(FaintProperty) is not Brush faint
            || GetValue(LineProperty) is not Brush line || GetValue(BrightProperty) is not Brush bright) return;
        double hair = Hud.Hairline(this), delay = SweepOf((double)GetValue(DelayProperty)), slow = SweepOf((double)GetValue(SlowProperty));
        drawingContext.DrawGeometry(glass, Hud.Pen(bright, hair), Slot(Sweep));

        int now = (int)Math.Round(delay / Sweep * Marks);
        Brush MarkBrush(int i) => (i - now) switch
        {
            <= 0 when delay >= LeastSweep => accent,
            <= NearMarks => bright,
            <= MidMarks => line,
            _ => faint,
        };
        foreach (var same in Enumerable.Range(0, Marks + 1).GroupBy(i => (Brush: MarkBrush(i), Long: i % LongEvery == 0)))
            drawingContext.DrawGeometry(null, Hud.Pen(same.Key.Brush, hair),
                Hud.Marks(Middle, MarkRadius, same.Key.Long ? 7 : 4, same.Select(i => From + Sweep * i / Marks)));

        if (slow - delay >= LeastSweep) drawingContext.DrawGeometry(null, Hud.Pen(accent, hair), Hud.Arc(Middle, ArcRadius, From + delay, slow - delay));
        if (delay < LeastSweep) return;
        drawingContext.DrawGeometry(lit, Hud.Pen(edge, hair), Slot(delay));
        drawingContext.DrawGeometry(null, Hud.Pen(accent, 2), Hud.Arc(Middle, ArcRadius, From, delay));
    }
}

/// <summary>Eleven fine marks, one at each tenth, the ends and the middle longer: behind a slider's track.</summary>
public sealed class TickMarks : FrameworkElement
{
    public static readonly DependencyProperty BrushProperty = Hud.Brush<TickMarks>(nameof(Brush));
    public static readonly DependencyProperty InsetProperty = Hud.Property<TickMarks, double>(nameof(Inset), 0);

    private const int Tenths = 10;
    private const double ShortMark = 0.5;

    public Brush? Brush { get => (Brush?)GetValue(BrushProperty); set => SetValue(BrushProperty, value); }
    /// <summary>How far in from each side the first and last mark are: half the slider's handle.</summary>
    public double Inset { get => (double)GetValue(InsetProperty); set => SetValue(InsetProperty, value); }

    protected override void OnRender(DrawingContext drawingContext)
    {
        if (Brush is { } brush) Draw(drawingContext, brush, Inset, ActualWidth - Inset, 0, ActualHeight);
    }

    internal static void Draw(DrawingContext dc, Brush brush, double left, double right, double top, double height)
    {
        if (right <= left) return;
        for (int i = 0; i <= Tenths; i++)
        {
            double h = i % (Tenths / 2) == 0 ? height : height * ShortMark;
            dc.DrawRectangle(brush, null, new Rect(Math.Round(left + (right - left) * i / Tenths - 0.5), top + (height - h) / 2, 1, h));
        }
    }
}

/// <summary>A reading's place on its scale: tick marks, a thin line filled up to it and an upright mark there.</summary>
internal sealed class Gauge : FrameworkElement
{
    private static readonly DependencyProperty ValueProperty = Hud.Property<Gauge, double>("Value", double.NaN);
    private static readonly DependencyProperty FillProperty = Hud.Brush<Gauge>("Fill");
    private static readonly DependencyProperty LineProperty = Hud.Brush<Gauge>("Line");
    private static readonly DependencyProperty TickProperty = Hud.Brush<Gauge>("Tick");
    private static readonly DependencyProperty GlowProperty = Hud.Brush<Gauge>("Glow");

    private const double High = 12, MarkWidth = 3, GlowHeight = 10;

    public Gauge()
    {
        SetResourceReference(LineProperty, "LineBrush");
        SetResourceReference(TickProperty, "EdgeBrush");
        SetResourceReference(FillProperty, "AccentBrush");
    }

    /// <summary>Puts the mark at <paramref name="share"/> of the scale (0..1; null: no reading), in the warning colour if <paramref name="warn"/>.</summary>
    public void Set(double? share, bool warn)
    {
        SetValue(ValueProperty, share is { } s ? Math.Clamp(s, 0, 1) : double.NaN);
        SetResourceReference(FillProperty, warn ? "WarnBrush" : "AccentBrush");
        if (warn) SetValue(GlowProperty, null);
        else SetResourceReference(GlowProperty, "TrackGlowBrush");
    }

    protected override Size MeasureOverride(Size availableSize) => new(0, High);

    protected override void OnRender(DrawingContext drawingContext)
    {
        double w = ActualWidth, mid = High / 2;
        if (w <= MarkWidth) return;
        TickMarks.Draw(drawingContext, (Brush)GetValue(LineProperty), 0.5, w - 0.5, 1, High - 2);
        drawingContext.DrawRectangle((Brush)GetValue(TickProperty), null, new Rect(0, mid - 0.5, w, 1));
        double v = (double)GetValue(ValueProperty);
        if (double.IsNaN(v)) return;
        var fill = (Brush)GetValue(FillProperty);
        double x = v * (w - MarkWidth);
        drawingContext.DrawRectangle((Brush?)GetValue(GlowProperty), null, new Rect(0, mid - GlowHeight / 2, x, GlowHeight));
        drawingContext.DrawRectangle(fill, null, new Rect(0, mid - 1, x, 2));
        drawingContext.DrawRectangle(fill, null, new Rect(x, 0, MarkWidth, High));
    }
}
