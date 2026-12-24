using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Crypto;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Host;

/// <summary>The rx path: from a datagram to the injected input.</summary>
public sealed partial class HostEngine
{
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
        if (!_overlay.Has(OverlayAsks.Pose)) return;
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
        // Buttons and sticks for a game on the local server go there, and the virtual pad rests.
        bool local = (s.Flags & StateFlags.LocalPad) != 0;
        SetLocalPad(local, local ? PadMapper.ToDs4(s) : Ds4Frame.Neutral);
        if (local) s = _padRest;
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
        if (plain.Length < MotionFrame.Size) return;
        _motionFrame.Decode(plain);
        bool blocked = _paused || _locked || _releasedForSilence;
        if (_motionFrame.ForEmulators && !blocked) FeedEmulators(nowUs);
        // With the buttons on the local server the virtual pad's gyro rests too, or a game reading both turns twice.
        if (!PadTakesMotion || blocked || _localPad) return;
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

    /// <summary>
    /// Motion for emulators: the new samples go to the cemuhook server's queue (the watchdog starts it on its next
    /// tick the first time). Paused or locked, nothing goes and the server's feed comes to rest as the pad's does.
    /// </summary>
    private void FeedEmulators(long nowUs)
    {
        _dsuWanted = true;
        int n = _dsuFeed.Take(_motionFrame, _dsuOut, nowUs);
        _dsu?.Push(_dsuOut.AsSpan(0, n));
    }

    /// <summary>The controls for the cemuhook server, handed over when they changed: a copy and a wake, as for a reading.</summary>
    private void SetLocalPad(bool local, in Ds4Frame controls)
    {
        if (local) _dsuWanted = true;
        if (_localPad == local && _dsuControls == controls) return;
        _localPad = local;
        _dsuControls = controls;
        _dsu?.SetControls(controls, local);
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
}
