using GyroPhone.Host.Settings;

namespace GyroPhone.Tests;

public class OverlayGpuPickTests
{
    // Cards fastest first: true = integrated.
    private static readonly bool[] Laptop = [false, true];   // NVIDIA, then the integrated one
    private static readonly bool[] EcoMode = [true];          // the dedicated card switched off
    private static readonly bool[] Desktop = [false];         // a dedicated card only

    [Theory]
    [InlineData(OverlayGpu.Integrated, 1, 0, 0)]
    [InlineData(OverlayGpu.IntegratedOnly, 1, 0, -1)]
    [InlineData(OverlayGpu.DedicatedElseIntegrated, 0, 0, 0)]
    [InlineData(OverlayGpu.DedicatedOnly, 0, -1, 0)]
    [InlineData(OverlayGpu.ScreensCard, 1, 0, 0)]
    public void PicksTheCardTheChoiceAllows(OverlayGpu choice, int laptop, int eco, int desktop)
    {
        Assert.Equal(laptop, OverlayGpuPick.Choose(choice, Laptop));
        Assert.Equal(eco, OverlayGpuPick.Choose(choice, EcoMode));
        Assert.Equal(desktop, OverlayGpuPick.Choose(choice, Desktop));
        Assert.Equal(-1, OverlayGpuPick.Choose(choice, []));
    }

    [Fact]
    public void ScreensCardPicksTheScreensCard()
    {
        Assert.Equal(0, OverlayGpuPick.Choose(OverlayGpu.ScreensCard, Laptop, screen: 0));  // a monitor on the NVIDIA card
        Assert.Equal(1, OverlayGpuPick.Choose(OverlayGpu.ScreensCard, Laptop, screen: 1));  // the laptop's own screen
        Assert.Equal(1, OverlayGpuPick.Choose(OverlayGpu.ScreensCard, Laptop, screen: -1)); // not known: as Integrated
        Assert.Equal(1, OverlayGpuPick.Choose(OverlayGpu.Integrated, Laptop, screen: 0));   // only Screen's card looks at it
    }

    [Fact]
    public void TheDefaultIsWindowsChoice() => Assert.Equal(OverlayGpu.Windows, new HostSettings().OverlayGpu);

    [Fact]
    public void AnOlderFileMovesToWindowsChoice()
    {
        var s = new HostSettings { Version = 4, OverlayGpu = OverlayGpu.IntegratedOnly };
        Assert.True(s.Normalize());
        Assert.Equal(OverlayGpu.Windows, s.OverlayGpu);
        s.OverlayGpu = OverlayGpu.ScreensCard;
        s.Normalize();
        Assert.Equal(OverlayGpu.ScreensCard, s.OverlayGpu); // chosen after: kept
    }

    [Fact]
    public void WindowsChoiceIsNamed() => Assert.Equal("Windows' choice", OverlayGpuPick.Name(OverlayGpu.Windows));
}
