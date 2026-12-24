//! Under the lock: the engine's internals (sessions, pad, rumble, logging).

use super::*;

impl Inner {
    // ---- internals -------------------------------------------------------------------------------------------

    /// KEY_ENROLL: a phone scanned the QR code. Only the open token's holder gets an answer it can check; the first
    /// valid key is saved and authorized, and repeats of it are acked again. The phone also broadcasts it, so a token
    /// this PC never issued gets no answer at all: an unauthenticated refusal from another PC would end the real
    /// pairing.
    pub(super) fn on_key_enroll(&mut self, d: &[u8], e: &KeyEnroll, from: SocketAddr, now_us: i64) {
        let mut ack = [0u8; wire::KEY_ENROLL_ACK_SIZE];
        let open = self.host_key.is_some() && self.qr.as_ref().is_some_and(|q| now_us < q.expires_us && e.token_id == q.token_id);
        if !open {
            self.dropped += 1;
            // Without a host key no token was ever issued, so no NO_KEY either.
            let issued = self.issued_token_ids.contains(&Some(e.token_id));
            if !issued || !self.error_limiter.try_acquire_from(from, now_us) {
                return;
            }
            codec::encode_key_enroll_ack(e.req_id, &e.token_id, enroll_status::EXPIRED, None, &[], &mut ack);
            self.reply(&ack, from);
            return;
        }
        let Some(q) = self.qr.as_mut() else { return };
        if !qr_pairing::check_enroll(d, &q.token[..]) || !P256::is_valid_public(&e.pk_p) {
            self.bad_auth += 1; // not from the QR code: silence
            return;
        }
        if q.enrolled_key.is_none() {
            // Saving the file and the ECDH stay off the rx thread and the lock (a slow disk or a virus scan would
            // freeze a playing phone's input); the phone resends KEY_ENROLL every 250 ms and gets OK once done.
            if q.saving {
                return;
            }
            q.saving = true;
            let key = PubKeyFile { public_key: e.pk_p, name: if e.name.is_empty() { "Phone".to_string() } else { e.name.clone() } };
            let (serial, save) = (q.serial, q.save.clone());
            if self.inline_workers {
                let enrolled = enroll_work(&save, &key, self.host_key.as_deref());
                self.finish_enroll(serial, key, enrolled);
            } else {
                self.effects.push(Effect::StartEnroll(serial, save, key));
            }
        }
        let Some(q) = self.qr.as_ref() else { return };
        let Some(enrolled) = q.enrolled_key else { return };
        let status = if enrolled == e.pk_p { enroll_status::OK } else { enroll_status::USED };
        codec::encode_key_enroll_ack(e.req_id, &e.token_id, status, Some(&q.token[..]), &e.pk_p, &mut ack);
        self.reply(&ack, from);
    }

    /// The key file is saved (or not): authorizes the phone.
    pub(super) fn finish_enroll(&mut self, serial: u64, key: PubKeyFile, enrolled: Enrolled) {
        if let Some(q) = self.qr.as_mut().filter(|q| q.serial == serial) {
            q.saving = false;
        }
        if let Some(failed) = &enrolled.failed {
            self.log(format!("could not save the key of '{}': {failed}", key.name));
        }
        let Some(file) = enrolled.file else { return }; // the phone retries; nothing was authorized
        if enrolled.failed.is_some() {
            return;
        }
        if let Some(q) = self.qr.as_mut().filter(|q| q.serial == serial) {
            q.enrolled_key = Some(key.public_key);
            q.enrolled_name = Some(key.name.clone());
        }
        self.log(format!("'{}' paired by QR code", key.name));
        let mut list: Vec<AuthorizedPhone> = self.authorized_list.iter().filter(|a| a.key.public_key != key.public_key).cloned().collect();
        let public_key = key.public_key;
        list.push(AuthorizedPhone { file, key });
        let pre = enrolled.secrets.map(|(id, pair_key)| (public_key, id, pair_key));
        self.set_authorized_phones(list, pre);
        self.state_changed();
    }

    /// Hands the pairing manager's notices on: the prompt to show or close, a pairing to store.
    pub(super) fn pair_events(&mut self) {
        let events: Vec<PairEvent> = self.pairing.drain_events().collect();
        for e in events {
            match e {
                PairEvent::Show { attempt_id, phone_name, sas } => self.effects.push(Effect::PromptShow(attempt_id, phone_name, sas)),
                PairEvent::Close { attempt_id } => self.effects.push(Effect::PromptClose(attempt_id)),
                PairEvent::Paired { phone_id, phone_name, pair_key } => self.on_paired(phone_id, phone_name, pair_key),
            }
        }
    }

