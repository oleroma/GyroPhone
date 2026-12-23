namespace GyroPhone.Host;

/// <summary>Whether Windows Firewall lets the phone's packets reach the companion.</summary>
public enum FirewallState
{
    /// <summary>They get through on a network this PC is on now.</summary>
    Allowed,
    /// <summary>GyroPhone's rule is there, for Private and Domain networks, but this PC is only on Public ones.</summary>
    PrivateOnly,
    /// <summary>No rule lets them in.</summary>
    Missing,
}

/// <summary>An enabled inbound UDP rule for the companion's exe: Allow or Block, the network profiles it is for, and the kinds of adapter ("All", or a list such as "Lan,Wireless").</summary>
public readonly record struct FirewallRule(bool Allow, int Profiles, string Adapters = FirewallRules.AllAdapters);

/// <summary>What Windows Firewall's rules for the companion add up to.</summary>
public static class FirewallRules
{
    public const string AllAdapters = "All";
    public const int Domain = 1, Private = 2, Public = 4;

    /// <summary>
    /// Each profile by itself: a Block beats an Allow only on the profiles it is for, so one left on Public doesn't close Private.
    /// A rule for one kind of adapter (the USB rule: wired only) counts only when the PC is on a network through that kind.
    /// </summary>
    /// <param name="active">The profiles of the networks this PC is on now.</param>
    /// <param name="adapters">The kinds of adapter it is on them through ("Lan", "Wireless").</param>
    public static FirewallState Judge(int active, IReadOnlyCollection<string> adapters, IReadOnlyList<FirewallRule> rules)
    {
        if (Opens(active)) return FirewallState.Allowed;
        return Opens(Private | Domain) ? FirewallState.PrivateOnly : FirewallState.Missing;

        bool Opens(int profiles)
        {
            int allowed = 0, blocked = 0;
            foreach (var rule in rules)
            {
                if (!Counts(rule.Adapters)) continue;
                if (rule.Allow) allowed |= rule.Profiles;
                else blocked |= rule.Profiles;
            }
            return (profiles & allowed & ~blocked) != 0;
        }

        bool Counts(string kinds) => kinds.Length == 0 || kinds.Split(',', StringSplitOptions.TrimEntries).Any(k =>
            k.Equals(AllAdapters, StringComparison.OrdinalIgnoreCase) || adapters.Contains(k, StringComparer.OrdinalIgnoreCase));
    }
}
