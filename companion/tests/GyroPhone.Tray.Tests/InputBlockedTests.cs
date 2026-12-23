using Xunit;

namespace GyroPhone.Tray.Tests;

/// <summary>What keeps the input process from working that isn't the Rust program's fault.</summary>
public sealed class InputBlockedTests
{
    [Fact]
    public void ALockedSettingsFileAndOtherRightsAreNotAFailingProgram()
    {
        Assert.Equal(InputBlocked.SettingsLocked, InputClient.BlockedBy(new TimeoutException(), exitCode: 1));
        Assert.Equal(InputBlocked.OtherRights, InputClient.BlockedBy(new UnauthorizedAccessException(), exitCode: null));
        // A start that crashed, or never answered, is one.
        Assert.Equal(InputBlocked.No, InputClient.BlockedBy(new TimeoutException(), exitCode: 2));
        Assert.Equal(InputBlocked.No, InputClient.BlockedBy(new TimeoutException(), exitCode: null));
    }
}
