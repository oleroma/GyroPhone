//! Under the lock: the watchdog's tick and the commands the companion sends.

use super::*;

impl Inner {
    // ---- watchdog --------------------------------------------------------------------------------------------

    pub(super) fn tick(&mut self, now_us: i64) {
        if self.link_test_until_us != i64::MIN && now_us >= self.link_test_until_us {
            self.set_link_test(0, "time is up");
        }
        self.check_silence(now_us);
        self.step_held_input(now_us);
        self.step_emulators(now_us);
        self.sessions.expire_pending(now_us);
        let pairing_changed = self.pairing.tick(now_us);
        self.pair_events();
        if pairing_changed {
            self.state_changed();
        }
        self.step_pad_plug(now_us);
        self.send_pending_rumble(now_us, true);
        let active = self.sessions.active().is_some();
        if self.capture.on() {
            self.step_capture(active, now_us);
        }
        if active {
            self.step_status_second(now_us);
        }
        let idle = !active
            && self.sessions.pending().is_empty()
            && !self.pairing.busy(now_us)
            && self.qr.is_none()
            && self.link_test_until_us == i64::MIN
            && !self.capture.on()
            && !self.inject_failed
            && !self.pad_held
            && self.pad_owed == PadOwed::Nothing
            && !self.pad_busy
            && self.held_count() == 0;
        self.free.watchdog_idle.store(idle, Ordering::Relaxed);
    }

    /// A phone gone quiet: its held input is let go after a short silence, the session ends after a long one.
    pub(super) fn check_silence(&mut self, now_us: i64) {
        if let Some(a) = self.sessions.active() {
            let silent = now_us.saturating_sub(a.last_rx_us);
            if silent >= SESSION_TIMEOUT_US {
                let line = format!("session with '{}' timed out", a.phone_name);
                self.log(line);
                self.end_active(None, "timed out");
            } else if silent >= self.settings.hold_through_gap_ms as i64 * 1000 && !self.released_for_silence {
                let after_ms = self.settings.hold_through_gap_ms;
                self.released_for_silence = true;
                self.has_pending = false;
                let held = self.held_count();
                if let Some(r) = self.rec() {
                    r.released_for_silence(held, after_ms, now_us);
                }
                self.release_all_locked();
                self.state_changed();
            }
        }
    }

    /// Input held on with no new STATE: dropped ups resent, volume keys repeated, the pad's gyro and held buttons let go.
    pub(super) fn step_held_input(&mut self, now_us: i64) {
        // Ups Windows dropped are sent again as soon as it takes input.
        if self.inject_failed && !self.blocked() {
            self.resync_after_block();
        }
        // Held volume keys repeat, as a keyboard's do.
        if !self.paused && !self.blocked() {
            let r = self.key_repeat.due(&self.injected_keys, now_us, &mut self.inject);
            if r > 0 && !self.key_mouse.inject(&self.inject[..r]) {
                self.inject_failed();
            }
        }
        // A lost stop (or the phone gone quiet): the pad's gyro comes to rest.
        if self.pad_takes_motion() && self.ds4_motion.is_stale(now_us) {
            let n = self.ds4_motion.rest(&mut self.motion_out, now_us);
            self.submit_motion(n);
        }
        // A release the pad refused: it must not stay pressed.
        if self.pad_owed == PadOwed::Neutral {
            self.submit_neutral();
        }
        // A pad button held from a burst is let go even when no STATE follows.
        if self.pad_held && now_us >= self.pad_hold_until_us && !self.has_pending && !self.paused && !self.locked {
            self.submit_pad(now_us);
        }
    }

