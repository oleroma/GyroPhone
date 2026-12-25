using System.Text.Json;
using GyroPhone.Protocol;
using Xunit;

namespace GyroPhone.Tests;

/// <summary>The looks' part of a layout blob against overlay-looks-v1.json, which the phone's OverlayLooksTest checks too.</summary>
public class OverlayLooksTests
{
    private static readonly JsonElement Vectors =
        JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "vectors", "overlay-looks-v1.json"))).RootElement;

    private static byte[] Blob => Hex.B(Vectors.GetProperty("blob").GetString()!);

    [Fact]
    public void DecodesTheLooks()
    {
        var l = OverlayLayout.Decode(1, Blob)!;
        Assert.Equal(2.75f, l.Dp, 3);
        Assert.Equal(unchecked((int)0xFF35E0D0), l.Accent);
        Assert.Equal(["a", "b", "c", "d", "e"], l.Controls.Select(c => c.Label));
        var hud = l.Controls[0].Skin!;
        Assert.Equal((TouchShape.Hexagon, 1), (hud.Shape, hud.Turn));
        Assert.Equal((LookFill.Solid, LookOutline.Frame, PressEffect.LockOn, SliderFill.Gauge, LabelStyle.Tech),
            (hud.Look.Fill, hud.Look.Outline, hud.Look.Press, hud.Look.Slider, hud.Look.Label));
        Assert.Equal(0.07f, hud.Look.FillAlpha, 2);
        Assert.Equal(1.25f, hud.Look.OutlineWidth, 3);
        Assert.Equal((260, 90, 1f), (hud.Look.PressMs, hud.Look.FillAngle, hud.Look.LabelScale));
        Assert.True(hud.Look is { Main: null, OwnTint: false, SliderTicks: true, LabelBold: false });
        Assert.Null(l.Controls[1].Skin);
        // The same look, another shape and turn.
        Assert.Equal((TouchShape.Chamfer, 3), (l.Controls[2].Skin!.Shape, l.Controls[2].Skin!.Turn));
        Assert.Same(hud.Look, l.Controls[2].Skin!.Look);
        var titan = l.Controls[3].Skin!.Look;
        Assert.Equal((true, unchecked((int)0xFF39424C), unchecked((int)0xFF161B21), unchecked((int)0xFF5F6D7A)),
            (titan.OwnTint, titan.Main, titan.Second, titan.OutlineColor));
        Assert.Equal((LookFill.Linear, LookDepth.Sunken, 60), (titan.Fill, titan.Depth, titan.FillAngle));
        // By action: the colour of what it sends.
        Assert.Equal(unchecked((int)0xFFE5484D), l.Controls[4].Skin!.Look.Main);
        Assert.Equal(SliderHandle.Knob, l.Controls[4].Skin!.Look.Handle);
    }

    [Fact]
    public void TheEnumsAreInTheWiresOrder()
    {
        var enums = Vectors.GetProperty("enums");
        void Same<T>(string key) where T : struct, Enum => Assert.Equal(
            enums.GetProperty(key).EnumerateArray().Select(e => e.GetString()!.Replace("_", "", StringComparison.Ordinal)),
            Enum.GetNames<T>().Select(n => n.ToUpperInvariant()));
        Same<TouchShape>("shapes");
        Same<LookFill>("fills");
        Same<LookOutline>("outlines");
        Same<LookDepth>("depths");
        Same<PressEffect>("presses");
        Same<HoldEffect>("holds");
        Same<LabelStyle>("labels");
        Same<SliderFill>("sliders");
        Same<SliderHandle>("handles");
    }

    [Fact]
    public void EveryShapesCornersMatchThePhones()
    {
        foreach (var at in Vectors.GetProperty("corners").EnumerateObject())
        {
            var key = at.Name.Split('/');
            var mine = ShapeOutline.Corners(Enum.Parse<TouchShape>(key[0], ignoreCase: true), int.Parse(key[1]), 100f, 50f).SelectMany(c => new[] { c.X, c.Y }).ToArray();
            var theirs = at.Value.EnumerateArray().Select(e => e.GetSingle()).ToArray();
            Assert.Equal(theirs.Length, mine.Length);
            for (int i = 0; i < mine.Length; i++) Assert.Equal(theirs[i], mine[i], 0.001f);
        }
    }

    /// <summary>However the looks are cut short or changed, the layout before them still shows, and nothing throws.</summary>
    [Fact]
    public void ABrokenLooksPartLeavesTheLayout()
    {
        var blob = Blob;
        int looksAt = Array.LastIndexOf(blob, OverlayLooks.Section, blob.Length - 1);
        while (blob[looksAt + 1] != 1 || blob[looksAt + 2] != 0x13) looksAt = Array.LastIndexOf(blob, OverlayLooks.Section, looksAt - 1);
        for (int n = looksAt; n < blob.Length; n++)
        {
            var l = OverlayLayout.Decode(1, blob.AsSpan(0, n))!;
            Assert.Equal(5, l.Controls.Count);
            Assert.All(l.Controls, c => Assert.Null(c.Skin));
        }
        var rng = new Random(5);
        for (int k = 0; k < 2000; k++)
        {
            var b = (byte[])blob.Clone();
            for (int i = looksAt; i < b.Length; i++) if (rng.Next(12) == 0) b[i] = (byte)rng.Next(256);
            Assert.Equal(5, OverlayLayout.Decode(1, b)!.Controls.Count);
        }
        // A newer version of the part is passed over.
        blob[looksAt + 1] = 2;
        Assert.All(OverlayLayout.Decode(1, blob)!.Controls, c => Assert.Null(c.Skin));
    }
}
