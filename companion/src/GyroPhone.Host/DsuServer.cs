using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Host;

/// <summary>
/// Motion for emulators: a cemuhook ("DSU") server on this PC, so emulators that read a controller's motion over that
/// protocol (Cemu, Dolphin, Ryujinx and the Switch emulators) get the phone's gyro and accelerometer.
///
/// The phone sends MOTION with <see cref="MotionFrame.FlagEmulators"/> while its workspace has "Motion for emulators"
/// on. The engine turns each new sample into a reading (<see cref="Ds4MotionFeed"/>, the same as the DualShock 4's)
/// and hands it here with <see cref="Push"/>, which only copies it into a fixed queue and wakes gp-dsu-tx; nothing
/// on gp-rx waits on a socket. gp-dsu-tx sends each reading, with its own timestamp, to every emulator subscribed;
/// gp-dsu-rx answers the emulators' requests. The server starts the first time a workspace asks for it and then runs
/// until the input program ends, so a workspace switch never stops it: the emulator just sees a still controller.
///
/// The protocol (little-endian): a 16-byte header (magic <c>DSUS</c> from the server or <c>DSUC</c> from a client,
/// u16 protocol version 1001, u16 length after the header, u32 CRC-32 of the whole packet with this field zeroed,
/// u32 sender id), then the u32 message type and its payload. Slot 0 is GP's phone, slots 1 to 3 are empty. Motion
/// goes out in the DualShock 4 convention DS4Windows uses: accelerometer in g, gyro (pitch, yaw, roll) in deg/s.
///
/// Buttons, sticks and triggers go along only while the phone's workspace sends them here
/// (<see cref="StateFlags.LocalPad"/>, <see cref="SetControls"/>); otherwise they read as at rest. A change goes out at
/// once in a packet of its own, which repeats the last reading with its time, so a client adding up the turn counts
/// nothing twice.
/// The Rust input program's <c>dsu.rs</c> does the same.
/// </summary>
public sealed class DsuServer
{
    public const int DefaultPort = 26760;
    public const ushort ProtocolVersion = 1001;
    public const int HeaderSize = 16;
    public const uint MsgVersion = 0x10_0000;
    public const uint MsgPorts = 0x10_0001;
    public const uint MsgData = 0x10_0002;
    public const int VersionSize = 22;
    public const int PortInfoSize = 32;
    public const int DataSize = 100;
    public const int Slots = 4;
    /// <summary>GP's phone's made-up MAC ("GP", then 1): emulators that pick a controller by MAC see the same one every run.</summary>
    public static ReadOnlySpan<byte> Mac => [0x47, 0x50, 0x00, 0x00, 0x00, 0x01];
    /// <summary>A client that asked for nothing for this long is dropped (clients ask again about every second).</summary>
    public static readonly TimeSpan ClientTimeout = TimeSpan.FromSeconds(5);
    public const int MaxClients = 8;
    private const int QueueSize = 64;
    /// <summary>While controls are sent, the state is repeated after this long without a packet, so a lost change arrives.</summary>
    private const int KeepaliveMs = 50;

    private const byte StateConnected = 2;
    private const byte ModelFullGyro = 2;
    private const byte ConnectionUsb = 1;
    private const byte BatteryFull = 5;
    private const byte DataBySlot = 1;
    private const byte DataByMac = 2;
    private const int SioUdpConnReset = unchecked((int)0x9800000C);

    // ---- packets --------------------------------------------------------------------------------------------

    private static readonly uint[] CrcTable = MakeCrcTable();

    private static uint[] MakeCrcTable()
    {
        var t = new uint[256];
        for (uint i = 0; i < 256; i++)
        {
            uint c = i;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1;
            t[i] = c;
        }
        return t;
    }

    /// <summary>CRC-32 (IEEE, as zlib's), which the header carries; the bytes at <paramref name="skip"/>..+4 count as zero.</summary>
    public static uint Crc32(ReadOnlySpan<byte> b, int skip = -1)
    {
        uint c = 0xFFFFFFFF;
        for (int i = 0; i < b.Length; i++)
        {
            byte x = skip >= 0 && i >= skip && i < skip + 4 ? (byte)0 : b[i];
            c = CrcTable[(c ^ x) & 0xFF] ^ (c >> 8);
        }
        return ~c;
    }

