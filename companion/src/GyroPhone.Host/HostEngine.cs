using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Crypto;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Host;

/// <summary>One latency row for the headless --latency-csv log.</summary>
public readonly record struct LatencySample(uint Seq, uint PhoneUs, long HostRecvUs, long LatencyUs, long InjectUs);

/// <summary>What the tray and status window show. Taken under the engine lock.</summary>
public sealed record HostSnapshot(
    string? PhoneName,
    bool Connected,
    bool Silent,
    OutputMode OutputMode,
    bool DriverOk,
    bool PadPlugged,
    bool Paused,
    bool ElevatedForeground,
    bool NetworkPublic,
    int PairingWindowS,
    (uint AttemptId, string PhoneName, string Sas)? PairPrompt,
    ushort RxPerSec,
    ushort LossPermille,
    uint LatP50Us,
    uint LatP99Us,
    uint JitterUs,
    LinkInfo? PhoneLink,
    bool AnyDatagramSeen,
    IReadOnlyList<PairedPhoneInfo> PairedPhones,
    HostCounters Counters,
    string? HostKeyFingerprint = null,
    int QrPairingS = 0,
    string? QrEnrolledPhone = null,
    // "Use PC controller for gyro ratchet": null while the phone's switch is off, "" while no controller is found.
    string? PcController = null,
    // The optional GyroPhone pad driver (driver/) is installed, so the DualSense output can plug.
    bool DualSenseOk = false,
    // The phone's "Press a key" is open: this PC's keyboard, mouse and controller are read for it.
    bool Capturing = false,
    // The connected phone's address as the PC sees it (loopback over the direct USB cable), or null.
    string? PhoneAddress = null)
{
    /// <summary>The driver the chosen output needs works: ours for the DualSense, ViGEmBus for the others.</summary>
    public bool OutputDriverOk => OutputMode == OutputMode.DualSense ? DualSenseOk : DriverOk;
}

/// <summary>"Measure buttons": the middle of the last <paramref name="Count"/> presses from input to game, its phone part, and the newest press (all µs).</summary>
public sealed record ButtonLatency(long TotalUs, long PhoneUs, int Count, long LastUs);

/// <summary>A paired phone for the tray: code-paired (in settings) or key-paired (a file in authorized_phones).</summary>
public sealed record PairedPhoneInfo(byte[] PhoneId, string Name, DateTime LastSeenUtc, bool ByKey = false,
    string? KeyFile = null, string? Fingerprint = null);

/// <summary>Diagnostic counters. Never contain key material.</summary>
public sealed record HostCounters(long Datagrams, long Dropped, long BadAuth, long States, long Injections,
    long UnknownUsages, long Errors, long Exceptions);

/// <summary>
/// The host protocol engine (SPEC 3.2). All state is guarded by one engine lock. Entry points:
/// OnDatagram (rx thread: control packets inline, newest STATE kept, the one before it injected first
/// when its keys or buttons differ), Flush (rx thread: inject once),
/// OnTick (watchdog), AnswerPair (UI). All I/O goes through the abstractions so it runs on Linux.
/// </summary>
public sealed class HostEngine
{
    private const long ReleaseTimeoutUs = Wire.ReleaseTimeoutMs * 1000L;
    private const long SessionTimeoutUs = Wire.SessionTimeoutMs * 1000L;
    private const long StatusIntervalUs = Wire.StatusIntervalMs * 1000L;
    private const long RumbleMinIntervalUs = 10_000; // at most 100 Hz
    private const int RumbleDirty = 1 << 16;
    private const long RumbleRepeatUs = 1_000_000;
    private const int RumbleOffRepeats = 3;
    private const long EndedSidQuietUs = 1_000_000; // stray BYE/STATE copies after an end draw no ERROR
    /// <summary>How long a pad button pressed and released inside one receive burst stays visible to polling games.</summary>
    private const long PadEdgeHoldUs = 20_000;
    private const long PadRetryUs = 100_000; // a broken ViGEm bus is retried at 10 Hz, not per packet
    private const long PadReplugUs = 1_000_000; // a pad lost underneath is plugged again after 1 s,
    private const long PadReplugMaxUs = 10_000_000; // then less often while that fails, up to every 10 s
    /// <summary>The pad stays plugged this long after a session ends, so a reconnect finds the same controller.</summary>
    private const long PadIdleUnplugUs = 5 * 60 * 1_000_000L;

    private readonly object _lock = new();
    // Who holds the engine lock (for the input log: what held up a slow hand-off), and how deep the holder is in.
    private const string ByInput = "input", ByWatchdog = "watchdog", ByUi = "ui", BySettings = "settings save", ByProbes = "probes", ByPad = "pad";
    private volatile string _holder = "";
    private int _lockDepth;
    /// <summary>gp-rx's wait for the lock to take its newest datagram (Stopwatch ticks), and who had it.</summary>
    private (long Ticks, string? Holder) _datagramWait;
    private long _datagramGcPause, _handOffGcPause;
    /// <summary>What held up the pending STATE's hand-off so far (<see cref="InputRecorder.Inject"/>).</summary>
    private HandOffCauses _handOff;
    /// <summary>The injected held set, read without the lock by the held-keys marker and a save's header (<see cref="PublishView"/>).</summary>
    private readonly InjectedView _injected = new();
    /// <summary>The memory the companion maps: what the overlays read (held outputs, the PC controller), the overlay ring, Diagnostics' raw events.</summary>
    private readonly SharedRegion _shared;
    private readonly HeldMirror _held;
    private bool _connectedShown, _padGyroShown;
    private bool _heldOutputsDirty;
    // The overlay side (the companion's OverlayHost): gp-rx copies the overlay packets in, and wakes it.
    private readonly OverlayInbox _overlayInbox;
    // Something went into the inbox: the overlay side is woken once the input is handed off.
    private bool _overlayQueued;
    private readonly IKeyMouseSink _keyMouse;
    private readonly IKeyProtector _protector;
    private readonly IClock _clock;
    private readonly IHostEvents _events;
    private readonly HostSettings _settings;
    private readonly Dictionary<string, (PairedPhone Info, byte[] PairKey)> _phones = new();
    // Set at construction, or once later by SetHostKey when host.key was locked at start-up.
    private volatile P256? _hostKey;
    /// <summary>Key-paired phones by hex keyPhoneId; rebuilt from authorized_phones, never stored in settings.</summary>
    private readonly Dictionary<string, KeyPhone> _keyPhones = new();
    /// <summary>Hex KeyId of every authorized phone key, for ANNOUNCE KnowsYourKey.</summary>
    private readonly HashSet<string> _authorizedKeyIds = new();
    private byte[]? _hostKeyId;
    private string? _hostKeyFingerprint;
    /// <summary>The last list from authorized_phones, so a QR enrolment can add to it.</summary>
    private IReadOnlyList<AuthorizedPhone> _authorizedList = [];
    private QrSession? _qr;
    private readonly SessionManager _sessions;
    private readonly PairingManager _pairing;
    private readonly RateLimiter _errorLimiter = new(Wire.ErrorRatePerIp, Wire.ErrorRateGlobal);
    // Decrypt attempts for a session from an address other than its own (a migration, or forged packets
    // that reuse the sid seen in clear): a failed GCM open throws, so a flood must not reach it.
    private readonly RateLimiter _foreignOpenLimiter = new(Wire.ErrorRatePerIp, Wire.ErrorRateGlobal);
    private readonly LinkStats _stats = new();
    private IPadSink _pad;
    // Plugging and unplugging the pad block in the driver, so they run on a pad thread outside the lock
    // (RequestPad). While one runs nothing is sent to the pad (PadOut is None); keys and mouse go on.
    /// <summary>What the pad thread makes the pad: the output mode, or None to unplug.</summary>
    private OutputMode _padWant;
    /// <summary>A plug or unplug is running on the pad thread.</summary>
    private bool _padBusy;
    /// <summary>Pad sinks replaced by <see cref="SetPadSink"/>: the pad thread unplugs and disposes them.</summary>
    private readonly List<IPadSink> _padRetired = [];
    private readonly ManualResetEventSlim _padIdle = new(true);
    /// <summary>The pad went away underneath (driver reset, disabled): the watchdog has the pad thread plug it again.</summary>
    private bool _padLost;
    private long _padReplugAtUs, _padReplugGapUs;
    /// <summary>Host time the last session ended: the pad is unplugged <see cref="PadIdleUnplugUs"/> later if none started.</summary>
    private long _padIdleFromUs;
    /// <summary>The phone of the last session: forgetting it with no session up unplugs the pad it would come back to.</summary>
    private byte[]? _padPhoneId;
    private IDatagramSender? _sender;

    // rx scratch, reused so the STATE path allocates nothing
    private readonly byte[] _plain = new byte[Wire.MaxDatagram];
    private readonly byte[] _reply = new byte[Wire.MaxDatagram];
    private readonly StateFrame _rxFrame = new();

    // "Use PC controller for gyro ratchet": the phone's controller gyro buttons, the controller plugged into
    // this PC, the gate that reads it, and the gyro run here on the phone's raw samples (STATE_GYRO).
    private IPcPad _pcPad = NullPcPad.Instance;
    // "Press a key" on the phone: the PC's keyboard and mouse, read (never held back) only while the phone listens.
    private IKeyMouseListener _keyListener = NullKeyMouseListener.Instance;
    private readonly PressCapture _capture = new();
    private readonly byte[] _capturedPlain = new byte[Wire.CapturedPlain];
    private readonly PadGyroConfig _padGyro = new();
    private readonly GyroGate _gate = new();
    private readonly PcGyro _pcGyro = new();
    // MOTION: the phone's raw motion for the DualShock 4's gyro and accelerometer.
    private readonly MotionFrame _motionFrame = new();
    private readonly Ds4MotionFeed _ds4Motion = new();
    private readonly Ds4Motion[] _motionOut = new Ds4Motion[MotionFrame.MaxSamples];
    private readonly Func<long, uint> _pcHeldAt;
    private readonly uint[] _pcPresses = new uint[PadGyroConfig.Places];
    private bool _pcReading;
    private readonly StateFrame _pending = new();
    private bool _hasPending;
    private readonly MouseDeltaTracker _mouse = new();
    /// <summary>Wheel motion since the last Flush, both in 1/120 notch.</summary>
    private int _accWheel, _accHWheel;
    /// <summary>Mouse motion since the last Flush; a lost or late stretch catches up over a few ms instead of jumping.</summary>
    private readonly MouseCatchUp _catchUp = new();
    private uint _lastStatePhoneUs;
    private bool _hasStatePhone;
    /// <summary>The last STATE was a Link test frame (fake totals).</summary>
    private bool _lastStateLinkTest;
    /// <summary>A MOTION injected the pending STATE mid-burst; the next STATE of the burst still gets the edge hold.</summary>
    private bool _flushedForMotion;
    private long _lostAtState;

    // injected state
    private readonly byte[] _injectedKeys = new byte[StateFrame.KeyBitmapSize];
    private byte _injectedMouse;
    private int _heldVersion;
    // Ups injected while UIPI or the secure desktop may have dropped them; re-sent when that ends.
    private readonly byte[] _blockedUps = new byte[StateFrame.KeyBitmapSize];
    private byte _blockedMouseUps;
    private readonly InjectEvent[] _inject = new InjectEvent[InputDiff.MaxEvents];
    private readonly KeyRepeat _keyRepeat = new();
    private readonly InjectEvent[] _releaseEvents = new InjectEvent[256 + 8];
    private X360Frame _lastX360;
    private Ds4Frame _lastDs4;
    private bool _padFrameValid;
    /// <summary>After a failed pad submit, SubmitPad waits until then instead of failing on every packet.</summary>
    private long _padRetryAfterUs = long.MinValue;
    // Pad buttons and hat from a frame injected mid-burst, kept pressed until _padHoldUntilUs.
    private ushort _padHoldButtons;
    private byte _padHoldHat = StateFrame.HatCenter;
    private long _padHoldUntilUs = long.MinValue;
    /// <summary>The last pad submit carried held buttons the newest STATE no longer has.</summary>
    private bool _padHeld;
    private readonly StateFrame _padMerged = new();
    // Raw pad buttons and hat of the last frame Flush submitted, and when each was pressed:
    // only a press younger than PadEdgeHoldUs is held, never a button held from long before.
    private ushort _lastPendingButtons;
    private byte _lastPendingHat = StateFrame.HatCenter;
    private readonly long[] _padPressUs = NewPressTimes();
    private long _hatPressUs = long.MinValue;

    private bool _paused, _locked;
    private bool _releasedForSilence;
    private bool _elevatedForeground, _networkPublic;
    /// <summary>HOST_STATUS flags2's setup bits (<see cref="HostStatusFlags2.SetupMask"/>): how the PC's side could be better.</summary>
    private byte _pcSetup;
    /// <summary>The sink took fewer events than given (UIPI or the secure desktop): resynced once it takes them again.</summary>
    private bool _injectFailed;

    // Phone overlay: asked for in HOST_STATUS while on (the companion's overlays say what they want, SetOverlay).
    private bool _overlayOn, _overlayCompass, _overlaySamples, _overlayKeys;
    // "Measure buttons" (PRESS_TIME).
    private readonly PressLatency _press = new();
    private bool MeasuringButtons => _settings.MeasureButtons;
    /// <summary>Host time a Link test ends; long.MinValue: none.</summary>
    private long _linkTestUntilUs = long.MinValue;
    /// <summary>HOST_STATUSes still to carry a TEST_MODE of 0 after the last test ended.</summary>
    private int _testModeOffRepeats;
    /// <summary>The clock's whole second the last 1 Hz STATUS (and link second) went in.</summary>
    private long _statusSecond = long.MinValue;
    private KeyLabels? _keyLabels;
    private int _rumbleNext; // (large << 8) | small, plus RumbleDirty while unsent
    /// <summary>The rumble the phone was last sent (a new phone starts at 0).</summary>
    private int _lastRumble;
    /// <summary>Repeats of <see cref="_lastRumble"/> still to send; int.MaxValue while it is on.</summary>
    private int _rumbleRepeats;
    private long _lastRumbleUs = -RumbleMinIntervalUs;
    private bool _settingsDirty;
    private bool _anyDatagram;
    private bool _loggedX360Dropped, _loggedPadFailure;
    private LatencySample _pendingSample;
    private bool _hasPendingSample;

    private readonly uint[] _endedSids = new uint[4];
    private readonly long[] _endedUntilUs = new long[4];
    private int _endedNext;

    /// <summary>Token ids of the last QR codes this PC showed: only these get an (unauthenticated) EXPIRED.</summary>
    private readonly byte[]?[] _issuedTokenIds = new byte[4][];
    private int _issuedNext;

    private long _datagrams, _dropped, _badAuth, _states, _injections, _unknownUsages, _errors, _exceptions;

    public HostEngine(HostSettings settings, IPadSink pad, IKeyMouseSink keyMouse, IPairPrompt prompt,
        IKeyProtector protector, IClock? clock = null, IHostEvents? events = null,
        Func<int, byte[]>? random = null, Func<P256>? newPairKey = null, P256? hostKey = null,
        SharedRegion? shared = null, Action<long, DebugTrace.Kind, string>? debugForward = null)
    {
        _shared = shared ?? SharedRegion.InProcess();
        _held = _shared.Held;
        _overlayInbox = _shared.Overlays;
        _settings = settings;
        if (_settings.Normalize()) _settingsDirty = true;
        _catchUp.MaxUs = _settings.CatchUpMs * 1000L;
        _hostKey = hostKey;
        _hostKeyId = hostKey == null ? null : KeyPairing.KeyId(hostKey.PublicKey);
        _hostKeyFingerprint = hostKey == null ? null : KeyPairing.Fingerprint(hostKey.PublicKey);
        _pad = pad;
        _keyMouse = keyMouse;
        _protector = protector;
        _clock = clock ?? StopwatchClock.Instance;
        _pcHeldAt = us => _pcPad.HeldAt(us);
        Debug = new DebugTrace(() => _clock.NowUs, queue: _shared.Debug, forward: debugForward);
        Debug.SetOn(settings.Diagnostics, "on since the last run");
        SetGcWatch(settings.Diagnostics);
        _diagApplied = settings.Diagnostics;
        _events = new TracedEvents(events ?? NullHostEvents.Instance, Debug);
        _sessions = new SessionManager(random);
        _pairing = new PairingManager(prompt, () => (_settings.HostId, _settings.HostName), OnPaired, random, newPairKey);
        _pad.Rumble += OnRumble;
        foreach (var p in settings.PairedPhones)
        {
            try
            {
                _phones[Convert.ToHexString(p.PhoneId)] = (p, _protector.Unprotect(p.ProtectedKey));
            }
            catch (Exception e) when (e is CryptographicException or FormatException or ArgumentException)
            {
                _events.Log($"paired phone '{p.Name}' key unreadable; pair it again");
            }
        }
    }

