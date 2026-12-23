namespace GyroPhone.Tray;

/// <summary>
/// Whether Windows is locked, or going to sleep: input is off meanwhile. Windows tells only of changes, so a companion that
/// starts asks for the state (<paramref name="isLocked"/>), and every input process it attaches to is told: one that outlived
/// the last companion may still believe in a lock that is over, and a new one knows of none.
/// </summary>
internal sealed class LockKeeper(Func<bool> isLocked, Action<bool> tell)
{
    private readonly object _gate = new();
    private bool _locked = isLocked(), _asleep;
    /// <summary>The lock is what Windows said when asked, not an event: asked again until it is over.</summary>
    private bool _asked = true;

    /// <summary>Windows was locked or unlocked, or the session disconnected or connected.</summary>
    public void Session(bool locked)
    {
        lock (_gate)
        {
            _asked = false;
            _locked = locked;
            tell(_locked || _asleep);
        }
    }

    /// <summary>The PC goes to sleep, or woke up.</summary>
    public void Sleep(bool asleep)
    {
        lock (_gate)
        {
            _asleep = asleep;
            tell(_locked || _asleep);
        }
    }

    /// <summary>Attached to an input process.</summary>
    public void Connected()
    {
        lock (_gate) tell(_locked || _asleep);
    }

    /// <summary>Each second: a lock found at the start ends here too, should its unlock have come before this listened.</summary>
    public void Check()
    {
        lock (_gate)
        {
            if (!_asked) return;
            if (_locked && isLocked()) return;
            _asked = false;
            if (!_locked) return;
            _locked = false;
            tell(_asleep);
        }
    }
}
