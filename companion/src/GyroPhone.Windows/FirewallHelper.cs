using System.ComponentModel;
using System.Diagnostics;
using System.Net.NetworkInformation;
using GyroPhone.Host;
using GyroPhone.Protocol;

namespace GyroPhone.Windows;

/// <summary>
/// Windows Firewall rule for the companion via netsh. The rule is only ever added for the Private and
/// Domain profiles; Public networks stay closed.
/// </summary>
public static class FirewallHelper
{
    public const string RuleName = "GyroPhone Companion";

    /// <summary>
    /// Whether Windows Firewall lets this executable receive UDP on a network it is connected to now: Windows
    /// Firewall is off on all of them, or the enabled inbound rules for its path let it in there
    /// (<see cref="FirewallRules.Judge"/>; any name, so the rule Windows adds from its own first-run prompt
    /// counts too). Rules are per path, so a copy elsewhere needs its own. Reads the rules through the firewall's
    /// COM API, which needs no elevation; falls back to netsh by our rule name when that fails.
    /// </summary>
    public static FirewallState State(string exePath)
    {
        try
        {
            return ComState(exePath) ?? (NetshRuleExists(exePath) ? FirewallState.Allowed : FirewallState.Missing);
        }
        catch (Exception e) when (e is Win32Exception or InvalidOperationException)
        {
            return FirewallState.Missing;
        }
    }

    private const int DirectionIn = 1;
    private const int ActionAllow = 1;
    private const int ProtocolUdp = 17;
    private const int ProtocolAny = 256;
    private const int ProfileAll = 0x7FFFFFFF;

    /// <summary>The COM answer, or null when the firewall policy cannot be read that way.</summary>
    private static FirewallState? ComState(string exePath)
    {
        try
        {
            var type = Type.GetTypeFromProgID("HNetCfg.FwPolicy2");
            if (type == null) return null;
            dynamic? policy = Activator.CreateInstance(type);
            if (policy == null) return null;
            // The profiles of the connected networks; none connected: judge by Private, where pairing happens.
            int active = (int)policy.CurrentProfileTypes;
            if ((active & ProfileAll) == 0) active = FirewallRules.Private;
            // Windows Firewall off on every active network (a security suite's own firewall instead): nothing to allow.
            if (!AnyFirewallOn(policy, active)) return FirewallState.Allowed;
            var rules = new List<FirewallRule>();
            foreach (dynamic rule in policy.Rules)
            {
                string? app = rule.ApplicationName;
                if (app == null || !string.Equals(app, exePath, StringComparison.OrdinalIgnoreCase)) continue;
                if (!(bool)rule.Enabled || (int)rule.Direction != DirectionIn) continue;
                int protocol = rule.Protocol;
                if (protocol != ProtocolUdp && protocol != ProtocolAny) continue;
                string? adapters = rule.InterfaceTypes;
                rules.Add(new FirewallRule((int)rule.Action == ActionAllow, (int)rule.Profiles, adapters ?? FirewallRules.AllAdapters));
            }
            return FirewallRules.Judge(active, ConnectedAdapters(), rules);
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or Microsoft.CSharp.RuntimeBinder.RuntimeBinderException
                                       or InvalidCastException or UnauthorizedAccessException or PlatformNotSupportedException)
        {
            return null;
        }
    }

