using GyroPhone.Host;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;

namespace GyroPhone.Tests;

public sealed class SettingsAndStatsTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "gp-settings-" + Guid.NewGuid().ToString("N"));

    [Fact]
    public void SettingsRoundTripAndAtomicSave()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        Assert.Equal(16, s.HostId.Length);
        s.OutputMode = OutputMode.DualShock4;
        s.TrayClick = TrayClickAction.PairNewPhone;
        s.PairedPhones.Add(new PairedPhone { PhoneId = Hex.Range(0, 16), Name = "OnePlus 15", ProtectedKey = [1, 2, 3] });
        store.Save(s);
        store.Save(s);
        Assert.True(File.Exists(store.Path + ".bak"));
        Assert.Contains("\"DualShock4\"", File.ReadAllText(store.Path));
        var back = new SettingsStore(store.Path).Load("other");
        Assert.Equal(s.HostId, back.HostId);
        Assert.Equal(OutputMode.DualShock4, back.OutputMode);
        Assert.Equal(TrayClickAction.PairNewPhone, back.TrayClick);
        Assert.Contains("\"PairNewPhone\"", File.ReadAllText(store.Path));
        Assert.Equal("PC", back.HostName);
        Assert.Equal([1, 2, 3], Assert.Single(back.PairedPhones).ProtectedKey);
    }

    [Fact]
    public void StartsAndSavesKeepBackups()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        Assert.Single(Directory.GetFiles(store.BackupDir)); // the first save (the defaults) was due
        s.OutputMode = OutputMode.DualShock4;
        store.Save(s);
        Assert.Single(Directory.GetFiles(store.BackupDir)); // not 10 minutes later
        new SettingsStore(store.Path).Load("PC");
        var files = Directory.GetFiles(store.BackupDir);
        Assert.Equal(2, files.Length); // a start keeps the file as the last run left it
        Assert.Contains(files, f => File.ReadAllText(f).Contains("\"DualShock4\""));
        new SettingsStore(store.Path).Load("PC");
        Assert.Equal(2, Directory.GetFiles(store.BackupDir).Length); // unchanged since: none added
        for (int i = 0; i < SettingsStore.BackupsKept + 5; i++)
        {
            s.HostName = "PC " + i;
            store.Save(s);
            store.TakeBackup(onlyIfChanged: true, null);
        }
        Assert.Equal(SettingsStore.BackupsKept, Directory.GetFiles(store.BackupDir).Length);
    }

    [Fact]
    public void ABackupHoldsTheSettingsTheSaveReplaces()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        // Two quick saves, as from a dragged slider: the second is what the settings end as.
        foreach (var name in new[] { "Half way", "Finished" })
        {
            s.HostName = name;
            store.Save(s);
        }
        store.MakeBackupDue();
        s.HostName = "Later";
        store.Save(s);
        var files = Directory.GetFiles(store.BackupDir).Select(File.ReadAllText).ToList();
        Assert.Contains(files, f => f.Contains("\"Finished\""));
        Assert.DoesNotContain(files, f => f.Contains("\"Later\""));
    }

    [Fact]
    public void SnapshotCarriesThePhoneAddress()
    {
        var h = new Harness();
        Assert.Null(h.Engine.Snapshot().PhoneAddress);
        var phone = h.NewPhone();
        h.Connect(phone);
        var first = h.Engine.Snapshot().PhoneAddress;
        Assert.NotNull(first);
        Assert.Equal(h.Engine.PhoneAddress()?.ToString(), first);
        // A phone that stays put makes no new string.
        Assert.Same(first, h.Engine.Snapshot().PhoneAddress);
    }

    [Fact]
    public void OverlayEditIsNotSaved()
    {
        var store = new SettingsStore(Path.Combine(_dir, "companion.json"));
        var s = store.Load("PC");
        s.OverlayEdit = true;
        store.Save(s);
        var json = File.ReadAllText(store.Path);
        Assert.DoesNotContain("OverlayEdit", json);
        // A file an older companion saved with Edit on starts with it off.
        int at = json.IndexOf('{') + 1;
        File.WriteAllText(store.Path, json[..at] + "\"OverlayEdit\":true," + json[at..]);
        Assert.False(new SettingsStore(store.Path).Load("PC").OverlayEdit);
    }

    [Fact]
    public void CorruptSettingsMovedAsideAndDefaultsUsed()
    {
        Directory.CreateDirectory(_dir);
        var path = Path.Combine(_dir, "settings.json");
        File.WriteAllText(path, "{ broken");
        var s = new SettingsStore(path).Load("PC");
        Assert.Empty(s.PairedPhones);
        Assert.Single(Directory.GetFiles(_dir, "settings.json.bad-*"));
        Assert.True(File.Exists(path));
    }

    [Fact]
    public void TornSettingsComeBackFromTheBackup()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        s.PairedPhones.Add(new PairedPhone { PhoneId = Hex.Range(0, 16), Name = "A", ProtectedKey = [1] });
        store.Save(s);
        s.PairedPhones.Add(new PairedPhone { PhoneId = Hex.Range(16, 16), Name = "B", ProtectedKey = [2] });
        store.Save(s); // .bak now holds the copy with phone A only
        // A power cut after the rename but before the data: right size, all zeros.
        File.WriteAllBytes(store.Path, new byte[new FileInfo(store.Path).Length]);
        var back = new SettingsStore(store.Path).Load("other");
        Assert.Equal(s.HostId, back.HostId);
        Assert.Equal("A", Assert.Single(back.PairedPhones).Name);
        Assert.Single(Directory.GetFiles(_dir, "settings.json.bad-*"));
        Assert.Equal(s.HostId, new SettingsStore(store.Path).Load("other").HostId); // and saved back in place
    }

    [Fact]
    public void MissingSettingsComeBackFromTheBackup()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        store.Save(s);
        File.Delete(store.Path);
        Assert.Equal(s.HostId, new SettingsStore(store.Path).Load("other").HostId);
    }

    [Fact]
    public void LockedSettingsAreNeverReplaced()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        s.PairedPhones.Add(new PairedPhone { PhoneId = Hex.Range(0, 16), Name = "A", ProtectedKey = [1] });
        store.Save(s);
        store.Save(s);
        var before = File.ReadAllText(store.Path);
        using (new FileStream(store.Path, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
            Assert.Throws<IOException>(() => new SettingsStore(store.Path).Load("other"));
        Assert.Equal(before, File.ReadAllText(store.Path));
        Assert.Equal("A", Assert.Single(new SettingsStore(store.Path).Load("other").PairedPhones).Name);
    }

    [Fact]
    public void SettingsLockedForAWhileAreWaitedFor()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var s = store.Load("PC");
        s.PairedPhones.Add(new PairedPhone { PhoneId = Hex.Range(0, 16), Name = "A", ProtectedKey = [1] });
        store.Save(s);
        // Held longer than a short wait: Load gives up (and replaces nothing).
        using (new FileStream(store.Path, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
            Assert.Throws<IOException>(() => new SettingsStore(store.Path, lockedWaitMs: 300).Load("other"));
        // A start by the watcher or an update waits longer, and gets the file once it is let go.
        var held = new FileStream(store.Path, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
        var release = new Thread(() =>
        {
            Thread.Sleep(800);
            held.Dispose();
        });
        release.Start();
        var loaded = new SettingsStore(store.Path, SettingsStore.LongLockedWaitMs).Load("other");
        release.Join();
        Assert.Equal("A", Assert.Single(loaded.PairedPhones).Name);
    }

    [Fact]
    public void FailedSettingsWriteIsRetried()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        Directory.CreateDirectory(store.Path + ".tmp"); // the write cannot create its temp file
        var h = new Harness();
        using var wd = new Watchdog(h.Engine, h.Clock, store: store);
        Assert.True(h.Engine.Forget(Harness.Phone1Id));
        wd.Tick();
        wd.WriteFiles();
        Assert.False(File.Exists(store.Path));
        Directory.Delete(store.Path + ".tmp");
        h.Clock.AdvanceMs(100);
        wd.WriteFiles(); // still waiting out the retry pause
        Assert.False(File.Exists(store.Path));
        h.Clock.AdvanceMs(1000);
        wd.WriteFiles();
        Assert.True(File.Exists(store.Path));
        Assert.Empty(store.Load("x").PairedPhones);
    }

    [Fact]
    public void EnginePersistsPairingViaWatchdog()
    {
        var store = new SettingsStore(Path.Combine(_dir, "settings.json"));
        var h = new Harness();
        using var wd = new Watchdog(h.Engine, h.Clock, store: store);
        Assert.True(h.Engine.Forget(Harness.Phone1Id));
        wd.Tick();
        Assert.False(File.Exists(store.Path)); // the tick never writes
        wd.WriteFiles();
        Assert.Empty(store.Load("x").PairedPhones);
    }

    [Fact]
    public void LatencyUnwrapsPhoneTime()
    {
        // phone clock = host - 5000 us; packet took 1500 us; phone 32-bit time wrapped.
        long offset = 5000;
        long host = 0x1_0000_0100L + offset + 1500;
        uint phone32 = 0x100;
        Assert.Equal(1500, LinkStats.LatencyUs(phone32, host, offset));
        Assert.Equal(1500, LinkStats.LatencyUs(0xFFFFFF00, 0xFFFFFF00L + offset + 1500, offset));
    }

    [Fact]
    public void StatsWindow()
    {
        var s = new LinkStats();
        s.OnLinkInfo(new LinkInfo(0, 0, 1000, 0, 5, 0, 0, 0));
        uint seq = 0;
        for (int i = 0; i < 100; i++)
        {
            seq += i % 10 == 9 ? 2u : 1u; // one gap per ten
            s.OnSealed(seq);
            s.OnState(seq * 1000, seq * 1000 + 2000);
        }
        s.Roll();
        Assert.Equal(100, s.RxPerSec);
        Assert.InRange(s.LossPermille, 80, 100);
        Assert.Equal(2025u, s.LatP50Us);
        Assert.Equal(2025u, s.LatP99Us);
        s.Roll();
        Assert.Equal(HostStatus.Unknown, s.LatP50Us);
    }

    [Theory]
    [InlineData(25_580, 25_575)] // the last fine step
    [InlineData(60_000, 60_100)] // 1 ms steps above it
    [InlineData(450_000, 450_100)]
    [InlineData(5_000_000, 1_025_100)] // the last step holds the rest
    [InlineData(-40, 25)]
    public void ABadLinksLatencyReadsAsItIs(long latUs, uint read)
    {
        var s = new LinkStats();
        s.OnLinkInfo(new LinkInfo(0, 0, 1000, 0, 5, 0, 0, 0));
        for (uint i = 0; i < 100; i++) s.OnState(10_000_000 + i * 1000, 10_000_000 + i * 1000 + latUs);
        s.Roll();
        Assert.Equal((read, read), (s.LatP50Us, s.LatP99Us));
    }

    [Fact]
    public void OldFpsOverlayGetsAConnectionOverlayUnderItOnce()
    {
        Directory.CreateDirectory(_dir);
        var path = Path.Combine(_dir, "settings.json");
        var id = Convert.ToBase64String(new byte[16]);
        File.WriteAllText(path, $$"""
            { "Version": 2, "HostId": "{{id}}", "HostName": "PC", "Overlays": [
              { "Id": "p", "Kind": "Phone", "Shown": true },
              { "Id": "f", "Kind": "Fps", "Shown": true, "X": 100, "Y": 50, "Width": 260, "Height": 200 },
              { "Id": "g", "Kind": "Fps", "Shown": false } ] }
            """);
        var s = new SettingsStore(path).Load("PC");
        Assert.Equal(HostSettings.CurrentVersion, s.Version);
        Assert.Equal(new[] { "p", "f", "", "g", "" }, s.Overlays.Select(o => o.Kind == OverlayKind.Link ? "" : o.Id));
        var c = s.Overlays[2];
        Assert.True(c.Shown);
        Assert.Equal((100, 258, 260), (c.X, c.Y, c.Width));
        var unplaced = s.Overlays[4];
        Assert.False(unplaced.Shown);
        Assert.Equal((-1, -1), (unplaced.X, unplaced.Y));

        // Saved and read again: no more are added.
        new SettingsStore(path).Save(s);
        Assert.Equal(5, new SettingsStore(path).Load("PC").Overlays.Count);
    }

    [Fact]
    public void OldRatchetSettingsCarryOverAndAreNotWrittenBack()
    {
        Directory.CreateDirectory(_dir);
        var path = Path.Combine(_dir, "settings.json");
        var id = Convert.ToBase64String(new byte[16]);
        // Reset on ratchet (heading only) with easing off; reset off with easing after the ratchet; and a new one.
        File.WriteAllText(path, $$"""
            { "HostId": "{{id}}", "HostName": "PC", "Overlays": [
              { "Id": "a", "Gravity": false, "ResetOnRatchet": true, "ResetHeadingOnly": true, "ResetSmoothly": true, "ResetSeconds": 0.3, "Ease": false, "EaseAfterRatchet": false },
              { "Id": "b", "Gravity": false, "ResetOnRatchet": false, "ResetHeadingOnly": true, "Ease": true, "EaseAfterRatchet": true },
              { "Id": "c", "Ease": false, "EaseOnRatchet": false, "EaseHeadingOnly": true } ] }
            """);
        var store = new SettingsStore(path);
        var s = store.Load("PC");
        var a = s.Overlays.Find(o => o.Id == "a")!;
        Assert.True(a.Ease);
        Assert.True(a.EaseOnRatchet);
        Assert.True(a.EaseHeadingOnly);
        var b = s.Overlays.Find(o => o.Id == "b")!;
        Assert.True(b.Ease);
        Assert.False(b.EaseOnRatchet); // "Ratchet let go" is gone: easing when the phone stops
        Assert.False(b.EaseHeadingOnly);
        var c = s.Overlays.Find(o => o.Id == "c")!;
        Assert.False(c.Ease);
        Assert.False(c.EaseOnRatchet);
        Assert.True(c.EaseHeadingOnly);

        store.Save(s);
        var json = File.ReadAllText(path);
        Assert.DoesNotContain("ResetOnRatchet", json);
        Assert.DoesNotContain("ResetHeadingOnly", json);
        Assert.DoesNotContain("EaseAfterRatchet", json);
        var back = new SettingsStore(path).Load("PC").Overlays.Find(o => o.Id == "a")!;
        Assert.True(back.EaseOnRatchet && back.EaseHeadingOnly);
    }

    public void Dispose()
    {
        try { Directory.Delete(_dir, true); } catch (IOException) { } catch (UnauthorizedAccessException) { }
    }
}