    pub(super) fn on_paired(&mut self, phone_id: Id, name: String, pair_key: Zeroizing<[u8; 32]>) {
        self.settings.paired_phones.retain(|p| p.phone_id != phone_id);
        let now = settings::utc_now();
        let protected_key = self.protector.protect(&pair_key[..]).unwrap_or_else(|why| {
            // Paired all the same: the key is in memory, and is saved as soon as it can be protected.
            self.log(format!("the key of '{name}' can't be saved yet, trying again: {why}"));
            self.code_keys_waiting = true;
            Vec::new()
        });
        self.settings.paired_phones.push(PairedPhone {
            phone_id: phone_id.to_vec(),
            name: name.clone(),
            protected_key,
            paired_utc: now.clone(),
            last_seen_utc: now,
        });
        self.phones.retain(|p| p.id != phone_id);
        self.phones.push(CodePhone { id: phone_id, name: name.clone(), pair_key: Zeroizing::new(pair_key.to_vec()) });
        self.settings_dirty = true;
        self.phone_list = None;
        self.log(format!("paired with '{name}'"));
        self.state_changed();
    }

    pub(super) fn end_active(&mut self, host_bye_reason: Option<u8>, why: &str) {
        if self.sessions.active().is_none() {
            return;
        }
        let now = self.clock.now_us();
        if self.rec_on() {
            let why = match host_bye_reason {
                None => why.to_string(),
                Some(r) => format!("{why} by the PC ({r})"),
            };
            if let Some(r) = self.recorder.as_mut() {
                r.session_ended(&why, now);
            }
        }
        self.release_all_locked();
        if let Some(reason) = host_bye_reason {
            let mut p = [0u8; wire::BYE_PLAIN];
            codec::encode_byte4(reason, &mut p);
            for _ in 0..3 {
                self.send_active(packet::HOST_BYE, &p);
            }
            if let Some(sid) = self.sessions.active().map(|a| a.session_id) {
                self.remember_ended(sid); // in-flight packets cross the HOST_BYE
            }
        }
        self.sessions.drop_active();
        self.keep_awake_dirty = true;
        self.stop_capture();
        self.stop_pc_pad();
        self.pad_gyro.enabled = false;
        self.gate.reset();
        self.pc_gyro.reset();
        let now = self.clock.now_us();
        self.overlay_inbox.mark(OverlayKind::Clear, now, true);
        self.overlay_queued = true;
        self.ds4_motion.reset();
        // The pad stays plugged, at rest (the release sent it neutral), so the game keeps its controller; a session
        // within PAD_IDLE_UNPLUG_US reuses it.
        self.pad_idle_from_us = now;
        self.has_pending = false;
        self.released_for_silence = false;
        self.state_changed();
    }

    /// Keys and mouse buttons injected and held now (a count only, for the input log).
    pub(super) fn held_count(&self) -> u32 {
        self.injected_mouse.count_ones() + self.injected_keys.iter().map(|b| b.count_ones()).sum::<u32>()
    }

    pub(super) fn release_all_locked(&mut self) {
        self.has_pending = false;
        self.catch_up.clear();
        self.pad_hold = PadPresses::NONE;
        self.pad_hold_until_us = i64::MIN;
        self.pad_held = false;
        self.set_local_pad(false, Ds4Frame::NEUTRAL);
        self.last_pending = PadPresses::NONE;
        self.pad_press_us = [i64::MIN; 16];
        self.hat_press_us = i64::MIN;
        self.trigger_press_us = [i64::MIN; 2];
        let held = self.injected_keys;
        let held_mouse = self.injected_mouse;
        let mut delivered = true;
        while input_diff::any_held(&self.injected_keys, self.injected_mouse) {
            let n = input_diff::release_all(&mut self.injected_keys, &mut self.injected_mouse, &mut self.release_events);
            if n > 0 {
                delivered &= self.key_mouse.inject(&self.release_events[..n]);
            }
            self.held_version = self.held_version.wrapping_add(1);
        }
        if self.blocked() || !delivered {
            for (b, h) in self.blocked_ups.iter_mut().zip(held.iter()) {
                *b |= h;
            }
            self.blocked_mouse_ups |= held_mouse;
        }
        if !delivered {
            self.inject_failed();
        }
        // Pad to neutral but stay plugged.
        self.ds4_motion.reset();
        self.submit_neutral();
    }

