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
        ("Bg", 0xFF0D0F12, 0xFFF3F4F6),
        ("Panel", 0xFF14181C, 0xFFFFFFFF),
        ("Raised", 0xFF1B2025, 0xFFFFFFFF),
        ("Track", 0xFF262C32, 0xFFD5D9DE),
        ("TrackHover", 0xFF323940, 0xFFC6CCD2),
        ("Line", 0xFF23282D, 0xFFE3E6E9),
        ("Edge", 0xFF4A5259, 0xFF9AA2AA),
        ("Text", 0xFFDDE1E5, 0xFF1B2025),
        ("Dim", 0xFF9CA5AD, 0xFF535D66),
        ("Faint", 0xFF838C94, 0xFF646D76),
        ("Handle", 0xFFF4F6F8, 0xFFFFFFFF),
        ("HandleEdge", 0xFFF4F6F8, 0xFF9AA2AA),
        ("Knob", 0xFF9CA5AD, 0xFF646D76),
        ("Ok", 0xFF7CC79C, 0xFF1C7F49),
        ("Danger", 0xFFF0808A, 0xFFB3261E),
        ("Warn", 0xFFE5B455, 0xFF8A5800),
        ("WarnBg", 0xFF1D1B17, 0xFFFBF6EA),
        ("WarnLine", 0xFF37312A, 0xFFEBDDBD),
        ("WarnText", 0xFFE8D7B0, 0xFF5A3B00),
        ("Mono", 0xFFB9C0C6, 0xFF39424A),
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
        PutPanes(t);
    }

    /// <summary>
    /// GP's surfaces, the phone's (GpGlass.kt): at rest a neutral pane a shade off its panel; picked or on, the accent
    /// mixed well into it. Made once per accent, for any size, so a redraw makes no brush.
    /// </summary>
    private static void PutPanes(AccentColour.Tones t)
    {
        var (panel, low, high) = Dark ? (0xFF14181C, 0xFF1B2025, 0xFF262C32) : (0xFFFFFFFF, 0xFFECEEF1, 0xFFDCE0E4);
        Color Shade(float share) => Mix(low, high, share);
        Color Lit(uint from, float share) => Mix(from, (uint)t.Accent, share);

        Put("Rest", Dark ? Down(Shade(0.45f), Shade(0)) : Down(Shade(0), Shade(0.1f)));
        Put("Hover", Dark ? Down(Shade(1), Shade(0.55f)) : Down(Shade(0.55f), Shade(0.7f)));
        Put("Lit", Dark ? Down(Lit(low, 0.32f), Lit(panel, 0.20f)) : Down(Lit(panel, 0.20f), Lit(panel, 0.26f)));
        Put("LitHover", Dark ? Down(Lit(low, 0.38f), Lit(panel, 0.27f)) : Down(Lit(panel, 0.27f), Lit(panel, 0.33f)));
        Put("LitRow", ToColor((uint)t.Fill));
        Put("LitText", ToColor((uint)t.Text));
        var edge = ToColor((uint)t.Accent);
        Put("LitEdge", Color.FromArgb(0x6B, edge.R, edge.G, edge.B));
        Put("SwitchOn", Lit(panel, Dark ? 0.62f : 0.85f));
        Put("TrackLit", Lit(low, Dark ? 0.8f : 0.9f));
    }

    private static Color Mix(uint from, uint to, float share) => ToColor((uint)AccentColour.Lerp((int)from, (int)to, share));

    private static LinearGradientBrush Down(Color top, Color end) => new(top, end, 90);

    private static void Put(string key, Color c) => Put(key, new SolidColorBrush(c));

    private static void Put(string key, Brush b)
    {
        b.Freeze();
        Application.Current.Resources[key + "Brush"] = b;
    }

    private static uint ColorOf(string key)
    {
        var (_, dark, light) = Array.Find(Colors, c => c.Key == key);
        return Dark ? dark : light;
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
            uint page = ColorOf("Bg");
            int colorRef = (int)(((page & 0xFF) << 16) | (page & 0xFF00) | ((page >> 16) & 0xFF)); // COLORREF is 0x00BBGGRR
            DwmSetWindowAttribute(hwnd, DwmCaptionColor, ref colorRef, sizeof(int));
            uint text = ColorOf("Text");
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
