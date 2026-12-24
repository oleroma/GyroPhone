using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Media;
using GyroPhone.Host.Settings;
using Microsoft.Win32;

namespace GyroPhone.Ui;

/// <summary>
/// The colours, dark or light as Windows' app mode says, as brushes in the WPF application's resources
/// (the styles use them through DynamicResource, so a switch repaints every open window). The dark
/// ones are the phone app's (GpTheme.kt), and so is the accent: the one picked on App, in the tones of <see cref="AccentColour"/>.
/// </summary>
public static class Theme
{
    private static bool _started;
    private static int _accent = AccentColour.Default;

    public static bool Dark { get; private set; } = true;

    /// <summary>Makes the WPF application (the tray app's message loop runs it), loads the styles and colours.</summary>
    public static void Start()
    {
        if (_started) return;
        var app = Application.Current ?? new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
        var styles = new ResourceDictionary
        {
            Source = new Uri("pack://application:,,,/GyroPhone.Ui;component/Styles.xaml", UriKind.Absolute),
        };
        app.Resources.MergedDictionaries.Add(styles);
        try
        {
            Apply(ReadDark());
        }
        catch
        {
            app.Resources.MergedDictionaries.Remove(styles); // so a retry doesn't load them twice
            throw;
        }
        _started = true; // only once loaded, so a failed load is tried again by the next window
        WheelScroll.Register();
        SystemEvents.UserPreferenceChanged += (_, e) =>
        {
            if (e.Category != UserPreferenceCategory.General) return;
            bool dark = ReadDark();
            if (dark != Dark) app.Dispatcher.BeginInvoke(() => Apply(dark));
        };
    }