    /// Gives the pad a report with nothing pressed; the watchdog sends it again while the pad refuses it.
    pub(super) fn submit_neutral(&mut self) {
        self.pad_owed = PadOwed::Nothing;
        let submit = match self.pad_out() {
            output_mode::XBOX360 => self.try_submit_x360(&X360Frame::NEUTRAL),
            output_mode::DUALSHOCK4 | output_mode::DUALSENSE => {
                let m = self.ds4_motion.current();
                self.try_submit_ds4(&Ds4Frame::NEUTRAL, &m)
            }
            _ => return,
        };
        match submit {
            Submit::Taken => {
                self.last_x360 = X360Frame::NEUTRAL;
                self.last_ds4 = Ds4Frame::NEUTRAL;
                self.pad_shown = PadPresses::NONE;
                self.pad_frame_valid = true;
            }
            Submit::Refused => self.pad_owed = PadOwed::Neutral,
            Submit::Failed => {}
        }
    }

    /// SendInput may be silently dropped: an elevated window is in front (UIPI) or the secure desktop is up.
    pub(super) fn blocked(&self) -> bool {
        self.elevated_foreground || self.locked
    }

    pub(super) fn inject_failed(&mut self) {
        if self.inject_failed {
            return;
        }
        self.inject_failed = true;
        self.state_changed();
    }

    pub(super) fn note_blocked_ups(&mut self, before: &[u8; KEY_BITMAP_SIZE], before_mouse: u8) {
        for i in 0..KEY_BITMAP_SIZE {
            self.blocked_ups[i] |= before[i] & !self.injected_keys[i];
        }
        self.blocked_mouse_ups |= before_mouse & !self.injected_mouse;
    }

    /// Input is deliverable again: sends again the ups injected while it was blocked (for usages not held now), then
    /// the downs for the held set, so the system key state matches ours.
    pub(super) fn resync_after_block(&mut self) {
        let mut ups = [0u8; KEY_BITMAP_SIZE];
        for i in 0..KEY_BITMAP_SIZE {
            ups[i] = self.blocked_ups[i] & !self.injected_keys[i];
        }
        let mut ups_mouse = self.blocked_mouse_ups & !self.injected_mouse;
        let retry = ups;
        let retry_mouse = ups_mouse;
        self.blocked_ups = [0; KEY_BITMAP_SIZE];
        self.blocked_mouse_ups = 0;
        let was_failed = self.inject_failed;
        self.inject_failed = false;
        let mut delivered = true;
        while input_diff::any_held(&ups, ups_mouse) {
            let n = input_diff::release_all(&mut ups, &mut ups_mouse, &mut self.release_events);
            if n > 0 {
                delivered &= self.key_mouse.inject(&self.release_events[..n]);
            }
        }

        let mut sent = [0u8; KEY_BITMAP_SIZE];
        let mut sent_mouse = 0u8;
        let mut unknown = 0u32;
        loop {
            let n = input_diff::diff(&mut sent, &self.injected_keys, &mut sent_mouse, self.injected_mouse, 0, 0, 0, 0, &mut self.inject, &mut unknown);
            if n == 0 {
                break;
            }
            delivered &= self.key_mouse.inject(&self.inject[..n]);
        }
        if !delivered {
            // Still dropped: try again later.
            for i in 0..KEY_BITMAP_SIZE {
                self.blocked_ups[i] |= retry[i];
            }
            self.blocked_mouse_ups |= retry_mouse;
            self.inject_failed = true;
        }
        if was_failed != self.inject_failed {
            self.state_changed();
        }
    }

    pub(super) fn remember_ended(&mut self, sid: u32) {
        self.ended_sids[self.ended_next] = sid;
        self.ended_until_us[self.ended_next] = self.clock.now_us().saturating_add(ENDED_SID_QUIET_US);
        self.ended_next = (self.ended_next + 1) % self.ended_sids.len();
    }

    pub(super) fn recently_ended(&self, sid: u32, now_us: i64) -> bool {
        (0..self.ended_sids.len()).any(|i| self.ended_sids[i] == sid && now_us < self.ended_until_us[i])
    }

