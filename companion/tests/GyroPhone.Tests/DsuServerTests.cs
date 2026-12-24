using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using GyroPhone.Host;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Tests;

/// <summary>Motion for emulators: the cemuhook server's packets and the engine feeding it. The Rust input program's dsu.rs tests the same.</summary>
public class DsuServerTests
{
    private static byte[] ClientPacket(uint msg, params byte[] payload)
    {
        int len = DsuServer.HeaderSize + 4 + payload.Length;
        var b = new byte[len];
        "DSUC"u8.CopyTo(b);
        BinaryPrimitives.WriteUInt16LittleEndian(b.AsSpan(4), DsuServer.ProtocolVersion);
        BinaryPrimitives.WriteUInt16LittleEndian(b.AsSpan(6), (ushort)(len - DsuServer.HeaderSize));
        BinaryPrimitives.WriteUInt32LittleEndian(b.AsSpan(12), 0xC0FFEE);
        BinaryPrimitives.WriteUInt32LittleEndian(b.AsSpan(DsuServer.HeaderSize), msg);
        payload.CopyTo(b, DsuServer.HeaderSize + 4);
        BinaryPrimitives.WriteUInt32LittleEndian(b.AsSpan(8), DsuServer.Crc32(b));
        return b;
    }

    private static bool CrcOk(ReadOnlySpan<byte> b) => DsuServer.Crc32(b, 8) == BinaryPrimitives.ReadUInt32LittleEndian(b[8..]);

    private static float F(byte[] b, int o) => BinaryPrimitives.ReadSingleLittleEndian(b.AsSpan(o));

    [Fact]
    public void Crc32MatchesZlib() => Assert.Equal(0xCBF43926u, DsuServer.Crc32("123456789"u8));

    [Fact]
    public void ParsesRequests()
    {
        Assert.Equal(DsuServer.RequestKind.Version, DsuServer.Parse(ClientPacket(DsuServer.MsgVersion)).Kind);
        var ports = DsuServer.Parse(ClientPacket(DsuServer.MsgPorts, 2, 0, 0, 0, 0, 3));
        Assert.Equal((DsuServer.RequestKind.Ports, 2, (byte)0, (byte)3), (ports.Kind, ports.Count, ports.Slot(0), ports.Slot(1)));
        Assert.True(DsuServer.Parse(ClientPacket(DsuServer.MsgData, new byte[8])).Ours);
        Assert.True(DsuServer.Parse(ClientPacket(DsuServer.MsgData, 1, 0, 0, 0, 0, 0, 0, 0)).Ours);
        Assert.False(DsuServer.Parse(ClientPacket(DsuServer.MsgData, 1, 2, 0, 0, 0, 0, 0, 0)).Ours);
        Assert.True(DsuServer.Parse(ClientPacket(DsuServer.MsgData, [2, 0, .. DsuServer.Mac])).Ours);
    }

    [Fact]
    public void DropsBadPackets()
    {
        var bad = ClientPacket(DsuServer.MsgVersion);
        bad[12] ^= 1; // CRC no longer matches
        Assert.Equal(DsuServer.RequestKind.None, DsuServer.Parse(bad).Kind);
        var server = ClientPacket(DsuServer.MsgVersion);
        server[3] = (byte)'S';
        Assert.Equal(DsuServer.RequestKind.None, DsuServer.Parse(server).Kind);
        Assert.Equal(DsuServer.RequestKind.None, DsuServer.Parse(ClientPacket(DsuServer.MsgVersion).AsSpan(0, 10)).Kind);
        Assert.Equal(DsuServer.RequestKind.None, DsuServer.Parse(ClientPacket(0x11_0002, new byte[10])).Kind);
    }

