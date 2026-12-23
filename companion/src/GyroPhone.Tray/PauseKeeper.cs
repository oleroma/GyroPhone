namespace GyroPhone.Tray;

/// <summary>
/// "Pause input" as the user set it. The input process forgets it when it ends, so each new one is told again
/// (<see cref="Connected"/>), and a companion that restarts itself passes it on (<see cref="Program.PausedArg"/>).
/// </summary>
internal sealed class PauseKeeper(bool startPaused, Action<bool> tell)
{
    private enum Wish
    {
        /// <summary>This companion just started: an input process that outlived the last one knows better.</summary>
        Unknown,
        Off,
        On,
    }

    // Set on the window thread, read on the link's.
    private volatile Wish _wish = startPaused ? Wish.On : Wish.Unknown;

    public bool Paused => _wish == Wish.On;

    public void Set(bool paused)
    {
        _wish = paused ? Wish.On : Wish.Off;
        tell(paused);
    }

    /// <summary>Attached to an input process that says it is <paramref name="paused"/>.</summary>
    public void Connected(bool paused)
    {
        if (_wish == Wish.Unknown) _wish = paused ? Wish.On : Wish.Off;
        else tell(Paused); // always: what it says may still be the last process's word
    }
}
