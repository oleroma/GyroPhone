using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Crypto;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Host;

/// <summary>The watchdog's tick and the UI's commands.</summary>
public sealed partial class HostEngine
{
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
            StepEmulators(nowUs);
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

    /// <summary>A quiet phone: everything held is let go after "Hold keys through gaps" (<see cref="HostSettings.HoldThroughGapMs"/>), the session ends after <see cref="SessionTimeoutUs"/>.</summary>
    private void CheckSilence(HostSession a, long nowUs)
    {
        long silent = nowUs - a.LastRxUs;
        if (silent >= SessionTimeoutUs)
        {
            _events.Log($"session with '{a.PhoneName}' timed out");
            EndActive(hostByeReason: null, why: "timed out");
            return;
        }
        if (silent < _settings.HoldThroughGapMs * 1000L || _releasedForSilence) return;
        _releasedForSilence = true;
        _hasPending = false;
        Rec?.ReleasedForSilence(HeldCount(), _settings.HoldThroughGapMs, nowUs);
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
    /// Motion for emulators: the cemuhook server starts once a MOTION asked for it (again 10 s after a failed start,
    /// such as another DSU server on the port), and its feed comes to rest on a lost stop as the pad's does.
    /// </summary>
    private void StepEmulators(long nowUs)
    {
        if (_dsuWanted && _dsu == null && nowUs >= _dsuRetryUs)
        {
            _dsu = DsuServer.Start(_dsuPort);
            _dsu.SetControls(_dsuControls, _localPad);
            _dsuState = DsuServer.DsuState.Starting;
        }
        if (_dsu is not { } server) return;
        var state = server.State;
        if (state != _dsuState)
        {
            _dsuState = state;
            switch (state)
            {
                case DsuServer.DsuState.Running:
                    _dsuLoggedFailure = false;
                    _events.Log($"emulator motion: cemuhook server on 127.0.0.1:{server.Port}");
                    break;
                case DsuServer.DsuState.InUse or DsuServer.DsuState.Failed:
                    _dsu = null;
                    _dsuRetryUs = nowUs + DsuRetryUs;
                    if (!_dsuLoggedFailure)
                    {
                        _dsuLoggedFailure = true;
                        string why = state == DsuServer.DsuState.InUse ? "is taken by another program" : "could not be opened";
                        _events.Log($"emulator motion: port {_dsuPort} {why}; trying again every 10 s");
                    }
                    return;
            }
        }
        if (_dsuFeed.IsStale(nowUs)) server.Push(_dsuOut.AsSpan(0, _dsuFeed.Rest(_dsuOut, nowUs)));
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

    /// <summary>"Hold keys through gaps" (ms): how long held input stays held while the phone's packets stop.</summary>
    public void SetHoldThroughGapMs(int ms)
    {
        using (Lock(ByUi))
        {
            ms = HostSettings.ClampHoldThroughGapMs(ms);
            if (ms == _settings.HoldThroughGapMs) return;
            _settings.HoldThroughGapMs = ms;
            _settingsDirty = true;
        }
    }

    /// <summary>"Pause Wi-Fi scans while playing" is on.</summary>
    public bool PauseWifiScans()
    {
        using (Lock(ByUi)) return _settings.PauseWifiScans;
    }

    /// <summary>"Pause Wi-Fi scans while playing": the watchdog's probe reads it each second.</summary>
    public void SetPauseWifiScans(bool on)
    {
        using (Lock(ByUi))
        {
            if (on == _settings.PauseWifiScans) return;
            _settings.PauseWifiScans = on;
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
    public void SetOverlay(OverlayAsks asks)
    {
        if (!asks.Has(OverlayAsks.Pose)) asks = OverlayAsks.None;
        using (Lock(ByUi))
        {
            var changed = asks ^ _overlay;
            _overlay = asks;
            if (changed.Has(OverlayAsks.Keys))
            {
                // TEST_MODE carries it (HOST_STATUS has no room): told at once, an "off" a few times.
                _testModeOffRepeats = TestModeFlagsNow() == 0 ? 3 : 0;
                if (_sessions.Active is { } k) SendTestMode(k);
            }
            if (!changed.Has(OverlayAsks.Pose | OverlayAsks.Compass | OverlayAsks.Samples)) return;
            if (changed.Has(OverlayAsks.Pose))
            {
                _overlayInbox.Mark(OverlayInbox.Kind.Clear, _clock.NowUs, flag: !asks.Has(OverlayAsks.Pose));
                _overlayQueued = true;
            }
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
}
