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
        ("Bg", 0xFF0A0E13, 0xFFF1F4F7),
        ("Card", 0xFF0F151B, 0xFFFFFFFF),
        ("CardHover", 0xFF151D25, 0xFFF4F7F9),
        ("CardPress", 0xFF1E2832, 0xFFE3E9EE),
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
        Put("AccentText", ToColor((uint)t.Text));
        Put("AccentFill", ToColor((uint)t.Fill));
        Put("AccentHover", ToColor((uint)t.Hover));
        Put("AccentFillHover", ToColor((uint)t.FillHover));
    }

    private static void Put(string key, Color c)
    {
        var b = new SolidColorBrush(c);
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
            uint page = Dark ? 0xFF0A0E13 : 0xFFF1F4F7;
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