    /// The plugged pad has a gyro and accelerometer (DualShock 4 or DualSense).
    pub(super) fn pad_takes_motion(&self) -> bool {
        matches!(self.pad_out(), output_mode::DUALSHOCK4 | output_mode::DUALSENSE)
    }

    /// The pad reports may go to: what is plugged, NONE while the pad thread plugs or unplugs it.
    pub(super) fn pad_out(&self) -> u8 {
        if self.pad_busy {
            output_mode::NONE
        } else {
            self.pad.plugged()
        }
    }

    /// The driver the chosen output needs works (what the phone's "driver ok" flags say).
    pub(super) fn pad_driver_ok(&self) -> bool {
        if self.settings.output_mode == output_mode::DUALSENSE {
            self.pad.dual_sense_ok()
        } else {
            self.pad.driver_ok()
        }
    }

    /// A phone was forgotten: with no session up and that phone the last to use the pad, no one is coming back to
    /// it, so it is unplugged. Another phone's pad, kept for its reconnect, stays.
    pub(super) fn forgot_pad_phone(&mut self, phone_id: &Id) {
        if self.sessions.active().is_some() || self.pad_phone_id != Some(*phone_id) {
            return;
        }
        self.pad_phone_id = None;
        self.request_pad(output_mode::NONE);
    }

    /// A session starts: the pad of the output mode, reused when it is still plugged.
    pub(super) fn plug_pad(&mut self) {
        self.pad_frame_valid = false;
        self.request_pad(self.settings.output_mode);
    }

    /// Has the pad thread make the pad `want` (NONE: unplugged). Returns at once; until the job is done `pad_out` is
    /// NONE, so STATEs go on with keys and mouse and skip the pad.
    pub(super) fn request_pad(&mut self, mut want: u8) {
        if want != output_mode::NONE && !self.pad.can_plug(want) {
            want = output_mode::NONE;
        }
        self.pad_want = want;
        if self.pad_busy {
            return; // the running job takes the new wish when it is done
        }
        if self.pad.plugged() == want && self.pad_retired.is_empty() {
            return;
        }
        self.pad_busy = true;
        self.pad_frame_valid = false;
        self.free.pad_idle.reset();
        if self.inline_workers {
            // Tests: done in place, and the caller goes on as with a plug done at once.
            loop {
                let retired = std::mem::take(&mut self.pad_retired);
                let (pad, want) = (self.pad.clone(), self.pad_want);
                if let Some(failed) = pad_work(&retired, &pad, want, &self.free) {
                    self.log(failed);
                }
                if want == self.pad_want && self.pad_retired.is_empty() {
                    break;
                }
            }
            self.pad_job_done(true);
        } else {
            self.effects.push(Effect::StartPadJob);
        }
    }

    /// The wanted pad did not get plugged: the watchdog tries again, as for one lost underneath.
    pub(super) fn retry_unplugged_pad(&mut self) {
        if self.pad_lost || self.pad_want == output_mode::NONE || self.pad.plugged() == self.pad_want {
            return;
        }
        self.pad_lost = true;
        self.pad_replug_at_us = self.clock.now_us().saturating_add(PAD_REPLUG_US);
        self.pad_replug_gap_us = PAD_REPLUG_US * 2;
    }

    /// The pad is what was asked for. A live session's pad gets its current frame and the phone hears of it.
    pub(super) fn pad_job_done(&mut self, inline: bool) {
        self.pad_busy = false;
        self.pad_frame_valid = false;
        self.pad_owed = PadOwed::Nothing;
        self.pad_shown = PadPresses::NONE;
        self.retry_unplugged_pad();
        self.free.pad_idle.set();
        if inline {
            return;
        }
        if self.sessions.active().is_some() {
            let now = self.clock.now_us();
            // The STATE already handled while plugging is sent now (a newer one waits for flush).
            if self.has_state_phone && !self.has_pending && !self.paused && !self.locked && !self.released_for_silence {
                self.submit_pad(now);
            }
            self.send_status(now); // PAD_PLUGGED: the phone sends MOTION from now on
        }
        self.state_changed();
    }

