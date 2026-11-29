using GyroPhone.Host.Perf;
using GyroPhone.Host.Settings;

namespace GyroPhone.Tests;

public class SystemStatsTests
{
    [Fact]
    public void ReadsTheCardIdFromCounterNames()
    {
        Assert.Equal(0xD1A3L, SystemText.LuidOf("pid_1234_luid_0x00000000_0x0000D1A3_phys_0_eng_0_engtype_3D"));
        Assert.Equal((1L << 32) | 0x10L, SystemText.LuidOf("luid_0x00000001_0x00000010_phys_0"));
        Assert.Equal(0L, SystemText.LuidOf("_Total"));
        Assert.Equal("0_3", SystemText.EngineOf("pid_1_luid_0x0_0x5_phys_0_eng_3_engtype_VideoDecode"));
    }

    [Fact]
    public void CardLoadIsItsBusiestEngineSummedOverPrograms()
    {
        var loads = SystemText.Loads(
        [
            new("pid_1_luid_0x00000000_0x00000005_phys_0_eng_0_engtype_3D", 30),
            new("pid_2_luid_0x00000000_0x00000005_phys_0_eng_0_engtype_3D", 25),
            new("pid_2_luid_0x00000000_0x00000005_phys_0_eng_1_engtype_Copy", 40),
            new("pid_3_luid_0x00000000_0x00000009_phys_0_eng_0_engtype_3D", 80),
            new("pid_4_luid_0x00000000_0x00000009_phys_0_eng_0_engtype_3D", 70),
        ]);
        Assert.Equal(55, loads[5], 6);
        Assert.Equal(100, loads[9], 6); // never over 100
    }

    [Theory]
    [InlineData("AMD Radeon(TM) 780M Graphics", "Radeon 780M")]
    [InlineData("NVIDIA GeForce RTX 5060 Laptop GPU", "RTX 5060 Laptop")]
    [InlineData("Intel(R) UHD Graphics 620", "UHD 620")]
    public void ShortensCardNames(string name, string shortName) => Assert.Equal(shortName, SystemText.ShortName(name));

    [Fact]
    public void WritesMemoryInGigabytes()
    {
        const double Gb = 1024.0 * 1024 * 1024;
        Assert.Equal("1.2 / 8.0 GB", SystemText.Memory(1.2 * Gb, 8 * Gb));
        Assert.Equal("12 / 32 GB", SystemText.Memory(12.3 * Gb, 31.6 * Gb + 0.3 * Gb));
        Assert.Equal("0.5 GB", SystemText.Memory(0.5 * Gb, 0));
    }

    [Fact]
    public void KeepsTheLastMinute()
    {
        var h = new SystemHistory();
        for (int i = 0; i < 75; i++) h.Add(new SystemSample(i, 0, 0, []));
        var v = h.View;
        Assert.Equal(SystemView.Span, v.Samples.Length);
        Assert.Equal(15, v.Samples[0].CpuPct);
        Assert.Equal(75, v.Version);
        h.Clear();
        Assert.Empty(h.View.Samples);
        Assert.Equal(76, h.View.Version);
    }

    [Fact]
    public void SystemOverlayShowsEveryRowAndDoesNotTurn()
    {
        var o = new OverlaySettings { Kind = OverlayKind.System };
        Assert.Equal(OverlaySettings.SystemRowIds, o.SystemRows);
        Assert.False(o.Turns);
        Assert.Equal("System", OverlaySettings.KindName(OverlayKind.System));
    }

    [Fact]
    public void TopAppsOnACardAreEachProgramsBusiestEngineSummedByName()
    {
        Assert.Equal(1234, SystemText.PidOf("pid_1234_luid_0x00000000_0x0000D1A3_phys_0_eng_0_engtype_3D"));
        Assert.Equal(0, SystemText.PidOf("luid_0x00000000_0x0000D1A3_phys_0"));
        const string Card = "luid_0x00000000_0x0000D1A3_phys_0";
        var engines = new Dictionary<string, double>
        {
            [$"pid_10_{Card}_eng_0_engtype_3D"] = 60,
            [$"pid_10_{Card}_eng_1_engtype_Copy"] = 5,
            [$"pid_11_{Card}_eng_0_engtype_3D"] = 10, // the game's second process
            [$"pid_20_{Card}_eng_0_engtype_3D"] = 3,
            [$"pid_30_{Card}_eng_0_engtype_3D"] = 0, // idle: left out
        };
        var memory = new Dictionary<string, double> { [$"pid_10_{Card}"] = 2e9, [$"pid_20_{Card}"] = 1e8 };
        var names = new Dictionary<int, string> { [10] = "game", [11] = "game", [20] = "obs64", [30] = "explorer" };
        var cards = TopApps.OnCards(engines, memory, pid => names.GetValueOrDefault(pid));
        var list = cards[0xD1A3];
        Assert.Equal(["game", "obs64"], list.Select(a => a.Name).ToArray());
        Assert.Equal(70, list[0].Value);
        Assert.Equal(2e9, list[0].Memory);
        Assert.Equal("1.9 GB", SystemText.Bytes(2e9));
        Assert.Equal("95 MB", SystemText.Bytes(1e8));
        Assert.Equal(0, new OverlaySettings { Kind = OverlayKind.System }.SystemTopApps); // off unless picked
    }
}
