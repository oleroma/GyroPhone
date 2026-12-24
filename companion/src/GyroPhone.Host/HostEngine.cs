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
public sealed partial class HostEngine
{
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
    private const long DsuRetryUs = 10_000_000; // a cemuhook server that could not start is tried again after 10 s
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
    // Motion for emulators: the cemuhook server, started on the watchdog's tick once a MOTION asks for it
    // (_dsuWanted) and kept until the program ends; its own feed, so it doesn't depend on the pad.
    private DsuServer? _dsu;
    private bool _dsuWanted;
    private int _dsuPort = DsuServer.DefaultPort;
    private DsuServer.DsuState _dsuState;
    private long _dsuRetryUs = long.MinValue;
    private bool _dsuLoggedFailure;
    private readonly Ds4MotionFeed _dsuFeed = new();
    private readonly Ds4Motion[] _dsuOut = new Ds4Motion[MotionFrame.MaxSamples];
    // The newest STATE's workspace sends its buttons and sticks to that server: the virtual pad rests, gyro too.
    private bool _localPad;
    private Ds4Frame _dsuControls = Ds4Frame.Neutral;
    private readonly StateFrame _padRest = new();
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
    private OverlayAsks _overlay;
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
    /// <summary>Motion for emulators: the port the cemuhook server takes when it starts (0, any free port, for tests).</summary>
    public void SetEmulatorMotionPort(int port)
    {
        using (Lock(ByUi)) _dsuPort = port;
    }

    /// <summary>The port the cemuhook server listens on, 0 while none runs.</summary>
    public int EmulatorMotionPort
    {
        get { using (Lock(ByUi)) return _dsu?.Port ?? 0; }
    }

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
