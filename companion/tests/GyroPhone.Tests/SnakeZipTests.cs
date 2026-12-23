using GyroPhone.Host;
using Xunit;

namespace GyroPhone.Tests;

/// <summary>Snake zip back, as the phone's SnakeZipTest.</summary>
public class SnakeZipTests
{
    // The beam swept 60° to the right over 600 ms.
    private static void Swept(LaserTrace t, LaserTrace.Zip zip)
    {
        for (long ms = 0; ms <= 600; ms += 5)
        {
            float a = ms / 10f * MathF.PI / 180f;
            t.Add(MathF.Sin(a), 0f, -MathF.Cos(a), ms, false, new LaserTrace.Style { Draw = false, SnakeDeg = 180f, Zip = zip });
        }
    }

    private static void Still(LaserTrace t, LaserTrace.Zip zip, long from, long to, bool held = false)
    {
        float a = 60f * MathF.PI / 180f;
        for (long ms = from; ms <= to; ms += 5) t.Add(MathF.Sin(a), 0f, -MathF.Cos(a), ms, held, new LaserTrace.Style { Draw = false, SnakeDeg = 180f, Zip = zip });
    }

    [Fact]
    public void ContinuousTheTailAlwaysRunsTowardTheHead()
    {
        var t = new LaserTrace();
        var zip = new LaserTrace.Zip(true, false, 0.4f, 50f);
        Swept(t, zip);
        float moving = t.Strokes.BehindNewest(0);
        Assert.InRange(moving, 28f, 32f);
        Still(t, zip, 605, 800);
        Assert.InRange(t.Strokes.BehindNewest(0), moving - 11f, moving - 9f);
        Still(t, zip, 805, 2000);
        Assert.Equal(0f, t.Strokes.BehindNewest(0), 4);
        Assert.Equal(1, t.Strokes.Count);
    }

    [Fact]
    public void SamplesBehindTheClockDontSpeedItUp()
    {
        var zip = new LaserTrace.Zip(true, false, 0.4f, 50f);
        var t = new LaserTrace();
        Swept(t, zip);
        float before = t.Strokes.BehindNewest(0);
        float a = 60f * MathF.PI / 180f;
        var style = new LaserTrace.Style { Draw = false, SnakeDeg = 180f, Zip = zip };
        // A fast screen: each frame feeds a sample 10 ms old, then a newer one.
        for (long ms = 605; ms <= 800; ms += 5)
        {
            t.Add(MathF.Sin(a), 0f, -MathF.Cos(a), ms - 10, false, style);
            t.Add(MathF.Sin(a), 0f, -MathF.Cos(a), ms, false, style);
        }
        Assert.InRange(t.Strokes.BehindNewest(0), before - 11f, before - 9f);
    }

    [Fact]
    public void OnRatchetTheWholeSnakeGoesInThatLongWhileHeld()
    {
        var t = new LaserTrace();
        var zip = new LaserTrace.Zip(false, true, 0.2f, 360f);
        Swept(t, zip);
        Still(t, zip, 605, 1000);
        Assert.InRange(t.Strokes.BehindNewest(0), 59.4f, 60.6f);
        Still(t, zip, 1005, 1105, held: true);
        Assert.InRange(t.Strokes.BehindNewest(0), 26f, 34f);
        Still(t, zip, 1110, 1300, held: true);
        Assert.Equal(0f, t.Strokes.BehindNewest(0), 4);
        Assert.Equal(1, t.Strokes.Count);
    }

    [Fact]
    public void BothAddUp()
    {
        var t = new LaserTrace();
        var zip = new LaserTrace.Zip(true, true, 1f, 30f);
        Swept(t, zip);
        float before = t.Strokes.BehindNewest(0);
        Still(t, zip, 605, 1105, held: true);
        float want = before / 2f - 15f;
        Assert.InRange(t.Strokes.BehindNewest(0), want - 3f, want + 3f);
    }

    [Fact]
    public void TrimmingMovesTheTailAlongItsSpan()
    {
        var r = new LaserTrace.Ring(16);
        r.Add(0f, 0f, -1f, 0, true);
        float a = 10f * MathF.PI / 180f;
        r.Add(MathF.Sin(a), 0f, -MathF.Cos(a), 10, false);
        r.TrimTo(4f);
        Assert.Equal(4f, r.BehindNewest(0), 3);
        Assert.Equal(MathF.Sin(6f * MathF.PI / 180f), r.Point(0).X, 4);
    }
}