    /// <summary>The debug log (see <see cref="DebugTrace"/>); the Debug window reads it.</summary>
    public DebugTrace Debug { get; }

    /// <summary>The memory the companion's side reads (<see cref="OverlayHost"/>, Diagnostics' raw events).</summary>
    public SharedRegion Shared => _shared;

    /// <summary>
    /// Wakes the overlay side when something went into its ring (once the input is handed off): an event the companion
    /// waits on. Set before Start.
    /// </summary>
    public Action? OverlayWake { get; set; }

    /// <summary>
    /// Diagnostics: save now (Save on the PC or the phone, or tools/gp-log.sh). Called on the thread that asked, maybe
    /// the rx thread under the engine lock: hand the work to another thread.
    /// </summary>
    public Action? DebugSaveRequested { get; set; }

    /// <summary>
    /// Diagnostics switched (true on); never under the engine lock: on the thread that switched it, or on a pool thread
    /// when a datagram switched it (gp-rx holds the lock then).
    /// </summary>
    public Action<bool>? DiagnosticsChanged { get; set; }

    /// <summary>The save counter of the last LINK_INFO with the debug flag; -1 until one in this session.</summary>
    private int _debugSaves = -1;
    /// <summary>The phone's Diagnostics bit in the last LINK_INFO this session, or null before the first.</summary>
    private bool? _phoneDiagSeen;
    /// <summary>Counts the PC's Saves (3 bits in TEST_MODE): the phone saves its side when it changes.</summary>
    private int _diagSaves;

    /// <summary>Optional hook for the headless latency log; called on the rx thread after injection.</summary>
    public Action<LatencySample>? LatencySampleHook { get; set; }

    public HostSettings Settings => _settings;

    /// <summary>The input log (docs/spec/pc-companion.md, "Input log"); null = none. Set before Start. Its lines go to Diagnostics' log, only while <see cref="HostSettings.Diagnostics"/>.</summary>
    public InputRecorder? Recorder
    {
        get => _recorder;
        set
        {
            _recorder = value;
            // Its lines are written once the engine lock is free (Unlock), never under it.
            if (value != null)
            {
                value.Deferred = true;
                value.WriteLines = Writing;
            }
        }
    }

    private InputRecorder? _recorder;
    /// <summary>
    /// The recorder counts the link's seconds only when something needs them: Diagnostics (<see cref="SetDiagnostics"/>),
    /// or the Performance page or a Connection overlay showing the link (<see cref="SetLinkWatch"/>).
    /// </summary>
    private InputRecorder? Rec => RecOn ? Recorder : null;
    private bool RecOn => Writing || _linkWatch;
    /// <summary>The input log's lines are made: for Diagnostics, or for a Link test's input.log (<see cref="LinkTestRunning"/>).</summary>
    private bool Writing => _settings.Diagnostics || _linkTestUntilUs != long.MinValue;

    /// <summary>A Link test runs: the input log's lines go to input.log for tools/link-test.sh. Lock-free.</summary>
    public bool LinkTestRunning => Volatile.Read(ref _linkTestUntilUs) != long.MinValue;
    private bool _linkWatch;

    /// <summary>After a switch that feeds <see cref="RecOn"/> changed: starts or ends the recorder's session, and writes lines only with the input log.</summary>
    private void RecorderSwitched(bool wasOn, bool wasWriting, string why)
    {
        var r = Recorder;
        if (r == null) return;
        long now = _clock.NowUs;
        bool on = RecOn;
        if (wasOn && (!on || wasWriting != Writing)) r.SessionEnded(why, now);
        r.WriteLines = Writing;
        if (on && (!wasOn || wasWriting != Writing) && _sessions.Active is { } a) r.SessionStarted(a.PhoneName, now);
    }

    /// <summary>The Performance page is shown or a Connection overlay is on: the link's seconds are counted for them (nothing is written without the input log).</summary>
    public void SetLinkWatch(bool on)
    {
        using (Lock(ByUi))
        {
            if (on == _linkWatch) return;
            bool was = RecOn;
            _linkWatch = on;
            RecorderSwitched(was, Writing, on ? "link shown" : "link no longer shown");
        }
    }

    /// <summary>Runs a pad plug or unplug job; null: on a new "gp-pad" thread. Tests run it at once.</summary>
    internal Action<Action>? PadWorker { get; init; }

    /// <summary>Runs a QR enrolment's key save; null: on a new "gp-enroll" thread. Tests run it at once.</summary>
    internal Action<Action>? EnrollWorker { get; init; }

    /// <summary>
    /// "Diagnostics": every log at once (<see cref="Debug"/>, the input log's lines, PHONE_STATS, the overlays' draw
    /// times), told to the phone (HOST_STATUS <see cref="HostStatusFlags2.PcLogging"/>, whose switch follows) and
    /// started at once for a session already up. Off, all of it stops.
    /// </summary>
    public void SetDiagnostics(bool on, string why = "switched on the PC")
    {
        using (Lock(ByUi))
        {
            if (on == _settings.Diagnostics) return;
            bool was = RecOn, wasWriting = Writing;
            _settings.Diagnostics = on;
            _settingsDirty = true;
            Debug.SetOn(on, why);
            RecorderSwitched(was, wasWriting, on ? "diagnostics on" : "diagnostics off");
            _events.Log("diagnostics " + (on ? "on" : "off") + " (" + why + ")");
            _testModeOffRepeats = TestModeFlagsNow() == 0 ? 3 : 0;
            if (_sessions.Active is { } a) SendTestMode(a);
        }
        // The GC watch and DiagnosticsChanged (the delivery probe's thread and window) start or stop threads: never
        // under the engine lock. Switched from a datagram (the phone's switch, tools/gp-log.sh), gp-rx still holds it,
        // so a pool thread does them and input goes on.
        if (!Monitor.IsEntered(_lock)) ApplyDiagnostics();
        else if (Interlocked.Exchange(ref _diagApplyQueued, 1) == 0)
            ThreadPool.UnsafeQueueUserWorkItem(_ => ApplyDiagnostics(), null);
    }

    // What the GC watch and DiagnosticsChanged were last switched to (under _diagApplyGate), and a pending switch.
    private readonly object _diagApplyGate = new();
    private bool _diagApplied;
    private int _diagApplyQueued;

    /// <summary>Switches the GC watch and tells DiagnosticsChanged to Diagnostics as it is now; outside the engine lock.</summary>
    private void ApplyDiagnostics()
    {
        lock (_diagApplyGate)
        {
            Volatile.Write(ref _diagApplyQueued, 0);
            bool on;
            using (Lock(ByUi)) on = _settings.Diagnostics;
            if (on == _diagApplied) return;
            _diagApplied = on;
            SetGcWatch(on);
            SetStallWatch(on);
            SetFlight(on);
            try { DiagnosticsChanged?.Invoke(on); }
            catch (Exception e) { _events.Log($"diagnostics notice failed: {e.GetType().Name}"); }
        }
    }

    /// <summary>The exact sleep the PC stall watch uses (a high-resolution waitable timer on Windows); null: no stall watch.</summary>
    public Func<ITickSleep>? StallSleep
    {
        get => _stallSleep;
        set
        {
            _stallSleep = value;
            bool on;
            using (Lock(ByUi)) on = _settings.Diagnostics;
            if (on) SetStallWatch(true);
        }
    }

    private Func<ITickSleep>? _stallSleep;

    /// <summary>
    /// Diagnostics' per-packet record (<see cref="FlightRecorder"/>): made outside the engine lock, sized for the minutes
    /// Diagnostics keeps, handed to the input log under the lock (a reference store), dropped when Diagnostics goes off.
    /// </summary>
    private void SetFlight(bool on)
    {
        FlightRecorder? f = null;
        if (on)
        {
            int minutes;
            using (Lock(ByUi)) minutes = _settings.DiagnosticsMinutes;
            try { f = new FlightRecorder(minutes); }
            catch (OutOfMemoryException) { _events.Log("flight record: not enough memory"); }
        }
        using (Lock(ByUi))
        {
            if (Recorder is { } r) r.Flight = f;
        }
    }

    /// <summary>
    /// Writes the per-packet record of the minutes Diagnostics keeps to flight-&lt;time&gt;.bin in <paramref name="folder"/>;
    /// returns the path, or null without one. Any thread but gp-rx: the copy runs outside the engine lock.
    /// </summary>
    public string? SaveFlight(string folder)
    {
        FlightRecorder? f;
        long now, from;
        using (Lock(ByUi))
        {
            f = Recorder?.Flight;
            now = _clock.NowUs;
            from = now - _settings.DiagnosticsMinutes * 60_000_000L;
        }
        return f?.Save(folder, from, now);
    }

    private StallWatch? _stallWatch;

    /// <summary>Diagnostics' PC stall watch (<see cref="StallWatch"/>): runs only while Diagnostics is on; outside the engine lock.</summary>
    private void SetStallWatch(bool on)
    {
        if (_stallSleep is not { } sleep) return;
        if (on)
        {
            _stallWatch ??= new StallWatch(sleep, () => _clock.NowUs);
            _stallWatch.Start();
        }
        else
        {
            _stallWatch?.Stop();
        }
        using (Lock(ByUi))
        {
            if (Recorder is { } r) r.Stall = on ? _stallWatch : null;
        }
    }

    // Diagnostics' memory cleanup lines (GcWatch): made the first time Diagnostics is on, then only switched.
    private GcWatch? _gcWatch;

    private void SetGcWatch(bool on)
    {
        if (on) _gcWatch ??= new GcWatch(line => Debug.Add(DebugTrace.Kind.Note, line));
        _gcWatch?.SetOn(on);
    }

    /// <summary>"Keep" under Diagnostics: how many minutes it keeps and a Save writes.</summary>
    public void SetDiagnosticsMinutes(int minutes)
    {
        using (Lock(ByUi))
        {
            minutes = Math.Clamp(minutes, HostSettings.MinKeepMinutes, DebugTrace.MaxKeepMinutes);
            if (minutes == _settings.DiagnosticsMinutes) return;
            _settings.DiagnosticsMinutes = minutes;
            _settingsDirty = true;
            // The flight record is sized for the minutes kept: made again off the lock (this may be gp-rx).
            if (_settings.Diagnostics && Recorder?.Flight is { } fl && fl.Minutes != minutes)
                ThreadPool.UnsafeQueueUserWorkItem(_ => SetFlight(Volatile.Read(ref _diagApplied)), null);
        }
    }

    /// <summary>
    /// The live session's Diagnostics file key and the phone's address, for the companion to fetch the phone's save over
    /// TCP (<see cref="LogFileWire"/>); null without a session.
    /// </summary>
    public Split.LogFileKey? LogFileAccess()
    {
        using (Lock(ByUi))
        {
            if (_sessions.Active is not { } a) return null;
            var ip = ((System.Net.IPEndPoint)new System.Net.IPEndPoint(System.Net.IPAddress.Any, 0).Create(a.Endpoint)).Address;
            return new Split.LogFileKey(a.SessionId, a.LogKey, ip.ToString());
        }
    }

    /// <summary>Diagnostics' Save on the PC: tells the phone to save its side (TEST_MODE counter) and saves this side.</summary>
    public void SaveDiagnostics()
    {
        using (Lock(ByUi))
        {
            if (!_settings.Diagnostics) return;
            _diagSaves = (_diagSaves + 1) & 7;
            if (_sessions.Active is { } a) SendTestMode(a);
        }
        DebugSaveRequested?.Invoke();
    }
    /// <summary>Saves <see cref="HostSettings.PressKeyListen"/>; turned off while the phone listens, the PC stops being read at once.</summary>
    public void SetPressKeyListen(bool on)
    {
        using (Lock(ByUi))
        {
            if (on == _settings.PressKeyListen) return;
            _settings.PressKeyListen = on;
            _settingsDirty = true;
            if (!on) StopCapture();
        }
    }

    /// <summary>Saves <see cref="HostSettings.PressKeyNotice"/> (the tray reads it when "Press a key" opens).</summary>
    public void SetPressKeyNotice(bool on)
    {
        using (Lock(ByUi))
        {
            if (on == _settings.PressKeyNotice) return;
            _settings.PressKeyNotice = on;
            _settingsDirty = true;
        }
    }

    private long _pendingRecvUs = -1;

    public void AttachSender(IDatagramSender sender)
    {
        using (Lock(ByUi)) _sender = sender;
    }

    /// <summary>Call once after construction: opens the pairing window on first run when nothing is paired.</summary>
    public void Start(long nowUs)
    {
        using (Lock(ByUi))
        {
            if (_phones.Count == 0 && _keyPhones.Count == 0) _pairing.Open(nowUs);
        }
    }

    /// <summary>
    /// Takes the engine lock for <paramref name="role"/> (the input log names it when gp-rx had to wait).
    /// Re-entrant. When the outermost holder lets go, what changed is published for the lock-free readers,
    /// and the input log's new lines are written after the lock is free.
    /// </summary>
    private Scope Lock(string role)
    {
        if (!Monitor.TryEnter(_lock))
        {
            string by = _holder;
            long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
            Monitor.Enter(_lock);
            if (_lockDepth == 0 && role == ByInput)
            {
                long waited = System.Diagnostics.Stopwatch.GetTimestamp() - t0;
                _datagramWait = (waited, by);
                // A wait while a STATE is pending holds up its hand-off too.
                if (_hasPending) _handOff.AddLockWait(waited, by);
            }
        }
        else if (_lockDepth == 0 && role == ByInput)
        {
            _datagramWait = (0, null);
        }
        if (_lockDepth++ == 0) _holder = role;
        return new Scope(this);
    }

    private void Unlock()
    {
        bool outer = --_lockDepth == 0;
        // gp-rx never makes the input log's text: the next other holder (the watchdog's tick at the latest) writes it.
        bool input = _holder == ByInput;
        try
        {
            if (outer) PublishView();
        }
        finally
        {
            Monitor.Exit(_lock);
        }
        if (outer && !input) Recorder?.WritePending();
    }

    private readonly struct Scope(HostEngine engine) : IDisposable
    {
        public void Dispose() => engine.Unlock();
    }

    /// <summary>
    /// Copies what changed into the lock-free view (under the lock, as its one writer). The copies wait while a
    /// STATE is pending: the Flush right after the burst publishes them once the input is handed off.
    /// </summary>
    private void PublishView()
    {
        bool connected = _sessions.Active != null;
        if (_connectedShown != connected) _held.SetConnected(_connectedShown = connected);
        if (_padGyroShown != _padGyro.Enabled) _held.SetPadGyro(_padGyroShown = _padGyro.Enabled);
        if (_catchingUp != _catchUp.CatchingUp) _catchingUp = _catchUp.CatchingUp;
        if (_hasPending) return;
        if (_heldVersion != _injected.Version) _injected.Publish(_injectedKeys, _injectedMouse, _heldVersion);
        // What a laser pointer's Fire and Aim displays read: after the hand-off (or a release that dropped the
        // pending STATE, such as the release after silence), so it never delays it.
        if (_heldOutputsDirty)
        {
            _heldOutputsDirty = false;
            _held.PublishHeldOutputs(_pending);
        }
        if (_overlayQueued)
        {
            _overlayQueued = false;
            OverlayWake?.Invoke();
        }
    }

    // =====================================================================================
    // rx path
    // =====================================================================================

    /// <summary>Validates and handles one datagram (SPEC 1.7 order). Control replies go out inline; a STATE is kept for Flush.</summary>
    public void OnDatagram(ReadOnlySpan<byte> d, SocketAddress from, long nowUs)
    {
        // For the input log's slow hand-offs: the garbage collector's pauses so far, before waiting for the lock.
        long gcPause = Recorder != null ? GC.GetTotalPauseDuration().Ticks : 0;
        using (Lock(ByInput))
        {
            _datagramGcPause = gcPause;
            _datagrams++;
            if (!_anyDatagram)
            {
                _anyDatagram = true;
                _events.StateChanged();
            }
            try
            {
                Handle(d, from, nowUs);
            }
            catch (Exception e) when (e is not OutOfMemoryException)
            {
                _exceptions++;
                _events.Log($"packet handling failed: {e.GetType().Name}");
            }
        }
    }

