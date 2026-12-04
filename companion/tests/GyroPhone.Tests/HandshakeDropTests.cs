using GyroPhone.Protocol;

namespace GyroPhone.Tests;

/// <summary>Unsealed requests that don't decode are dropped without an answer, and counted.</summary>
public class HandshakeDropTests
{
    [Fact]
    public void APairStartWithABadNameIsDropped()
    {
        using var h = new Harness(pairDefault: false);
        using var phone = new FakePhone(Hex.Range(0x20, 16), "Pixel");
        var d = phone.PairStart();
        d[125] = (byte)(Wire.PairNameMax + 1); // the name's length byte
        h.Send(phone, d);
        Assert.Empty(h.Sender.Sent);
        Assert.Empty(h.Prompt.Shown);
        Assert.Equal(1, h.Engine.Snapshot().Counters.Dropped);
    }

    [Fact]
    public void AKeyEnrollWithABadNameIsDropped()
    {
        using var h = new Harness(pairDefault: false);
        using var phone = new FakePhone(Hex.Range(0x20, 16), "Pixel");
        var d = new byte[PacketType.Size(PacketType.KeyEnroll)];
        d[0] = Wire.Magic0;
        d[1] = Wire.Magic1;
        d[2] = Wire.Version;
        d[3] = PacketType.KeyEnroll;
        d[89] = (byte)(Wire.PairNameMax + 1); // the name's length byte
        h.Send(phone, d);
        Assert.Empty(h.Sender.Sent);
        Assert.Equal(1, h.Engine.Snapshot().Counters.Dropped);
    }
}