    [Fact]
    public void DataPacketLayout()
    {
        var r = DsuServer.Reading.FromPad(new Ds4Motion(0, 160, -320, 16, 0, 8192, -4096), 123_456);
        var o = new byte[DsuServer.DataSize];
        DsuServer.WriteData(o, 7, 42, Ds4Frame.Neutral, r);
        Assert.Equal("DSUS"u8.ToArray(), o[..4]);
        Assert.Equal(DsuServer.DataSize - DsuServer.HeaderSize, BinaryPrimitives.ReadUInt16LittleEndian(o.AsSpan(6)));
        Assert.Equal(DsuServer.MsgData, BinaryPrimitives.ReadUInt32LittleEndian(o.AsSpan(16)));
        Assert.True(CrcOk(o));
        const int p = 20;
        Assert.Equal((byte)2, o[p + 1]);
        Assert.Equal(DsuServer.Mac.ToArray(), o[(p + 4)..(p + 10)]);
        Assert.Equal(42u, BinaryPrimitives.ReadUInt32LittleEndian(o.AsSpan(p + 12)));
        Assert.Equal(new byte[] { 128, 128, 128, 128 }, o[(p + 20)..(p + 24)]);
        Assert.Equal(123_456ul, BinaryPrimitives.ReadUInt64LittleEndian(o.AsSpan(p + 48)));
        // Lying flat: -1 g on y; pitch 10, yaw 20, roll -1 deg/s.
        Assert.Equal((0f, -1f, 0.5f), (F(o, p + 56), F(o, p + 60), F(o, p + 64)));
        Assert.Equal((10f, 20f, -1f), (F(o, p + 68), F(o, p + 72), F(o, p + 76)));
    }

    [Fact]
    public void PortInfoMarksOnlySlotZero()
    {
        var o = new byte[DsuServer.PortInfoSize];
        DsuServer.WritePortInfo(o, 1, 0);
        Assert.True(CrcOk(o));
        Assert.Equal(((byte)0, (byte)2, (byte)2), (o[20], o[21], o[22]));
        DsuServer.WritePortInfo(o, 1, 2);
        Assert.Equal(((byte)2, (byte)0), (o[20], o[21]));
        var v = new byte[DsuServer.VersionSize];
        DsuServer.WriteVersion(v, 1);
        Assert.True(CrcOk(v));
        Assert.Equal(DsuServer.ProtocolVersion, BinaryPrimitives.ReadUInt16LittleEndian(v.AsSpan(20)));
    }

