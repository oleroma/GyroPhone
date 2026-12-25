using System.Text.Json;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tests;

public sealed class AccentColourTests
{
    private const int Close = 1;

    /// <summary>What the phone's accentTones gives: Oklab mixes, worked out apart from this code.</summary>
    [Fact]
    public void DefaultTonesAreThePhones()
    {
        var t = AccentColour.Of(AccentColour.Default, dark: true);
        Near(0x74C4D5, t.Accent);
        Near(0x243339, t.Fill);
        Near(0xD4ECF2, t.Text);
    }

    [Fact]
    public void DarkColoursAreLightenedAndLightOnesDarkenedToRead()
    {
        Assert.NotEqual(0x000080, AccentColour.Of(0x000080, dark: true).Accent & 0xFFFFFF);
        Assert.NotEqual(0x000000, AccentColour.Of(0, dark: true).Accent & 0xFFFFFF);
        Assert.NotEqual(0xFFFFFF, AccentColour.Of(-1, dark: false).Accent & 0xFFFFFF);
    }

    [Theory]
    [InlineData(0x000001)]
    [InlineData(0x060000)]
    public void NearlyBlackColoursReadToo(int rgb) =>
        Assert.True(Contrast(AccentColour.Of(rgb, dark: true).Accent, 0x14181C) >= 4.5);

    [Fact]
    public void DarkRedStaysRed()
    {
        int a = AccentColour.Of(0x800000, dark: true).Accent;
        Assert.True((a >> 16 & 0xFF) > 2 * (a & 0xFF));
    }

    /// <summary>Accent text on a panel and on a pane at rest, and the text of a picked one on its fill.</summary>
    [Fact]
    public void EveryChoiceReadsOnItsSurfaces()
    {
        foreach (var (name, argb) in AccentColour.Choices)
        {
            var d = AccentColour.Of(argb, dark: true);
            var l = AccentColour.Of(argb, dark: false);
            double[] all =
            [
                Contrast(d.Accent, 0x14181C), Contrast(d.Accent, 0x20252B), Contrast(d.Text, AccentColour.Lerp(0x1B2025, d.Accent, 0.38f)),
                Contrast(0x9CA5AD, d.Fill),
                Contrast(l.Accent, 0xFFFFFF), Contrast(l.Accent, 0xE3E6EA), Contrast(l.Text, AccentColour.Lerp(0xFFFFFF, l.Accent, 0.33f)),
                Contrast(0x535D66, l.Fill),
            ];
            Assert.True(all.Min() >= 4.5, $"{name}: {string.Join(" ", all.Select(c => c.ToString("0.00")))}");
        }
    }

    [Theory]
    [InlineData("#63C7DC", true)]
    [InlineData(" 63c7dc ", true)]
    [InlineData("#63C7D", false)]
    [InlineData("#+3C7DC", false)]
    [InlineData("", false)]
    public void ReadsHexCodes(string text, bool ok)
    {
        Assert.Equal(ok, AccentColour.TryParse(text, out int argb));
        if (ok) Assert.Equal(AccentColour.Default, argb);
    }

    [Fact]
    public void UnsetIsNotSaved()
    {
        Assert.DoesNotContain("\"Accent\"", JsonSerializer.Serialize(new HostSettings()));
        var json = JsonSerializer.Serialize(new HostSettings { Accent = AccentColour.Default });
        Assert.Equal(AccentColour.Default, JsonSerializer.Deserialize<HostSettings>(json)!.Accent);
    }

    private static double Contrast(int a, int b)
    {
        double x = Luminance(a), y = Luminance(b);
        return (Math.Max(x, y) + 0.05) / (Math.Min(x, y) + 0.05);
    }

    private static double Luminance(int c)
    {
        static double Linear(int channel)
        {
            double v = (channel & 0xFF) / 255.0;
            return v <= 0.04045 ? v / 12.92 : Math.Pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * Linear(c >> 16) + 0.7152 * Linear(c >> 8) + 0.0722 * Linear(c);
    }

    private static void Near(int rgb, int argb)
    {
        for (int shift = 0; shift <= 16; shift += 8)
            Assert.InRange((argb >> shift) & 0xFF, ((rgb >> shift) & 0xFF) - Close, ((rgb >> shift) & 0xFF) + Close);
    }
}