    /// <summary>One datagram: the frame checked, then an unsealed request answered, or a sealed packet opened and handled.</summary>
    private void Handle(ReadOnlySpan<byte> d, SocketAddress from, long nowUs)
    {
        if (!FrameFits(d, from, nowUs)) return;
        byte type = d[3];
        if (HandleUnsealed(type, d, from, nowUs)) return;
        if (!PacketType.IsPhoneToHostSealed(type))
        {
            _dropped++; // host-to-phone types are never accepted here
            return;
        }
        var s = OpenSealed(type, d, from, nowUs);
        if (s == null) return;
        uint seq = Le.U32(d, 8);
        var plain = _plain.AsSpan(0, PacketType.PlainSize(type));

        if (!s.Promoted)
        {
            if (!IsState(type))
            {
                HandlePendingControl(s, type, plain, nowUs);
                return;
            }
            Promote(s, nowUs);
        }

        long lostBefore = _stats.TotalLost;
        _stats.OnSealed(seq);
        if (_stats.TotalLost != lostBefore) Rec?.Lost(_stats.TotalLost - lostBefore, seq, nowUs);
        HandleSealed(s, type, plain, seq, nowUs);
    }

    private static bool IsState(byte type) => type is PacketType.State or PacketType.StateHires or PacketType.StateGyro;

    /// <summary>GP's magic, this version, and the size its type has; another version is told so.</summary>
    private bool FrameFits(ReadOnlySpan<byte> d, SocketAddress from, long nowUs)
    {
        if (d.Length < Wire.Header || d[0] != Wire.Magic0 || d[1] != Wire.Magic1)
        {
            _dropped++;
            return false;
        }
        if (d[2] != Wire.Version)
        {
            _dropped++;
            SendError(ErrorCode.Version, d.Length, from, nowUs);
            return false;
        }
        if (PacketType.Size(d[3]) == d.Length) return true;
        _dropped++;
        return false;
    }

    /// <summary>The unsealed requests (discovery, pairing, HELLO, this PC's own tools); false for any other type.</summary>
    private bool HandleUnsealed(byte type, ReadOnlySpan<byte> d, SocketAddress from, long nowUs)
    {
        switch (type)
        {
            case PacketType.Discover:
                if (WireCodec.TryDecodeDiscover(d, out var disc)) Reply(Announce(disc, nowUs), from);
                return true;
            case PacketType.PairStart:
                if (WireCodec.TryDecodePairStart(d, out var ps)) ReplyPairing(_pairing.OnStart(ps, nowUs, _reply, RateLimiter.Ipv4Key(from)), from);
                else _dropped++;
                return true;
            case PacketType.PairReveal:
                if (WireCodec.TryDecodePairReveal(d, out var pr)) ReplyPairing(_pairing.OnReveal(pr, nowUs, _reply), from);
                return true;
            case PacketType.PairConfirm:
                if (WireCodec.TryDecodePairConfirm(d, out var pc)) ReplyPairing(_pairing.OnConfirm(pc, nowUs, _reply), from);
                return true;
            case PacketType.Hello:
                OnHello(d, from, nowUs);
                return true;
            case PacketType.LinkTestCtl:
                // Only a program on this PC may start one (tools/link-test.sh); anything else is dropped.
                if (IsIpv4Loopback(from)) SetLinkTest(Le.U16(d, Wire.Header), "asked on this PC");
                else _dropped++;
                return true;
            case PacketType.LogCtl:
                OnLogCtl(d, from);
                return true;
            case PacketType.KeyEnroll:
                if (WireCodec.TryDecodeKeyEnroll(d, out var ke)) OnKeyEnroll(d, ke, from, nowUs);
                else _dropped++;
                return true;
            default:
                return false;
        }
    }

    /// <summary>A tool on this PC, as the IPv4 rx socket sees it (127.x.x.x).</summary>
    private static bool IsIpv4Loopback(SocketAddress from) => from.Family == AddressFamily.InterNetwork && from[4] == 127;

    /// <summary>Performance › Debug's log switches, for an agent on this PC (tools/gp-log.sh); loopback only.</summary>
    private void OnLogCtl(ReadOnlySpan<byte> d, SocketAddress from)
    {
        if (!IsIpv4Loopback(from))
        {
            _dropped++;
            return;
        }
        switch (d[12])
        {
            case Wire.LogCtlDiagnostics: SetDiagnostics(d[13] != 0, "tools/gp-log.sh on this PC"); break;
            case Wire.LogCtlSave: SaveDiagnostics(); break;
            case Wire.LogCtlKeep: SetDiagnosticsMinutes(d[13]); break;
            default: _dropped++; break;
        }
    }

    /// <summary>
    /// The session a sealed packet belongs to, once it opened into <see cref="_plain"/>; null when it was dropped:
    /// no such session (answered unless it just ended), too many from a stranger, or a stale seq or bad tag.
    /// </summary>
    private HostSession? OpenSealed(byte type, ReadOnlySpan<byte> d, SocketAddress from, long nowUs)
    {
        uint sid = Le.U32(d, 4);
        var s = _sessions.Find(sid);
        if (s == null)
        {
            _dropped++;
            // A BYE needs no answer, and the trailing copies of a just-ended session are expected.
            if (type != PacketType.Bye && !RecentlyEnded(sid, nowUs)) SendError(ErrorCode.SessionUnknown, d.Length, from, nowUs);
            return null;
        }
        if (!s.IsEndpoint(from) && !_foreignOpenLimiter.TryAcquire(from, nowUs))
        {
            _badAuth++; // over the limit for packets from elsewhere: dropped before the decrypt
            return null;
        }
        if (!s.TryOpen(d, _plain))
        {
            _badAuth++; // stale seq or failed tag: silence
            return null;
        }
        s.UpdateEndpoint(from);
        s.LastRxUs = nowUs;
        return s;
    }

    /// <summary>An opened packet of a live session, by its type.</summary>
    private void HandleSealed(HostSession s, byte type, ReadOnlySpan<byte> plain, uint seq, long nowUs)
    {
        switch (type)
        {
            case PacketType.State:
            case PacketType.StateHires:
            case PacketType.StateGyro:
                OnState(plain, seq, nowUs);
                break;
            case PacketType.PadGyro:
                OnPadGyro(plain);
                break;
            case PacketType.PadGyroSet:
                _padGyro.DecodeHeld(plain);
                break;
            case PacketType.Ping:
                SendPong(s, plain, nowUs);
                break;
            case PacketType.LinkInfo:
                OnLinkInfo(plain, nowUs);
                break;
            // Overlay data: copied as it came for gp-overlay (OverlayWorker), which does the rest.
            case PacketType.Overlay:
                OnOverlayData(OverlayInbox.Kind.Overlay, plain, nowUs);
                break;
            case PacketType.OverlaySamples:
                OnOverlayData(OverlayInbox.Kind.Samples, plain, nowUs);
                break;
            case PacketType.OverlayLayout:
                OnOverlayData(OverlayInbox.Kind.Layout, plain, nowUs);
                break;
            case PacketType.OverlayFrames:
                OnOverlayData(OverlayInbox.Kind.Frames, plain, nowUs);
                break;
            case PacketType.Motion:
                OnMotion(plain, nowUs);
                break;
            case PacketType.Capture:
                OnCapture(plain, nowUs);
                break;
            case PacketType.PressTime:
                OnPressTime(plain, nowUs);
                break;
            case PacketType.PhoneStats:
                OnPhoneStats(plain, nowUs);
                break;
            case PacketType.Bye:
                OnBye(s, plain);
                break;
        }
    }

    private void OnLinkInfo(ReadOnlySpan<byte> plain, long nowUs)
    {
        var info = WireCodec.DecodeLinkInfo(plain);
        _stats.OnLinkInfo(info);
        _keepAwakeWake.Set(); // the path may have changed between Wi-Fi and a wire
        OnDebugFlags(info.Flags, nowUs);
    }

    /// <summary>Overlay data into gp-overlay's inbox while overlays are on; the overlay packet through the gyro gate while the controller drives it.</summary>
    private void OnOverlayData(OverlayInbox.Kind kind, ReadOnlySpan<byte> plain, long nowUs)
    {
        if (!_overlayOn) return;
        if (kind == OverlayInbox.Kind.Overlay && _padGyro.Enabled) GateOverlay(plain, nowUs);
        else _overlayInbox.Put(kind, plain, nowUs, Environment.TickCount64);
        _overlayQueued = true;
    }

    /// <summary>"Read this PC's keys for Press a key" off: the PC is never read, and the phone hears nothing back.</summary>
    private void OnCapture(ReadOnlySpan<byte> plain, long nowUs)
    {
        if (_settings.PressKeyListen && _capture.OnCapture(WireCodec.DecodeCapture(plain), nowUs)) CaptureChanged();
    }

    private void OnPressTime(ReadOnlySpan<byte> plain, long nowUs)
    {
        if (MeasuringButtons) _press.OnPressTime(WireCodec.DecodePressTime(plain), nowUs, ClockOffsetUs, _stats.LastLinkInfo != null);
    }

    private void OnPhoneStats(ReadOnlySpan<byte> plain, long nowUs)
    {
        if (_settings.Diagnostics && PhoneTimeline is { } pt) pt.Add(ToPhoneSecond(WireCodec.DecodePhoneStats(plain), nowUs));
    }

    private void OnBye(HostSession s, ReadOnlySpan<byte> plain)
    {
        _events.Log($"phone said bye (reason {plain[0]})");
        RememberEnded(s.SessionId);
        EndActive(hostByeReason: null, why: $"phone said bye ({plain[0]})");
    }

    /// <summary>PAD_GYRO: which controller buttons ratchet or toggle the gyro; reads the PC controller while the phone's switch is on.</summary>
    private void OnPadGyro(ReadOnlySpan<byte> plain)
    {
        bool was = _padGyro.Enabled;
        _padGyro.Decode(plain);
        if (_padGyro.Enabled == was) return;
        if (_padGyro.Enabled) StartPcPad();
        else
        {
            StopPcPad();
            _gate.ClearPc(); // off: no PC toggle or ratchet is left turning the gyro over
        }
        _events.StateChanged();
    }

    private void StartPcPad()
    {
        if (_pcReading) return;
        _pcReading = true;
        _pcPad.Start(() => _pad.XInputSlot);
        _events.Log("PC controller for gyro ratchet: on");
    }

    private void StopPcPad()
    {
        if (!_pcReading) return;
        _pcReading = false;
        if (!_capture.On) _pcPad.Stop();
        _events.Log("PC controller for gyro ratchet: off");
    }

    /// <summary>The phone's "Press a key" screen opened or closed: the PC's keyboard, mouse and controller are read only meanwhile.</summary>
    private void CaptureChanged()
    {
        if (_capture.On)
        {
            _keyListener.Start();
            _pcPad.Start(() => _pad.XInputSlot);
            _events.Log("phone listens for a key: reading the PC's keyboard, mouse and controller");
        }
        else
        {
            _keyListener.Stop();
            if (!_pcReading) _pcPad.Stop();
            _events.Log("phone stopped listening for a key");
        }
        _events.StateChanged();
    }

    /// <summary>Ends a "Press a key" listen (the session ended, or the phone stopped resending CAPTURE).</summary>
    private void StopCapture()
    {
        if (!_capture.On) return;
        _capture.Stop();
        CaptureChanged();
    }

    /// <summary>Uses <paramref name="listener"/> to read this PC's keyboard and mouse for "Press a key" (Windows: raw input).</summary>
    public void SetKeyMouseListener(IKeyMouseListener listener)
    {
        using (Lock(ByUi))
        {
            bool on = _capture.On;
            if (on) _keyListener.Stop();
            _keyListener = listener;
            if (on) _keyListener.Start();
        }
    }

    private void ReadPcPad()
    {
        bool connected = _pcPad.Read(_pcPresses, out uint held);
        _gate.Update(new PcPadState { Connected = connected, Held = held, Presses = _pcPresses }, _padGyro);
        // What the overlays show of it (Fire, Aim, the handles): the reader's own copy, into the shared memory.
        Span<float> axes = stackalloc float[6];
        bool on = _pcPad.Peek(out uint shown, axes);
        _held.PublishPcPad(on, shown, axes);
    }

    /// <summary>
    /// OVERLAY <paramref name="plain"/> with the PC controller's gate (its state is the input's): the overlays turn
    /// with the axes on after the PC controller, and its ratchets count for "On ratchet". gp-overlay applies it.
    /// </summary>
    private void GateOverlay(ReadOnlySpan<byte> plain, long nowUs)
    {
        ReadPcPad();
        int eff = _gate.EffectiveOf(plain[OverlayFrame.AxesOffset], _pcGyro.MayMove);
        _overlayInbox.PutGated(plain, nowUs, Environment.TickCount64, (byte)eff, _gate.Flips != 0, unchecked((byte)_gate.RatchetPresses));
    }

    /// <summary>Uses <paramref name="pad"/> as the controller plugged into this PC (Windows: XInput).</summary>
    public void SetPcPad(IPcPad pad)
    {
        using (Lock(ByUi))
        {
            bool reading = _pcReading;
            bool capturing = _capture.On;
            StopPcPad();
            _pcPad.Stop();
            Volatile.Write(ref _pcPad, pad);
            if (reading) StartPcPad();
            if (capturing) _pcPad.Start(() => _pad.XInputSlot);
        }
    }

    private void OnDebugFlags(byte flags, long nowUs)
    {
        // The PC's switch follows the phone's when it changes; at a session's start, on wins on either side
        // (the phone follows HOST_STATUS the same way), so a misfire right at the start is logged.
        bool phoneOn = (flags & LinkInfoFlags.DebugTrace) != 0;
        var seen = _phoneDiagSeen;
        _phoneDiagSeen = phoneOn;
        if ((seen == null && phoneOn && !_settings.Diagnostics) || (seen != null && seen != phoneOn))
            SetDiagnostics(phoneOn, "switched on the phone");
        if (!phoneOn) { _debugSaves = -1; return; }
        int saves = (flags & LinkInfoFlags.DebugSaveMask) >> LinkInfoFlags.DebugSaveShift;
        bool asked = _debugSaves >= 0 && saves != _debugSaves;
        _debugSaves = saves;
        if (!asked) return;
        Debug.Add(DebugTrace.Kind.Note, "saved (the phone asked)", nowUs);
        DebugSaveRequested?.Invoke();
    }

    /// <summary>One line of link statistics for the debug log.</summary>
    private string DebugLinkLine()
    {
        string lat = _stats.LatP50Us == HostStatus.Unknown ? "latency unknown" :
            $"latency {_stats.LatP50Us / 1000.0:0.0} / {_stats.LatP99Us / 1000.0:0.0} ms (p50/p99)";
        return $"got {_stats.RxPerSec}/s · loss {_stats.LossPermille / 10.0:0.0}% · {lat} · jitter {_stats.JitterUs / 1000.0:0.0} ms" +
            $" · output {PadOut}" + (_paused ? " · paused" : "") + (_locked ? " · locked" : "") +
            (_elevatedForeground || _injectFailed ? " · an admin window has focus (input blocked)" : "");
    }

    private void HandlePendingControl(HostSession s, byte type, ReadOnlySpan<byte> plain, long nowUs)
    {
        if (type == PacketType.Ping) SendPong(s, plain, nowUs);
        else if (type == PacketType.Bye)
        {
            RememberEnded(s.SessionId);
            _sessions.Remove(s);
        }
    }