    public enum RequestKind { None, Version, Ports, Data }

    /// <summary>What a client asked: for Ports the slots, for Data whether it covers GP's phone.</summary>
    public readonly record struct Request(RequestKind Kind, int Count = 0, uint SlotBytes = 0, bool Ours = false)
    {
        public byte Slot(int i) => (byte)(SlotBytes >> (i * 8));
    }

    /// <summary>Reads a client's packet; <see cref="RequestKind.None"/> when it isn't one (wrong magic, short, a bad CRC) or asks something GP doesn't answer.</summary>
    public static Request Parse(ReadOnlySpan<byte> b)
    {
        if (b.Length < HeaderSize + 4 || !b[..4].SequenceEqual("DSUC"u8)) return default;
        int len = HeaderSize + BinaryPrimitives.ReadUInt16LittleEndian(b[6..]);
        if (len < HeaderSize + 4 || b.Length < len) return default;
        b = b[..len];
        if (Crc32(b, 8) != BinaryPrimitives.ReadUInt32LittleEndian(b[8..])) return default;
        var p = b[(HeaderSize + 4)..];
        switch (BinaryPrimitives.ReadUInt32LittleEndian(b[HeaderSize..]))
        {
            case MsgVersion:
                return new Request(RequestKind.Version);
            case MsgPorts when p.Length >= 4:
                int asked = Math.Min(Math.Min(Math.Max(BinaryPrimitives.ReadInt32LittleEndian(p), 0), Slots), p.Length - 4);
                uint slots = 0;
                for (int i = 0; i < asked; i++) slots |= (uint)p[4 + i] << (i * 8);
                return new Request(RequestKind.Ports, asked, slots);
            case MsgData:
                byte flags = p.Length > 0 ? p[0] : (byte)0;
                bool bySlot = (flags & DataBySlot) != 0 && (p.Length > 1 ? p[1] : 0) == 0;
                bool byMac = (flags & DataByMac) != 0 && p.Length >= 8 && p[2..8].SequenceEqual(Mac);
                return new Request(RequestKind.Data, Ours: flags == 0 || bySlot || byMac);
            default:
                return default;
        }
    }

    private static void Seal(Span<byte> o, int len, uint serverId, uint msg)
    {
        "DSUS"u8.CopyTo(o);
        BinaryPrimitives.WriteUInt16LittleEndian(o[4..], ProtocolVersion);
        BinaryPrimitives.WriteUInt16LittleEndian(o[6..], (ushort)(len - HeaderSize));
        BinaryPrimitives.WriteUInt32LittleEndian(o[8..], 0);
        BinaryPrimitives.WriteUInt32LittleEndian(o[12..], serverId);
        BinaryPrimitives.WriteUInt32LittleEndian(o[HeaderSize..], msg);
        BinaryPrimitives.WriteUInt32LittleEndian(o[8..], Crc32(o[..len]));
    }

    /// <summary>The 11 bytes describing a slot: GP's phone in slot 0, nothing in the others.</summary>
    private static void SlotHeader(Span<byte> o, byte slot)
    {
        o[..11].Clear();
        o[0] = slot;
        if (slot != 0) return;
        o[1] = StateConnected;
        o[2] = ModelFullGyro;
        o[3] = ConnectionUsb;
        Mac.CopyTo(o[4..]);
        o[10] = BatteryFull;
    }

    public static void WriteVersion(Span<byte> o, uint serverId)
    {
        o[..VersionSize].Clear();
        BinaryPrimitives.WriteUInt16LittleEndian(o[(HeaderSize + 4)..], ProtocolVersion);
        Seal(o, VersionSize, serverId, MsgVersion);
    }

    public static void WritePortInfo(Span<byte> o, uint serverId, byte slot)
    {
        o[..PortInfoSize].Clear();
        SlotHeader(o[(HeaderSize + 4)..], slot);
        Seal(o, PortInfoSize, serverId, MsgPorts);
    }

