using GyroPhone.Host;
using Xunit;

namespace GyroPhone.Tests;

public class FirewallRulesTests
{
    private const int Private = FirewallRules.Private, Public = FirewallRules.Public, Domain = FirewallRules.Domain;
    private static readonly FirewallRule Ours = new(true, Private | Domain);
    private static readonly FirewallRule Usb = new(true, Public, "Lan");

    private static FirewallState Judge(int active, string adapter, params FirewallRule[] rules) => FirewallRules.Judge(active, [adapter], rules);

    [Fact]
    public void NoRuleIsMissing() => Assert.Equal(FirewallState.Missing, Judge(Private, "Wireless"));

    [Fact]
    public void ABlockOnPublicDoesntClosePrivate()
    {
        Assert.Equal(FirewallState.Allowed, Judge(Private | Public, "Wireless", Ours, new FirewallRule(false, Public)));
        Assert.Equal(FirewallState.Missing, Judge(Private, "Wireless", Ours, new FirewallRule(false, Private | Domain)));
    }

    [Fact]
    public void OurRuleOnAPublicNetworkIsThereButDoesntReach() =>
        Assert.Equal(FirewallState.PrivateOnly, Judge(Public, "Wireless", Ours));

    [Fact]
    public void TheWiredRuleCountsOnlyOnTheWire()
    {
        Assert.Equal(FirewallState.Missing, Judge(Public, "Wireless", Usb));
        Assert.Equal(FirewallState.Allowed, Judge(Public, "Lan", Usb));
        Assert.Equal(FirewallState.Allowed, Judge(Public, "Wireless", new FirewallRule(true, Public, "Lan, Wireless")));
    }
}
