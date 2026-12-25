using System.Globalization;

namespace GyroPhone.Host.Settings;

/// <summary>
/// The accent of the companion's windows ("Colour" on App): the ready colours, a hex code read and written, and the
/// tones a colour is drawn in, by the phone's rule (accentTones in GpTheme.kt), so the same colour looks the same on both.
/// Colours are 0xAARRGGBB in an int, as the overlays'.
/// </summary>
public static class AccentColour
{
    /// <summary>GP's own accent, while none is picked; the phone's DEFAULT_ACCENT.</summary>
    public const int Default = unchecked((int)0xFF63C7DC);

    /// <summary>The phone's swatches, in its order.</summary>
    public static readonly IReadOnlyList<(string Name, int Argb)> Choices =
    [
        ("Ice", Default), ("Blue", Rgb(0x4D9DFF)), ("Violet", Rgb(0x8F8CFF)), ("Magenta", Rgb(0xD07BFF)),
        ("Rose", Rgb(0xFF6FA3)), ("Red", Rgb(0xFF5A5A)), ("Orange", Rgb(0xFF8A3D)), ("Amber", Rgb(0xFFC04D)),
        ("Lime", Rgb(0xD8F05A)), ("Green", Rgb(0x5CE68A)), ("Teal", Rgb(0x3FE0C0)), ("White", Rgb(0xE8EEF4)),
    ];

    /// <summary>Lines and icons; text on what is picked; a quiet fill of it; and lines under the mouse or with the keyboard on them.</summary>
    public readonly record struct Tones(int Accent, int Text, int Fill, int Hover);

    /// <summary>4.5:1 on the lightest dark surface, and on a light one.</summary>
    private const double MinLuminance = 0.24, MaxLuminance = 0.14;
    /// <summary>How much of its own grey an accent takes: it takes the glare off a pure colour.</summary>
    private const float Soften = 0.16f;
    private const float Step = 0.08f;
    private const double Brighten = 1.08;
    private const int White = -1, Black = unchecked((int)0xFF000000), DarkPanel = unchecked((int)0xFF14181C);

    /// <summary><paramref name="argb"/>'s tones: made lighter (on light windows darker) until it reads, so any colour can be picked, then a little softer.</summary>
    public static Tones Of(int argb, bool dark)
    {
        int a = argb | Black;
        if (dark)
        {
            a = AsBrightAsItsHue(a);
            while (Luminance(a) < MinLuminance) a = Lerp(a, White, Step);
            a = Lerp(a, GreyOf(a), Soften);
            return new Tones(a, Lerp(a, White, 0.68f), Lerp(DarkPanel, a, 0.18f), Lerp(a, White, 0.35f));
        }
        while (Luminance(a) > MaxLuminance) a = Lerp(a, Black, Step);
        a = Lerp(a, GreyOf(a), Soften);
        return new Tones(a, Lerp(a, Black, 0.45f), Lerp(White, a, 0.13f), Lerp(a, Black, 0.25f));
    }

    /// <summary>Brighter until it reads, but only as far as its own hue goes, so a dark red stays red.</summary>
    private static int AsBrightAsItsHue(int c)
    {
        int r = c >> 16 & 0xFF, g = c >> 8 & 0xFF, b = c & 0xFF, top = Math.Max(r, Math.Max(g, b));
        if (top == 0) return c;
        // From the picked colour each time, not from the last step: rounding would keep a nearly black one where it is.
        for (double k = 1; Luminance(c) < MinLuminance && k * top < 255;)
        {
            k = Math.Min(k * Brighten, 255.0 / top);
            c = Rgb((int)Math.Round(r * k) << 16 | (int)Math.Round(g * k) << 8 | (int)Math.Round(b * k));
        }
        return c;
    }

    private static int GreyOf(int c)
    {
        int v = (int)Math.Round(Math.Sqrt(Luminance(c)) * 255);
        return Rgb(v << 16 | v << 8 | v);
    }

    /// <summary>Reads "#63C7DC" or "63c7dc"; false for anything else.</summary>
    public static bool TryParse(string text, out int argb)
    {
        var hex = text.Trim();
        if (hex.StartsWith('#')) hex = hex[1..];
        argb = Default;
        if (hex.Length != 6 || !int.TryParse(hex, NumberStyles.AllowHexSpecifier, CultureInfo.InvariantCulture, out int rgb)) return false;
        argb = Rgb(rgb);
        return true;
    }

    public static string Hex(int argb) => "#" + (argb & 0xFFFFFF).ToString("X6", CultureInfo.InvariantCulture);

    private static int Rgb(int rgb) => rgb | Black;

    private static double Luminance(int c) =>
        0.2126 * Linear(c >> 16) + 0.7152 * Linear(c >> 8) + 0.0722 * Linear(c);

    private static double Linear(int channel)
    {
        double v = (channel & 0xFF) / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.Pow((v + 0.055) / 1.055, 2.4);
    }

    private static int Channel(double linear)
    {
        double v = Math.Clamp(linear, 0, 1);
        v = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.Pow(v, 1 / 2.4) - 0.055;
        return (int)Math.Round(v * 255);
    }

    /// <summary>Between two colours in Oklab, as Compose's lerp does on the phone.</summary>
    public static int Lerp(int from, int to, float t)
    {
        var (l1, a1, b1) = Oklab(from);
        var (l2, a2, b2) = Oklab(to);
        double l = l1 + (l2 - l1) * t, a = a1 + (a2 - a1) * t, b = b1 + (b2 - b1) * t;
        double x = Cube(l + 0.3963377774 * a + 0.2158037573 * b), y = Cube(l - 0.1055613458 * a - 0.0638541728 * b), z = Cube(l - 0.0894841775 * a - 1.2914855480 * b);
        int r = Channel(4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z);
        int g = Channel(-1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z);
        int bl = Channel(-0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z);
        return Rgb(r << 16 | g << 8 | bl);
    }

    private static double Cube(double v) => v * v * v;

    private static (double L, double A, double B) Oklab(int c)
    {
        double r = Linear(c >> 16), g = Linear(c >> 8), b = Linear(c);
        double x = Math.Cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
        double y = Math.Cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
        double z = Math.Cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        return (0.2104542553 * x + 0.7936177850 * y - 0.0040720468 * z,
            1.9779984951 * x - 2.4285922050 * y + 0.4505937099 * z,
            0.0259040371 * x + 0.7827717662 * y - 0.8086757660 * z);
    }
}
