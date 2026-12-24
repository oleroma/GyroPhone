namespace GyroPhone.Protocol;

/// <summary>Wire protocol v1 constants (SPEC 1.9). Must stay identical to Wire.kt on the phone.</summary>
public static class Wire
{
    public const int Port = 47800;
    public const byte Version = 1;
    public const int Header = 12;
    public const int GcmTag = 16;
    public const int HelloMac = 16;
    /// <summary>
    /// The largest datagram either side sends or takes. 512 since PC gyro mode: a STATE_GYRO is
    /// 12 + 355 + 16 = 383 bytes. Every other packet still fits in 256.
    /// </summary>
    public const int MaxDatagram = 512;

    public const byte Magic0 = 0x47; // 'G'
    public const byte Magic1 = 0x50; // 'P'

    public const int DiscoverSize = 64;
    public const int AnnounceSize = 64;
    public const int PairStartSize = 160;
    public const int PairHostSize = 145;
    public const int PairRevealSize = 48;
    public const int PairAckSize = 17;
    public const int PairConfirmSize = 64;
    public const int PairDoneSize = 49;
    public const int HelloSize = 68;
    public const int WelcomeSize = 80;
    public const int ErrorSize = 16;
    /// <summary>LINK_TEST_CTL: u16 seconds@12 (0 = stop), 2 reserved bytes; only from this PC (loopback).</summary>
    public const int LinkTestCtlSize = 16;
    /// <summary>
    /// LOG_CTL: u8 what@12, u8 value@13, 2 reserved bytes; only from this PC (loopback). What: <see cref="LogCtlDiagnostics"/>
    /// (value 1 on, 0 off), <see cref="LogCtlSave"/>, <see cref="LogCtlKeep"/> (value = minutes).
    /// </summary>
    public const int LogCtlSize = 16;
    public const byte LogCtlDiagnostics = 1;
    public const byte LogCtlSave = 2;
    public const byte LogCtlKeep = 3;
    /// <summary>QR code pairing: the phone's key, MACed with the QR's one-time token.</summary>
    public const int KeyEnrollSize = 137;
    public const int KeyEnrollAckSize = 41;

    public const int StatePlain = 66;
    /// <summary>STATE_HIRES: STATE with the wheel total in 1/120 notch plus a horizontal wheel total.</summary>
    public const int StateHiresPlain = 70;
    /// <summary>STATE_GYRO: STATE_HIRES plus the phone's raw gyro samples and settings (<see cref="PcGyroTail"/>).</summary>
    public const int StateGyroPlain = StateHiresPlain + PcGyroTail.Size;
    /// <summary>PAD_GYRO: u8 flags, u8 toggle epoch, u8 count, u8 0, 18 × (u8 place, u8 kind).</summary>
    public const int PadGyroPlain = 4 + PadGyroConfig.MaxButtons * 2;
    /// <summary>PAD_GYRO_SET: u8 place, u8 0, a gyro config block.</summary>
    public const int PadGyroSetPlain = 2 + PcGyroTail.ConfigSize;
    public const int PingPlain = 8;
    public const int LinkInfoPlain = 22;
    public const int ByePlain = 4;
    public const int PongPlain = 24;
    public const int HostStatusPlain = 23;
    public const int RumblePlain = 4;
    /// <summary>KEY_LABELS: u32 layout id, then a u16 character per <see cref="KeyLabels.Usages"/> key.</summary>
    public static readonly int KeyLabelsPlain = 4 + 2 * KeyLabels.Usages.Length;
    public const int ForegroundPlain = 66;
    /// <summary>OVERLAY: the phone's pose, touches and presses for the phone overlay (<see cref="OverlayFrame"/>).</summary>
    public const int OverlayPlain = 152;
    /// <summary>OVERLAY_LAYOUT: one piece of the layout the overlay draws on the phone's screen.</summary>
    public const int OverlayLayoutPlain = 200;
    /// <summary>OVERLAY_SAMPLES: each gyro sample's turn in the OVERLAY that follows (<see cref="OverlaySamples"/>).</summary>
    public const int OverlaySamplesPlain = 264;
    /// <summary>OVERLAY_FRAMES: one piece of the pad's button frames and bars (<see cref="OverlayMarks"/>), as OVERLAY_LAYOUT's.</summary>
    public const int OverlayFramesPlain = OverlayLayoutPlain;
    /// <summary>MOTION: the phone's raw gyro and accelerometer samples for the DualShock 4 (<see cref="MotionFrame"/>).</summary>
    public const int MotionPlain = MotionFrame.Size;
    /// <summary>PRESS_TIME: u32 STATE time, u32 input event time (low 32 bits of the phone's µs clock).</summary>
    public const int PressTimePlain = 8;
    /// <summary>
    /// PHONE_STATS: u32 time, u16 states, packets, failed, slow sends, u32 send total µs, send max µs, wake late max µs, STATE gap
    /// max µs, phone tx packets; then i32 best round trip µs, typical round trip µs, clock drift ppb, u16 pings; the setup: u8
    /// battery %, flags, i16 battery temperature (0.1 °C), u8 thermal status, Wi-Fi standard, u16 USB network adapter vendor,
    /// product, Wi-Fi channel width MHz; 6 reserved (<see cref="PhoneStats"/>).
    /// </summary>
    public const int PhoneStatsPlain = 64;
    /// <summary>TEST_MODE: u8 <see cref="TestModeFlags"/>, 3 reserved bytes.</summary>
    public const int TestModePlain = 4;
    /// <summary>CAPTURE: u8 <see cref="CaptureFlags"/>, 3 reserved bytes.</summary>
    public const int CapturePlain = 4;
    /// <summary>CAPTURED: u8 count, u8 0, then <see cref="CapturedMax"/> × 4 bytes (kind u8, arg i8, code u16), unused ones zero.</summary>
    public const int CapturedPlain = 64;
    public const int CapturedMax = 15;
    /// <summary>The PC stops listening this long after the last CAPTURE that was on (the phone resends it every second).</summary>
    public const int CaptureTimeoutMs = 3000;

