using GyroPhone.Windows;

namespace GyroPhone.Tray;

/// <summary>
/// Cleans up after the phone watcher (<c>GyroPhoneCompanion.exe --watch</c>), which earlier builds had: it held
/// UDP 47800 while the companion was off and started the companion when a known phone looked for this PC.
/// Builds since its removal keep only this: an old login entry that still runs <c>--watch</c> removes itself
/// and exits, and the companion removes that entry and stops an old watcher still running at its start.
/// </summary>
internal static class OldWatcher
{
    public const string Arg = "--watch";
    private const string RunValueName = "GyroPhoneWatcher";
    private const string MutexName = @"Local\GyroPhoneWatcher";
    private const string StopEventName = @"Local\GyroPhoneWatcherStop";

    /// <summary>Removes the watcher's login entry and asks a running old watcher to exit. Never throws.</summary>
    public static void Retire(Action<string>? log)
    {
        try
        {
            if (AutoStart.Remove(RunValueName)) log?.Invoke("old phone watcher: login entry removed");
        }
        catch (Exception e) when (e is UnauthorizedAccessException or System.Security.SecurityException or IOException)
        {
            log?.Invoke($"old phone watcher: login entry not removed: {e.GetType().Name}");
        }
        try
        {
            if (EventWaitHandle.TryOpenExisting(StopEventName, out var stop))
            {
                using (stop) stop.Set();
                log?.Invoke("old phone watcher: asked it to stop");
            }
        }
        catch (Exception e) when (e is UnauthorizedAccessException or IOException)
        {
        }
    }

    /// <summary>True while an old watcher runs in this session (an update waits for it to let go of the exe).</summary>
    public static bool IsRunning()
    {
        try
        {
            if (!Mutex.TryOpenExisting(MutexName, out var m)) return false;
            m.Dispose();
            return true;
        }
        catch (UnauthorizedAccessException)
        {
            return true;
        }
    }
}
