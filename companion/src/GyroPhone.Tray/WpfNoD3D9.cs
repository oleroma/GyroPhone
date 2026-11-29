using System.Runtime.InteropServices;

namespace GyroPhone.Tray;

/// <summary>
/// Keeps the settings windows (WPF) from loading Direct3D 9. WPF loads it for every window even when told to draw on the
/// CPU, and Direct3D 9 loads the driver of every graphics card in the PC, so a laptop's dedicated card (NVIDIA) lists the
/// companion as running on it and can't sleep, whatever Windows' graphics settings say. WPF loads d3d9.dll once, with
/// LoadLibrary from its own renderer (wpfgfx); here only that renderer's LoadLibrary is pointed at a check that refuses
/// d3d9.dll and passes every other name on. WPF takes a failed load as "no hardware drawing" and draws on the CPU, as it
/// does already (tested on Olex's laptop: no driver of either card loaded, windows drawn as before). Nothing else in the
/// companion is touched; the overlays draw with Direct3D 11, which doesn't need it.
/// </summary>
internal static unsafe class WpfNoD3D9
{
    private const string Renderer = "wpfgfx_cor3.dll";

    private static int _done;
    private static int _refused;

    /// <summary>How many times WPF asked for Direct3D 9 and was refused (0 before its first window).</summary>
    public static int Refused => Volatile.Read(ref _refused);

    private static delegate* unmanaged<char*, IntPtr> _loadW;
    private static delegate* unmanaged<char*, IntPtr, uint, IntPtr> _loadExW;
    private static delegate* unmanaged<byte*, IntPtr> _loadA;
    private static delegate* unmanaged<byte*, IntPtr, uint, IntPtr> _loadExA;

    /// <summary>
    /// Once, after WPF's renderer is loaded (setting RenderOptions.ProcessRenderMode loads it) and before its first window.
    /// Returns what it did, for the log.
    /// </summary>
    public static string Apply()
    {
        if (Interlocked.Exchange(ref _done, 1) != 0) return "";
        try
        {
            IntPtr module = GetModuleHandleW(Renderer);
            if (module == IntPtr.Zero) return $"WPF's renderer ({Renderer}) isn't loaded: Direct3D 9 not blocked";
            int n = Patch((byte*)module);
            return n > 0 ? $"Direct3D 9 blocked for WPF ({n} loader entries)" : "WPF's renderer has no LoadLibrary to point: Direct3D 9 not blocked";
        }
        catch (Exception e)
        {
            return $"Direct3D 9 not blocked for WPF: {e.GetType().Name}: {e.Message}";
        }
    }

    // The renderer's import table entries for LoadLibrary(Ex)(A/W), pointed at the checks below.
    private static int Patch(byte* b)
    {
        if (*(ushort*)b != 0x5A4D) return 0; // "MZ"
        int pe = *(int*)(b + 0x3C);
        if (*(uint*)(b + pe) != 0x00004550 || *(ushort*)(b + pe + 24) != 0x20B) return 0; // "PE\0\0", 64-bit
        // Optional header at pe + 24; its data directories at + 112; the import directory is entry 1.
        uint importRva = *(uint*)(b + pe + 24 + 112 + 8);
        if (importRva == 0) return 0;
        int patched = 0;
        // IMAGE_IMPORT_DESCRIPTOR: OriginalFirstThunk, TimeDateStamp, ForwarderChain, Name, FirstThunk.
        for (uint* d = (uint*)(b + importRva); d[3] != 0; d += 5)
        {
            ulong* names = (ulong*)(b + (d[0] != 0 ? d[0] : d[4]));
            ulong* iat = (ulong*)(b + d[4]);
            for (int i = 0; names[i] != 0; i++)
            {
                if ((names[i] & 0x8000000000000000UL) != 0) continue; // by ordinal
                string? fn = Marshal.PtrToStringAnsi((IntPtr)(b + (uint)names[i] + 2));
                IntPtr orig = (IntPtr)iat[i];
                IntPtr hook;
                switch (fn)
                {
                    case "LoadLibraryW":
                        _loadW = (delegate* unmanaged<char*, IntPtr>)orig;
                        hook = (IntPtr)(delegate* unmanaged<char*, IntPtr>)&LoadW;
                        break;
                    case "LoadLibraryExW":
                        _loadExW = (delegate* unmanaged<char*, IntPtr, uint, IntPtr>)orig;
                        hook = (IntPtr)(delegate* unmanaged<char*, IntPtr, uint, IntPtr>)&LoadExW;
                        break;
                    case "LoadLibraryA":
                        _loadA = (delegate* unmanaged<byte*, IntPtr>)orig;
                        hook = (IntPtr)(delegate* unmanaged<byte*, IntPtr>)&LoadA;
                        break;
                    case "LoadLibraryExA":
                        _loadExA = (delegate* unmanaged<byte*, IntPtr, uint, IntPtr>)orig;
                        hook = (IntPtr)(delegate* unmanaged<byte*, IntPtr, uint, IntPtr>)&LoadExA;
                        break;
                    default:
                        continue;
                }
                if (!VirtualProtect((IntPtr)(iat + i), 8, PageReadWrite, out uint old)) continue;
                iat[i] = (ulong)hook;
                VirtualProtect((IntPtr)(iat + i), 8, old, out _);
                patched++;
            }
        }
        return patched;
    }

    /// <summary>Whether a LoadLibrary name is Direct3D 9 ("d3d9.dll", "d3d9", or a path ending in it).</summary>
    internal static bool IsD3D9(string? name)
    {
        if (string.IsNullOrEmpty(name)) return false;
        string file = name.Replace('/', '\\');
        int slash = file.LastIndexOf('\\');
        if (slash >= 0) file = file[(slash + 1)..];
        return file.Equals("d3d9.dll", StringComparison.OrdinalIgnoreCase) || file.Equals("d3d9", StringComparison.OrdinalIgnoreCase);
    }

    private static IntPtr Refuse()
    {
        Interlocked.Increment(ref _refused);
        Marshal.SetLastSystemError(ErrorModNotFound);
        return IntPtr.Zero;
    }

    [UnmanagedCallersOnly]
    private static IntPtr LoadW(char* name) => IsD3D9(new string(name)) ? Refuse() : _loadW(name);

    [UnmanagedCallersOnly]
    private static IntPtr LoadExW(char* name, IntPtr file, uint flags) => IsD3D9(new string(name)) ? Refuse() : _loadExW(name, file, flags);

    [UnmanagedCallersOnly]
    private static IntPtr LoadA(byte* name) => IsD3D9(Marshal.PtrToStringAnsi((IntPtr)name)) ? Refuse() : _loadA(name);

    [UnmanagedCallersOnly]
    private static IntPtr LoadExA(byte* name, IntPtr file, uint flags) => IsD3D9(Marshal.PtrToStringAnsi((IntPtr)name)) ? Refuse() : _loadExA(name, file, flags);

    private const uint PageReadWrite = 0x04;
    private const int ErrorModNotFound = 126;

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern IntPtr GetModuleHandleW(string name);

    [DllImport("kernel32.dll")]
    private static extern bool VirtualProtect(IntPtr address, nuint size, uint protect, out uint old);
}