    [Fact]
    public void ServesAnEmulator()
    {
        var server = DsuServer.Start(0);
        var until = DateTime.UtcNow.AddSeconds(5);
        while (server.State == DsuServer.DsuState.Starting && DateTime.UtcNow < until) Thread.Sleep(5);
        Assert.Equal(DsuServer.DsuState.Running, server.State);
        using var emu = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp) { ReceiveTimeout = 5000 };
        emu.Bind(new IPEndPoint(IPAddress.Loopback, 0));
        var to = new IPEndPoint(IPAddress.Loopback, server.Port);
        emu.SendTo(ClientPacket(DsuServer.MsgData, new byte[8]), to);
        var buf = new byte[200];
        // The reading of now, at once.
        Assert.Equal(DsuServer.DataSize, emu.Receive(buf));
        Assert.Equal(0u, BinaryPrimitives.ReadUInt32LittleEndian(buf.AsSpan(32)));
        // Then every pushed reading, its time from the pad clock (1/3 µs).
        var m = Ds4Motion.Neutral with { Clock = 3_000, Gx = 16 };
        server.Push([m, m with { Clock = 9_000 }]);
        Assert.Equal(DsuServer.DataSize, emu.Receive(buf));
        Assert.Equal((1u, 0ul), (BinaryPrimitives.ReadUInt32LittleEndian(buf.AsSpan(32)), BinaryPrimitives.ReadUInt64LittleEndian(buf.AsSpan(68))));
        emu.Receive(buf);
        Assert.Equal((2u, 2_000ul), (BinaryPrimitives.ReadUInt32LittleEndian(buf.AsSpan(32)), BinaryPrimitives.ReadUInt64LittleEndian(buf.AsSpan(68))));
        // Slot questions get answers.
        emu.SendTo(ClientPacket(DsuServer.MsgPorts, 1, 0, 0, 0, 0), to);
        Assert.Equal(DsuServer.PortInfoSize, emu.Receive(buf));
        Assert.Equal((byte)2, buf[21]);
    }

    [Fact]
    public void MotionForEmulatorsGoesToTheServerWhateverThePad()
    {
        using var h = new Harness(mode: OutputMode.Xbox360);
        h.Engine.SetEmulatorMotionPort(0);
        var phone = h.NewPhone();
        h.Connect(phone);
        var f = new MotionFrame { Flags = MotionFrame.FlagMayMove | MotionFrame.FlagEmulators, Count = 1, NewestSeq = 5, NewestTimeUs = 2000 };
        f.Gyro[0] = 32;
        var b = new byte[MotionFrame.Size];
        f.Encode(b);
        h.Send(phone, phone.Sealed(PacketType.Motion, b));
        // The watchdog starts the server; it keeps running.
        int port = 0;
        for (int i = 0; i < 200 && port == 0; i++)
        {
            h.Tick(Wire.WatchdogTickMs);
            port = h.Engine.EmulatorMotionPort;
            if (port == 0) Thread.Sleep(5);
        }
        Assert.NotEqual(0, port);
        using var emu = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp) { ReceiveTimeout = 5000 };
        emu.Bind(new IPEndPoint(IPAddress.Loopback, 0));
        emu.SendTo(ClientPacket(DsuServer.MsgData, new byte[8]), new IPEndPoint(IPAddress.Loopback, port));
        var buf = new byte[200];
        Assert.Equal(DsuServer.DataSize, emu.Receive(buf));
        // A new sample reaches the emulator: pitch 16/16 deg/s.
        f.NewestSeq = 6;
        f.NewestTimeUs = 3000;
        f.DtUs[0] = 1000;
        f.Gyro[0] = 16;
        f.Encode(b);
        h.Send(phone, phone.Sealed(PacketType.Motion, b));
        Assert.Equal(DsuServer.DataSize, emu.Receive(buf));
        Assert.Equal(1f, F(buf, 88));
        // The Xbox pad got no motion.
        Assert.Empty(h.Pad.Ds4);
    }

    /// <summary>The same packet as dsu.rs's CONTROLS_"44535553e9035400927be58d44332211020010000002020147500000000105012b0000003a460001a0ff80010000ffff00ff000000ff80000000000000000000000000007bf2052a01000000000080be000080bf0000003f000020410000a041000080bf"TOR and the C++ decoder's test.</summary>
    [Fact]
    public void ControlsMatchTheSharedVector()
    {
        var m = new Ds4Motion(0, 160, -320, 16, 2048, 8192, -4096);
        var c = new Ds4Frame(Ds4Buttons.Options | Ds4Buttons.ThumbLeft | Ds4Buttons.Cross | Ds4Buttons.ShoulderLeft | Ds4Buttons.TriggerRight,
            Ds4Special.Touchpad, 1, 160, 0, 128, 255, 0, 128);
        var o = new byte[DsuServer.DataSize];
        DsuServer.WriteData(o, 0x11223344, 43, c, DsuServer.Reading.FromPad(m, 5_000_000_123));
        Assert.Equal("44535553e9035400927be58d44332211020010000002020147500000000105012b0000003a460001a0ff80010000ffff00ff000000ff80000000000000000000000000007bf2052a01000000000080be000080bf0000003f000020410000a041000080bf", Convert.ToHexString(o), ignoreCase: true);
    }

    [Fact]
    public void ControlsForGamesGoToTheServerAndThePadRests()
    {
        using var h = new Harness(mode: OutputMode.DualShock4);
        h.Engine.SetEmulatorMotionPort(0);
        var phone = h.NewPhone();
        h.Connect(phone);
        h.Send(phone, phone.State(f => f.Buttons = 1 | 1 << 4)); // A (Cross) and L1
        Assert.NotEqual(0, h.Pad.Ds4[^1].Buttons);
        h.Send(phone, phone.State(f => f.Flags = StateFlags.LocalPad));
        Assert.Equal(Ds4Frame.Neutral, h.Pad.Ds4[^1]);
        int port = 0;
        for (int i = 0; i < 200 && port == 0; i++)
        {
            h.Tick(Wire.WatchdogTickMs);
            port = h.Engine.EmulatorMotionPort;
            if (port == 0) Thread.Sleep(5);
        }
        Assert.NotEqual(0, port);
        using var game = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp) { ReceiveTimeout = 5000 };
        game.Bind(new IPEndPoint(IPAddress.Loopback, 0));
        game.SendTo(ClientPacket(DsuServer.MsgData, new byte[8]), new IPEndPoint(IPAddress.Loopback, port));
        var buf = new byte[200];
        void Until(byte first, byte second)
        {
            for (int i = 0; i < 100; i++)
            {
                Assert.Equal(DsuServer.DataSize, game.Receive(buf));
                if (buf[36] == first && buf[37] == second) return;
            }
            Assert.Fail("the controls never came");
        }
        Until(0, 0x44);
        h.Send(phone, phone.State(f => { f.Flags = StateFlags.LocalPad; f.Buttons = 0; f.Ly = -32767; f.Rt = 1023; }));
        h.Tick(Wire.WatchdogTickMs * 4);
        Until(0, 0x02);
        Assert.Equal(new byte[] { 128, 255, 128, 128 }, buf[40..44]);
        Assert.Equal(new byte[] { 255, 0 }, buf[54..56]);
        h.Engine.SetPaused(true);
        Until(0, 0);
    }
}