    /// <summary>One motion reading as the protocol takes it: the time in µs, accelerometer x, y, z in g, gyro pitch, yaw, roll in deg/s.</summary>
    public readonly record struct Reading(ulong TimeUs, float Ax, float Ay, float Az, float Pitch, float Yaw, float Roll)
    {
        /// <summary>
        /// From the pad's reading (DualShock 4 frame: x right, y out of the face, z toward the player), the way
        /// DS4Windows turns a DualShock 4's raw motion into DSU: every accelerometer axis negated (lying flat reads
        /// y = -1 g), pitch as it is, yaw and roll negated.
        /// </summary>
        public static Reading FromPad(in Ds4Motion m, ulong timeUs) => new(timeUs,
            -m.Ax / MotionFrame.AccelScale, -m.Ay / MotionFrame.AccelScale, -m.Az / MotionFrame.AccelScale,
            m.Gx / MotionFrame.GyroScale, -m.Gy / MotionFrame.GyroScale, -m.Gz / MotionFrame.GyroScale);
    }

    /// <summary>A DualShock 4 stick byte (down = +) as the protocol's (up = +), 128 still the centre.</summary>
    private static byte Up(byte v) => v == 0 ? (byte)255 : (byte)(256 - v);

    /// <summary>The 32 bytes of buttons, sticks and analog buttons; touches stay 0.</summary>
    private static void WriteControls(Span<byte> o, in Ds4Frame c)
    {
        ushort buttons = c.Buttons;
        bool On(ushort b) => (buttons & b) != 0;
        // In the order of the analog bytes; the two masks take them from their high bits down.
        ReadOnlySpan<bool> dpad = [c.Hat is 5 or 6 or 7, c.Hat is 3 or 4 or 5, c.Hat is 1 or 2 or 3, c.Hat is 7 or 0 or 1]; // left, down, right, up
        ReadOnlySpan<bool> first = [On(Ds4Buttons.Options), On(Ds4Buttons.ThumbRight), On(Ds4Buttons.ThumbLeft), On(Ds4Buttons.Share)];
        ReadOnlySpan<bool> face =
        [
            On(Ds4Buttons.Square), On(Ds4Buttons.Cross), On(Ds4Buttons.Circle), On(Ds4Buttons.Triangle),
            On(Ds4Buttons.ShoulderRight), On(Ds4Buttons.ShoulderLeft), On(Ds4Buttons.TriggerRight), On(Ds4Buttons.TriggerLeft),
        ];
        for (int i = 0; i < 4; i++)
        {
            if (dpad[i]) { o[0] |= (byte)(0x80 >> i); o[8 + i] = 255; }
            if (first[i]) o[0] |= (byte)(0x08 >> i);
        }
        for (int i = 0; i < 8; i++)
            if (face[i]) { o[1] |= (byte)(0x80 >> i); o[12 + i] = 255; }
        o[18] = c.Rt;
        o[19] = c.Lt;
        o[2] = (byte)((c.Special & Ds4Special.Ps) != 0 ? 1 : 0);
        o[3] = (byte)((c.Special & Ds4Special.Touchpad) != 0 ? 1 : 0);
        o[4] = c.Lx;
        o[5] = Up(c.Ly);
        o[6] = c.Rx;
        o[7] = Up(c.Ry);
    }

    /// <summary>Writes a controller-data packet for slot 0: the controls <paramref name="c"/> and <paramref name="r"/>'s motion.</summary>
    public static void WriteData(Span<byte> o, uint serverId, uint packet, in Ds4Frame c, in Reading r)
    {
        o[..DataSize].Clear();
        var p = o[(HeaderSize + 4)..];
        SlotHeader(p, 0);
        p[11] = 1; // connected
        BinaryPrimitives.WriteUInt32LittleEndian(p[12..], packet);
        WriteControls(p.Slice(16, 32), c);
        BinaryPrimitives.WriteUInt64LittleEndian(p[48..], r.TimeUs);
        BinaryPrimitives.WriteSingleLittleEndian(p[56..], r.Ax);
        BinaryPrimitives.WriteSingleLittleEndian(p[60..], r.Ay);
        BinaryPrimitives.WriteSingleLittleEndian(p[64..], r.Az);
        BinaryPrimitives.WriteSingleLittleEndian(p[68..], r.Pitch);
        BinaryPrimitives.WriteSingleLittleEndian(p[72..], r.Yaw);
        BinaryPrimitives.WriteSingleLittleEndian(p[76..], r.Roll);
        Seal(o, DataSize, serverId, MsgData);
    }