    pub(super) fn announce(&self, disc: &Discover, now_us: i64, b: &mut [u8]) -> usize {
        let mut flags = 0u16;
        if self.pairing.is_open(now_us) {
            flags |= announce_flags::PAIRING_OPEN;
        }
        if self.pad_driver_ok() {
            flags |= announce_flags::VIGEM_OK;
        }
        if self.phones.iter().any(|p| p.id == disc.phone_id) || self.key_phones.iter().any(|p| p.phone_id == disc.phone_id) {
            flags |= announce_flags::PAIRED_WITH_YOU;
        }
        if self.host_key_id == Some(disc.host_key_id) {
            flags |= announce_flags::KEY_MATCH;
        }
        if disc.phone_key_id.iter().any(|&x| x != 0) && self.authorized_key_ids.contains(&disc.phone_key_id) {
            flags |= announce_flags::KNOWS_YOUR_KEY;
        }
        if let Some(a) = self.sessions.active() {
            if !self.is_session_phone(a, disc) {
                flags |= announce_flags::BUSY;
            }
        }
        codec::encode_announce(
            &Announce { req_id: disc.req_id, host_id: self.settings.host_id, flags, name: self.settings.host_name.clone() },
            b,
        )
    }

    /// The DISCOVER comes from the phone holding `a`: the session's phone id (a code session, or a key session's own
    /// flow), or for a key session the phone's key id next to its store id.
    pub(super) fn is_session_phone(&self, a: &HostSession, disc: &Discover) -> bool {
        if a.same_phone(&disc.phone_id) {
            return true;
        }
        self.key_phones.iter().any(|k| k.phone_id == a.phone_id && k.key_id == disc.phone_key_id)
    }

    pub(super) fn reply_pairing(&mut self, reply: &[u8], to: SocketAddr) {
        self.pair_events();
        if !reply.is_empty() {
            self.reply(reply, to);
        }
        self.state_changed();
    }

    /// Advisory ERROR: only for requests of at least 16 bytes, 10/s per IP and 50/s overall.
    pub(super) fn send_error(&mut self, code: u16, request_length: usize, to: SocketAddr, now_us: i64) {
        if request_length < wire::ERROR_SIZE || !self.error_limiter.try_acquire_from(to, now_us) {
            return;
        }
        let mut b = [0u8; wire::ERROR_SIZE];
        codec::encode_error(ErrorPacket { code, max_version: wire::VERSION }, &mut b);
        self.errors += 1;
        self.reply(&b, to);
    }

    pub(super) fn send_pong(&self, sid: u32, plain: &[u8], recv_us: i64) {
        let t1 = codec::decode_ping(plain);
        let mut p = [0u8; wire::PONG_PLAIN];
        codec::encode_pong(Pong { t1, t2: recv_us as u64, t3: self.clock.now_us() as u64 }, &mut p);
        if let Some(s) = self.sessions.find(sid) {
            s.send_sealed(packet::PONG, &p, self.sender.as_deref());
        }
    }

    /// HOST_STATUS (with TEST_MODE before and KEY_LABELS after it) to the active session.
    pub(super) fn send_status(&mut self, _now_us: i64) {
        let Some(a) = self.sessions.active() else { return };
        let last_seq = a.highest_rx_seq();
        let mut flags = 0u8;
        if self.pad_driver_ok() {
            flags |= host_status_flags::VIGEM_OK;
        }
        if self.pad_out() != output_mode::NONE {
            flags |= host_status_flags::PAD_PLUGGED;
        }
        if self.paused || self.locked {
            flags |= host_status_flags::INPUT_PAUSED;
        }
        if self.elevated_foreground {
            flags |= host_status_flags::ELEVATED_FOREGROUND;
        }
        if self.network_public {
            flags |= host_status_flags::NETWORK_PUBLIC;
        }
        if self.overlay.pose {
            flags |= host_status_flags::OVERLAY | host_status_flags::OVERLAY_TOTALS;
        }
        if self.overlay.compass {
            flags |= host_status_flags::OVERLAY_COMPASS;
        }
        let flags2 = (if self.settings.usb_direct { host_status_flags2::USB_DIRECT } else { 0 })
            | self.pc_setup
            | (if self.overlay.samples { host_status_flags2::OVERLAY_SAMPLES } else { 0 })
            | (if self.settings.diagnostics { host_status_flags2::PC_LOGGING } else { 0 });
        let mut p = [0u8; wire::HOST_STATUS_PLAIN];
        codec::encode_host_status(
            &HostStatus {
                last_seq,
                rx_per_sec: self.stats.rx_per_sec,
                loss_permille: self.stats.loss_permille,
                lat_p50_us: self.stats.lat_p50_us,
                lat_p99_us: self.stats.lat_p99_us,
                jitter_us: self.stats.jitter_us,
                output_mode: self.settings.output_mode,
                flags,
                flags2,
            },
            &mut p,
        );
        // TEST_MODE first, so HOST_STATUS stays the newest status the phone holds. While no test runs it goes only
        // with the few statuses after one ended (a lost "off" comes again).
        let test = self.test_mode_flags_now();
        if test != 0 || self.test_mode_off_repeats > 0 {
            if test == 0 {
                self.test_mode_off_repeats -= 1;
            }
            self.send_test_mode();
        }
        self.send_active(packet::HOST_STATUS, &p);
        if let Some(labels) = &self.key_labels {
            let mut k = [0u8; wire::KEY_LABELS_PLAIN];
            codec::encode_key_labels(labels, &mut k);
            self.send_active(packet::KEY_LABELS, &k);
        }
    }