    /// Motion for emulators: the cemuhook server starts once a MOTION asked for it (again 10 s after a failed start,
    /// such as another DSU server on the port), and its feed comes to rest on a lost stop as the pad's does.
    pub(super) fn step_emulators(&mut self, now_us: i64) {
        if self.dsu_wanted && self.dsu.is_none() && now_us >= self.dsu_retry_us {
            let server = DsuServer::start(self.dsu_port);
            server.set_controls(self.dsu_controls, self.local_pad);
            self.dsu = Some(server);
            self.dsu_state = DsuState::Starting;
        }
        let Some(server) = &self.dsu else { return };
        let state = server.state();
        if state != self.dsu_state {
            self.dsu_state = state;
            let port = self.dsu_port;
            match state {
                DsuState::Starting => {}
                DsuState::Running => {
                    self.dsu_logged_failure = false;
                    self.log(format!("emulator motion: cemuhook server on 127.0.0.1:{}", server.port()));
                }
                DsuState::InUse | DsuState::Failed => {
                    self.dsu = None;
                    self.dsu_retry_us = now_us + DSU_RETRY_US;
                    if !self.dsu_logged_failure {
                        self.dsu_logged_failure = true;
                        let why = if state == DsuState::InUse { "is taken by another program" } else { "could not be opened" };
                        self.log(format!("emulator motion: port {port} {why}; trying again every 10 s"));
                    }
                    return;
                }
            }
        }
        if self.dsu_feed.is_stale(now_us) {
            let n = self.dsu_feed.rest(&mut self.dsu_out, now_us);
            if let Some(s) = &self.dsu {
                s.push(&self.dsu_out[..n]);
            }
        }
    }

    /// The virtual pad: plugged again when lost, unplugged after a long time with no session.
    pub(super) fn step_pad_plug(&mut self, now_us: i64) {
        // A pad lost underneath is plugged again on the pad thread: at once, then after 1, 2, 4, 8 and every 10 s
        // while that fails.
        if self.pad_lost && !self.pad_busy {
            if self.pad_want == output_mode::NONE || self.pad.plugged() == self.pad_want {
                self.pad_lost = false;
            } else if now_us >= self.pad_replug_at_us {
                if self.pad_replug_at_us == i64::MIN {
                    self.log(format!("{} pad was lost; plugging it again", mode_name(self.pad_want)));
                }
                self.pad_replug_at_us = now_us.saturating_add(self.pad_replug_gap_us);
                self.pad_replug_gap_us = (self.pad_replug_gap_us.saturating_mul(2)).min(PAD_REPLUG_MAX_US);
                self.request_pad(self.pad_want);
            }
        }
        // No session for a long while: the pad is unplugged until the next one.
        if self.sessions.active().is_none()
            && self.pad_want != output_mode::NONE
            && now_us.saturating_sub(self.pad_idle_from_us) >= PAD_IDLE_UNPLUG_US
        {
            self.log("no session for 5 minutes: pad unplugged");
            self.request_pad(output_mode::NONE);
        }
    }

    /// Press a key's capture: ends with the session or its time, else reads and sends what is pressed.
    pub(super) fn step_capture(&mut self, active: bool, now_us: i64) {
        if !active || self.capture.expired(now_us) {
            self.stop_capture();
            return;
        }
        let n = self.capture.tick(&*self.key_listener, &*self.pc_pad, now_us, &mut self.captured_plain);
        if n > 0 {
            self.send_active(packet::CAPTURED, &self.captured_plain[..n]);
        }
    }

    /// A session's status, once per whole clock second.
    pub(super) fn step_status_second(&mut self, now_us: i64) {
        // On each whole second of the clock (not a second after the last STATUS): the link's seconds then fall on the
        // grid the overlays' 60 s graphs share (SecondGrid), so a link second lines up with the game's frames and the
        // PC's load of that second. A STATUS sent for a change in between doesn't move it. As HostEngine.
        let status_second = now_us.div_euclid(STATUS_INTERVAL_US);
        if status_second != self.status_second {
            self.status_second = status_second;
            self.stats.roll();
            if self.rec_on() {
                if let Some(r) = self.recorder.as_mut() {
                    r.second(&self.stats, now_us);
                }
            }
            self.send_status(now_us);
            if self.trace.enabled() {
                let line = self.debug_link_line();
                self.trace_line(TraceKind::Link, line, now_us);
            }
        }
    }