    // ---- server ---------------------------------------------------------------------------------------------

    public enum DsuState { Starting, Running, InUse, Failed }

    private sealed class Client
    {
        public EndPoint Addr = null!;
        public long SeenTicks;
        public uint Packet;
    }

    /// <summary>What gp-dsu-tx sends next: a new reading or only a change of the controls, with the controls of then.</summary>
    private readonly record struct Item(Ds4Motion Motion, bool HasMotion, Ds4Frame Controls);

    private readonly object _queueLock = new();
    private readonly Item[] _queue = new Item[QueueSize];
    private int _head, _len;
    // The newest controls: every item carries them, so dropping an old one never loses a press or release for good.
    private Ds4Frame _controls = Ds4Frame.Neutral;
    // Controls are being sent: the state is repeated every KeepaliveMs.
    private bool _live;
    private readonly SemaphoreSlim _wake = new(0, int.MaxValue);
    private readonly object _subsLock = new();
    private readonly Client?[] _clients = new Client?[MaxClients];
    private Reading _current = Reading.FromPad(Ds4Motion.Neutral, 0);
    private Ds4Frame _currentControls = Ds4Frame.Neutral;
    private uint? _lastClock;
    private readonly uint _serverId = (uint)RandomNumberGenerator.GetInt32(int.MaxValue);
    private volatile DsuState _state = DsuState.Starting;
    private volatile int _port;

    public DsuState State => _state;

    /// <summary>The port it listens on, 0 until it runs.</summary>
    public int Port => _port;

    private DsuServer() { }

    /// <summary>
    /// Starts the server on 127.0.0.1:<paramref name="port"/> (0: any free port, for tests). Binding happens on
    /// gp-dsu-rx, so this only makes the queue and starts the thread; <see cref="State"/> tells how it went.
    /// </summary>
    public static DsuServer Start(int port)
    {
        var s = new DsuServer();
        try { new Thread(() => s.RxMain(port)) { Name = "gp-dsu-rx", IsBackground = true }.Start(); }
        catch (Exception) { s._state = DsuState.Failed; }
        return s;
    }

    /// <summary>Hands readings to gp-dsu-tx: a copy into the queue and a wake, nothing else (called on gp-rx).</summary>
    public void Push(ReadOnlySpan<Ds4Motion> readings)
    {
        if (readings.IsEmpty) return;
        lock (_queueLock)
        {
            foreach (var m in readings) Put(m, true);
        }
        _wake.Release();
    }

    /// <summary>
    /// The controls from now on (called on gp-rx, as cheap as <see cref="Push"/>): a packet of their own goes out when
    /// they changed. <paramref name="live"/>: the phone's workspace sends them here, so they are repeated while nothing
    /// else goes out.
    /// </summary>
    public void SetControls(in Ds4Frame c, bool live)
    {
        lock (_queueLock)
        {
            if (_controls == c && _live == live) return;
            _controls = c;
            _live = live;
            Put(default, false);
        }
        _wake.Release();
    }

    private void Put(in Ds4Motion m, bool hasMotion)
    {
        if (_len == QueueSize) { _head = (_head + 1) % QueueSize; _len--; }
        _queue[(_head + _len) % QueueSize] = new Item(m, hasMotion, _controls);
        _len++;
    }

