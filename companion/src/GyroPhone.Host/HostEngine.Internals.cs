using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using GyroPhone.Host.Abstractions;
using GyroPhone.Host.Settings;
using GyroPhone.Protocol;
using GyroPhone.Protocol.Crypto;
using GyroPhone.Protocol.Mapping;

namespace GyroPhone.Host;

/// <summary>The engine's internals (sessions, pad, rumble, logging).</summary>
public sealed partial class HostEngine
{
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
        SetLocalPad(false, Ds4Frame.Neutral);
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
        if (_overlay.Has(OverlayAsks.Pose)) flags |= HostStatusFlags.Overlay | HostStatusFlags.OverlayTotals;
        if (_overlay.Has(OverlayAsks.Compass)) flags |= HostStatusFlags.OverlayCompass;
        Span<byte> p = stackalloc byte[Wire.HostStatusPlain];
        WireCodec.EncodeHostStatus(new HostStatus(s.HighestRxSeq, _stats.RxPerSec, _stats.LossPermille,
            _stats.LatP50Us, _stats.LatP99Us, _stats.JitterUs, (byte)_settings.OutputMode, flags,
            (byte)((_settings.UsbDirect ? HostStatusFlags2.UsbDirect : 0) | _pcSetup
                | (_overlay.Has(OverlayAsks.Samples) ? HostStatusFlags2.OverlaySamples : 0)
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
        if (_overlay.Has(OverlayAsks.Keys)) flags |= TestModeFlags.OverlayKeys;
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