    private void OnState(ReadOnlySpan<byte> plain, uint seq, long nowUs)
    {
        _states++;
        // What holds up this STATE's hand-off from here (the input log names it when slow): the wait for the
        // engine lock to take this packet, then every lock wait and driver call until it is injected.
        _handOff = HandOffCauses.Waited(_datagramWait.Ticks, _datagramWait.Holder);
        _handOffGcPause = _datagramGcPause;
        _rxFrame.Decode(plain);
        if (_padGyro.Enabled) ReadPcPad();
        // The PC controller ratchets each sample by what it held then (same clock as nowUs).
        _pcGyro.Apply(_rxFrame, nowUs, _gate, _padGyro, _padGyro.Enabled ? _pcHeldAt : null);
        // A burst can hold a press and its release: inject the older frame first so no edge is lost.
        // Frames that differ only in motion still merge into one injection.
        // Flush re-enters the engine lock OnDatagram holds.
        // A Link test's frames carry fake mouse and wheel totals: where they start or stop, the gap to
        // the real totals is no movement. Inject what is pending on its own side, then rebase.
        bool linkTest = (_rxFrame.Flags & StateFlags.LinkTest) != 0;
        if (_hasStatePhone && linkTest != _lastStateLinkTest)
        {
            if (_hasPending) Flush(nowUs, edge: true);
            _mouse.Reset();
            _catchUp.Clear();
            _accWheel = _accHWheel = 0;
        }
        _lastStateLinkTest = linkTest;
        if (_hasPending && EdgesDiffer(_pending, _rxFrame)) Flush(nowUs, edge: true);
        // A MOTION already injected the frame before this one in the same burst: a pad press it dropped stays visible.
        else if (_flushedForMotion && !_hasPending && EdgesDiffer(_pending, _rxFrame)) HoldPadEdge(nowUs);
        _flushedForMotion = false;
        _pending.CopyFrom(_rxFrame);
        _hasPending = true;
        _heldOutputsDirty = true;
        _releasedForSilence = false;
        _mouse.Apply(_rxFrame.MouseTotalX, _rxFrame.MouseTotalY, _rxFrame.WheelTotal, _rxFrame.HWheelTotal,
            _rxFrame.Hires, nowUs, out int dx, out int dy, out int dw, out int dh);
        // Packets lost since the STATE before (seq is shared by every type) mean this delta
        // also carries their motion, over the phone time since that STATE.
        long span = _hasStatePhone ? unchecked((int)(_rxFrame.PhoneTimeUs - _lastStatePhoneUs)) : 0;
        bool lost = _hasStatePhone && _stats.TotalLost != _lostAtState;
        _lastStatePhoneUs = _rxFrame.PhoneTimeUs;
        _lostAtState = _stats.TotalLost;
        _hasStatePhone = true;
        _catchUp.Add(dx, dy, span, lost);
        _pendingRecvUs = nowUs;
        if (Rec is { } rec)
        {
            bool moving = dx != 0 || dy != 0;
            bool held = _rxFrame.MouseButtons != 0 || _rxFrame.Buttons != 0 || _rxFrame.Hat != StateFrame.HatCenter || _rxFrame.Keys.AsSpan().IndexOfAnyExcept((byte)0) >= 0;
            rec.State(_rxFrame.PhoneTimeUs, nowUs, moving, moving || held, lost);
        }
        // Plain STATE counts whole notches.
        _accWheel += _rxFrame.Hires ? dw : dw * InjectEvent.WheelDelta;
        _accHWheel += dh;
        long lat = _stats.OnState(_rxFrame.PhoneTimeUs, nowUs);
        if (LatencySampleHook != null)
        {
            _pendingSample = new LatencySample(seq, _rxFrame.PhoneTimeUs, nowUs, lat == long.MinValue ? -1 : lat, 0);
            _hasPendingSample = true;
        }
    }

    private void OnHello(ReadOnlySpan<byte> d, SocketAddress from, long nowUs)
    {
        if (!WireCodec.TryDecodeHello(d, out var hello)) return;
        var hex = Convert.ToHexString(hello.PhoneId);
        bool byCode = _phones.TryGetValue(hex, out var phone);
        bool byKey = _keyPhones.TryGetValue(hex, out var keyPhone);
        if (!byCode && !byKey)
        {
            SendError(ErrorCode.NotPaired, d.Length, from, nowUs);
            return;
        }
        byte[] pairKey;
        string name;
        if (byCode && WireCodec.VerifyMac(phone.PairKey, d)) (pairKey, name) = (phone.PairKey, phone.Info.Name);
        else if (byKey && WireCodec.VerifyMac(keyPhone!.PairKey, d)) (pairKey, name) = (keyPhone.PairKey, keyPhone.Name);
        else
        {
            _badAuth++; // bad mac: no reply at all
            return;
        }
        // A retransmitted HELLO gets the same WELCOME and sid; it never disturbs the active session.
        var existing = _sessions.FindByHello(hello.PhoneId, hello.NP);
        if (existing != null)
        {
            Reply(existing.Welcome, from);
            return;
        }
        var s = _sessions.CreatePending(hello, name, pairKey, _settings.HostId,
            (byte)_settings.OutputMode, (byte)((PadDriverOk ? WelcomeFlags.VigemOk : 0) | WelcomeFlags.HiresWheel | WelcomeFlags.PcGyro | WelcomeFlags.Motion),
            from, nowUs);
        if (s == null)
        {
            _dropped++; // a replayed HELLO while the phone's newer attempt is pending: no reply
            return;
        }
        Reply(s.Welcome, from);
    }

    private void Promote(HostSession s, long nowUs)
    {
        _debugSaves = -1;
        _phoneDiagSeen = null;
        var old = _sessions.Promote(s);
        // A new session's OVERLAY totals start from a new base.
        _overlayInbox.Mark(OverlayInbox.Kind.TotalsReset, nowUs);
        _overlayQueued = true;
        if (old != null)
        {
            if (old.SamePhone(s.PhoneId))
            {
                // The same phone moved to a new session (network change, HOST_SILENT recovery): what it
                // holds stays injected and its first STATE is diffed against it. The old session's
                // last STATE goes in first; its late copies draw no ERROR.
                if (_hasPending) Flush(nowUs, edge: false);
                RememberEnded(old.SessionId);
                // Its app may have restarted: the next layout is taken even with the version shown now,
                // and its press count starts again.
                _overlayInbox.Mark(OverlayInbox.Kind.Renew, nowUs);
            }
            else
            {
                ReleaseAllLocked();
                SendHostBye(old, HostByeReason.Replaced);
                // Nothing of the old phone's overlay or PC controller carries over.
                _overlayInbox.Mark(OverlayInbox.Kind.Clear, _clock.NowUs, flag: true);
                StopCapture();
                StopPcPad();
                _padGyro.Enabled = false;
                _gate.Reset();
                _pcGyro.Reset();
            }
            old.Dispose();
        }
        // The phone restarts its totals and gyro samples at 0 for a new session; the PC controller's toggle stays.
        _mouse.Reset();
        _pcGyro.Rebase();
        // The phone starts with its rumble off: a game's ongoing rumble goes to it again.
        _lastRumble = 0;
        _rumbleRepeats = 0;
        _accWheel = _accHWheel = 0;
        _catchUp.Clear();
        _hasStatePhone = false;
        _stats.Reset();
        _press.Reset();
        _releasedForSilence = false;
        _hasPending = false;
        _padPhoneId = s.PhoneId;
        PlugPad();
        WakeTimers();
        if (_phones.TryGetValue(Convert.ToHexString(s.PhoneId), out var phone))
        {
            phone.Info.LastSeenUtc = DateTime.UtcNow;
            _settingsDirty = true;
        }
        else if (_keyPhones.TryGetValue(Convert.ToHexString(s.PhoneId), out var keyPhone))
        {
            keyPhone.LastSeenUtc = DateTime.UtcNow;
        }
        _phoneList = null;
        _events.Log($"session started with '{s.PhoneName}'");
        Rec?.SessionStarted(s.PhoneName, nowUs);
        SendStatus(s, nowUs);
        _events.StateChanged();
    }

    /// <summary>
    /// A lost or late stretch of mouse motion is still catching up: <see cref="Flush(long)"/> should run within a
    /// millisecond, even without packets. Read without the engine lock (set as each locked call ends).
    /// </summary>
    public bool MouseCatchingUp => _catchingUp;

    private volatile bool _catchingUp;

    /// <summary>Injects the newest STATE received since the last Flush: pad only when the mapped frame changed, SendInput only with events.</summary>
    public void Flush(long nowUs)
    {
        using (Lock(ByInput))
        {
            _flushedForMotion = false; // the burst ended
            FlushLocked(nowUs, edge: false);
        }
    }

    /// <summary><paramref name="edge"/>: a newer STATE with other keys or buttons replaces this one in the same burst.</summary>
    private void Flush(long nowUs, bool edge)
    {
        using (Lock(ByInput))
        {
            FlushLocked(nowUs, edge);
        }
    }

    /// <summary>
    /// The pending STATE (if any) and the catch-up's share of mouse movement go out: the pad first, then the key and
    /// mouse events, then the timings that wait for the hand-off.
    /// </summary>
    private void FlushLocked(long nowUs, bool edge)
    {
        SendPendingRumble(nowUs);
        // Without a new STATE, only a running catch-up has something to move.
        bool frame = _hasPending;
        if (!frame && !_catchUp.CatchingUp) return;
        _hasPending = false;
        var move = TakeMovement(nowUs);
        if (_paused || _locked)
        {
            _catchUp.Clear();
            return; // baseline already updated, nothing injected
        }
        if (!frame && move.Dx == 0 && move.Dy == 0) return;

        if (frame)
        {
            SubmitPad(_pending, nowUs);
            NotePadPresses(nowUs);
            if (edge) HoldPadEdge(nowUs);
        }
        InjectKeysAndMouse(move, frame, nowUs);
        if (frame) AfterFrameHandedOff();
    }

    /// <summary>Mouse and wheel movement for one injection.</summary>
    private readonly record struct Movement(int Dx, int Dy, int Wheel, int HWheel);

    /// <summary>The catch-up's mouse movement and the wheels gathered since the last flush; none for link test input.</summary>
    private Movement TakeMovement(long nowUs)
    {
        _catchUp.Take(nowUs, out int dx, out int dy);
        if (_catchUp.BacklogTaken) Rec?.CatchUp(_catchUp.BacklogSpanUs, _catchUp.BacklogPx, _catchUp.BacklogCatchUpUs, nowUs);
        int dw = _accWheel, dh = _accHWheel;
        _accWheel = _accHWheel = 0;
        // Link test input is counted (input log, catch-up), never moved.
        if ((_pending.Flags & StateFlags.LinkTest) != 0) return default;
        return new Movement(dx, dy, dw, dh);
    }

    /// <summary>The key, mouse button and movement changes against what was injected last, handed to Windows in one call.</summary>
    private void InjectKeysAndMouse(Movement move, bool frame, long nowUs)
    {
        bool blocked = _elevatedForeground;
        Span<byte> before = stackalloc byte[StateFrame.KeyBitmapSize];
        byte beforeMouse = _injectedMouse;
        _injectedKeys.CopyTo(before);
        int unknown = 0;
        int mdx = Math.Clamp(move.Dx, -Wire.MaxMouseDelta, Wire.MaxMouseDelta), mdy = Math.Clamp(move.Dy, -Wire.MaxMouseDelta, Wire.MaxMouseDelta);
        int n = InputDiff.Diff(_injectedKeys, _pending.Keys, ref _injectedMouse, _pending.MouseButtons,
            mdx,
            mdy,
            Math.Clamp(move.Wheel, -Wire.MaxWheelDeltaHires, Wire.MaxWheelDeltaHires),
            Math.Clamp(move.HWheel, -Wire.MaxWheelDeltaHires, Wire.MaxWheelDeltaHires),
            _inject, ref unknown);
        _unknownUsages += unknown;
        if (blocked) NoteBlockedUps(before, beforeMouse);
        if (n > 0)
        {
            long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
            bool took = _keyMouse.Inject(_inject.AsSpan(0, n));
            _handOff.SendInputTicks += System.Diagnostics.Stopwatch.GetTimestamp() - t0;
            _handOff.Route = _keyMouse.Route;
            // Diagnostics' delivery probe: when this move's hand-off started (numbers only).
            if (MoveSent is { } sent && (mdx | mdy) != 0 && took) sent(t0, mdx, mdy);
            if (!took)
            {
                // Windows dropped them: the ups are sent again once it takes input.
                if (!blocked) NoteBlockedUps(before, beforeMouse);
                InjectFailed();
            }
            AfterInject(n, move, frame, took, nowUs);
        }
        else if (frame && Rec is { } padRec)
        {
            // Only the virtual controller changed: time this hand-off too (controller-only play has slow ones as well).
            padRec.PadHandOff(_pendingRecvUs, _clock.NowUs, _handOff);
        }
    }

    /// <summary>The counts and logs of <paramref name="n"/> events just handed to Windows; a key or button among them moves the held set's version.</summary>
    private void AfterInject(int n, Movement move, bool frame, bool took, long nowUs)
    {
        if (Rec is { } rec)
        {
            if (frame) _handOff.GcPauseUs = (GC.GetTotalPauseDuration().Ticks - _handOffGcPause) / TimeSpan.TicksPerMicrosecond;
            rec.Inject(move.Dx, move.Dy, frame ? _pendingRecvUs : -1, _clock.NowUs, !took, _handOff);
        }
        _injections++;
        if (Debug.Enabled) Debug.OnInject(_inject.AsSpan(0, n), nowUs);
        for (int i = 0; i < n; i++)
        {
            if (ChangesHeld(_inject[i]))
            {
                _heldVersion++;
                break;
            }
        }
    }

    /// <summary>A key, or a mouse event other than a move or a wheel turn: what is held may have changed.</summary>
    private static bool ChangesHeld(in InjectEvent e) =>
        e.Kind == InjectKind.Key || (e.Flags & ~(InjectEvent.MouseMove | InjectEvent.MouseWheel | InjectEvent.MouseHWheel)) != 0;

    /// <summary>The button press timing and the latency sample, both waiting for a STATE's hand-off.</summary>
    private void AfterFrameHandedOff()
    {
        if (MeasuringButtons) _press.OnInjected(_pending.PhoneTimeUs, _clock.NowUs, ClockOffsetUs, _stats.LastLinkInfo != null);
        if (!_hasPendingSample) return;
        _hasPendingSample = false;
        LatencySampleHook?.Invoke(_pendingSample with { InjectUs = _clock.NowUs });
    }

    /// <summary>Discrete input differs: what one injection per burst could lose (a press and its release).</summary>
    private static bool EdgesDiffer(StateFrame a, StateFrame b) =>
        a.Buttons != b.Buttons || a.Hat != b.Hat || a.MouseButtons != b.MouseButtons || !a.Keys.AsSpan().SequenceEqual(b.Keys);

    private static long[] NewPressTimes()
    {
        var t = new long[16];
        Array.Fill(t, long.MinValue);
        return t;
    }

    /// <summary>
    /// Records when each pad button and hat direction of the frame just submitted was pressed.
    /// </summary>
    private void NotePadPresses(long nowUs)
    {
        int pressed = _pending.Buttons & ~_lastPendingButtons;
        for (int i = 0; pressed != 0; i++, pressed >>= 1)
            if ((pressed & 1) != 0) _padPressUs[i] = nowUs;
        byte hat = PadMapper.HatOf(_pending);
        if (hat != _lastPendingHat && hat != StateFrame.HatCenter) _hatPressUs = nowUs;
        _lastPendingButtons = _pending.Buttons;
        _lastPendingHat = hat;
    }

    /// <summary>
    /// The pending frame was just injected with a newer one right behind it. SendInput queues both
    /// edges, but a game polling the pad would miss a button held for microseconds, so a button or
    /// hat direction pressed within the last <see cref="PadEdgeHoldUs"/> that the newer frame drops
    /// stays pressed for <see cref="PadEdgeHoldUs"/>. Anything held longer lets go at once.
    /// </summary>
    private void HoldPadEdge(long nowUs)
    {
        long recent = nowUs - PadEdgeHoldUs;
        int released = _pending.Buttons & ~_rxFrame.Buttons;
        ushort fresh = 0;
        for (int i = 0; released != 0; i++, released >>= 1)
            if ((released & 1) != 0 && _padPressUs[i] > recent) fresh |= (ushort)(1 << i);
        byte hat = _lastPendingHat;
        if (hat == PadMapper.HatOf(_rxFrame) || _hatPressUs <= recent) hat = StateFrame.HatCenter;
        if (fresh == 0 && hat == StateFrame.HatCenter) return;
        if (nowUs >= _padHoldUntilUs)
        {
            _padHoldButtons = 0;
            _padHoldHat = StateFrame.HatCenter;
        }
        _padHoldButtons |= fresh;
        if (hat != StateFrame.HatCenter) _padHoldHat = hat;
        _padHoldUntilUs = nowUs + PadEdgeHoldUs;
    }

    private void SubmitPad(StateFrame s, long nowUs)
    {
        _padHeld = false;
        if (nowUs < _padHoldUntilUs)
        {
            ushort buttons = (ushort)(s.Buttons | _padHoldButtons);
            byte hat = PadMapper.HatOf(s) == StateFrame.HatCenter ? _padHoldHat : s.Hat;
            if (buttons != s.Buttons || hat != s.Hat)
            {
                _padMerged.CopyFrom(s);
                _padMerged.Buttons = buttons;
                _padMerged.Hat = hat;
                s = _padMerged;
                _padHeld = true;
            }
        }
        if (!_padFrameValid && nowUs < _padRetryAfterUs) return;
        switch (PadOut)
        {
            case OutputMode.Xbox360:
                var x = PadMapper.ToX360(s);
                if ((s.Buttons & PadMapper.X360DroppedButtons) != 0 && !_loggedX360Dropped)
                {
                    _loggedX360Dropped = true;
                    _events.Log("M1-M4/SHARE have no Xbox 360 button; dropped");
                }
                if (_padFrameValid && x == _lastX360) return;
                if (!TrySubmit(x)) { _padRetryAfterUs = nowUs + PadRetryUs; return; } // the next flush after it sends it again
                _lastX360 = x;
                if (Debug.Enabled) Debug.OnX360(x, nowUs);
                _padFrameValid = true;
                break;
            case OutputMode.DualShock4:
            case OutputMode.DualSense: // the same buttons, sticks and motion
                var f = PadMapper.ToDs4(s);
                if (_padFrameValid && f == _lastDs4) return;
                if (!TrySubmit(f, _ds4Motion.Current)) { _padRetryAfterUs = nowUs + PadRetryUs; return; }
                _lastDs4 = f;
                if (Debug.Enabled) Debug.OnDs4(f, nowUs);
                _padFrameValid = true;
                break;
        }
    }

