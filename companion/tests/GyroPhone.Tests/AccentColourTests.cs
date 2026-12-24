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
        Assert.Equal("#63C7DC", AccentColour.Hex(t.Accent));
        Near(0x1F333C, t.Fill);
        Near(0xC5E9F1, t.Text);
    }

    [Fact]
    public void DarkColoursAreLightenedAndLightOnesDarkenedToRead()
    {
        Assert.NotEqual(0x000080, AccentColour.Of(0x000080, dark: true).Accent & 0xFFFFFF);
        Assert.NotEqual(0x000000, AccentColour.Of(0, dark: true).Accent & 0xFFFFFF);
        Assert.NotEqual(0xFFFFFF, AccentColour.Of(-1, dark: false).Accent & 0xFFFFFF);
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

    private static void Near(int rgb, int argb)
    {
        for (int shift = 0; shift <= 16; shift += 8)
            Assert.InRange((argb >> shift) & 0xFF, ((rgb >> shift) & 0xFF) - Close, ((rgb >> shift) & 0xFF) + Close);
    }
}