    // ---- commands --------------------------------------------------------------------------------------------

    pub(super) fn set_diagnostics(&mut self, on: bool, why: &str) {
        if on == self.settings.diagnostics {
            return;
        }
        let (was, was_writing) = (self.rec_on(), self.writing());
        self.settings.diagnostics = on;
        self.settings_dirty = true;
        self.trace_set_on(on, why);
        self.recorder_switched(was, was_writing, if on { "diagnostics on" } else { "diagnostics off" });
        self.log(format!("diagnostics {} ({why})", if on { "on" } else { "off" }));
        self.test_mode_changed();
        self.effects.push(Effect::ApplyDiagnostics);
    }

    pub(super) fn set_diagnostics_minutes(&mut self, minutes: i32) {
        let minutes = minutes.clamp(settings::MIN_KEEP_MINUTES, settings::MAX_KEEP_MINUTES);
        if minutes == self.settings.diagnostics_minutes {
            return;
        }
        self.settings.diagnostics_minutes = minutes;
        self.settings_dirty = true;
        if self.settings.diagnostics && self.recorder.as_ref().is_some_and(|r| r.flight.is_some()) {
            self.effects.push(Effect::ResizeFlight);
        }
    }

    pub(super) fn save_diagnostics(&mut self) {
        if !self.settings.diagnostics {
            return;
        }
        self.diag_saves = (self.diag_saves + 1) & 7;
        self.send_test_mode();
        self.effects.push(Effect::DebugSave);
    }

    /// A TEST_MODE bit changed: told at once, an "off" a few times with the next statuses.
    pub(super) fn test_mode_changed(&mut self) {
        self.test_mode_off_repeats = if self.test_mode_flags_now() == 0 { 3 } else { 0 };
        self.send_test_mode();
    }

    pub(super) fn set_link_test(&mut self, seconds: i32, why: &str) {
        let now = self.clock.now_us();
        let was = self.link_test_until_us != i64::MIN;
        let (rec_was, was_writing) = (self.rec_on(), self.writing());
        let on = seconds > 0;
        let secs = seconds.clamp(0, 3600) as i64;
        self.link_test_until_us = if on { now.saturating_add(secs * 1_000_000) } else { i64::MIN };
        self.free.link_test_until_us.store(self.link_test_until_us, Ordering::Relaxed);
        if was != on {
            self.recorder_switched(rec_was, was_writing, if on { "link test started" } else { "link test ended" });
        }
        let because = if why.is_empty() { String::new() } else { format!(" ({why})") };
        if on {
            self.log(format!("link test started for {secs} s{because}"));
            if let Some(r) = self.rec() {
                r.note("link test", &format!("started for {secs} s"), now);
            }
        } else if was {
            self.log(format!("link test stopped{because}"));
            if let Some(r) = self.rec() {
                r.note("link test", "stopped", now);
            }
        } else {
            return;
        }
        self.test_mode_changed();
    }

    pub(super) fn change_key_mouse_route(&mut self, change: impl FnOnce(), why: &str) {
        let mut delivered = true;
        while input_diff::any_held(&self.injected_keys, self.injected_mouse) {
            let n = input_diff::release_all(&mut self.injected_keys, &mut self.injected_mouse, &mut self.release_events);
            if n > 0 {
                delivered &= self.key_mouse.inject(&self.release_events[..n]);
            }
            self.held_version = self.held_version.wrapping_add(1);
        }
        if !delivered {
            self.log("keys and mouse: letting go before the route change didn't all arrive");
        }
        change();
        self.log(format!("keys and mouse: {why}"));
        self.state_changed();
    }

