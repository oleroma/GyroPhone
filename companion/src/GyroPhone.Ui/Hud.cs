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
}

/// <summary>A box with its top left and bottom right corners cut: buttons, swatches, dialogs' blocks.</summary>
public sealed class CutBorder : Decorator
{
    public static readonly DependencyProperty BackgroundProperty = Hud.Brush<CutBorder>(nameof(Background));
    public static readonly DependencyProperty BorderBrushProperty = Hud.Brush<CutBorder>(nameof(BorderBrush));
    public static readonly DependencyProperty CutProperty = Hud.Property<CutBorder, double>(nameof(Cut), 6);
    public static readonly DependencyProperty PaddingProperty =
        Hud.Property<CutBorder, Thickness>(nameof(Padding), default, FrameworkPropertyMetadataOptions.AffectsMeasure);

    private const double Line = 1;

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
        double line = Hud.Hairline(this), half = line / 2;
        double r = ActualWidth - half, b = ActualHeight - half;
        if (r <= half || b <= half) return;
        double cut = Math.Min(Cut, Math.Min(r, b) / 2);
        var shape = new StreamGeometry();
        using (var g = shape.Open())
        {
            g.BeginFigure(new Point(half + cut, half), true, true);
            g.PolyLineTo([new(r, half), new(r, b - cut), new(r - cut, b), new(half, b), new(half, half + cut)], true, false);
        }
        shape.Freeze();
        Pen? pen = null;
        if (BorderBrush is { } edge)
        {
            pen = new Pen(edge, line);
            if (pen.CanFreeze) pen.Freeze();
        }
        drawingContext.DrawGeometry(Background, pen, shape);
    }
}

/// <summary>A card: a hairline frame with a small bracket at each corner.</summary>
public sealed class HudPanel : Border
{
    public static readonly DependencyProperty BracketProperty = Hud.Brush<HudPanel>(nameof(Bracket));

    private const double Arm = 8;

    public Brush? Bracket { get => (Brush?)GetValue(BracketProperty); set => SetValue(BracketProperty, value); }

    public HudPanel() => SetResourceReference(BracketProperty, "EdgeBrush");

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);
        double w = ActualWidth, h = ActualHeight, line = Hud.Hairline(this);
        if (Bracket is not { } brush || w < 2 * Arm || h < 2 * Arm) return;
        foreach (double x in new[] { 0, w - Arm })
            foreach (double y in new[] { 0, h - line })
                dc.DrawRectangle(brush, null, new Rect(x, y, Arm, line));
        foreach (double x in new[] { 0, w - line })
            foreach (double y in new[] { 0, h - Arm })
                dc.DrawRectangle(brush, null, new Rect(x, y, line, Arm));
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

    private const double High = 12, MarkWidth = 3;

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
        drawingContext.DrawRectangle(fill, null, new Rect(0, mid - 1, x, 2));
        drawingContext.DrawRectangle(fill, null, new Rect(x, 0, MarkWidth, High));
    }
}