    public static readonly int[] RatesHz = [250, 500, 1000];
    public const int DefaultRateHz = 1000;
    public const int KeepaliveMs = 20;
    public static readonly int[] RepeatOffsetsMs = [2, 6];

    /// <summary>Silence after which motion is no longer carried over: the mouse baseline restarts (the gap's aim is dropped) and the PC's gyro stops filling in samples.</summary>
    public const int ReleaseTimeoutMs = 250;
    /// <summary>Silence after which held keys, buttons and sticks are let go. Longer than <see cref="ReleaseTimeoutMs"/> so a short Wi-Fi pause (a router's ~0.6 s channel scan) doesn't drop a held sprint or aim, or flip a game's toggle twice.</summary>
    public const int HoldThroughGapMs = 1000;
    public const int SessionTimeoutMs = 10000;
    public const int PendingSessionMs = 2000;
    public const int WatchdogTickMs = 50;
    /// <summary>
    /// KEEP_AWAKE period. A Wi-Fi client in power save wakes only at each beacon (about 100 ms), so while the phone
    /// sends little (held still) its packets arrive in 100 ms batches; a packet sent to the phone this often keeps the
    /// PC's radio awake.
    /// </summary>
    public const int KeepAwakeMs = 10;
    public const int KeepAwakePlain = 4;
    public const int PingIntervalMs = 1000;
    public const int StatusIntervalMs = 1000;
    public const int HostSilentMs = 3000;

    public static readonly int[] HelloRetryMs = [0, 100, 200, 400, 800];
    public const int HelloRetryThenMs = 1000;
    public const int DiscoveryFallbackMs = 500;
    public const int DiscoverIntervalMs = 1000;
    public const int HostExpiryMs = 3000;

    public const int PairingWindowS = 120;
    public const int PairRetxMs = 250;
    public const int PairConfirmRetxMs = 500;
    public const int PairCooldownMs = 5000;
    public const int PairMaxFails = 3;
    public const int PairUserTimeoutS = 60;
    /// <summary>How long a QR code shown by the PC stays valid.</summary>
    public const int QrPairingS = 300;
    public const int QrTokenSize = 16;

    public const int MaxMouseDelta = 16384;
    public const int MaxWheelDelta = 64;
    /// <summary><see cref="MaxWheelDelta"/> in STATE_HIRES units (1/120 notch).</summary>
    public const int MaxWheelDeltaHires = MaxWheelDelta * 120;
    public const uint RekeySeq = 0xF0000000;

    public const int ErrorRatePerIp = 10;   // per second
    public const int ErrorRateGlobal = 50;  // per second
    public const int DscpTrafficClass = 0xC0;

    public const int IdSize = 16;
    public const int NonceSize = 16;
    public const int PublicKeySize = 65;
    public const int HashSize = 32;
    /// <summary>KeyPairing.KeyId: the first 8 bytes of SHA-256 of a static public key.</summary>
    public const int KeyIdSize = 8;
    public const int AnnounceNameMax = 29;
    public const int PairNameMax = 31;
    public const int ForegroundNameMax = 64;

    /// <summary>Direction values in the GCM nonce.</summary>
    public const uint DirPhoneToHost = 1;
    public const uint DirHostToPhone = 2;
}

/// <summary>DISCOVER flags.</summary>
public static class DiscoverFlags
{
    public const ushort WantPairing = 1 << 0;
}

