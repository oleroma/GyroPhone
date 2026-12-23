using GyroPhone.Windows;
using Xunit;

namespace GyroPhone.Tray.Tests;

/// <summary>Task Manager's switch for Start with Windows.</summary>
public sealed class AutoStartTests
{
    [Fact]
    public void AnOddFirstByteIsOff()
    {
        Assert.True(AutoStart.IsOff([3, 0, 0, 0, 0x10, 0x20, 0x30, 0x40, 0x50, 0x60, 0x70, 1]));
        Assert.False(AutoStart.IsOff([2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]));
        Assert.False(AutoStart.IsOff([6, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]));
        Assert.False(AutoStart.IsOff(null)); // never switched
        Assert.False(AutoStart.IsOff([]));
    }
}