    /// <summary>Windows' "Choose your app mode": dark unless it says light.</summary>
    private static bool ReadDark()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            return key?.GetValue("AppsUseLightTheme") is not int light || light == 0;
        }
        catch (Exception e) when (e is System.Security.SecurityException or UnauthorizedAccessException or IOException)
        {
            return true;
        }
    }

    private static readonly (string Key, uint Dark, uint Light)[] Colors =
    [
        ("Bg", 0xFF080B10, 0xFFF1F4F7),
        ("Glass", 0xFF070B11, 0xFFFFFFFF),
        ("CardHover", 0xFF111820, 0xFFF4F7F9),
        ("Line", 0xFF25313C, 0xFFD3DBE2),
        ("Edge", 0xFF576A7A, 0xFF8797A4),
        ("Text", 0xFFE2E8ED, 0xFF151D25),
        ("Dim", 0xFF9AA9B6, 0xFF516270),
        ("Faint", 0xFF7F8E9B, 0xFF6F7F8C),
        ("Ok", 0xFF6FD49A, 0xFF1C7F49),
        ("Danger", 0xFFF0808A, 0xFFB3261E),
        ("Warn", 0xFFE5B455, 0xFF9A6200),
        ("WarnBg", 0xFF1D1A12, 0xFFFFF6E3),
        ("WarnLine", 0xFF4A3D20, 0xFFEBD09A),
        ("WarnText", 0xFFF2D9A4, 0xFF5A3B00),
        ("Mono", 0xFFB9C5CE, 0xFF33414D),
    ];

    /// <summary>Makes <paramref name="argb"/> (null: GP's own) the accent of every window, at once in the open ones.</summary>
    public static void SetAccent(int? argb)
    {
        int next = argb ?? AccentColour.Default;
        if (next == _accent) return;
        _accent = next;
        if (_started) PutAccent();
    }

    private static void PutAccent()
    {
        var t = AccentColour.Of(_accent, Dark);
        Put("Accent", ToColor((uint)t.Accent));
        Put("AccentHover", ToColor((uint)t.Hover));
        PutGlass(t);
    }

    /// <summary>How far down a panel its light reaches, in px.</summary>
    private const double PanelReach = 220;

    /// <summary>
    /// GP's material, the phone's (GpGlass.kt): dark glass that takes a little of the accent toward its top, and lit,
    /// the accent poured in from there. Made once per accent, for any size, so a redraw makes no brush.
    /// </summary>
    private static void PutGlass(AccentColour.Tones t)
    {
        int glass = Dark ? unchecked((int)0xFF070B11) : -1;
        Color In(float share) => ToColor((uint)AccentColour.Lerp(glass, t.Accent, share));
        Color accent = ToColor((uint)t.Accent), bright = ToColor((uint)t.Hover);

        Put("GlassRest", Down((0, In(0.13f)), (0.45, In(0.045f)), (1, In(0))));
        Put("GlassHover", Down((0, In(0.24f)), (0.45, In(0.11f)), (1, In(0.04f))));
        Put("GlassLit", Down((0, In(0.52f)), (0.4, In(0.26f)), (1, In(0.10f))));
        Put("GlassLitHover", Down((0, In(0.58f)), (0.4, In(0.32f)), (1, In(0.16f))));
        Put("GlassEdge", Down((0, Alpha(accent, 0.46)), (1, Alpha(accent, 0.2))));
        Put("GlassLitEdge", Down((0, bright), (1, Alpha(bright, 0.3))));

        Put("PanelGlass", Reaching(PanelReach, Alpha(In(Dark ? 0.085f : 0.03f), 0.94), Alpha(In(0), 0.82)));
        Put("PanelEdge", Reaching(PanelReach, Alpha(accent, 0.42), Alpha(accent, 0.14)));
        Put("Shine", Across((0, Alpha(bright, 0.9)), (0.35, Alpha(accent, 0))));
        Put("Rule", Across((0, Alpha(accent, 0.45)), (1, Alpha(accent, 0.05))));
        Put("SideEdge", Down((0, Alpha(accent, 0.42)), (1, Alpha(accent, 0.08))));
        Put("TabLit", Down((0, Alpha(accent, 0)), (1, Alpha(accent, 0.34))));
        Put("TrackGlow", Down((0, Alpha(accent, 0)), (0.5, Alpha(accent, 0.4)), (1, Alpha(accent, 0))));
        Put("SwitchOn", Across((0, Alpha(accent, 0.08)), (1, Alpha(accent, 0.75))));

        // The page's dial and Home's, faint to bright.
        Put("DialFaint", Alpha(accent, 0.09));
        Put("DialLine", Alpha(accent, 0.18));
        Put("DialBright", Alpha(accent, 0.34));
        Put("PageGlow", Round((0, Alpha(accent, 0.15)), (0.5, Alpha(accent, 0.05)), (1, Alpha(accent, 0))));
        var ring = Round((DelayDial.InnerShare, In(0.12f)), (0.88, In(0.4f)), (1, In(0.68f)));
        ring.MappingMode = BrushMappingMode.Absolute;
        ring.Center = ring.GradientOrigin = DelayDial.Middle;
        ring.RadiusX = ring.RadiusY = DelayDial.Outer;
        Put("DialLit", ring);
    }

    private static Color Alpha(Color c, double share) => Color.FromArgb((byte)Math.Round(c.A * share), c.R, c.G, c.B);

    private static GradientStopCollection Stops((double At, Color Color)[] stops) =>
        new(stops.Select(s => new GradientStop(s.Color, s.At)));

    private static LinearGradientBrush Down(params (double At, Color Color)[] stops) => new(Stops(stops), new Point(0, 0), new Point(0, 1));

    private static LinearGradientBrush Across(params (double At, Color Color)[] stops) => new(Stops(stops), new Point(0, 0), new Point(1, 0));

    private static RadialGradientBrush Round(params (double At, Color Color)[] stops) => new(Stops(stops));

    /// <summary>From the top down over <paramref name="px"/>, however high the box is.</summary>
    private static LinearGradientBrush Reaching(double px, Color top, Color end) =>
        new(Stops([(0, top), (1, end)]), new Point(0, 0), new Point(0, px)) { MappingMode = BrushMappingMode.Absolute };

    private static void Put(string key, Color c) => Put(key, new SolidColorBrush(c));

    private static void Put(string key, Brush b)
    {
        b.Freeze();
        Application.Current.Resources[key + "Brush"] = b;
    }

    private static void Apply(bool dark)
    {
        Dark = dark;
        foreach (var (key, d, l) in Colors) Put(key, ToColor(dark ? d : l));
        PutAccent();
        foreach (Window w in Application.Current.Windows) TitleBar(w);
    }

    public static Color ToColor(uint argb) =>
        Color.FromArgb((byte)(argb >> 24), (byte)(argb >> 16), (byte)(argb >> 8), (byte)argb);

    /// <summary>The title bar in the window's colours: dark mode, and on Windows 11 the page's colour.</summary>
    public static void TitleBar(Window w)
    {
        var hwnd = new WindowInteropHelper(w).Handle;
        if (hwnd == IntPtr.Zero) return;
        try
        {
            int on = Dark ? 1 : 0;
            DwmSetWindowAttribute(hwnd, DwmUseImmersiveDarkMode, ref on, sizeof(int));
            uint page = Dark ? 0xFF080B10 : 0xFFF1F4F7;
            int colorRef = (int)(((page & 0xFF) << 16) | (page & 0xFF00) | ((page >> 16) & 0xFF)); // COLORREF is 0x00BBGGRR
            DwmSetWindowAttribute(hwnd, DwmCaptionColor, ref colorRef, sizeof(int));
            uint text = Dark ? 0xFFE2E8ED : 0xFF151D25;
            int textRef = (int)(((text & 0xFF) << 16) | (text & 0xFF00) | ((text >> 16) & 0xFF));
            DwmSetWindowAttribute(hwnd, DwmTextColor, ref textRef, sizeof(int));
        }
        catch (Exception e) when (e is DllNotFoundException or EntryPointNotFoundException)
        {
            // Not on this Windows: the default title bar stays.
        }
    }

    private const int DwmUseImmersiveDarkMode = 20, DwmCaptionColor = 35, DwmTextColor = 36;

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attribute, ref int value, int size);
}
