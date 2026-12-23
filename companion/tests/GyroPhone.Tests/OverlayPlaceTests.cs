using GyroPhone.Host.Settings;
using Xunit;

namespace GyroPhone.Tests;

public class OverlayPlaceTests
{
    [Theory]
    [InlineData(-1, -1, false)]
    [InlineData(0, 0, true)]
    [InlineData(-1920, 200, true)] // a screen left of the main one
    [InlineData(300, -1080, true)] // above it
    [InlineData(-1, 40, true)]
    public void OnlyMinusOneTwiceIsUnplaced(int x, int y, bool placed) =>
        Assert.Equal(placed, new OverlaySettings { X = x, Y = y }.Placed);
}