    pub(super) fn test_mode_flags_now(&self) -> u8 {
        let mut flags = 0u8;
        if self.settings.measure_buttons {
            flags |= test_mode_flags::PRESS_TIMES;
        }
        if self.link_test_until_us != i64::MIN {
            flags |= test_mode_flags::LINK_TEST;
        }
        if self.settings.diagnostics {
            flags |= test_mode_flags::PHONE_STATS | (self.diag_saves << test_mode_flags::DIAG_SAVE_SHIFT);
        }
        if self.overlay.keys {
            flags |= test_mode_flags::OVERLAY_KEYS;
        }
        flags
    }

    /// TEST_MODE: on change, and with HOST_STATUS while a test runs. Older phones drop it.
    pub(super) fn send_test_mode(&self) {
        let mut t = [0u8; wire::TEST_MODE_PLAIN];
        codec::encode_byte4(self.test_mode_flags_now(), &mut t);
        self.send_active(packet::TEST_MODE, &t);
    }

    pub(super) fn send_host_bye(&self, s: &HostSession, reason: u8) {
        let mut p = [0u8; wire::BYE_PLAIN];
        codec::encode_byte4(reason, &mut p);
        for _ in 0..3 {
            s.send_sealed(packet::HOST_BYE, &p, self.sender.as_deref());
        }
    }

    /// Sends a recorded rumble change as RUMBLE, at most 100 Hz. `repeat` (the tick only, never on the input path):
    /// a RUMBLE is one datagram, so the value the phone should have goes again every second while it is on and
    /// RUMBLE_OFF_REPEATS times after it stops; a lost "stop" would leave the phone vibrating.
    pub(super) fn send_pending_rumble(&mut self, now_us: i64, repeat: bool) {
        let v = self.free.rumble_next.load(Ordering::SeqCst);
        if v & RUMBLE_DIRTY != 0 {
            if now_us.saturating_sub(self.last_rumble_us) < RUMBLE_MIN_INTERVAL_US {
                return;
            }
            if self.free.rumble_next.compare_exchange(v, v & 0xFFFF, Ordering::SeqCst, Ordering::SeqCst).is_err() {
                return; // a newer value: next call
            }
        }
        if self.sessions.active().is_none() {
            return;
        }
        let packed = v & 0xFFFF;
        if packed != self.last_rumble {
            if now_us.saturating_sub(self.last_rumble_us) < RUMBLE_MIN_INTERVAL_US {
                return;
            }
            self.rumble_repeats = if packed == 0 { RUMBLE_OFF_REPEATS } else { i32::MAX };
        } else {
            if !repeat || self.rumble_repeats == 0 || now_us.saturating_sub(self.last_rumble_us) < RUMBLE_REPEAT_US {
                return;
            }
            if self.rumble_repeats != i32::MAX {
                self.rumble_repeats -= 1;
            }
        }
        self.last_rumble = packed;
        self.last_rumble_us = now_us;
        let mut p = [0u8; wire::RUMBLE_PLAIN];
        codec::encode_rumble(Rumble { large: (packed >> 8) as u8, small: packed as u8, pattern: rumble_pattern::MOTORS }, &mut p);
        self.send_active(packet::RUMBLE, &p);
    }
}