    pub(super) fn set_authorized_phones(&mut self, phones: Vec<AuthorizedPhone>, mut pre: Option<(PublicKey, Id, Zeroizing<[u8; 32]>)>) {
        let Some(host_key) = self.host_key.clone() else { return };
        let mut next: Vec<KeyPhone> = Vec::with_capacity(phones.len());
        // Known keys need no ECDH again.
        let mut known = std::mem::take(&mut self.key_phones);
        self.authorized_key_ids.clear();
        for p in &phones {
            let key_id = key_pairing::key_id(&p.key.public_key);
            if !self.authorized_key_ids.contains(&key_id) {
                self.authorized_key_ids.push(key_id);
            }
            let name = if p.key.name.is_empty() {
                p.file.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default()
            } else {
                p.key.name.clone()
            };
            if let Some(at) = known.iter().position(|k| k.public_key == p.key.public_key) {
                // Same key: keep its secrets, take the (maybe renamed) file.
                let old = &known[at];
                if next.iter().all(|k| k.phone_id != old.phone_id) {
                    next.push(KeyPhone {
                        file: p.file.clone(),
                        name,
                        phone_id: old.phone_id,
                        pair_key: old.pair_key.clone(),
                        fingerprint: old.fingerprint.clone(),
                        key_id: old.key_id,
                        public_key: old.public_key,
                        last_seen_utc: old.last_seen_utc.clone(),
                    });
                }
                continue;
            }
            let secrets = match pre.take() {
                Some((pk, id, key)) if pk == p.key.public_key => Some((id, key)), // taken over
                other => {
                    pre = other;
                    key_pairing::host_secrets(&host_key, &p.key.public_key)
                }
            };
            let Some((id, pair_key)) = secrets else { continue };
            if next.iter().any(|k| k.phone_id == id) {
                continue; // the same key in two files
            }
            next.push(KeyPhone {
                file: p.file.clone(),
                name,
                phone_id: id,
                pair_key,
                fingerprint: p.key.fingerprint(),
                key_id,
                public_key: p.key.public_key,
                last_seen_utc: settings::NEVER_UTC.to_string(),
            });
        }
        self.authorized_list = phones;
        for old in known.iter_mut() {
            if next.iter().any(|k| k.phone_id == old.phone_id) {
                continue;
            }
            self.log(format!("key of '{}' removed; phone no longer authorized", old.name));
            self.sessions.remove_pending(&old.phone_id);
            if self.sessions.active().is_some_and(|a| a.same_phone(&old.phone_id)) {
                self.end_active(Some(host_bye_reason::FORGOTTEN), "ended");
            }
            self.forgot_pad_phone(&old.phone_id);
            old.pair_key.zeroize();
        }
        for k in &next {
            if known.iter().all(|o| o.phone_id != k.phone_id) {
                let line = format!("authorized '{}' by key {}", k.name, k.fingerprint);
                self.log(line);
            }
        }
        self.key_phones = next;
        self.phone_list = None;
        self.state_changed();
    }

    pub(super) fn paired_phone_list(&self) -> Vec<PairedPhoneInfo> {
        let mut list = Vec::with_capacity(self.phones.len() + self.key_phones.len());
        for p in &self.phones {
            let info = self.settings.paired_phones.iter().find(|i| i.phone_id == p.id);
            list.push(PairedPhoneInfo {
                phone_id: p.id.to_vec(),
                name: p.name.clone(),
                last_seen_utc: info.map(|i| i.last_seen_utc.clone()).unwrap_or_else(|| settings::NEVER_UTC.to_string()),
                by_key: false,
                key_file: None,
                fingerprint: None,
            });
        }
        for k in &self.key_phones {
            list.push(PairedPhoneInfo {
                phone_id: k.phone_id.to_vec(),
                name: k.name.clone(),
                last_seen_utc: k.last_seen_utc.clone(),
                by_key: true,
                key_file: Some(k.file.to_string_lossy().into_owned()),
                fingerprint: Some(k.fingerprint.clone()),
            });
        }
        list
    }

}