    private void RxMain(int port)
    {
        var socket = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
        try
        {
            if (OperatingSystem.IsWindows())
            {
                socket.ExclusiveAddressUse = true;
                // Without this, an emulator that went away makes the next ReceiveFrom throw WSAECONNRESET.
                socket.IOControl(SioUdpConnReset, new byte[4], null);
            }
            socket.Bind(new IPEndPoint(IPAddress.Loopback, port));
        }
        catch (SocketException e)
        {
            socket.Dispose();
            _state = e.SocketErrorCode is SocketError.AddressAlreadyInUse or SocketError.AccessDenied ? DsuState.InUse : DsuState.Failed;
            return;
        }
        try { new Thread(() => TxMain(socket)) { Name = "gp-dsu-tx", IsBackground = true, Priority = ThreadPriority.AboveNormal }.Start(); }
        catch (Exception) { _state = DsuState.Failed; return; }
        _port = ((IPEndPoint)socket.LocalEndPoint!).Port;
        _state = DsuState.Running;
        var buf = new byte[1500];
        EndPoint from = new IPEndPoint(IPAddress.Any, 0);
        while (true)
        {
            int n;
            try { n = socket.ReceiveFrom(buf, ref from); }
            catch (SocketException) { continue; } // an emulator that went away (port unreachable)
            var r = Parse(buf.AsSpan(0, n));
            if (r.Kind != RequestKind.None) Answer(socket, from, r);
        }
    }

    private void Answer(Socket socket, EndPoint from, Request r)
    {
        switch (r.Kind)
        {
            case RequestKind.Version:
            {
                var o = new byte[VersionSize];
                WriteVersion(o, _serverId);
                Send(socket, o, from);
                break;
            }
            case RequestKind.Ports:
            {
                var o = new byte[PortInfoSize];
                for (int i = 0; i < r.Count; i++)
                {
                    if (r.Slot(i) >= Slots) continue;
                    WritePortInfo(o, _serverId, r.Slot(i));
                    Send(socket, o, from);
                }
                break;
            }
            case RequestKind.Data when r.Ours:
                Subscribe(socket, from);
                break;
        }
    }

    private void Subscribe(Socket socket, EndPoint from)
    {
        lock (_subsLock)
        {
            long now = Environment.TickCount64;
            foreach (var c in _clients)
            {
                if (c == null || !c.Addr.Equals(from)) continue;
                c.SeenTicks = now;
                return;
            }
            // A new emulator: it gets the reading of now at once, so it knows the controller is there.
            int slot = Array.FindIndex(_clients, c => c == null || Expired(c, now));
            if (slot < 0) return;
            var k = new Client { Addr = from, SeenTicks = now };
            var o = new byte[DataSize];
            WriteData(o, _serverId, k.Packet++, _currentControls, _current);
            Send(socket, o, from);
            _clients[slot] = k;
        }
    }

    private static bool Expired(Client c, long now) => now - c.SeenTicks >= (long)ClientTimeout.TotalMilliseconds;

    private static void Send(Socket socket, byte[] o, EndPoint to)
    {
        try { socket.SendTo(o, to); }
        catch (SocketException) { }
    }

    private void TxMain(Socket socket)
    {
        var batch = new Item[QueueSize];
        var o = new byte[DataSize];
        bool live = false;
        while (true)
        {
            bool woken = _wake.Wait(live ? KeepaliveMs : Timeout.Infinite);
            int n;
            lock (_queueLock)
            {
                live = _live;
                if (!woken && live && _len == 0) Put(default, false);
                n = _len;
                for (int i = 0; i < n; i++) batch[i] = _queue[(_head + i) % QueueSize];
                _head = (_head + n) % QueueSize;
                _len = 0;
            }
            if (n == 0) continue; // an earlier wake already took them
            lock (_subsLock)
            {
                long now = Environment.TickCount64;
                for (int i = 0; i < _clients.Length; i++)
                    if (_clients[i] is { } c && Expired(c, now)) _clients[i] = null;
                for (int i = 0; i < n; i++)
                {
                    ref readonly var item = ref batch[i];
                    if (item.HasMotion)
                    {
                        var m = item.Motion;
                        ulong time = _lastClock is { } last ? _current.TimeUs + unchecked(m.Clock - last) / 3 : 0;
                        _lastClock = m.Clock;
                        _current = Reading.FromPad(m, time);
                    }
                    _currentControls = item.Controls;
                    foreach (var c in _clients)
                    {
                        if (c == null) continue;
                        WriteData(o, _serverId, c.Packet++, _currentControls, _current);
                        Send(socket, o, c.Addr);
                    }
                }
            }
        }
    }
}
