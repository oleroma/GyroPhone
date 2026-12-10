using GyroPhone.Host;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Tests;

public sealed class HeldKeysMarkerTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "gp-held-" + Guid.NewGuid().ToString("N"));
    private string PathName => Path.Combine(_dir, "held.json");

    [Fact]
    public void WrittenWhileHeldDeletedWhenReleased()
    {
        var h = new Harness();
        var marker = new HeldKeysMarker(PathName);
        var phone = h.NewPhone();
        h.Connect(phone);
        var buf = new byte[32];

        int v = h.Engine.HeldSnapshot(buf, out byte mb);
        marker.Update(v, buf, mb);
        Assert.False(File.Exists(PathName));

        h.Send(phone, phone.State(f => { f.SetKey(0x1A, true); f.MouseButtons = 1; }));
        v = h.Engine.HeldSnapshot(buf, out mb);
        marker.Update(v, buf, mb);
        Assert.True(File.Exists(PathName));

        // Mouse movement alone does not change the held set.
        h.Send(phone, phone.State(f => f.MouseTotalX += 10));
        Assert.Equal(v, h.Engine.HeldSnapshot(buf, out _));

        h.Send(phone, phone.State(f => { f.SetKey(0x1A, false); f.MouseButtons = 0; }));
        v = h.Engine.HeldSnapshot(buf, out mb);
        marker.Update(v, buf, mb);
        Assert.False(File.Exists(PathName));
    }

    [Fact]
    public void RecoverReleasesAndDeletes()
    {
        var marker = new HeldKeysMarker(PathName);
        var keys = new byte[32];
        keys[0x1A >> 3] |= 1 << (0x1A & 7);
        keys[StateFrame.ModifierByte] = 0x01;
        marker.Update(1, keys, 0b10001);
        Assert.True(File.Exists(PathName));

        var sink = new FakeKeyMouse();
        int n = HeldKeysMarker.Recover(PathName, sink);
        Assert.Equal(4, n);
        var e = sink.All.ToArray();
        Assert.Equal(InjectEvent.MouseLeftUp, e[0].Flags);
        Assert.Equal((InjectEvent.MouseXUp, InjectEvent.XButton2), (e[1].Flags, e[1].MouseData));
        Assert.Equal(0x1A, e[2].Usage);
        Assert.True(e[2].IsKeyUp);
        Assert.Equal(0xE0, e[3].Usage);
        Assert.True(e[3].IsKeyUp);
        Assert.False(File.Exists(PathName));
        Assert.Equal(0, HeldKeysMarker.Recover(PathName, sink));
    }

    [Fact]
    public void CorruptMarkerIsDeleted()
    {
        Directory.CreateDirectory(_dir);
        File.WriteAllText(PathName, "{not json");
        Assert.Equal(0, HeldKeysMarker.Recover(PathName, new FakeKeyMouse()));
        Assert.False(File.Exists(PathName));
    }

    [Fact]
    public void LockedMarkerDoesNotThrow()
    {
        Directory.CreateDirectory(_dir);
        File.WriteAllText(PathName, "{\"Keys\":[26],\"MouseButtons\":0}");
        // Held open by another tool (a scanner): reading fails, and the start-up goes on.
        using var held = new FileStream(PathName, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
        Assert.Equal(0, HeldKeysMarker.Recover(PathName, new FakeKeyMouse()));
    }

    [Fact]
    public void WatchdogWritesMarkerOffRxThread()
    {
        var h = new Harness();
        var marker = new HeldKeysMarker(PathName);
        using var wd = new Watchdog(h.Engine, h.Clock, marker);
        var phone = h.NewPhone();
        h.Connect(phone);
        h.Send(phone, phone.State(f => f.SetKey(0x2C, true)));
        Assert.False(File.Exists(PathName)); // rx never writes it
        wd.Tick();
        Assert.False(File.Exists(PathName)); // nor the tick: the writer thread does
        wd.WriteFiles();
        Assert.True(File.Exists(PathName));
        h.Clock.AdvanceMs(Wire.HoldThroughGapMs + 50);
        wd.Tick(); // silence release
        wd.WriteFiles();
        Assert.False(File.Exists(PathName));
    }

    [Fact]
    public void StartedWatchdogTicksAndWritesOnItsOwnThreads()
    {
        var h = new Harness();
        var marker = new HeldKeysMarker(PathName);
        using var wd = new Watchdog(h.Engine, h.Clock, marker);
        var phone = h.NewPhone();
        h.Connect(phone);
        h.Send(phone, phone.State(f => f.SetKey(0x2C, true)));
        wd.Start();
        // The writer writes the marker within its half-second turn.
        Assert.True(WaitFor(() => File.Exists(PathName)));
        // A second of silence: the tick lets go, and the writer deletes the marker.
        h.Clock.AdvanceMs(Wire.HoldThroughGapMs + 50);
        Assert.True(WaitFor(() => !File.Exists(PathName)));
    }

    private static bool WaitFor(Func<bool> done)
    {
        var until = DateTime.UtcNow.AddSeconds(5);
        while (!done())
        {
            if (DateTime.UtcNow > until) return false;
            Thread.Sleep(10);
        }
        return true;
    }

    public void Dispose()
    {
        try { Directory.Delete(_dir, true); } catch (IOException) { } catch (UnauthorizedAccessException) { }
    }
}
