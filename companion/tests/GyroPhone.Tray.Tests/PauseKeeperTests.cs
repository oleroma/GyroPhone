using Xunit;

namespace GyroPhone.Tray.Tests;

/// <summary>"Pause input" lasts through a new input process and a restart of the companion.</summary>
public sealed class PauseKeeperTests
{
    private readonly List<bool> _told = [];

    private PauseKeeper Started(bool paused = false) => new(paused, _told.Add);

    [Fact]
    public void ANewInputProcessIsPausedAgain()
    {
        var pause = Started();
        pause.Connected(paused: false);
        pause.Set(true);
        _told.Clear();
        pause.Connected(paused: false);
        Assert.Equal([true], _told);
        pause.Set(false);
        _told.Clear();
        pause.Connected(paused: true); // what the last process said
        Assert.Equal([false], _told);
    }

    [Fact]
    public void ACompanionRestartedWhilePausedPausesItsInputProcess()
    {
        var pause = Started(paused: true);
        Assert.True(pause.Paused);
        pause.Connected(paused: false);
        Assert.Equal([true], _told);
        Assert.Equal(" --paused", Program.PausedArgIf(pause.Paused));
    }

    [Fact]
    public void AnInputProcessThatOutlivedTheCompanionStaysPaused()
    {
        var pause = Started();
        pause.Connected(paused: true);
        Assert.True(pause.Paused);
        Assert.Empty(_told);
    }
}