    // A pad failure (bus handle gone after a driver reset, say) must never stop keyboard, mouse or a release.
    private bool TrySubmit(in X360Frame f)
    {
        try
        {
            long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
            _pad.Submit(f);
            _handOff.PadTicks += System.Diagnostics.Stopwatch.GetTimestamp() - t0;
            _loggedPadFailure = false;
            return true;
        }
        catch (Exception e) when (e is not OutOfMemoryException)
        {
            PadFailed(e);
            return false;
        }
    }

    private bool TrySubmit(in Ds4Frame f, in Ds4Motion m)
    {
        try
        {
            long t0 = System.Diagnostics.Stopwatch.GetTimestamp();
            _pad.Submit(f, m);
            _handOff.PadTicks += System.Diagnostics.Stopwatch.GetTimestamp() - t0;
            _loggedPadFailure = false;
            return true;
        }
        catch (Exception e) when (e is not OutOfMemoryException)
        {
            PadFailed(e);
            return false;
        }
    }

    /// <summary>
    /// MOTION: each new sample goes to the DualShock 4 or DualSense as its own report, with the buttons and sticks
    /// it shows now, so the game sees every turn at the time it was measured.
    /// </summary>
    private void OnMotion(ReadOnlySpan<byte> plain, long nowUs)
    {
        if (!PadTakesMotion || _paused || _locked || _releasedForSilence) return;
        _motionFrame.Decode(plain);
        int n = _ds4Motion.Take(_motionFrame, _motionOut, nowUs);
        // Each reading is a driver call: inject the STATE this burst holds first, so its keys, mouse and
        // pad frame do not wait for them, and the readings carry its buttons.
        if (n > 0 && _hasPending)
        {
            Flush(nowUs, edge: false);
            _flushedForMotion = true;
        }
        SubmitMotion(n);
    }

    /// <summary>Sends the first <paramref name="n"/> readings of <see cref="_motionOut"/> with the pad's current frame.</summary>
    private void SubmitMotion(int n)
    {
        var f = _padFrameValid ? _lastDs4 : Ds4Frame.Neutral;
        for (int i = 0; i < n; i++)
            if (!TrySubmit(f, _motionOut[i])) return;
    }

    private void PadFailed(Exception e)
    {
        _exceptions++;
        _padFrameValid = false;
        // The sink says the pad is gone: plugging again blocks in the driver, so the watchdog has the pad thread do it.
        if (!_padLost && !_padBusy && _padWant != OutputMode.None && _pad.Plugged == OutputMode.None)
        {
            _padLost = true;
            _padReplugAtUs = long.MinValue;
            _padReplugGapUs = PadReplugUs;
        }
        if (_loggedPadFailure) return;
        _loggedPadFailure = true;
        _events.Log($"pad submit failed: {e.GetType().Name}");
    }

    // =====================================================================================
    // watchdog
    // =====================================================================================

    /// <summary>Watchdog tick (every WATCHDOG_TICK_MS): silence release, session drop, pending expiry, pairing timers, 1 Hz HOST_STATUS.</summary>
    public void OnTick(long nowUs)
    {
        using (Lock(ByWatchdog))
        {
            if (_linkTestUntilUs != long.MinValue && nowUs >= _linkTestUntilUs) SetLinkTest(0, "time is up");
            if (_sessions.Active is { } active) CheckSilence(active, nowUs);
            StepHeldInput(nowUs);
            _sessions.ExpirePending(nowUs);
            if (_pairing.Tick(nowUs)) _events.StateChanged();
            StepPadPlug(nowUs);
            SendPendingRumble(nowUs, repeat: true);
            var a = _sessions.Active;
            StepCapture(a, nowUs);
            StepStatusSecond(a, nowUs);
            _watchdogIdle = a == null && _sessions.Pending.Count == 0 && !_pairing.Busy(nowUs) && _qr == null &&
                _linkTestUntilUs == long.MinValue && !_capture.On && !_injectFailed && !_padHeld && !_padBusy && HeldCount() == 0;
        }
    }

    /// <summary>A quiet phone: everything held is let go after <see cref="ReleaseTimeoutUs"/>, the session ends after <see cref="SessionTimeoutUs"/>.</summary>
    private void CheckSilence(HostSession a, long nowUs)
    {
        long silent = nowUs - a.LastRxUs;
        if (silent >= SessionTimeoutUs)
        {
            _events.Log($"session with '{a.PhoneName}' timed out");
            EndActive(hostByeReason: null, why: "timed out");
            return;
        }
        if (silent < ReleaseTimeoutUs || _releasedForSilence) return;
        _releasedForSilence = true;
        _hasPending = false;
        Rec?.ReleasedForSilence(HeldCount(), nowUs);
        ReleaseAllLocked();
        _events.StateChanged();
    }

    /// <summary>What held keys and buttons need between STATEs: dropped ups again, key repeat, the pad's gyro at rest, a burst's held pad button let go.</summary>
    private void StepHeldInput(long nowUs)
    {
        // Ups Windows dropped are sent again as soon as it takes input.
        if (_injectFailed && !Blocked) ResyncAfterBlock();
        // Held volume keys repeat, as a keyboard's do.
        if (!_paused && !Blocked)
        {
            int r = _keyRepeat.Due(_injectedKeys, nowUs, _inject);
            if (r > 0 && !_keyMouse.Inject(_inject.AsSpan(0, r))) InjectFailed();
        }
        // A lost stop (or the phone gone quiet): the pad's gyro comes to rest.
        if (PadTakesMotion && _ds4Motion.IsStale(nowUs)) SubmitMotion(_ds4Motion.Rest(_motionOut, nowUs));
        // A pad button held from a burst is let go even when no STATE follows.
        if (_padHeld && nowUs >= _padHoldUntilUs && !_hasPending && !_paused && !_locked) SubmitPad(_pending, nowUs);
    }

    /// <summary>
    /// A pad lost underneath is plugged again on the pad thread: at once, then after 1, 2, 4, 8 and every 10 s while
    /// that fails. No session for a long while: the pad is unplugged until the next one.
    /// </summary>
    private void StepPadPlug(long nowUs)
    {
        if (_padLost && !_padBusy)
        {
            if (_padWant == OutputMode.None || _pad.Plugged == _padWant) _padLost = false;
            else if (nowUs >= _padReplugAtUs)
            {
                if (_padReplugAtUs == long.MinValue) _events.Log($"{_padWant} pad was lost; plugging it again");
                _padReplugAtUs = nowUs + _padReplugGapUs;
                _padReplugGapUs = Math.Min(_padReplugGapUs * 2, PadReplugMaxUs);
                RequestPad(_padWant);
            }
        }
        if (_sessions.Active == null && _padWant != OutputMode.None && nowUs - _padIdleFromUs >= PadIdleUnplugUs)
        {
            _events.Log("no session for 5 minutes: pad unplugged");
            RequestPad(OutputMode.None);
        }
    }

    /// <summary>"Press a key": what this PC's keys and controller did goes to the phone; it stops without a session or when it runs out.</summary>
    private void StepCapture(HostSession? a, long nowUs)
    {
        if (!_capture.On) return;
        if (a == null || _capture.Expired(nowUs))
        {
            StopCapture();
            return;
        }
        int n = _capture.Tick(_keyListener, _pcPad, nowUs, _capturedPlain);
        if (n > 0) a.SendSealed(PacketType.Captured, _capturedPlain.AsSpan(0, n), _sender);
    }

    /// <summary>
    /// On each whole second of the clock (not a second after the last STATUS): the link's seconds then fall on the
    /// grid the overlays' 60 s graphs share (SecondGrid), so a link second lines up with the game's frames and the
    /// PC's load of that second. A STATUS sent for a change in between doesn't move it.
    /// </summary>
    private void StepStatusSecond(HostSession? a, long nowUs)
    {
        long statusSecond = nowUs / StatusIntervalUs;
        if (a == null || statusSecond == _statusSecond) return;
        _statusSecond = statusSecond;
        _stats.Roll();
        Rec?.Second(_stats, nowUs);
        SendStatus(a, nowUs);
        if (Debug.Enabled) Debug.SecondTick(DebugLinkLine(), nowUs);
    }

    /// <summary>The PC keyboard layout's key labels from the watchdog's probe; sent with every HOST_STATUS, at once when they change.</summary>
    public void SetKeyLabels(KeyLabels? labels)
    {
        using (Lock(ByProbes))
        {
            if (labels == null || labels.SameAs(_keyLabels)) return;
            _keyLabels = labels;
            DebugTrace.SetLayout(labels);
            if (_sessions.Active is { } a) SendStatus(a, _clock.NowUs);
        }
    }

    /// <summary>Environment flags from the watchdog's probes (taken outside the lock).</summary>
    public void SetEnvironment(bool elevatedForeground, bool networkPublic)
    {
        using (Lock(ByProbes))
        {
            if (elevatedForeground == _elevatedForeground && networkPublic == _networkPublic) return;
            bool wasBlocked = Blocked;
            _elevatedForeground = elevatedForeground;
            _networkPublic = networkPublic;
            if (wasBlocked && !Blocked) ResyncAfterBlock();
            _events.StateChanged();
        }
    }

    /// <summary>The PC's setup bits from the watchdog's probe (<see cref="HostStatusFlags2.SetupMask"/>); sent with the next HOST_STATUS.</summary>
    public void SetPcSetup(byte bits)
    {
        bits &= HostStatusFlags2.SetupMask;
        using (Lock(ByProbes)) _pcSetup = bits;
    }

    /// <summary>The injected held set and its version, for the held-keys marker. Read without the engine lock.</summary>
    public int HeldSnapshot(Span<byte> keys, out byte mouseButtons) => _injected.Read(keys, out mouseButtons);

    /// <summary>
    /// Returns the settings as JSON if they changed (written by the caller). The JSON is made after the engine
    /// lock is let go, so a slow serialization never holds up input: a change made meanwhile marks them changed
    /// again and is saved on the next call, and one that trips the serializer (a list changed under it) is retried then.
    /// </summary>
    public string? TakeDirtySettings()
    {
        using (Lock(BySettings))
        {
            if (!_settingsDirty) return null;
            _settingsDirty = false;
        }
        try
        {
            return SettingsStore.Serialize(_settings);
        }
        catch (Exception e) when (e is not OutOfMemoryException)
        {
            MarkSettingsDirty();
            return null;
        }
    }

    /// <summary>A write of what <see cref="TakeDirtySettings"/> returned failed: it is written again later.</summary>
    public void MarkSettingsDirty()
    {
        using (Lock(BySettings)) _settingsDirty = true;
    }

    // =====================================================================================
    // UI commands
    // =====================================================================================

    public void AnswerPair(uint attemptId, bool allow)
    {
        using (Lock(ByUi))
        {
            _pairing.Answer(attemptId, allow, _clock.NowUs);
            _events.StateChanged();
        }
    }

    /// <summary>
    /// Shows a QR code: returns its one-time token (null without a host key). The first phone that
    /// sends KEY_ENROLL with it is authorized: <paramref name="save"/> writes its key file and
    /// returns the path, or null when that failed. Lasts <see cref="Wire.QrPairingS"/> or until
    /// <see cref="CloseQrPairing"/>; opening again replaces the token.
    /// </summary>
    public byte[]? OpenQrPairing(Func<PubKeyFile, string?> save)
    {
        using (Lock(ByUi))
        {
            if (_hostKey == null) return null;
            _qr?.Clear();
            var token = QrPairing.NewToken();
            _qr = new QrSession(token, QrPairing.TokenId(token), _clock.NowUs + Wire.QrPairingS * 1_000_000L, save);
            _issuedTokenIds[_issuedNext] = _qr.TokenId;
            _issuedNext = (_issuedNext + 1) % _issuedTokenIds.Length;
            _events.StateChanged();
            return token;
        }
    }

    public void CloseQrPairing()
    {
        using (Lock(ByUi))
        {
            _qr?.Clear();
            _qr = null;
            _events.StateChanged();
        }
    }

    /// <summary>
    /// The host key, when it could not be read at start-up (host.key held by another program) and a later
    /// try got it: key file and QR code pairing start working. Ignored once there is a key.
    /// </summary>
    public bool SetHostKey(P256 key)
    {
        using (Lock(ByUi))
        {
            if (_hostKey != null) return false;
            _hostKeyId = KeyPairing.KeyId(key.PublicKey);
            _hostKeyFingerprint = KeyPairing.Fingerprint(key.PublicKey);
            _hostKey = key;
            _events.StateChanged();
            return true;
        }
    }

    /// <summary>This host's public key, for the QR code (null without key pairing).</summary>
    public byte[]? HostPublicKey => _hostKey?.PublicKey;

    public void OpenPairingWindow()
    {
        using (Lock(ByUi))
        {
            _pairing.Open(_clock.NowUs);
            _events.StateChanged();
        }
    }

    public void ClosePairingWindow()
    {
        using (Lock(ByUi))
        {
            _pairing.Close();
            _events.StateChanged();
        }
    }

    public void SetOutputMode(OutputMode mode)
    {
        using (Lock(ByUi))
        {
            if (mode == _settings.OutputMode) return;
            ReleaseAllLocked();
            _settings.OutputMode = mode;
            _settingsDirty = true;
            // The old pad goes and, with a session, the new one comes, on the pad thread: the menu never waits.
            if (_sessions.Active != null) PlugPad();
            else RequestPad(OutputMode.None);
            _events.StateChanged();
        }
    }

    /// <summary>"Start with Windows" preference; the caller updates the HKCU Run entry.</summary>
    public void SetStartWithWindows(bool enabled)
    {
        using (Lock(ByUi))
        {
            if (enabled == _settings.StartWithWindows) return;
            _settings.StartWithWindows = enabled;
            _settingsDirty = true;
        }
    }

    /// <summary>"Catch-up time" (ms; 0 = off): the longest a lost or late stretch of mouse motion is spread over.</summary>
    public void SetCatchUpMs(int ms)
    {
        using (Lock(ByUi))
        {
            ms = HostSettings.ClampCatchUpMs(ms);
            if (ms == _settings.CatchUpMs) return;
            _settings.CatchUpMs = ms;
            _catchUp.MaxUs = ms * 1000L;
            _settingsDirty = true;
        }
    }

    /// <summary>
    /// Diagnostics' delivery probe on Windows: told each mouse move's hand-off start (Stopwatch ticks) and size, under the
    /// engine lock on the input path, so it must only store numbers. Null while Diagnostics is off.
    /// </summary>
    public Action<long, int, int>? MoveSent { get; set; }

    /// <summary>
    /// "Use input driver" (Performance): saves it and lets <paramref name="apply"/> switch the keyboard and mouse route, under
    /// the engine lock and after letting go of every key and button on the route it leaves; the next STATE presses what is
    /// held again on the new one.
    /// </summary>
    public void SetUseInputDriver(bool on, Action<bool> apply)
    {
        using (Lock(ByUi))
        {
            if (on != _settings.UseInputDriver)
            {
                _settings.UseInputDriver = on;
                _settingsDirty = true;
            }
            ChangeKeyMouseRouteLocked(() => apply(on), on ? "Use input driver on" : "Use input driver off");
        }
    }

    /// <summary>Changes the keyboard and mouse route (the input driver found or lost) under the engine lock, letting go of everything first.</summary>
    public void ChangeKeyMouseRoute(Action change, string why)
    {
        using (Lock(ByUi))
        {
            ChangeKeyMouseRouteLocked(change, why);
        }
    }

    private void ChangeKeyMouseRouteLocked(Action change, string why)
    {
        bool delivered = true;
        while (InputDiff.AnyHeld(_injectedKeys, _injectedMouse))
        {
            int n = InputDiff.ReleaseAll(_injectedKeys, ref _injectedMouse, _releaseEvents);
            if (n > 0) delivered &= _keyMouse.Inject(_releaseEvents.AsSpan(0, n));
            _heldVersion++;
        }
        if (!delivered) _events.Log("keys and mouse: letting go before the route change didn't all arrive");
        change();
        _events.Log($"keys and mouse: {why}");
        _events.StateChanged();
    }

