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
    public void PicksTheCardTheChoiceAllows(OverlayGpu choice, int laptop, int eco, int desktop)
    {
        Assert.Equal(laptop, OverlayGpuPick.Choose(choice, Laptop));
        Assert.Equal(eco, OverlayGpuPick.Choose(choice, EcoMode));
        Assert.Equal(desktop, OverlayGpuPick.Choose(choice, Desktop));
        Assert.Equal(-1, OverlayGpuPick.Choose(choice, []));
    }

    [Fact]
    public void TheDefaultIsIntegrated() => Assert.Equal(OverlayGpu.Integrated, new HostSettings().OverlayGpu);
}
