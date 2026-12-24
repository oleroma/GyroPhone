using System.Windows;
using System.Windows.Media;

namespace GyroPhone.Ui;

/// <summary>
/// The drawn parts of GP's look (docs/spec/phone-design.md) that WPF has none of. They draw only when something
/// about them changes: no animation, nothing while the window is idle.
/// </summary>
internal static class Hud
{
    internal static DependencyProperty Brush<T>(string name) => Property<T, Brush?>(name, null);

    internal static DependencyProperty Property<T, TValue>(string name, TValue value) =>
        DependencyProperty.Register(name, typeof(TValue), typeof(T),
            new FrameworkPropertyMetadata(value, FrameworkPropertyMetadataOptions.AffectsRender));

    /// <summary>A pen with round ends.</summary>
    internal static Pen RoundPen(Brush brush, double width)
    {
        var pen = new Pen(brush, width) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round };
        if (pen.CanFreeze) pen.Freeze();
        return pen;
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
}

/// <summary>The delay as a dial: a thin track, lit from the start up to the delay. The number stands in the middle and the scale's ends under the track, as texts of their own.</summary>
internal sealed class DelayDial : FrameworkElement
{
    private static readonly DependencyProperty DelayProperty = Hud.Property<DelayDial, double>("Delay", double.NaN);
    private static readonly DependencyProperty TrackProperty = Hud.Brush<DelayDial>("Track");
    private static readonly DependencyProperty LitProperty = Hud.Brush<DelayDial>("Lit");

    /// <summary>Its side, and the delay at the track's end.</summary>
    internal const double Side = 148, ScaleMs = 20;
    private const double Radius = 64, Line = 5;

    /// <summary>From the lower left clockwise to the lower right.</summary>
    private const double From = 135, Sweep = 270;

    private static readonly Point Middle = new(Side / 2, Side / 2);
    private static readonly StreamGeometry Whole = Hud.Arc(Middle, Radius, From, Sweep);

    public DelayDial()
    {
        Width = Height = Side;
        SetResourceReference(TrackProperty, "TrackBrush");
        SetResourceReference(LitProperty, "TrackLitBrush");
    }

    /// <summary>Shows the typical delay, in ms (null: not known).</summary>
    public void Set(double? delayMs) => SetValue(DelayProperty, delayMs ?? double.NaN);

    protected override void OnRender(DrawingContext drawingContext)
    {
        if (GetValue(TrackProperty) is Brush track) drawingContext.DrawGeometry(null, Hud.RoundPen(track, Line), Whole);
        double sweep = Math.Clamp((double)GetValue(DelayProperty) / ScaleMs, 0, 1) * Sweep;
        if (sweep > 0 && GetValue(LitProperty) is Brush lit) // not for NaN
            drawingContext.DrawGeometry(null, Hud.RoundPen(lit, Line), Hud.Arc(Middle, Radius, From, sweep));
    }
}

/// <summary>A reading's place on its scale: a thin round track, filled up to it.</summary>
internal sealed class Gauge : FrameworkElement
{
    private static readonly DependencyProperty ValueProperty = Hud.Property<Gauge, double>("Value", double.NaN);
    private static readonly DependencyProperty FillProperty = Hud.Brush<Gauge>("Fill");
    private static readonly DependencyProperty TrackProperty = Hud.Brush<Gauge>("Track");

    private const double High = 4;

    public Gauge()
    {
        SetResourceReference(TrackProperty, "TrackBrush");
        SetResourceReference(FillProperty, "TrackLitBrush");
    }

    /// <summary>Fills <paramref name="share"/> of the scale (0..1; null: no reading), in the warning colour if <paramref name="warn"/>.</summary>
    public void Set(double? share, bool warn)
    {
        SetValue(ValueProperty, share is { } s ? Math.Clamp(s, 0, 1) : double.NaN);
        SetResourceReference(FillProperty, warn ? "WarnBrush" : "TrackLitBrush");
    }

    protected override Size MeasureOverride(Size availableSize) => new(0, High);

    protected override void OnRender(DrawingContext drawingContext)
    {
        double w = ActualWidth, v = (double)GetValue(ValueProperty);
        if (!(w > High)) return;
        void Bar(DependencyProperty brush, double width) =>
            drawingContext.DrawRoundedRectangle((Brush?)GetValue(brush), null, new Rect(0, 0, width, High), High / 2, High / 2);
        Bar(TrackProperty, w);
        if (v > 0) Bar(FillProperty, Math.Max(High, v * w)); // not for NaN
    }
}
