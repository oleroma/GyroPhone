using Microsoft.Win32;

namespace GyroPhone.Windows;

/// <summary>"Start with Windows" through the per-user Run key (no admin rights needed).</summary>
public static class AutoStart
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    // Where Task Manager's Startup page (and Settings > Apps > Startup) keeps its switch for each Run entry.
    private const string ApprovedKey = @"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run";
    public const string ValueName = "GyroPhoneCompanion";

    private static string Command(string exePath, string? args) => args == null ? $"\"{exePath}\"" : $"\"{exePath}\" {args}";

    /// <summary>True when the Run entry exists, points at this executable and isn't turned off in Task Manager.</summary>
    public static bool IsEnabled(string exePath) => IsEnabled(ValueName, exePath, null) && !TurnedOffInWindows(ValueName);

    /// <summary>The switch, used by hand: turning it on also undoes Task Manager's off.</summary>
    public static void Set(bool enabled, string exePath)
    {
        Set(ValueName, enabled, exePath, null);
        using var approved = Registry.CurrentUser.OpenSubKey(ApprovedKey, writable: true);
        approved?.DeleteValue(ValueName, throwOnMissingValue: false);
    }

    /// <summary>Points the Run entry at this executable again (it may have moved); whether Task Manager has it off stays as it is.</summary>
    public static void Refresh(string exePath) => Set(ValueName, true, exePath, null);

    private static bool TurnedOffInWindows(string valueName)
    {
        using var key = Registry.CurrentUser.OpenSubKey(ApprovedKey, writable: false);
        return IsOff(key?.GetValue(valueName) as byte[]);
    }

    /// <summary>Windows' note of a startup switch: 12 bytes, the first one odd (3) when it is off and even (2, 6) when on; none while never switched.</summary>
    public static bool IsOff(byte[]? approved) => approved is { Length: > 0 } && (approved[0] & 1) != 0;

    public static bool IsEnabled(string valueName, string exePath, string? args)
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKey, writable: false);
        return key?.GetValue(valueName) is string v && string.Equals(v, Command(exePath, args), StringComparison.OrdinalIgnoreCase);
    }

    public static void Set(string valueName, bool enabled, string exePath, string? args)
    {
        using var key = Registry.CurrentUser.CreateSubKey(RunKey, writable: true);
        if (enabled) key.SetValue(valueName, Command(exePath, args), RegistryValueKind.String);
        else key.DeleteValue(valueName, throwOnMissingValue: false);
    }

    /// <summary>Removes a Run entry by name, whatever it points at; true when there was one.</summary>
    public static bool Remove(string valueName)
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKey, writable: true);
        if (key?.GetValue(valueName) == null) return false;
        key.DeleteValue(valueName, throwOnMissingValue: false);
        return true;
    }
}