/// <summary>ANNOUNCE flags.</summary>
public static class AnnounceFlags
{
    public const ushort PairingOpen = 1 << 0;
    public const ushort VigemOk = 1 << 1;
    public const ushort PairedWithYou = 1 << 2;
    public const ushort Busy = 1 << 3;
    /// <summary>DISCOVER's hostKeyId is this host's key (key file pairing).</summary>
    public const ushort KeyMatch = 1 << 4;
    /// <summary>DISCOVER's phoneKeyId is in authorized_phones.</summary>
    public const ushort KnowsYourKey = 1 << 5;
}

/// <summary>PAIR_ACK status.</summary>
public static class PairAckStatus
{
    public const byte Ok = 0;
    public const byte BadCommit = 1;
    public const byte Closed = 2;
    public const byte Busy = 3;
    public const byte Cooldown = 4;
    public const byte UnknownAttempt = 5;
}

/// <summary>PAIR_DONE status.</summary>
public static class PairDoneStatus
{
    public const byte Accepted = 0;
    public const byte Denied = 1;
    public const byte Timeout = 2;
    public const byte BadConfirm = 3;
    public const byte Pending = 4;
}

/// <summary>KEY_ENROLL_ACK status.</summary>
public static class EnrollStatus
{
    public const byte Ok = 0;
    /// <summary>No open QR code has that token. Not MACed: the host does not know the token.</summary>
    public const byte Expired = 1;
    /// <summary>Another phone already used this QR code.</summary>
    public const byte Used = 2;
    /// <summary>The host has no key of its own. Not MACed.</summary>
    public const byte NoKey = 3;
}

/// <summary>HELLO caps.</summary>
public static class HelloCaps
{
    public const uint Rumble = 1 << 0;
    public const uint Foreground = 1 << 1;
}

/// <summary>WELCOME hostFlags.</summary>
public static class WelcomeFlags
{
    public const byte VigemOk = 1 << 0;
    public const byte ForegroundSupported = 1 << 1;
    /// <summary>The host takes STATE_HIRES (smooth vertical and horizontal wheel).</summary>
    public const byte HiresWheel = 1 << 2;
    /// <summary>
    /// The host takes STATE_GYRO (raw gyro samples, <see cref="PcGyroTail"/>) and PAD_GYRO: in "Use PC
    /// controller for gyro ratchet" mode it runs the phone's gyro math, ratcheted by a controller
    /// plugged into it. Bit 3 (the old share-rewriting GyroGate) is retired and never set.
    /// </summary>
    public const byte PcGyro = 1 << 4;
    /// <summary>The host takes MOTION: while its pad is a DualShock 4, the phone sends its raw motion for the pad's gyro and accelerometer.</summary>
    public const byte Motion = 1 << 5;
}

/// <summary>Output device the host exposes. Values are the wire outputMode byte.</summary>
public enum OutputMode : byte
{
    None = 0,
    Xbox360 = 1,
    DualShock4 = 2,
    /// <summary>
    /// A DualSense through the optional GyroPhone pad driver (driver/), shown only when that driver is
    /// installed. The phone doesn't know this value yet and treats it like "no DualShock 4" (no MOTION).
    /// </summary>
    DualSense = 3,
}

/// <summary>STATE flags.</summary>
public static class StateFlags
{
    public const ushort GyroActive = 1 << 0;
    public const ushort Repeat = 1 << 1;
    public const ushort Keepalive = 1 << 2;
    /// <summary>A Link test packet: fake input to count, never to inject.</summary>
    public const ushort LinkTest = 1 << 3;
    /// <summary>The workspace sends its buttons and sticks to the cemuhook server (DsuServer); the virtual pad rests.</summary>
    public const ushort LocalPad = 1 << 4;
}

/// <summary>LINK_INFO flags.</summary>
public static class LinkInfoFlags
{
    public const byte LowLatencyLockHeld = 1 << 0;

    /// <summary>The phone sends over USB tethering (the Wi-Fi fields are then not this link's).</summary>
    public const byte Usb = 1 << 1;

    /// <summary>With Usb: the cable runs in accessory mode (direct USB), not tethering.</summary>
    public const byte UsbDirect = 1 << 2;

    /// <summary>The phone's Diagnostics is on: the PC's switch follows it when it changes.</summary>
    public const byte DebugTrace = 1 << 3;

    /// <summary>With DebugTrace: a 3-bit counter of the phone's Saves; the PC saves its side when it changes.</summary>
    public const byte DebugSaveMask = 0x70;
    public const int DebugSaveShift = 4;

    /// <summary>The phone sends over a wired Ethernet adapter (the Wi-Fi fields are then not this link's).</summary>
    public const byte Ethernet = 0x80;
}

/// <summary>HOST_STATUS flags.</summary>
/// <summary>TEST_MODE flags: the latency tests the phone takes part in.</summary>
/// <summary>CAPTURE flags.</summary>
public static class CaptureFlags
{
    /// <summary>The phone's "Press a key" screen is open: the PC reads its keyboard, mouse and controller (read-only, never held back) and sends CAPTURED.</summary>
    public const byte On = 1 << 0;
}

