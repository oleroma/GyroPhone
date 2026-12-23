using System.Runtime.InteropServices;

namespace GyroPhone.Windows;

/// <summary>Whether Windows is locked now, for a companion that wasn't running when it was (its lock events tell only of changes).</summary>
public static class SessionLock
{
    private const int CurrentSession = -1;
    private const int SessionInfoEx = 25;
    private const int Disconnected = 4;
    private const int FlagLocked = 0;

    /// <summary>This session is locked or disconnected; false when Windows doesn't say.</summary>
    public static bool IsLocked()
    {
        if (!WTSQuerySessionInformationW(IntPtr.Zero, CurrentSession, SessionInfoEx, out var data, out int size)) return false;
        try
        {
            // WTSINFOEXW: its level, then (8-byte aligned) the session's id, state and flags.
            if (size < 20 || Marshal.ReadInt32(data) != 1) return false;
            return IsLocked(state: Marshal.ReadInt32(data, 12), flags: Marshal.ReadInt32(data, 16));
        }
        finally
        {
            WTSFreeMemory(data);
        }
    }

    /// <summary>What Windows' session state and flags (0 locked, 1 unlocked, -1 unknown) mean.</summary>
    public static bool IsLocked(int state, int flags) => state == Disconnected || flags == FlagLocked;

    [DllImport("wtsapi32.dll", SetLastError = true, ExactSpelling = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool WTSQuerySessionInformationW(IntPtr server, int session, int infoClass, out IntPtr data, out int size);

    [DllImport("wtsapi32.dll", ExactSpelling = true)]
    private static extern void WTSFreeMemory(IntPtr data);
}