    /// <summary>The kinds of adapter, as firewall rules name them, that this PC is on a network through (one with a gateway: not a virtual switch).</summary>
    private static List<string> ConnectedAdapters()
    {
        var kinds = new List<string>();
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up || adapter.GetIPProperties().GatewayAddresses.Count == 0) continue;
            if (adapter.NetworkInterfaceType == NetworkInterfaceType.Wireless80211) kinds.Add("Wireless");
            else if (adapter.NetworkInterfaceType is NetworkInterfaceType.Ethernet or NetworkInterfaceType.GigabitEthernet) kinds.Add("Lan");
        }
        return kinds;
    }

    /// <summary>Whether Windows Firewall is on for any of the <paramref name="profiles"/> bits (on when it can't tell).</summary>
    private static bool AnyFirewallOn(dynamic policy, int profiles)
    {
        foreach (int profile in new[] { FirewallRules.Domain, FirewallRules.Private, FirewallRules.Public })
        {
            if ((profiles & profile) == 0) continue;
            try
            {
                if ((bool)policy.FirewallEnabled[profile]) return true;
            }
            catch (Exception e) when (e is System.Runtime.InteropServices.COMException or Microsoft.CSharp.RuntimeBinder.RuntimeBinderException
                                           or InvalidCastException or ArgumentException)
            {
                return true;
            }
        }
        return false;
    }

    /// <summary>
    /// netsh by our rule name: exits with 1 when no rule matches; the verbose listing includes each
    /// rule's program path whatever the display language.
    /// </summary>
    private static bool NetshRuleExists(string exePath)
    {
        var psi = new ProcessStartInfo("netsh", $"advfirewall firewall show rule name=\"{RuleName}\" verbose")
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        };
        using var p = Process.Start(psi);
        if (p == null) return false;
        string output = p.StandardOutput.ReadToEnd();
        p.StandardError.ReadToEnd();
        if (!p.WaitForExit(10_000)) return false;
        return p.ExitCode == 0 && output.Contains(exePath, StringComparison.OrdinalIgnoreCase);
    }

    /// <summary>The rule that lets the phone in over a USB cable (see <see cref="AddUsbRuleArguments"/>).</summary>
    public const string UsbRuleName = "GyroPhone Companion (USB)";

    /// <summary>
    /// The netsh arguments for the USB rule. Windows puts the phone's USB tethering adapter on a Public
    /// network, which the main rule leaves closed; this one opens the companion's port on Public wired
    /// adapters only, and only to their own subnet (the phone), never to Wi-Fi.
    /// </summary>
    public static string AddUsbRuleArguments(string exePath) =>
        $"advfirewall firewall add rule name=\"{UsbRuleName}\" dir=in action=allow program=\"{exePath}\" "
        + $"protocol=UDP localport={Wire.Port} profile=public interfacetype=lan remoteip=localsubnet";

    /// <summary>True when the USB rule exists for this executable (netsh by its name).</summary>
    public static bool UsbRuleExists(string exePath)
    {
        try
        {
            var psi = new ProcessStartInfo("netsh", $"advfirewall firewall show rule name=\"{UsbRuleName}\" verbose")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
            };
            using var p = Process.Start(psi);
            if (p == null) return false;
            string output = p.StandardOutput.ReadToEnd();
            p.StandardError.ReadToEnd();
            if (!p.WaitForExit(10_000)) return false;
            return p.ExitCode == 0 && output.Contains(exePath, StringComparison.OrdinalIgnoreCase);
        }
        catch (Win32Exception)
        {
            return false;
        }
    }

    /// <summary>Adds the USB rule (replacing an old one by that name) through one elevated cmd (UAC prompt).</summary>
    public static bool AddUsbRuleElevated(string exePath)
    {
        try
        {
            var psi = new ProcessStartInfo("cmd.exe",
                $"/c \"netsh advfirewall firewall delete rule name=\"{UsbRuleName}\" & netsh {AddUsbRuleArguments(exePath)}\"")
            {
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden,
            };
            using var p = Process.Start(psi);
            if (p == null) return false;
            if (!p.WaitForExit(30_000)) return false;
            return p.ExitCode == 0;
        }
        catch (Win32Exception)
        {
            return false; // UAC declined (ERROR_CANCELLED)
        }
    }

    /// <summary>The netsh arguments that add the rule for this executable.</summary>
    public static string AddRuleArguments(string exePath) =>
        $"advfirewall firewall add rule name=\"{RuleName}\" dir=in action=allow program=\"{exePath}\" "
        + $"protocol=UDP localport={Wire.Port} profile=private,domain";

    /// <summary>
    /// The netsh arguments that delete every inbound rule for this executable, including the Block rules
    /// Windows creates when its first-run firewall prompt is dismissed (Block wins over Allow).
    /// </summary>
    public static string DeleteRulesArguments(string exePath) =>
        $"advfirewall firewall delete rule name=all dir=in program=\"{exePath}\"";

    /// <summary>
    /// Replaces this executable's inbound rules with ours through one elevated cmd (UAC prompt): the
    /// delete clears any Block rule, then the add runs whatever the delete returned. The delete takes the
    /// USB rule too, so it is added back when it was there. Returns false when the user declined or the
    /// add failed. Blocks until it exits, so call it off the UI thread.
    /// </summary>
    public static bool AddRuleElevated(string exePath)
    {
        try
        {
            string usb = UsbRuleExists(exePath) ? $"netsh {AddUsbRuleArguments(exePath)} & " : "";
            // cmd /c strips the outer quotes and keeps the inner ones; the exit code is the last command's, the main add.
            var psi = new ProcessStartInfo("cmd.exe",
                $"/c \"netsh {DeleteRulesArguments(exePath)} & {usb}netsh {AddRuleArguments(exePath)}\"")
            {
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden,
            };
            using var p = Process.Start(psi);
            if (p == null) return false;
            if (!p.WaitForExit(30_000)) return false;
            return p.ExitCode == 0;
        }
        catch (Win32Exception)
        {
            return false; // UAC declined (ERROR_CANCELLED)
        }
    }
}