public static class TestModeFlags
{
    /// <summary>"Measure buttons" is on: the phone sends PRESS_TIME for each press and release.</summary>
    public const byte PressTimes = 1 << 0;
    // 1 << 1 is unused: it was the video latency test's markers, now a separate tool (tools/latency-test).
    /// <summary>A Link test runs: the phone sends fake moving input at its full rate, marked <see cref="StateFlags.LinkTest"/>.</summary>
    public const byte LinkTest = 1 << 2;
    /// <summary>Diagnostics is on: the phone measures its side of the link and sends PHONE_STATS once a second.</summary>
    public const byte PhoneStats = 1 << 3;
    /// <summary>With <see cref="PhoneStats"/>: a 3-bit counter of the PC's Saves; the phone saves its side when it changes.</summary>
    public const byte DiagSaveMask = 0x70;
    public const int DiagSaveShift = 4;
    /// <summary>
    /// Not a test: a Keys overlay is open, so the phone reads its attached pad's keys and sends them with the frames
    /// (OVERLAY_FRAMES, <see cref="OverlayKeys"/>) while HOST_STATUS has <see cref="HostStatusFlags.Overlay"/>. Older phones ignore it.
    /// </summary>
    public const byte OverlayKeys = 0x80;
}

/// <summary>HOST_STATUS's second flags byte (byte 22).</summary>
public static class HostStatusFlags2
{
    /// <summary>"Use the phone over the USB cable" is on: the phone tries the cable now (else it leaves a cable nobody answers on alone).</summary>
    public const byte UsbDirect = 1 << 0;
    /// <summary>
    /// With <see cref="HostStatusFlags.Overlay"/>: a pointer overlay follows every gyro sample (it paints or has a Snake), so
    /// the phone sends OVERLAY_SAMPLES before each OVERLAY. Older phones ignore it.
    /// </summary>
    public const byte OverlaySamples = 1 << 6;
    /// <summary>Diagnostics is on: the phone's switch follows it when it changes, and its pad shows a red dot. Older phones ignore it.</summary>
    public const byte PcLogging = 1 << 7;
    /// <summary>The PC reaches the phone through its own Wi-Fi as a client (of a router or the phone's hotspot), not by cable or as the hotspot.</summary>
    public const byte PcWifi = 1 << 1;
    /// <summary>With <see cref="PcWifi"/>: the PC's Wi-Fi is on 2.4 GHz.</summary>
    public const byte PcWifi24 = 1 << 2;
    /// <summary>With <see cref="PcWifi"/>: the PC's Wi-Fi signal is weak (below about -70 dBm).</summary>
    public const byte PcWifiWeak = 1 << 3;
    /// <summary>The PC runs on battery.</summary>
    public const byte PcOnBattery = 1 << 4;
    /// <summary>The PC saves power: energy (battery) saver on, or power mode "Best power efficiency".</summary>
    public const byte PcPowerSaving = 1 << 5;
    /// <summary>The setup bits (all but <see cref="UsbDirect"/>).</summary>
    public const byte SetupMask = PcWifi | PcWifi24 | PcWifiWeak | PcOnBattery | PcPowerSaving;
}

public static class HostStatusFlags
{
    public const byte VigemOk = 1 << 0;
    public const byte PadPlugged = 1 << 1;
    public const byte InputPaused = 1 << 2;
    public const byte ElevatedForeground = 1 << 3;
    public const byte NetworkPublic = 1 << 4;
    /// <summary>The phone overlay is on: the phone sends OVERLAY and OVERLAY_LAYOUT.</summary>
    public const byte Overlay = 1 << 5;
    /// <summary>With <see cref="Overlay"/>: the overlay holds its heading by the compass, so the phone sends magnetometer readings too.</summary>
    public const byte OverlayCompass = 1 << 6;
    /// <summary>With <see cref="Overlay"/>: the PC takes OVERLAY's turn, time and camera degrees as running totals (<see cref="OverlayFrame.FlagTotals"/>).</summary>
    public const byte OverlayTotals = 1 << 7;
}

/// <summary>BYE reason (phone to host).</summary>
public static class ByeReason
{
    public const byte User = 0;
    public const byte TransportSwitch = 1;
    public const byte Shutdown = 2;
    public const byte Rekey = 3;
}

/// <summary>HOST_BYE reason.</summary>
public static class HostByeReason
{
    public const byte Exit = 0;
    public const byte Forgotten = 1;
    public const byte Replaced = 2;
}

/// <summary>ERROR code.</summary>
public static class ErrorCode
{
    public const ushort Version = 1;
    public const ushort NotPaired = 2;
    public const ushort SessionUnknown = 3;
}