    /// <summary>What a left click on the tray icon does; the tray reads it from <see cref="Settings"/>.</summary>
    public void SetTrayClick(TrayClickAction action)
    {
        using (Lock(ByUi))
        {
            if (action == _settings.TrayClick) return;
            _settings.TrayClick = action;
            _settingsDirty = true;
        }
    }

    public void SetUsbDirect(bool on)
    {
        using (Lock(ByUi))
        {
            if (on == _settings.UsbDirect) return;
            _settings.UsbDirect = on;
            _settingsDirty = true;
            // Tell the phone at once (HOST_STATUS UsbDirect): turned on, it tries the cable now.
            if (_sessions.Active is { } a) SendStatus(a, _clock.NowUs);
        }
    }

    /// <summary>
    /// Replaces the pad sink (e.g. "Retry driver" after installing ViGEmBus). The engine owns the old one:
    /// the pad thread unplugs and disposes it.
    /// </summary>
    public void SetPadSink(IPadSink pad)
    {
        using (Lock(ByUi))
        {
            _pad.Rumble -= OnRumble;
            _padRetired.Add(_pad);
            _pad = pad;
            _pad.Rumble += OnRumble;
            _padFrameValid = false;
            RequestPad(_sessions.Active != null ? _settings.OutputMode : OutputMode.None);
            _events.StateChanged();
        }
    }

    /// <summary>"Pause input": releases everything; STATEs keep updating the baseline but inject nothing.</summary>
    /// <summary>The connected phone's address as the PC sees it (loopback over the direct USB cable), or null.</summary>
    public System.Net.IPAddress? PhoneAddress()
    {
        using (Lock(ByUi))
        {
            if (_sessions.Active is not { } a) return null;
            try
            {
                return ((System.Net.IPEndPoint)new System.Net.IPEndPoint(System.Net.IPAddress.Any, 0).Create(a.Endpoint)).Address;
            }
            catch (Exception)
            {
                return null;
            }
        }
    }

    /// <summary>
    /// Buzzes and beeps the connected phone once (a Performance record started or ended), whatever the output mode. Sent
    /// twice against a lost packet; the phone plays one buzz per second at most.
    /// </summary>
    public void Buzz()
    {
        using (Lock(ByUi))
        {
            var a = _sessions.Active;
            if (a == null) return;
            Span<byte> p = stackalloc byte[Wire.RumblePlain];
            WireCodec.EncodeRumble(new Rumble(0, 0, RumblePattern.Buzz), p);
            for (int i = 0; i < 2; i++) a.SendSealed(PacketType.Rumble, p, _sender);
        }
    }

    private readonly byte[] _keepAwakePlain = new byte[Wire.KeepAwakePlain];

    /// <summary>
    /// Sends KEEP_AWAKE to the active session (the keep-awake thread, every <see cref="Wire.KeepAwakeMs"/>): a Wi-Fi
    /// client in power save wakes only at each beacon, so without it the phone's packets arrive in 100 ms batches while
    /// it sends little. Skipped over USB, Ethernet and loopback, and where the PC's own adapter toward the phone is no
    /// Wi-Fi client (a cable to the router, or the PC's Mobile hotspot): no radio of the PC sleeps there, and the phone
    /// would only be kept awake for nothing. Takes no engine lock, so it never holds up input: a session dropped
    /// meanwhile just ignores the send.
    /// </summary>
    public bool KeepAwake()
    {
        var a = _sessions.Active;
        if (a == null || !a.Promoted || !KeepAwakeWanted(_stats.LastLinkInfo, a.Endpoint, PcWifiClientFor(a.Endpoint))) return false;
        a.SendSealed(PacketType.KeepAwake, _keepAwakePlain, _sender);
        return true;
    }

    /// <summary>How long the keep-awake thread rests while no KEEP_AWAKE is wanted (also the catch for a missed wake).</summary>
    public const int KeepAwakeIdleWaitMs = 1000;
    /// <summary>How often the watchdog ticks while <see cref="WatchdogIdle"/>.</summary>
    public const int WatchdogIdleTickMs = 250;
    private readonly ManualResetEventSlim _keepAwakeWake = new(false), _tickWake = new(false);
    private volatile bool _watchdogIdle;

    /// <summary>
    /// The keep-awake thread's rest after <see cref="KeepAwake"/> sent nothing: no 100 Hz timer while no phone is
    /// connected, or over a wire. Woken when a session starts or a LINK_INFO comes; else it looks again after
    /// <see cref="KeepAwakeIdleWaitMs"/>.
    /// </summary>
    public void RestKeepAwake()
    {
        _keepAwakeWake.Reset();
        var a = _sessions.Active;
        if (a != null && a.Promoted && KeepAwakeWanted(_stats.LastLinkInfo, a.Endpoint, PcWifiClientFor(a.Endpoint))) return;
        _keepAwakeWake.Wait(KeepAwakeIdleWaitMs);
    }

    /// <summary>
    /// Nothing on the PC needs the watchdog's 50 ms tick: no session, pending session, pairing or QR code, Link test,
    /// "Press a key", held input or dropped ups. Set by each tick.
    /// </summary>
    public bool WatchdogIdle => _watchdogIdle;

    /// <summary>The watchdog's rest while <see cref="WatchdogIdle"/>, up to <see cref="WatchdogIdleTickMs"/>; a new session ends it at once.</summary>
    public void RestWatchdog()
    {
        _tickWake.Reset();
        if (!_watchdogIdle) return;
        _tickWake.Wait(WatchdogIdleTickMs);
    }

    /// <summary>Ends both rests (a session started, the link changed, or the threads stop).</summary>
    public void WakeTimers()
    {
        _watchdogIdle = false;
        _keepAwakeWake.Set();
        _tickWake.Set();
    }

    /// <summary>The PC's adapter toward the phone at an IPv4 address, as the watchdog's probe last found it.</summary>
    private sealed record PcSide(uint Phone, bool WifiClient);
    private volatile PcSide? _pcSide;

    /// <summary>
    /// The PC's adapter on <paramref name="phone"/>'s subnet, from the watchdog's probe (every second; null: not found).
    /// It holds only for that address: a session from another address is "not known" again until the next probe.
    /// </summary>
    public void SetPcAdapter(System.Net.IPAddress? phone, Perf.PcAdapter? adapter)
    {
        PcSide? side = null;
        if (phone is { AddressFamily: AddressFamily.InterNetwork } && adapter != null)
        {
            Span<byte> b = stackalloc byte[4];
            if (phone.TryWriteBytes(b, out _)) side = new PcSide((uint)(b[0] << 24 | b[1] << 16 | b[2] << 8 | b[3]), adapter.Station);
        }
        bool wake = side is not { WifiClient: false } && _pcSide is { WifiClient: false };
        _pcSide = side;
        if (wake) _keepAwakeWake.Set();
    }

    /// <summary>Whether the PC reaches <paramref name="to"/> as a Wi-Fi client; null while not known for that address.</summary>
    private bool? PcWifiClientFor(SocketAddress to)
    {
        var p = _pcSide;
        if (p == null || to.Family != AddressFamily.InterNetwork || to.Size < 8) return null;
        return (uint)(to[4] << 24 | to[5] << 16 | to[6] << 8 | to[7]) == p.Phone ? p.WifiClient : null;
    }

    /// <summary>
    /// False over a wire (the phone's LINK_INFO says USB or Ethernet), loopback (USB direct), or when the PC's own adapter
    /// toward the phone is known to be no Wi-Fi client (<paramref name="pcWifiClient"/> false: a cable, or the PC's
    /// hotspot); true otherwise, also before the first LINK_INFO and while the PC's adapter isn't known.
    /// </summary>
    public static bool KeepAwakeWanted(LinkInfo? link, SocketAddress to, bool? pcWifiClient = null)
    {
        if (pcWifiClient == false) return false;
        if (link is { } l && ((l.Flags & (LinkInfoFlags.Usb | LinkInfoFlags.Ethernet)) != 0 ||
            l.Path is LinkPath.UsbTether or LinkPath.UsbDirect or LinkPath.Ethernet)) return false;
        return !IsLoopback(to);
    }

    private static bool IsLoopback(SocketAddress a)
    {
        if (a.Family == AddressFamily.InterNetwork) return a.Size >= 8 && a[4] == 127;
        if (a.Family != AddressFamily.InterNetworkV6 || a.Size < 24) return false;
        // ::1, or ::ffff:127.x.x.x
        for (int i = 8; i < 18; i++) if (a[i] != 0) return false;
        if (a[18] == 0 && a[19] == 0) { for (int i = 20; i < 23; i++) if (a[i] != 0) return false; return a[23] == 1; }
        return a[18] == 0xFF && a[19] == 0xFF && a[20] == 127;
    }

    public void SetPaused(bool paused)
    {
        using (Lock(ByUi))
        {
            if (paused == _paused) return;
            _paused = paused;
            if (paused) ReleaseAllLocked();
            _events.StateChanged();
        }
    }

    /// <summary>Workstation locked or suspending: behaves like Pause and is reported as INPUT_PAUSED.</summary>
    public void SetLocked(bool locked)
    {
        using (Lock(ByUi))
        {
            if (locked == _locked) return;
            bool wasBlocked = Blocked;
            _locked = locked;
            if (locked) ReleaseAllLocked();
            else if (wasBlocked && !Blocked) ResyncAfterBlock();
            _events.StateChanged();
        }
    }

    /// <summary>
    /// The companion's overlays show the phone's pose: HOST_STATUS asks the phone for its pose, layout and presses (told
    /// at once), with its compass readings and each gyro sample when they want those, and they go into the overlay ring
    /// (<see cref="OverlayHost"/>). Off: the phone stops sending them.
    /// </summary>
    public void SetOverlay(bool on, bool compass = false, bool samples = false, bool keys = false)
    {
        using (Lock(ByUi))
        {
            compass &= on;
            samples &= on;
            keys &= on;
            if (keys != _overlayKeys)
            {
                // TEST_MODE carries it (HOST_STATUS has no room): told at once, an "off" a few times.
                _overlayKeys = keys;
                _testModeOffRepeats = TestModeFlagsNow() == 0 ? 3 : 0;
                if (_sessions.Active is { } k) SendTestMode(k);
            }
            if (on == _overlayOn && compass == _overlayCompass && samples == _overlaySamples) return;
            if (on != _overlayOn)
            {
                _overlayInbox.Mark(OverlayInbox.Kind.Clear, _clock.NowUs, flag: !on);
                _overlayQueued = true;
            }
            _overlayOn = on;
            _overlayCompass = compass;
            _overlaySamples = samples;
            if (_sessions.Active is { } a) SendStatus(a, _clock.NowUs);
        }
    }

    /// <summary>
    /// "Measure buttons": the phone sends PRESS_TIME for each press and release (told at once), and
    /// <see cref="PressLatencyNow"/> has the newest presses. Off: the phone stops and they are forgotten.
    /// </summary>
    public void SetMeasureButtons(bool on)
    {
        using (Lock(ByUi))
        {
            if (on == MeasuringButtons) return;
            _settings.MeasureButtons = on;
            _settingsDirty = true;
            _press.Reset();
            _testModeOffRepeats = TestModeFlagsNow() == 0 ? 3 : 0;
            if (_sessions.Active is { } a) SendTestMode(a);
        }
    }

    /// <summary>Where PHONE_STATS go (the Performance monitor's), or null.</summary>
    public Perf.PhoneTimeline? PhoneTimeline { get; set; }

    /// <summary>PHONE_STATS on the engine's clock: its end is placed by the phone's time when the clock offset is known, so a late report keeps its second.</summary>
    private Perf.PhoneSecond ToPhoneSecond(in PhoneStats p, long nowUs)
    {
        long at = nowUs;
        if (_stats.LastLinkInfo != null)
        {
            // How long ago the phone ended that second (its clock's low 32 bits wrap every ~71 min).
            uint age = unchecked((uint)(nowUs - ClockOffsetUs) - p.TimeUs);
            if (age < 10_000_000) at = nowUs - age;
        }
        if (p.RttTypUs > 0) _stats.PhoneRttTypUs = p.RttTypUs;
        return new Perf.PhoneSecond(at, p.States, p.Packets, p.Failed, p.SlowSends, p.SendMaxUs / 1000f, p.WakeLateMaxUs / 1000f,
            p.StateGapMaxUs / 1000f, p.PhoneTxPackets)
        {
            RttMinMs = p.RttMinUs >= 0 ? p.RttMinUs / 1000f : -1,
            RttTypMs = p.RttTypUs >= 0 ? p.RttTypUs / 1000f : -1,
            DriftPpm = p.DriftPpb / 1000f,
            Pings = p.Pings,
            Battery = p.Setup.BatteryPct,
            SetupFlags = p.Setup.Flags,
            TempDeciC = p.Setup.TempDeciC,
            Thermal = p.Setup.Thermal,
            UsbVendor = p.Setup.UsbVendor,
            UsbProduct = p.Setup.UsbProduct,
            WifiStandard = p.Setup.WifiStandard,
        };
    }

    /// <summary>A Link test runs (<see cref="SetLinkTest"/>).</summary>
    public bool LinkTesting
    {
        get { using (Lock(ByUi)) return _linkTestUntilUs != long.MinValue; }
    }

    /// <summary>
    /// Starts a Link test for <paramref name="seconds"/> (0 stops one): the phone sends fake moving
    /// input at its full rate, which the input log counts like real input but which is never injected.
    /// </summary>
    public void SetLinkTest(int seconds, string why = "")
    {
        using (Lock(ByUi))
        {
            long now = _clock.NowUs;
            bool was = _linkTestUntilUs != long.MinValue;
            bool recWas = RecOn, wasWriting = Writing;
            Volatile.Write(ref _linkTestUntilUs, seconds > 0 ? now + Math.Min(seconds, 3600) * 1_000_000L : long.MinValue);
            if (was != (seconds > 0)) RecorderSwitched(recWas, wasWriting, seconds > 0 ? "link test started" : "link test ended");
            if (seconds > 0)
            {
                _events.Log($"link test started for {Math.Min(seconds, 3600)} s" + (why.Length > 0 ? $" ({why})" : ""));
                Rec?.Note("link test", $"started for {Math.Min(seconds, 3600)} s", now);
            }
            else if (was)
            {
                _events.Log("link test stopped" + (why.Length > 0 ? $" ({why})" : ""));
                Rec?.Note("link test", "stopped", now);
            }
            else return;
            _testModeOffRepeats = TestModeFlagsNow() == 0 ? 3 : 0;
            if (_sessions.Active is { } a) SendTestMode(a);
        }
    }

    /// <summary>"Measure buttons": the middle of the last presses (total and the phone's part, µs), how many, and the newest; null while off or before any.</summary>
    public ButtonLatency? PressLatencyNow()
    {
        using (Lock(ByUi))
        {
            if (!MeasuringButtons || _press.Median() is not { } m) return null;
            return new ButtonLatency(m.TotalUs, m.PhoneUs, _press.Count, _press.LastTotalUs);
        }
    }

    private long ClockOffsetUs => _stats.LastLinkInfo?.ClockOffsetUs ?? 0;

    /// <summary>Release-all for external triggers (session switch, suspend, exit).</summary>
    public void ReleaseAll()
    {
        using (Lock(ByUi)) ReleaseAllLocked();
    }

    public bool Forget(byte[] phoneId)
    {
        using (Lock(ByUi))
        {
            var hex = Convert.ToHexString(phoneId);
            if (!_phones.Remove(hex, out var entry)) return false;
            CryptographicOperations.ZeroMemory(entry.PairKey);
            _settings.PairedPhones.RemoveAll(p => p.PhoneId.AsSpan().SequenceEqual(phoneId));
            _settingsDirty = true;
            _phoneList = null;
            _sessions.RemovePending(phoneId);
            if (_sessions.Active is { } a && a.SamePhone(phoneId)) EndActive(HostByeReason.Forgotten);
            ForgotPadPhone(phoneId);
            _events.StateChanged();
            return true;
        }
    }

    /// <summary>
    /// The phone keys in authorized_phones (from the folder watcher). New keys are paired at once;
    /// a phone whose file is gone is dropped, live session included.
    /// </summary>
    public void SetAuthorizedPhones(IReadOnlyList<AuthorizedPhone> phones) => SetAuthorizedPhones(phones, null, null);

