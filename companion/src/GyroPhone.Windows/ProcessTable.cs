using System.Runtime.InteropServices;
using GyroPhone.Host.Perf;

namespace GyroPhone.Windows;

/// <summary>
/// Every process's processor time and own memory in one call (NtQuerySystemInformation, SystemProcessInformation: the
/// list Task Manager reads; no process is opened), for the System overlay's Top apps. Used only on the System overlay's
/// thread while an overlay shows Top apps; about a millisecond a second. Processes are summed by name, as Task Manager
/// groups an app's processes. 64-bit only (the companion is).
/// </summary>
internal sealed class ProcessTable : IDisposable
{
    private const int SystemProcessInformation = 5;
    private const uint StatusInfoLengthMismatch = 0xC0000004;

    // SYSTEM_PROCESS_INFORMATION (x64) offsets.
    private const int OffNext = 0, OffPrivate = 8, OffUser = 40, OffKernel = 48, OffNameLength = 56, OffNameBuffer = 64, OffPid = 80;

    private IntPtr _buf;
    private int _size = 512 * 1024;
    private Dictionary<int, long> _lastTimes = [], _times = [];
    private long _lastAtTicks;
    private readonly Dictionary<int, string> _names = [];

    /// <summary>The name of process <paramref name="pid"/> as of the last <see cref="Read"/> (without .exe), or null.</summary>
    public string? NameOf(int pid) => _names.TryGetValue(pid, out var n) ? n : null;

    /// <summary>
    /// Reads the table: the programs using the most processor (% of the whole processor since the last read) and the
    /// most memory (their own, private working set, as Task Manager's Memory column). Null when it can't.
    /// </summary>
    public unsafe (AppStat[] Cpu, AppStat[] Ram)? Read()
    {
        if (IntPtr.Size != 8) return null;
        int status = 0;
        for (int tries = 0; tries < 4; tries++)
        {
            if (_buf == IntPtr.Zero) _buf = Marshal.AllocHGlobal(_size);
            status = NtQuerySystemInformation(SystemProcessInformation, _buf, _size, out int needed);
            if ((uint)status != StatusInfoLengthMismatch) break;
            Marshal.FreeHGlobal(_buf);
            _buf = IntPtr.Zero;
            _size = Math.Max(_size * 2, needed + 64 * 1024);
        }
        if (status != 0) return null;
        long now = Environment.TickCount64;
        double elapsed100ns = (now - _lastAtTicks) * 10_000.0 * Environment.ProcessorCount;
        bool rates = _lastAtTicks != 0 && elapsed100ns > 0;
        _times.Clear();
        _names.Clear();
        var cpu = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
        var ram = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
        byte* p = (byte*)_buf;
        byte* end = p + _size;
        while (p < end)
        {
            int pid = (int)*(long*)(p + OffPid);
            ushort len = *(ushort*)(p + OffNameLength);
            char* name = *(char**)(p + OffNameBuffer);
            if (pid != 0 && name != null && len > 0)
            {
                string n = new(name, 0, len / 2);
                if (n.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) n = n[..^4];
                _names[pid] = n;
                long times = *(long*)(p + OffUser) + *(long*)(p + OffKernel);
                _times[pid] = times;
                if (rates && _lastTimes.TryGetValue(pid, out long before) && times >= before)
                    cpu[n] = cpu.GetValueOrDefault(n) + (times - before) * 100.0 / elapsed100ns;
                ram[n] = ram.GetValueOrDefault(n) + *(long*)(p + OffPrivate);
            }
            uint next = *(uint*)(p + OffNext);
            if (next == 0) break;
            p += next;
        }
        (_lastTimes, _times) = (_times, _lastTimes);
        _lastAtTicks = now;
        return (TopApps.Most(cpu.Select(x => new AppStat(x.Key, Math.Min(100, x.Value))), 0.05),
            TopApps.Most(ram.Select(x => new AppStat(x.Key, x.Value))));
    }

    /// <summary>Forgets the last read (the next one gives no processor shares, only memory).</summary>
    public void Reset()
    {
        _lastAtTicks = 0;
        _lastTimes.Clear();
    }

    public void Dispose()
    {
        if (_buf != IntPtr.Zero) Marshal.FreeHGlobal(_buf);
        _buf = IntPtr.Zero;
    }

    [DllImport("ntdll.dll")]
    private static extern int NtQuerySystemInformation(int infoClass, IntPtr info, int length, out int returnLength);
}
