using GyroPhone.Windows;
using Xunit;

namespace GyroPhone.Tray.Tests;

/// <summary>Input is off while Windows is locked, and on again after, also when the companion missed the change.</summary>
public sealed class LockKeeperTests
{
    private readonly List<bool> _told = [];
    private bool _locked;

    private LockKeeper Started() => new(() => _locked, _told.Add);

    [Fact]
    public void AnInputProcessThatStillBelievesInALockIsToldItIsOver()
    {
        // The companion went away while Windows was locked, and this one started after the unlock.
        Started().Connected();
        Assert.Equal([false], _told);
    }

    [Fact]
    public void ACompanionStartedWhileLockedKeepsInputOffUntilTheUnlock()
    {
        _locked = true;
        var keeper = Started();
        keeper.Connected();
        keeper.Check();
        Assert.Equal([true], _told);
        keeper.Session(locked: false);
        Assert.Equal([true, false], _told);
    }

    [Fact]
    public void AnUnlockThatCameBeforeTheCompanionListenedIsNoticed()
    {
        _locked = true;
        var keeper = Started();
        keeper.Connected();
        _locked = false;
        keeper.Check();
        keeper.Check();
        Assert.Equal([true, false], _told);
    }

    [Fact]
    public void SleepAndLockBothKeepInputOff()
    {
        var keeper = Started();
        keeper.Session(locked: true);
        keeper.Sleep(true);
        keeper.Sleep(false);
        keeper.Session(locked: false);
        Assert.Equal([true, true, true, false], _told);
    }

    [Theory]
    [InlineData(0, 0, true)] // active, locked
    [InlineData(0, 1, false)] // active, unlocked
    [InlineData(4, 1, true)] // disconnected
    [InlineData(0, -1, false)] // Windows doesn't say
    public void WindowsSessionState(int state, int flags, bool locked) => Assert.Equal(locked, SessionLock.IsLocked(state, flags));
}
