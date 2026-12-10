using System.Net;
using System.Runtime.InteropServices;
using GyroPhone.Host.Perf;

namespace GyroPhone.Windows;

/// <summary>
/// "Pause Wi-Fi scans while playing": while a session runs with this PC a Wi-Fi client toward the phone, asks the WLAN
/// service on its own client handle to stop background scans and turn on streaming mode for that card. The service ORs
/// every client's wish and drops them when the card disconnects or the handle closes (GP exiting included), so the
/// pause lasts exactly as long as this handle asks. Called once a second by the watchdog, off the input path.
/// Port of the Rust input program's pause (win/probes.rs).
/// </summary>
public static class WifiScanPause
{
    private const int OpcodeBackgroundScan = 2;
    private const int OpcodeMediaStreaming = 3;
    private static readonly object Gate = new();
    private static IntPtr s_handle;
    private static string s_on = "";
    private static uint? s_failed;

    /// <summary>Asks the pause for the phone at <paramref name="phone"/> while <paramref name="on"/>, or lets it go. A line to log, or null.</summary>
    public static string? Apply(IPAddress? phone, bool on)
    {
        string? want = null;
        if (on && phone != null && LinkPaths.AdapterFor(phone) is { Station: true } a) want = a.Id;
        lock (Gate)
        {
            try { return Ask(want); }
            catch (Exception e) when (e is DllNotFoundException or EntryPointNotFoundException) { return null; }
        }
    }

    private static string? Ask(string? id)
    {
        if (id == null)
        {
            if (s_handle == IntPtr.Zero) return null;
            WlanCloseHandle(s_handle, IntPtr.Zero);
            s_handle = IntPtr.Zero;
            bool was = s_on.Length > 0;
            s_on = "";
            s_failed = null;
            return was ? "Wi-Fi scans: let Windows scan again" : null;
        }
        if (!Guid.TryParse(id, out var guid)) return null;
        if (s_handle == IntPtr.Zero)
        {
            uint e = WlanOpenHandle(2, IntPtr.Zero, out _, out s_handle);
            if (e != 0 || s_handle == IntPtr.Zero)
            {
                s_handle = IntPtr.Zero;
                return Failed(e, $"Wi-Fi scans: can't pause them (WLAN service error {e})");
            }
        }
        if (s_on != id && s_on.Length > 0)
        {
            // The phone moved to another Wi-Fi card: take the old wish back first.
            if (Guid.TryParse(s_on, out var old))
            {
                SetBool(ref old, OpcodeBackgroundScan, true);
                SetBool(ref old, OpcodeMediaStreaming, false);
            }
            s_on = "";
        }
        bool scanning = QueryBool(ref guid, OpcodeBackgroundScan) != false;
        bool streaming = QueryBool(ref guid, OpcodeMediaStreaming) == true;
        if (s_on == id && !scanning && streaming) return null;
        uint e1 = scanning ? SetBool(ref guid, OpcodeBackgroundScan, false) : 0;
        uint e2 = streaming ? 0 : SetBool(ref guid, OpcodeMediaStreaming, true);
        bool first = s_on.Length == 0;
        s_on = id;
        if (e1 != 0 || e2 != 0)
            return Failed(e1 != 0 ? e1 : e2, $"Wi-Fi scans: Windows refused the pause (background scan error {e1}, streaming mode error {e2})");
        s_failed = null;
        return first ? "Wi-Fi scans: paused while the phone is connected over this PC's Wi-Fi" : "Wi-Fi scans: paused again (Windows had taken it back)";
    }

    private static string? Failed(uint e, string line)
    {
        if (s_failed == e) return null;
        s_failed = e;
        return line;
    }

    private static uint SetBool(ref Guid guid, int opcode, bool value)
    {
        int v = value ? 1 : 0;
        return WlanSetInterface(s_handle, ref guid, opcode, 4, ref v, IntPtr.Zero);
    }

    private static bool? QueryBool(ref Guid guid, int opcode)
    {
        if (WlanQueryInterface(s_handle, ref guid, opcode, IntPtr.Zero, out int size, out IntPtr data, IntPtr.Zero) != 0) return null;
        try { return size >= 4 ? Marshal.ReadInt32(data) != 0 : null; }
        finally { WlanFreeMemory(data); }
    }

    [DllImport("wlanapi.dll")]
    private static extern uint WlanOpenHandle(uint clientVersion, IntPtr reserved, out uint negotiatedVersion, out IntPtr handle);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanCloseHandle(IntPtr handle, IntPtr reserved);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanSetInterface(IntPtr handle, ref Guid iface, int opCode, uint dataSize, ref int data, IntPtr reserved);

    [DllImport("wlanapi.dll")]
    private static extern uint WlanQueryInterface(IntPtr handle, ref Guid iface, int opCode, IntPtr reserved, out int dataSize,
        out IntPtr data, IntPtr opcodeValueType);

    [DllImport("wlanapi.dll")]
    private static extern void WlanFreeMemory(IntPtr memory);
}