    /// <param name="prePublicKey">A key whose secrets <paramref name="pre"/> were worked out before the lock (a QR
    /// enrolment), so its ECDH never runs under it; taken over, or wiped when not needed.</param>
    private void SetAuthorizedPhones(IReadOnlyList<AuthorizedPhone> phones, byte[]? prePublicKey, (byte[] PhoneId, byte[] PairKey)? pre)
    {
        using (Lock(ByUi))
        {
            try
            {
                SetAuthorizedPhonesLocked(phones, prePublicKey, ref pre);
            }
            finally
            {
                if (pre is { } unused) CryptographicOperations.ZeroMemory(unused.PairKey);
            }
        }
    }

    private void SetAuthorizedPhonesLocked(IReadOnlyList<AuthorizedPhone> phones, byte[]? prePublicKey, ref (byte[] PhoneId, byte[] PairKey)? pre)
    {
        {
            if (_hostKey == null) return;
            _authorizedList = phones;
            var next = new Dictionary<string, KeyPhone>();
            // Known keys need no ECDH again.
            var known = new Dictionary<string, KeyPhone>();
            foreach (var kp in _keyPhones.Values) known[Convert.ToHexString(kp.PublicKey)] = kp;
            _authorizedKeyIds.Clear();
            foreach (var p in phones)
            {
                var keyId = KeyPairing.KeyId(p.Key.PublicKey);
                _authorizedKeyIds.Add(Convert.ToHexString(keyId));
                var name = p.Key.Name.Length > 0 ? p.Key.Name : Path.GetFileNameWithoutExtension(p.File);
                if (known.TryGetValue(Convert.ToHexString(p.Key.PublicKey), out var old))
                {
                    // Same key: keep the array sessions may still hold, take the (maybe renamed) file.
                    next.TryAdd(Convert.ToHexString(old.PhoneId), new KeyPhone(p.File, name, old.PhoneId, old.PairKey, old.Fingerprint, old.KeyId, old.PublicKey) { LastSeenUtc = old.LastSeenUtc });
                    continue;
                }
                byte[] id, pairKey;
                if (pre is { } done && prePublicKey != null && prePublicKey.AsSpan().SequenceEqual(p.Key.PublicKey))
                {
                    (id, pairKey) = done;
                    pre = null; // taken over
                }
                else (id, pairKey) = KeyPairing.HostSecrets(_hostKey, p.Key.PublicKey);
                var hex = Convert.ToHexString(id);
                if (next.ContainsKey(hex))
                {
                    CryptographicOperations.ZeroMemory(pairKey); // the same key in two files
                    continue;
                }
                next[hex] = new KeyPhone(p.File, name, id, pairKey, p.Key.Fingerprint, keyId, p.Key.PublicKey) { LastSeenUtc = DateTime.MinValue };
            }
            foreach (var (hex, old) in _keyPhones)
            {
                if (next.ContainsKey(hex)) continue;
                _events.Log($"key of '{old.Name}' removed; phone no longer authorized");
                _sessions.RemovePending(old.PhoneId);
                if (_sessions.Active is { } a && a.SamePhone(old.PhoneId)) EndActive(HostByeReason.Forgotten);
                ForgotPadPhone(old.PhoneId);
                CryptographicOperations.ZeroMemory(old.PairKey);
            }
            foreach (var (hex, kp) in next)
            {
                if (!_keyPhones.ContainsKey(hex)) _events.Log($"authorized '{kp.Name}' by key {kp.Fingerprint}");
            }
            _keyPhones.Clear();
            foreach (var (hex, kp) in next) _keyPhones[hex] = kp;
            _phoneList = null;
            _events.StateChanged();
        }
    }

    /// <summary>Exit: release-all, then HOST_BYE(EXIT) and unplug (waits up to 5 s for the pad thread).</summary>
    public void Shutdown()
    {
        using (Lock(ByUi))
        {
            ReleaseAllLocked();
            if (_sessions.Active != null) EndActive(HostByeReason.Exit);
            RequestPad(OutputMode.None);
        }
        _padIdle.Wait(TimeSpan.FromSeconds(5));
    }

    /// <summary>A session is active. Read without the engine lock, so cheap enough for every overlay frame, unlike <see cref="Snapshot"/>.</summary>
    public bool Connected => _held.Connected;

    /// <summary>
    /// What the tray and the main window show. The lock is held only to copy plain values; the paired phones list
    /// is kept ready (made again only when a phone is paired, forgotten or seen) and the record is made after.
    /// </summary>
    public HostSnapshot Snapshot()
    {
        string? phoneName;
        bool connected, silent, driverOk, plugged, paused, blocked, networkPublic, anyDatagram, dualSenseOk, padGyro;
        OutputMode mode;
        int pairingS, qrS;
        (uint, string, string)? prompt;
        ushort rx, loss;
        uint p50, p99, jitter;
        LinkInfo? link;
        IReadOnlyList<PairedPhoneInfo> phones;
        HostCounters counters;
        string? qrName;
        IPcPad pcPad;
        System.Net.SocketAddress? endpoint;
        using (Lock(ByUi))
        {
            long now = _clock.NowUs;
            var a = _sessions.Active;
            endpoint = a?.Endpoint; // a copy the session replaces (never changes) when the phone moves: read after the lock
            phoneName = a?.PhoneName;
            connected = a != null;
            silent = _releasedForSilence;
            mode = _settings.OutputMode;
            driverOk = _pad.DriverOk;
            plugged = PadOut != OutputMode.None;
            paused = _paused || _locked;
            blocked = _elevatedForeground || _injectFailed;
            networkPublic = _networkPublic;
            pairingS = _pairing.WindowRemainingS(now);
            prompt = _pairing.PromptInfo;
            (rx, loss, p50, p99, jitter) = (_stats.RxPerSec, _stats.LossPermille, _stats.LatP50Us, _stats.LatP99Us, _stats.JitterUs);
            link = _stats.LastLinkInfo;
            anyDatagram = _anyDatagram;
            phones = _phoneList ??= PairedPhoneList();
            counters = new HostCounters(_datagrams, _dropped, _badAuth, _states, _injections, _unknownUsages, _errors, _exceptions);
            qrS = _qr != null && now < _qr.ExpiresUs ? (int)((_qr.ExpiresUs - now + 999_999) / 1_000_000) : 0;
            qrName = _qr?.EnrolledName;
            padGyro = _padGyro.Enabled;
            pcPad = _pcPad;
            dualSenseOk = _pad.DualSenseOk;
        }
        return new HostSnapshot(
            phoneName, connected, silent, mode, driverOk, plugged, paused, blocked, networkPublic,
            pairingS, prompt, rx, loss, p50, p99, jitter, link, anyDatagram, phones, counters,
            _hostKeyFingerprint, qrS, qrName,
            padGyro ? pcPad.Name ?? "" : null,
            dualSenseOk,
            _capture.On,
            AddressText(endpoint));
    }

    /// <summary>The last endpoint <see cref="AddressText"/> turned into text, so a steady phone makes no new string.</summary>
    private volatile Tuple<System.Net.SocketAddress, string?>? _addressText;

    private string? AddressText(System.Net.SocketAddress? endpoint)
    {
        if (endpoint == null) return null;
        if (_addressText is { } last && ReferenceEquals(last.Item1, endpoint)) return last.Item2;
        string? text;
        try
        {
            text = ((System.Net.IPEndPoint)new System.Net.IPEndPoint(System.Net.IPAddress.Any, 0).Create(endpoint)).Address.ToString();
        }
        catch (Exception)
        {
            text = null;
        }
        _addressText = Tuple.Create(endpoint, text);
        return text;
    }

    /// <summary>The paired phones for <see cref="Snapshot"/>; null after a change, made again on the next one.</summary>
    private IReadOnlyList<PairedPhoneInfo>? _phoneList;

    private List<PairedPhoneInfo> PairedPhoneList()
    {
        var list = new List<PairedPhoneInfo>(_phones.Count + _keyPhones.Count);
        foreach (var p in _phones.Values) list.Add(new PairedPhoneInfo(p.Info.PhoneId, p.Info.Name, p.Info.LastSeenUtc));
        foreach (var k in _keyPhones.Values) list.Add(new PairedPhoneInfo(k.PhoneId, k.Name, k.LastSeenUtc, true, k.File, k.Fingerprint));
        return list;
    }

    // =====================================================================================
    // internals
    // =====================================================================================

    /// <summary>
    /// KEY_ENROLL: a phone scanned the QR code. Only the open token's holder gets an answer it can
    /// check; the first valid key is saved and authorized, and repeats of it are acked again. The
    /// phone also broadcasts it, so a token this PC never issued gets no answer at all: an
    /// unauthenticated refusal from another PC would end the real pairing.
    /// </summary>
    private void OnKeyEnroll(ReadOnlySpan<byte> d, KeyEnroll e, SocketAddress from, long nowUs)
    {
        var q = _qr;
        Span<byte> ack = stackalloc byte[Wire.KeyEnrollAckSize];
        if (_hostKey == null || q == null || nowUs >= q.ExpiresUs || !e.TokenId.AsSpan().SequenceEqual(q.TokenId))
        {
            _dropped++;
            // Without a host key no token was ever issued, so no NO_KEY either.
            if (!IssuedToken(e.TokenId) || !_errorLimiter.TryAcquire(from, nowUs)) return;
            WireCodec.EncodeKeyEnrollAck(e.ReqId, e.TokenId, EnrollStatus.Expired, default, default, ack);
            Reply(ack, from);
            return;
        }
        if (!QrPairing.CheckEnroll(d, q.Token) || !P256.IsValidPublic(e.PkP))
        {
            _badAuth++; // not from the QR code: silence
            return;
        }
        if (q.EnrolledKey == null)
        {
            // Saving the file and the ECDH stay off gp-rx and the lock (a slow disk or a virus scan would
            // freeze a playing phone's input); the phone resends KEY_ENROLL every 250 ms and gets OK once done.
            if (q.Saving) return;
            q.Saving = true;
            var key = new PubKeyFile(e.PkP, e.Name.Length > 0 ? e.Name : "Phone");
            if (EnrollWorker != null) EnrollWorker(() => SaveEnrolled(q, key));
            else new Thread(() => SaveEnrolled(q, key)) { IsBackground = true, Name = "gp-enroll" }.Start();
            if (q.EnrolledKey == null) return;
        }
        byte status = q.EnrolledKey.AsSpan().SequenceEqual(e.PkP) ? EnrollStatus.Ok : EnrollStatus.Used;
        WireCodec.EncodeKeyEnrollAck(e.ReqId, e.TokenId, status, q.Token, e.PkP, ack);
        Reply(ack, from);
    }

    /// <summary>The QR enrolment's worker: saves the phone's key file, then authorizes it.</summary>
    private void SaveEnrolled(QrSession q, PubKeyFile key)
    {
        string? file = null;
        string? failed = null;
        (byte[] PhoneId, byte[] PairKey)? secrets = null;
        try
        {
            file = q.Save(key);
            // The ECDH too, before the lock (the host key, once set, never changes).
            if (file != null && _hostKey is { } hostKey) secrets = KeyPairing.HostSecrets(hostKey, key.PublicKey);
        }
        catch (Exception ex)
        {
            // Off gp-rx nothing else would catch it, and an unhandled throw on a thread ends the process.
            failed = ex.GetType().Name;
        }
        using (Lock(ByUi))
        {
            q.Saving = false;
            if (failed != null) _events.Log($"could not save the key of '{key.Name}': {failed}");
            if (file == null || failed != null)
            {
                if (secrets is { } s) CryptographicOperations.ZeroMemory(s.PairKey);
                return; // the phone retries; nothing was authorized
            }
            q.EnrolledKey = key.PublicKey;
            q.EnrolledName = key.Name;
            _events.Log($"'{key.Name}' paired by QR code");
            SetAuthorizedPhones([.. _authorizedList.Where(a => !a.Key.PublicKey.AsSpan().SequenceEqual(key.PublicKey)), new AuthorizedPhone(file, key)],
                key.PublicKey, secrets);
        }
        _events.StateChanged();
    }

    private bool IssuedToken(ReadOnlySpan<byte> tokenId)
    {
        foreach (var t in _issuedTokenIds)
            if (t != null && tokenId.SequenceEqual(t)) return true;
        return false;
    }

    private void OnPaired(byte[] phoneId, string name, byte[] pairKey)
    {
        var hex = Convert.ToHexString(phoneId);
        _settings.PairedPhones.RemoveAll(p => p.PhoneId.AsSpan().SequenceEqual(phoneId));
        var now = DateTime.UtcNow;
        var info = new PairedPhone
        {
            PhoneId = phoneId,
            Name = name,
            ProtectedKey = _protector.Protect(pairKey),
            PairedUtc = now,
            LastSeenUtc = now,
        };
        _settings.PairedPhones.Add(info);
        _phones[hex] = (info, pairKey);
        _settingsDirty = true;
        _phoneList = null;
        _events.Log($"paired with '{name}'");
        _events.StateChanged();
    }

    private void EndActive(byte? hostByeReason, string why = "ended")
    {
        var a = _sessions.Active;
        if (a == null) return;
        Rec?.SessionEnded(hostByeReason == null ? why : $"{why} by the PC ({hostByeReason})", _clock.NowUs);
        ReleaseAllLocked();
        if (hostByeReason is { } r)
        {
            SendHostBye(a, r);
            RememberEnded(a.SessionId); // in-flight packets cross the HOST_BYE
        }
        _sessions.DropActive();
        StopCapture();
        StopPcPad();
        _padGyro.Enabled = false;
        _gate.Reset();
        _pcGyro.Reset();
        _overlayInbox.Mark(OverlayInbox.Kind.Clear, _clock.NowUs, flag: true);
        _overlayQueued = true;
        _ds4Motion.Reset();
        // The pad stays plugged, at rest (ReleaseAllLocked sent it neutral), so the game keeps its
        // controller; a session within PadIdleUnplugUs reuses it.
        _padIdleFromUs = _clock.NowUs;
        _hasPending = false;
        _releasedForSilence = false;
        _events.StateChanged();
    }

    /// <summary>Keys and mouse buttons injected and held now (a count only, for the input log).</summary>
    private int HeldCount()
    {
        int n = System.Numerics.BitOperations.PopCount(_injectedMouse);
        foreach (var b in _injectedKeys) n += System.Numerics.BitOperations.PopCount(b);
        return n;
    }

    private void ReleaseAllLocked()
    {
        _hasPending = false;
        _catchUp.Clear();
        _padHoldButtons = 0;
        _padHoldHat = StateFrame.HatCenter;
        _padHoldUntilUs = long.MinValue;
        _padHeld = false;
        _lastPendingButtons = 0;
        _lastPendingHat = StateFrame.HatCenter;
        Array.Fill(_padPressUs, long.MinValue);
        _hatPressUs = long.MinValue;
        Span<byte> held = stackalloc byte[StateFrame.KeyBitmapSize];
        _injectedKeys.CopyTo(held);
        byte heldMouse = _injectedMouse;
        bool delivered = true;
        while (InputDiff.AnyHeld(_injectedKeys, _injectedMouse))
        {
            int n = InputDiff.ReleaseAll(_injectedKeys, ref _injectedMouse, _releaseEvents);
            if (n > 0) delivered &= _keyMouse.Inject(_releaseEvents.AsSpan(0, n));
            _heldVersion++;
        }
        if (Blocked || !delivered)
        {
            for (int i = 0; i < held.Length; i++) _blockedUps[i] |= held[i];
            _blockedMouseUps |= heldMouse;
        }
        if (!delivered) InjectFailed();
        // Pad to neutral but stay plugged.
        switch (PadOut)
        {
            case OutputMode.Xbox360:
                if (!TrySubmit(X360Frame.Neutral)) break;
                _lastX360 = X360Frame.Neutral;
                _padFrameValid = true;
                break;
            case OutputMode.DualShock4:
            case OutputMode.DualSense:
                _ds4Motion.Reset();
                if (!TrySubmit(Ds4Frame.Neutral, _ds4Motion.Current)) break;
                _lastDs4 = Ds4Frame.Neutral;
                _padFrameValid = true;
                break;
        }
    }

    /// <summary>SendInput may be silently dropped: an elevated window is in front (UIPI) or the secure desktop is up.</summary>
    private bool Blocked => _elevatedForeground || _locked;

    private void InjectFailed()
    {
        if (_injectFailed) return;
        _injectFailed = true;
        _events.StateChanged();
    }

    private void NoteBlockedUps(ReadOnlySpan<byte> before, byte beforeMouse)
    {
        for (int i = 0; i < _injectedKeys.Length; i++) _blockedUps[i] |= (byte)(before[i] & ~_injectedKeys[i]);
        _blockedMouseUps |= (byte)(beforeMouse & ~_injectedMouse);
    }

    /// <summary>
    /// Input is deliverable again: re-sends the ups injected while it was blocked (for usages not
    /// held now), then re-sends downs for the held set, so the system key state matches ours.
    /// </summary>
    private void ResyncAfterBlock()
    {
        Span<byte> ups = stackalloc byte[StateFrame.KeyBitmapSize];
        for (int i = 0; i < ups.Length; i++) ups[i] = (byte)(_blockedUps[i] & ~_injectedKeys[i]);
        byte upsMouse = (byte)(_blockedMouseUps & ~_injectedMouse);
        Span<byte> retry = stackalloc byte[StateFrame.KeyBitmapSize];
        ups.CopyTo(retry);
        byte retryMouse = upsMouse;
        Array.Clear(_blockedUps);
        _blockedMouseUps = 0;
        bool wasFailed = _injectFailed;
        _injectFailed = false;
        bool delivered = true;
        while (InputDiff.AnyHeld(ups, upsMouse))
        {
            int n = InputDiff.ReleaseAll(ups, ref upsMouse, _releaseEvents);
            if (n > 0) delivered &= _keyMouse.Inject(_releaseEvents.AsSpan(0, n));
        }

        Span<byte> sent = stackalloc byte[StateFrame.KeyBitmapSize];
        byte sentMouse = 0;
        int unknown = 0;
        while (true)
        {
            int n = InputDiff.Diff(sent, _injectedKeys, ref sentMouse, _injectedMouse, 0, 0, 0, _inject, ref unknown);
            if (n == 0) break;
            delivered &= _keyMouse.Inject(_inject.AsSpan(0, n));
        }
        if (!delivered)
        {
            // Still dropped: try again later.
            for (int i = 0; i < retry.Length; i++) _blockedUps[i] |= retry[i];
            _blockedMouseUps |= retryMouse;
            _injectFailed = true;
        }
        if (wasFailed != _injectFailed) _events.StateChanged();
    }

    private void RememberEnded(uint sid)
    {
        _endedSids[_endedNext] = sid;
        _endedUntilUs[_endedNext] = _clock.NowUs + EndedSidQuietUs;
        _endedNext = (_endedNext + 1) % _endedSids.Length;
    }

    private bool RecentlyEnded(uint sid, long nowUs)
    {
        for (int i = 0; i < _endedSids.Length; i++)
            if (_endedSids[i] == sid && nowUs < _endedUntilUs[i]) return true;
        return false;
    }

    /// <summary>The driver the chosen output needs works (what the phone's "driver ok" flags say).</summary>
    /// <summary>The plugged pad has a gyro and accelerometer (DualShock 4 or DualSense).</summary>
    private bool PadTakesMotion => PadOut is OutputMode.DualShock4 or OutputMode.DualSense;

    /// <summary>The pad reports may go to: what is plugged, None while the pad thread plugs or unplugs it.</summary>
    private OutputMode PadOut => _padBusy ? OutputMode.None : _pad.Plugged;

    private bool PadDriverOk => _settings.OutputMode == OutputMode.DualSense ? _pad.DualSenseOk : _pad.DriverOk;

    /// <summary>
    /// A phone was forgotten: with no session up and that phone the last to use the pad, no one is coming
    /// back to it, so it is unplugged. Another phone's pad, kept for its reconnect, stays.
    /// </summary>
    private void ForgotPadPhone(byte[] phoneId)
    {
        if (_sessions.Active != null || _padPhoneId == null || !_padPhoneId.AsSpan().SequenceEqual(phoneId)) return;
        _padPhoneId = null;
        RequestPad(OutputMode.None);
    }

    /// <summary>A session starts: the pad of the output mode, reused when it is still plugged.</summary>
    private void PlugPad()
    {
        _padFrameValid = false;
        RequestPad(_settings.OutputMode);
    }

    /// <summary>
    /// Has the pad thread make the pad <paramref name="want"/> (None: unplugged). Returns at once; until the
    /// job is done <see cref="PadOut"/> is None, so STATEs go on with keys and mouse and skip the pad.
    /// </summary>
    private void RequestPad(OutputMode want)
    {
        if (want != OutputMode.None && !_pad.CanPlug(want)) want = OutputMode.None;
        _padWant = want;
        if (_padBusy) return; // the running job takes the new wish when it is done
        if (_pad.Plugged == want && _padRetired.Count == 0) return;
        _padBusy = true;
        _padFrameValid = false;
        _padIdle.Reset();
        if (PadWorker != null) PadWorker(PadJob);
        else new Thread(PadJob) { IsBackground = true, Name = "gp-pad" }.Start();
    }

    /// <summary>The pad thread: plugs or unplugs outside the lock until the pad is what was last asked for.</summary>
    private void PadJob()
    {
        // Run at once from inside the lock (tests): the caller goes on as with a plug done in place.
        bool inline = Monitor.IsEntered(_lock);
        IPadSink? pad = null;
        var want = OutputMode.None;
        string? failed = null;
        while (true)
        {
            IPadSink[] retired;
            using (Lock(ByPad))
            {
                if (failed != null) _events.Log(failed);
                failed = null;
                if (pad != null && pad == _pad && want == _padWant && _padRetired.Count == 0)
                {
                    PadJobDone(inline);
                    return;
                }
                retired = [.. _padRetired];
                _padRetired.Clear();
                pad = _pad;
                want = _padWant;
            }
            foreach (var r in retired)
            {
                try
                {
                    r.Unplug();
                    (r as IDisposable)?.Dispose();
                }
                catch (Exception e) when (e is not OutOfMemoryException)
                {
                    failed = $"old pad unplug failed: {e.GetType().Name}";
                }
            }
            try
            {
                if (want == OutputMode.None) pad.Unplug();
                else if (pad.Plugged != want && !pad.Plug(want)) failed = $"could not plug {want} pad";
            }
            catch (Exception e) when (e is not OutOfMemoryException)
            {
                failed = $"pad {(want == OutputMode.None ? "unplug" : "plug")} failed: {e.GetType().Name}";
            }
        }
    }

    /// <summary>Under the lock: the pad is what was asked for. A live session's pad gets its current frame and the phone hears of it.</summary>
    private void PadJobDone(bool inline)
    {
        _padBusy = false;
        _padFrameValid = false;
        _padIdle.Set();
        if (inline) return;
        if (_sessions.Active is { } a)
        {
            long now = _clock.NowUs;
            // The STATE already handled while plugging is sent now (a newer one waits for Flush).
            if (_hasStatePhone && !_hasPending && !_paused && !_locked && !_releasedForSilence) SubmitPad(_pending, now);
            SendStatus(a, now); // PAD_PLUGGED: the phone sends MOTION from now on
        }
        _events.StateChanged();
    }

    private byte[] Announce(Discover disc, long nowUs)
    {
        ushort flags = 0;
        if (_pairing.IsOpen(nowUs)) flags |= AnnounceFlags.PairingOpen;
        if (PadDriverOk) flags |= AnnounceFlags.VigemOk;
        if (_phones.ContainsKey(Convert.ToHexString(disc.PhoneId)) || _keyPhones.ContainsKey(Convert.ToHexString(disc.PhoneId)))
            flags |= AnnounceFlags.PairedWithYou;
        if (_hostKeyId != null && disc.HostKeyId is { } hk && hk.AsSpan().SequenceEqual(_hostKeyId)) flags |= AnnounceFlags.KeyMatch;
        if (disc.PhoneKeyId is { } pk && pk.AsSpan().ContainsAnyExcept((byte)0) && _authorizedKeyIds.Contains(Convert.ToHexString(pk)))
            flags |= AnnounceFlags.KnowsYourKey;
        if (_sessions.Active is { } a && !IsSessionPhone(a, disc)) flags |= AnnounceFlags.Busy;
        var b = new byte[Wire.AnnounceSize];
        WireCodec.EncodeAnnounce(new Announce(disc.ReqId, _settings.HostId, flags, _settings.HostName), b);
        return b;
    }

    /// <summary>
    /// The DISCOVER comes from the phone holding <paramref name="a"/>: the session's phone id (a code
    /// session, or a key session's own flow), or for a key session the phone's key id next to its store id.
    /// </summary>
    private bool IsSessionPhone(HostSession a, Discover disc)
    {
        if (a.SamePhone(disc.PhoneId)) return true;
        return disc.PhoneKeyId is { } k && _keyPhones.TryGetValue(Convert.ToHexString(a.PhoneId), out var kp)
            && k.AsSpan().SequenceEqual(kp.KeyId);
    }

    private void ReplyPairing(int n, SocketAddress to)
    {
        if (n > 0) Reply(_reply.AsSpan(0, n), to);
        _events.StateChanged();
    }

    private void Reply(ReadOnlySpan<byte> datagram, SocketAddress to) => _sender?.Send(datagram, to);

    /// <summary>Advisory ERROR: only for requests of at least 16 bytes, 10/s per IP and 50/s overall.</summary>
    private void SendError(ushort code, int requestLength, SocketAddress to, long nowUs)
    {
        if (requestLength < Wire.ErrorSize || !_errorLimiter.TryAcquire(to, nowUs)) return;
        Span<byte> b = stackalloc byte[Wire.ErrorSize];
        WireCodec.EncodeError(new ErrorPacket(code, Wire.Version), b);
        _errors++;
        Reply(b, to);
    }

    private void SendPong(HostSession s, ReadOnlySpan<byte> plain, long recvUs)
    {
        var ping = WireCodec.DecodePing(plain);
        Span<byte> p = stackalloc byte[Wire.PongPlain];
        WireCodec.EncodePong(new Pong(ping.T1, (ulong)recvUs, (ulong)_clock.NowUs), p);
        s.SendSealed(PacketType.Pong, p, _sender);
    }

    private void SendStatus(HostSession s, long nowUs)
    {
        byte flags = 0;
        if (PadDriverOk) flags |= HostStatusFlags.VigemOk;
        if (PadOut != OutputMode.None) flags |= HostStatusFlags.PadPlugged;
        if (_paused || _locked) flags |= HostStatusFlags.InputPaused;
        if (_elevatedForeground) flags |= HostStatusFlags.ElevatedForeground;
        if (_networkPublic) flags |= HostStatusFlags.NetworkPublic;
        if (_overlayOn) flags |= HostStatusFlags.Overlay | HostStatusFlags.OverlayTotals;
        if (_overlayCompass) flags |= HostStatusFlags.OverlayCompass;
        Span<byte> p = stackalloc byte[Wire.HostStatusPlain];
        WireCodec.EncodeHostStatus(new HostStatus(s.HighestRxSeq, _stats.RxPerSec, _stats.LossPermille,
            _stats.LatP50Us, _stats.LatP99Us, _stats.JitterUs, (byte)_settings.OutputMode, flags,
            (byte)((_settings.UsbDirect ? HostStatusFlags2.UsbDirect : 0) | _pcSetup
                | (_overlaySamples ? HostStatusFlags2.OverlaySamples : 0)
                | (_settings.Diagnostics ? HostStatusFlags2.PcLogging : 0))), p);
        // TEST_MODE first, so HOST_STATUS stays the newest status the phone holds. While no test
        // runs it goes only with the few statuses after one ended (a lost "off" comes again).
        if (TestModeFlagsNow() != 0 || _testModeOffRepeats > 0)
        {
            if (TestModeFlagsNow() == 0) _testModeOffRepeats--;
            SendTestMode(s);
        }
        s.SendSealed(PacketType.HostStatus, p, _sender);
        if (_keyLabels is { } labels)
        {
            Span<byte> k = stackalloc byte[Wire.KeyLabelsPlain];
            WireCodec.EncodeKeyLabels(labels, k);
            s.SendSealed(PacketType.KeyLabels, k, _sender);
        }
    }

    private byte TestModeFlagsNow()
    {
        byte flags = 0;
        if (MeasuringButtons) flags |= TestModeFlags.PressTimes;
        if (_linkTestUntilUs != long.MinValue) flags |= TestModeFlags.LinkTest;
        if (_settings.Diagnostics) flags |= (byte)(TestModeFlags.PhoneStats | (_diagSaves << TestModeFlags.DiagSaveShift));
        if (_overlayKeys) flags |= TestModeFlags.OverlayKeys;
        return flags;
    }

    /// <summary>TEST_MODE: on change, and with HOST_STATUS while a test runs. Older phones drop it.</summary>
    private void SendTestMode(HostSession s)
    {
        byte flags = TestModeFlagsNow();
        Span<byte> t = stackalloc byte[Wire.TestModePlain];
        WireCodec.EncodeTestMode(flags, t);
        s.SendSealed(PacketType.TestMode, t, _sender);
    }

    private void SendHostBye(HostSession s, byte reason)
    {
        Span<byte> p = stackalloc byte[Wire.ByePlain];
        WireCodec.EncodeReason(reason, p);
        for (int i = 0; i < 3; i++) s.SendSealed(PacketType.HostBye, p, _sender);
    }

    /// <summary>
    /// ViGEm feedback (driver thread). Only records the newest value: the driver thread never takes
    /// the engine lock, so it can never stall behind (or deadlock with) a SubmitReport made under it.
    /// </summary>
    private void OnRumble(byte large, byte small) =>
        Interlocked.Exchange(ref _rumbleNext, RumbleDirty | (large << 8) | small);

    /// <summary>
    /// Sends a recorded rumble change as RUMBLE, at most 100 Hz. Called under the lock from Flush and OnTick.
    /// <paramref name="repeat"/> (OnTick only, never on the input path): a RUMBLE is one datagram, so the value
    /// the phone should have goes again every second while it is on and <see cref="RumbleOffRepeats"/> times after
    /// it stops; a lost "stop" would leave the phone vibrating.
    /// </summary>
    private void SendPendingRumble(long nowUs, bool repeat = false)
    {
        int v = Volatile.Read(ref _rumbleNext);
        if ((v & RumbleDirty) != 0)
        {
            if (nowUs - _lastRumbleUs < RumbleMinIntervalUs) return;
            if (Interlocked.CompareExchange(ref _rumbleNext, v & 0xFFFF, v) != v) return; // newer value: next call
        }
        var a = _sessions.Active;
        int packed = v & 0xFFFF;
        if (a == null) return;
        if (packed != _lastRumble)
        {
            if (nowUs - _lastRumbleUs < RumbleMinIntervalUs) return;
            _rumbleRepeats = packed == 0 ? RumbleOffRepeats : int.MaxValue;
        }
        else
        {
            if (!repeat || _rumbleRepeats == 0 || nowUs - _lastRumbleUs < RumbleRepeatUs) return;
            if (_rumbleRepeats != int.MaxValue) _rumbleRepeats--;
        }
        _lastRumble = packed;
        _lastRumbleUs = nowUs;
        Span<byte> p = stackalloc byte[Wire.RumblePlain];
        WireCodec.EncodeRumble(new Rumble((byte)(packed >> 8), (byte)packed), p);
        a.SendSealed(PacketType.Rumble, p, _sender);
    }

    private sealed class KeyPhone(string file, string name, byte[] phoneId, byte[] pairKey, string fingerprint, byte[] keyId, byte[] publicKey)
    {
        public string File { get; } = file;
        public string Name { get; } = name;
        public byte[] PhoneId { get; } = phoneId;
        public byte[] PairKey { get; } = pairKey;
        public string Fingerprint { get; } = fingerprint;
        /// <summary>The phone key's id, as the phone's DISCOVER carries it.</summary>
        public byte[] KeyId { get; } = keyId;
        /// <summary>The phone's public key, so a reload of the same key needs no ECDH.</summary>
        public byte[] PublicKey { get; } = publicKey;
        public DateTime LastSeenUtc { get; set; }
    }
}

/// <summary>The QR code on screen: its one-time token and the phone that used it.</summary>
internal sealed class QrSession(byte[] token, byte[] tokenId, long expiresUs, Func<PubKeyFile, string?> save)
{
    public byte[] Token { get; } = token;
    public byte[] TokenId { get; } = tokenId;
    public long ExpiresUs { get; } = expiresUs;
    public Func<PubKeyFile, string?> Save { get; } = save;
    public byte[]? EnrolledKey { get; set; }
    /// <summary>The key file is being saved off gp-rx.</summary>
    public bool Saving { get; set; }
    public string? EnrolledName { get; set; }

    public void Clear() => System.Security.Cryptography.CryptographicOperations.ZeroMemory(Token);
}

/// <summary>Passes session events on and copies them into the debug log while it logs.</summary>
internal sealed class TracedEvents(IHostEvents inner, DebugTrace debug) : IHostEvents
{
    public void StateChanged() => inner.StateChanged();

    public void Log(string message)
    {
        if (debug.Enabled) debug.Add(DebugTrace.Kind.State, message);
        inner.Log(message);
    }
}
