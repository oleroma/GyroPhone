//! Under the lock: the rx path, from a datagram to the injected input.

use super::*;

impl Inner {
    // ---- rx path ---------------------------------------------------------------------------------------------

    pub(super) fn handle(&mut self, d: &[u8], from: SocketAddr, now_us: i64) {
        if !self.frame_fits(d, from, now_us) {
            return;
        }
        let ptype = d[3];
        if self.handle_unsealed(ptype, d, from, now_us) {
            return;
        }
        if !packet::is_phone_to_host_sealed(ptype) {
            self.dropped += 1; // host-to-phone types are never accepted here
            return;
        }
        let Some(plain_len) = packet::plain_size(ptype) else {
            self.dropped += 1;
            return;
        };
        let sid = le::u32(d, 4);
        let mut plain_buf = [0u8; wire::MAX_DATAGRAM];
        let Some(promoted) = self.open_sealed(d, ptype, plain_len, from, now_us, &mut plain_buf) else {
            return;
        };
        let seq = le::u32(d, 8);
        let plain = &plain_buf[..plain_len];

        if !promoted {
            if !matches!(ptype, packet::STATE | packet::STATE_HIRES | packet::STATE_GYRO) {
                self.handle_pending_control(sid, ptype, plain, now_us);
                return;
            }
            self.promote(sid, now_us);
        }
        self.count_lost(seq, now_us);
        self.handle_sealed(ptype, sid, plain, now_us);
    }

    /// The datagram has GP's header, this version and its type's size; else it is counted dropped (a wrong version is told).
    pub(super) fn frame_fits(&mut self, d: &[u8], from: SocketAddr, now_us: i64) -> bool {
        if d.len() < wire::HEADER || d[0] != wire::MAGIC0 || d[1] != wire::MAGIC1 {
            self.dropped += 1;
            return false;
        }
        if d[2] != wire::VERSION {
            self.dropped += 1;
            self.send_error(error_code::VERSION, d.len(), from, now_us);
            return false;
        }
        if packet::size(d[3]) != Some(d.len()) || d.len() > wire::MAX_DATAGRAM {
            self.dropped += 1;
            return false;
        }
        true
    }

    /// The packets sent in the clear (discovery, pairing, hello, this PC's tools, key enrolment); false for any other type.
    pub(super) fn handle_unsealed(&mut self, ptype: u8, d: &[u8], from: SocketAddr, now_us: i64) -> bool {
        let mut reply = [0u8; wire::MAX_DATAGRAM];
        match ptype {
            packet::DISCOVER => {
                if let Some(disc) = codec::decode_discover(d) {
                    let n = self.announce(&disc, now_us, &mut reply);
                    self.reply(&reply[..n], from);
                }
            }
            packet::PAIR_START => {
                match codec::decode_pair_start(d) {
                    Some(m) => {
                        let n = self.pairing.on_start(&m, &self.settings.host_id, &self.settings.host_name, now_us, &mut reply, ipv4_key(from));
                        self.reply_pairing(&reply[..n], from);
                    }
                    None => self.dropped += 1,
                }
            }
            packet::PAIR_REVEAL => {
                if let Some(m) = codec::decode_pair_reveal(d) {
                    let n = self.pairing.on_reveal(&m, now_us, &mut reply);
                    self.reply_pairing(&reply[..n], from);
                }
            }
            packet::PAIR_CONFIRM => {
                if let Some(m) = codec::decode_pair_confirm(d) {
                    let n = self.pairing.on_confirm(&m, now_us, &mut reply);
                    self.reply_pairing(&reply[..n], from);
                }
            }
            packet::HELLO => self.on_hello(d, from, now_us),
            packet::LINK_TEST_CTL => {
                // Only a program on this PC may start one (tools/link-test.sh); anything else is dropped.
                if from_this_pc(from) {
                    self.set_link_test(le::u16(d, wire::HEADER) as i32, "asked on this PC");
                } else {
                    self.dropped += 1;
                }
            }
            packet::LOG_CTL => self.on_log_ctl(d, from),
            packet::KEY_ENROLL => {
                match codec::decode_key_enroll(d) {
                    Some(e) => self.on_key_enroll(d, &e, from, now_us),
                    None => self.dropped += 1,
                }
            }
            _ => return false,
        }
        true
    }

    /// Diagnostics' switches, for an agent on this PC (tools/gp-log.sh); loopback only.
    pub(super) fn on_log_ctl(&mut self, d: &[u8], from: SocketAddr) {
        if !from_this_pc(from) {
            self.dropped += 1;
            return;
        }
        match d[12] {
            wire::LOG_CTL_DIAGNOSTICS => self.set_diagnostics(d[13] != 0, "tools/gp-log.sh on this PC"),
            wire::LOG_CTL_SAVE => self.save_diagnostics(),
            wire::LOG_CTL_KEEP => self.set_diagnostics_minutes(d[13] as i32),
            _ => self.dropped += 1,
        }
    }

    /// Opens sealed packet [d] of its session into [plain]: Some(whether the session is promoted), None when dropped
    /// (unknown session, over the limit from a new address, stale or forged). A session's new address is taken on.
    pub(super) fn open_sealed(&mut self, d: &[u8], ptype: u8, plain_len: usize, from: SocketAddr, now_us: i64, plain: &mut [u8; wire::MAX_DATAGRAM]) -> Option<bool> {
        let sid = le::u32(d, 4);
        let Some(s) = self.sessions.find_mut(sid) else {
            self.dropped += 1;
            // A BYE needs no answer, and the trailing copies of a just-ended session are expected.
            if ptype != packet::BYE && !self.recently_ended(sid, now_us) {
                self.send_error(error_code::SESSION_UNKNOWN, d.len(), from, now_us);
            }
            return None;
        };
        let moved = !s.is_endpoint(from);
        if moved && !self.foreign_open_limiter.try_acquire_from(from, now_us) {
            self.bad_auth += 1; // over the limit for packets from elsewhere: dropped before the decrypt
            return None;
        }
        if s.try_open(d, plain) != Some(plain_len) {
            self.bad_auth += 1; // stale seq or failed tag: silence
            return None;
        }
        if moved {
            s.update_endpoint(from);
            self.keep_awake_dirty = true;
        }
        s.last_rx_us = now_us;
        Some(s.promoted)
    }

    /// Counts the sealed packets lost before [seq], into the Diagnostics record too.
    pub(super) fn count_lost(&mut self, seq: u32, now_us: i64) {
        let lost_before = self.stats.total_lost;
        self.stats.on_sealed(seq);
        let lost = self.stats.total_lost.wrapping_sub(lost_before);
        if lost != 0 {
            if let Some(r) = self.rec() {
                r.lost(lost, seq, now_us);
            }
        }
    }

    /// A promoted session's opened packet: input first, then link info, overlay data, capture, press times, stats and bye.
    pub(super) fn handle_sealed(&mut self, ptype: u8, sid: u32, plain: &[u8], now_us: i64) {
        match ptype {
            packet::STATE | packet::STATE_HIRES | packet::STATE_GYRO => self.on_state(plain, now_us),
            packet::PAD_GYRO => self.on_pad_gyro(plain),
            packet::PAD_GYRO_SET => self.pad_gyro.decode_held(plain),
            packet::PING => self.send_pong(sid, plain, now_us),
            packet::LINK_INFO => self.on_link_info_packet(plain, now_us),
            packet::OVERLAY | packet::OVERLAY_SAMPLES | packet::OVERLAY_LAYOUT | packet::OVERLAY_FRAMES => {
                self.on_overlay_packet(ptype, plain, now_us);
            }
            packet::MOTION => self.on_motion(plain, now_us),
            packet::CAPTURE => {
                // "Read this PC's keys for Press a key" off: the PC is never read, and the phone hears nothing back.
                if self.settings.press_key_listen && self.capture.on_capture(plain[0], now_us) {
                    self.capture_changed();
                }
            }
            packet::PRESS_TIME => {
                if self.settings.measure_buttons {
                    let (offset, have) = self.clock_offset();
                    self.press.on_press_time(codec::decode_press_time(plain), now_us, offset, have);
                }
            }
            packet::PHONE_STATS => self.on_phone_stats_packet(plain, now_us),
            packet::BYE => {
                self.log(format!("phone said bye (reason {})", plain[0]));
                self.remember_ended(sid);
                self.end_active(None, &format!("phone said bye ({})", plain[0]));
            }
            _ => {}
        }
    }

    pub(super) fn on_link_info_packet(&mut self, plain: &[u8], now_us: i64) {
        let info = codec::decode_link_info(plain);
        self.stats.on_link_info(&info);
        self.keep_awake_dirty = true;
        self.free.keep_awake_wake.set(); // the path may have changed between Wi-Fi and a wire
        self.on_debug_flags(info.flags, now_us);
    }

    /// Overlay data: copied as it came for the companion's overlay side, which does the rest. While the
    /// controller's gyro is on, the phone's overlay goes through its gate first.
    pub(super) fn on_overlay_packet(&mut self, ptype: u8, plain: &[u8], now_us: i64) {
        if !self.overlay.pose {
            return;
        }
        let rx_ms = self.clock.tick_ms();
        let kind = match ptype {
            packet::OVERLAY => {
                if self.pad_gyro.enabled {
                    self.gate_overlay(plain, now_us, rx_ms);
                    self.overlay_queued = true;
                    return;
                }
                OverlayKind::Overlay
            }
            packet::OVERLAY_SAMPLES => OverlayKind::Samples,
            packet::OVERLAY_LAYOUT => OverlayKind::Layout,
            _ => OverlayKind::Frames,
        };
        self.overlay_inbox.put(kind, plain, now_us, rx_ms);
        self.overlay_queued = true;
    }

    pub(super) fn on_phone_stats_packet(&mut self, plain: &[u8], now_us: i64) {
        if !self.settings.diagnostics {
            return;
        }
        let p = codec::decode_phone_stats(plain);
        if p.rtt_typ_us > 0 {
            self.stats.phone_rtt_typ_us = p.rtt_typ_us;
        }
        let s = self.to_phone_second(&p, now_us);
        self.effects.push(Effect::PhoneSecond(s));
    }

    /// (the phone's clock offset, whether it is known yet).
    pub(super) fn clock_offset(&self) -> (i64, bool) {
        match &self.stats.last_link_info {
            Some(l) => (l.clock_offset_us, true),
            None => (0, false),
        }
    }

    /// PHONE_STATS on the engine's clock: its end is placed by the phone's time when the clock offset is known, so a
    /// late report keeps its second.
    pub(super) fn to_phone_second(&self, p: &PhoneStats, now_us: i64) -> PhoneSecond {
        let mut at = now_us;
        let (offset, have) = self.clock_offset();
        if have {
            // How long ago the phone ended that second (its clock's low 32 bits wrap every ~71 min).
            let age = (now_us.wrapping_sub(offset) as u32).wrapping_sub(p.time_us);
            if age < 10_000_000 {
                at = now_us - age as i64;
            }
        }
        PhoneSecond {
            at_us: at,
            states: p.states as i32,
            packets: p.packets as i32,
            failed: p.failed as i32,
            slow_sends: p.slow_sends as i32,
            send_max_ms: p.send_max_us as f32 / 1000.0,
            wake_late_ms: p.wake_late_max_us as f32 / 1000.0,
            gap_max_ms: p.state_gap_max_us as f32 / 1000.0,
            phone_tx: p.phone_tx_packets as i64,
            rtt_min_ms: if p.rtt_min_us >= 0 { p.rtt_min_us as f32 / 1000.0 } else { -1.0 },
            rtt_typ_ms: if p.rtt_typ_us >= 0 { p.rtt_typ_us as f32 / 1000.0 } else { -1.0 },
            drift_ppm: p.drift_ppb as f32 / 1000.0,
            pings: p.pings as i32,
            battery: p.setup.battery_pct as i32,
            setup_flags: p.setup.flags as i32,
            temp_deci_c: p.setup.temp_deci_c as i32,
            thermal: p.setup.thermal as i32,
            usb_vendor: p.setup.usb_vendor as i32,
            usb_product: p.setup.usb_product as i32,
            wifi_standard: p.setup.wifi_standard as i32,
        }
    }

    /// PAD_GYRO: which controller buttons ratchet or toggle the gyro; reads the PC controller while the phone's
    /// switch is on.
    pub(super) fn on_pad_gyro(&mut self, plain: &[u8]) {
        let was = self.pad_gyro.enabled;
        self.pad_gyro.decode(plain);
        if self.pad_gyro.enabled == was {
            return;
        }
        if self.pad_gyro.enabled {
            self.start_pc_pad();
        } else {
            self.stop_pc_pad();
            self.gate.clear_pc(); // off: no PC toggle or ratchet is left turning the gyro over
        }
        self.state_changed();
    }

    pub(super) fn start_pc_pad(&mut self) {
        if self.pc_reading {
            return;
        }
        self.pc_reading = true;
        self.pc_pad.start(self.slot_fn.clone());
        self.log("PC controller for gyro ratchet: on");
    }

    pub(super) fn stop_pc_pad(&mut self) {
        if !self.pc_reading {
            return;
        }
        self.pc_reading = false;
        if !self.capture.on() {
            self.pc_pad.stop();
        }
        self.log("PC controller for gyro ratchet: off");
    }

    /// The phone's "Press a key" screen opened or closed: the PC's keyboard, mouse and controller are read only
    /// meanwhile.
    pub(super) fn capture_changed(&mut self) {
        if self.capture.on() {
            self.key_listener.start();
            self.pc_pad.start(self.slot_fn.clone());
            self.log("phone listens for a key: reading the PC's keyboard, mouse and controller");
        } else {
            self.key_listener.stop();
            if !self.pc_reading {
                self.pc_pad.stop();
            }
            self.log("phone stopped listening for a key");
        }
        self.state_changed();
    }

    /// Ends a "Press a key" listen (the session ended, or the phone stopped resending CAPTURE).
    pub(super) fn stop_capture(&mut self) {
        if !self.capture.on() {
            return;
        }
        self.capture.stop();
        self.capture_changed();
    }

    pub(super) fn read_pc_pad(&mut self) {
        let held = self.pc_pad.read(&mut self.pc_presses);
        self.gate.update(
            &PcPadState { connected: held.is_some(), held: held.unwrap_or(0), presses: Some(&self.pc_presses) },
            &self.pad_gyro,
        );
        // What the overlays show of it (Fire, Aim, the handles): the reader's own copy, into the shared memory.
        let mut axes = [0f32; 6];
        let shown = self.pc_pad.peek(&mut axes);
        self.held.publish_pc_pad(shown.is_some(), shown.unwrap_or(0), &axes);
    }

    /// OVERLAY with the PC controller's gate (its state is the input's): the overlays turn with the axes on after
    /// the PC controller, and its ratchets count for "On ratchet".
    pub(super) fn gate_overlay(&mut self, plain: &[u8], now_us: i64, rx_ms: i64) {
        self.read_pc_pad();
        let eff = self.gate.effective_of(plain[OVERLAY_AXES_OFFSET], self.pc_gyro.may_move());
        self.overlay_inbox.put_gated(plain, now_us, rx_ms, eff, self.gate.flips() != 0, self.gate.ratchet_presses() as u8);
    }

    pub(super) fn on_debug_flags(&mut self, flags: u8, now_us: i64) {
        // The PC's switch follows the phone's when it changes; at a session's start, on wins on either side (the
        // phone follows HOST_STATUS the same way), so a misfire right at the start is logged.
        let phone_on = flags & link_info_flags::DEBUG_TRACE != 0;
        let seen = self.phone_diag_seen;
        self.phone_diag_seen = Some(phone_on);
        if (seen.is_none() && phone_on && !self.settings.diagnostics) || seen.is_some_and(|s| s != phone_on) {
            self.set_diagnostics(phone_on, "switched on the phone");
        }
        if !phone_on {
            self.debug_saves = -1;
            return;
        }
        let saves = ((flags & link_info_flags::DEBUG_SAVE_MASK) >> link_info_flags::DEBUG_SAVE_SHIFT) as i32;
        let asked = self.debug_saves >= 0 && saves != self.debug_saves;
        self.debug_saves = saves;
        if !asked {
            return;
        }
        if self.trace.enabled() {
            self.trace_line(TraceKind::Note, "saved (the phone asked)".into(), now_us);
        }
        self.effects.push(Effect::DebugSave);
    }

    /// One line of link statistics for the debug log.
    pub(super) fn debug_link_line(&self) -> String {
        let s = &self.stats;
        let lat = if s.lat_p50_us == wire::STATUS_UNKNOWN {
            "latency unknown".to_string()
        } else {
            format!("latency {} / {} ms (p50/p99)", ms1(s.lat_p50_us as i64), ms1(s.lat_p99_us as i64))
        };
        format!(
            "got {}/s · loss {}.{}% · {} · jitter {} ms · output {}{}{}{}",
            s.rx_per_sec,
            s.loss_permille / 10,
            s.loss_permille % 10,
            lat,
            ms1(s.jitter_us as i64),
            mode_name(self.pad_out()),
            if self.paused { " · paused" } else { "" },
            if self.locked { " · locked" } else { "" },
            if self.elevated_foreground || self.inject_failed { " · an admin window has focus (input blocked)" } else { "" },
        )
    }

    pub(super) fn handle_pending_control(&mut self, sid: u32, ptype: u8, plain: &[u8], now_us: i64) {
        if ptype == packet::PING {
            self.send_pong(sid, plain, now_us);
        } else if ptype == packet::BYE {
            self.remember_ended(sid);
            self.sessions.remove(sid);
        }
    }

    pub(super) fn on_state(&mut self, plain: &[u8], now_us: i64) {
        self.states += 1;
        // What holds up this STATE's hand-off from here (the input log names it when slow): the wait for the engine
        // lock to take this packet, then every lock wait and driver call until it is injected.
        self.hand_off = HandOffCauses::waited(self.datagram_wait.0, self.datagram_wait.1);
        self.rx_frame.decode(plain);
        if self.pad_gyro.enabled {
            self.read_pc_pad();
        }
        // The PC controller ratchets each sample by what it held then (same clock as now_us).
        {
            let pc_pad = &self.pc_pad;
            let held_at = |us: i64| pc_pad.held_at(us);
            let held_at: Option<&dyn crate::gyro::HeldAt> = if self.pad_gyro.enabled { Some(&held_at) } else { None };
            self.pc_gyro.apply(&mut self.rx_frame, now_us, &self.gate, &self.pad_gyro, held_at);
        }
        // A burst can hold a press and its release: inject the older frame first so no edge is lost. Frames that
        // differ only in motion still merge into one injection.
        // A Link test's frames carry fake mouse and wheel totals: where they start or stop, the gap to the real
        // totals is no movement. Inject what is pending on its own side, then rebase.
        let link_test = self.rx_frame.flags & state_flags::LINK_TEST != 0;
        if self.has_state_phone && link_test != self.last_state_link_test {
            if self.has_pending {
                self.flush_locked(now_us, true);
            }
            self.mouse.reset();
            self.catch_up.clear();
            self.acc_wheel = 0;
            self.acc_hwheel = 0;
        }
        self.last_state_link_test = link_test;
        if self.has_pending && edges_differ(&self.pending, &self.rx_frame) {
            self.flush_locked(now_us, true);
        } else if self.flushed_for_motion && !self.has_pending && edges_differ(&self.pending, &self.rx_frame) {
            // A MOTION already injected the frame before this one in the same burst: a pad press it dropped stays
            // visible.
            self.hold_pad_edge(now_us);
        }
        self.flushed_for_motion = false;
        self.pending.clone_from(&self.rx_frame);
        self.has_pending = true;
        self.held_outputs_dirty = true;
        self.released_for_silence = false;
        let f = &self.rx_frame;
        let d = self.mouse.apply(f.mouse_total_x, f.mouse_total_y, f.wheel_total, f.hwheel_total, f.hires, now_us);
        // Packets lost since the STATE before (seq is shared by every type) mean this delta also carries their
        // motion, over the phone time since that STATE.
        let span = if self.has_state_phone { f.phone_time_us.wrapping_sub(self.last_state_phone_us) as i32 as i64 } else { 0 };
        let lost = self.has_state_phone && self.stats.total_lost != self.lost_at_state;
        let phone_time = f.phone_time_us;
        let hires = f.hires;
        self.last_state_phone_us = phone_time;
        self.lost_at_state = self.stats.total_lost;
        self.has_state_phone = true;
        self.catch_up.add(d.dx, d.dy, span, lost);
        self.pending_recv_us = now_us;
        if self.rec_on() && self.recorder.is_some() {
            let f = &self.rx_frame;
            let moving = d.dx != 0 || d.dy != 0;
            let held = f.mouse_buttons != 0 || f.buttons != 0 || f.hat != HAT_CENTER || f.keys.iter().any(|&b| b != 0);
            if let Some(r) = self.recorder.as_mut() {
                r.state(phone_time, now_us, moving, moving || held, lost);
            }
        }
        // Plain STATE counts whole notches.
        self.acc_wheel = self.acc_wheel.wrapping_add(if hires { d.dw } else { d.dw.wrapping_mul(mapping::WHEEL_DELTA) });
        self.acc_hwheel = self.acc_hwheel.wrapping_add(d.dh);
        self.stats.on_state(phone_time, now_us);
    }

    pub(super) fn on_hello(&mut self, d: &[u8], from: SocketAddr, now_us: i64) {
        let Some(hello) = codec::decode_hello(d) else { return };
        let code = self.phones.iter().position(|p| p.id == hello.phone_id);
        let key = self.key_phones.iter().position(|p| p.phone_id == hello.phone_id);
        if code.is_none() && key.is_none() {
            self.send_error(error_code::NOT_PAIRED, d.len(), from, now_us);
            return;
        }
        let code = code.filter(|&i| codec::verify_mac(&self.phones[i].pair_key, d));
        let key = if code.is_some() { None } else { key.filter(|&i| codec::verify_mac(&self.key_phones[i].pair_key[..], d)) };
        if code.is_none() && key.is_none() {
            self.bad_auth += 1; // bad mac: no reply at all
            return;
        }
        // A retransmitted HELLO gets the same WELCOME and sid; it never disturbs the active session.
        if let Some(existing) = self.sessions.find_by_hello(&hello.phone_id, &hello.n_p) {
            let welcome = existing.welcome;
            self.reply(&welcome, from);
            return;
        }
        let flags = (if self.pad_driver_ok() { welcome_flags::VIGEM_OK } else { 0 })
            | welcome_flags::HIRES_WHEEL
            | welcome_flags::PC_GYRO
            | welcome_flags::MOTION;
        let (pair_key, name): (&[u8], &str) = match (code, key) {
            (Some(i), _) => (&self.phones[i].pair_key, &self.phones[i].name),
            (_, Some(i)) => (&self.key_phones[i].pair_key[..], &self.key_phones[i].name),
            _ => return,
        };
        let sid = self.sessions.create_pending(&hello, name, pair_key, &self.settings.host_id, self.settings.output_mode, flags, from, now_us);
        let Some(sid) = sid else {
            self.dropped += 1; // a replayed HELLO while the phone's newer attempt is pending: no reply
            return;
        };
        if let Some(s) = self.sessions.find(sid) {
            let welcome = s.welcome;
            self.reply(&welcome, from);
        }
    }

    pub(super) fn promote(&mut self, sid: u32, now_us: i64) {
        let Some(s) = self.sessions.find(sid) else { return };
        let phone_id = s.phone_id;
        let phone_name = s.phone_name.clone();
        self.debug_saves = -1;
        self.phone_diag_seen = None;
        let old = self.sessions.promote(sid);
        self.keep_awake_dirty = true;
        // A new session's OVERLAY totals start from a new base.
        self.overlay_inbox.mark(OverlayKind::TotalsReset, now_us, false);
        self.overlay_queued = true;
        if let Some(old) = old {
            if old.same_phone(&phone_id) {
                // The same phone moved to a new session (network change, HOST_SILENT recovery): what it holds stays
                // injected and its first STATE is diffed against it. The old session's last STATE goes in first; its
                // late copies draw no ERROR.
                if self.has_pending {
                    self.flush_locked(now_us, false);
                }
                self.remember_ended(old.session_id);
                // Its app may have restarted: the next layout is taken even with the version shown now, and its
                // press count starts again.
                self.overlay_inbox.mark(OverlayKind::Renew, now_us, false);
            } else {
                self.release_all_locked();
                self.send_host_bye(&old, host_bye_reason::REPLACED);
                // Nothing of the old phone's overlay or PC controller carries over.
                let now = self.clock.now_us();
                self.overlay_inbox.mark(OverlayKind::Clear, now, true);
                self.stop_capture();
                self.stop_pc_pad();
                self.pad_gyro.enabled = false;
                self.gate.reset();
                self.pc_gyro.reset();
            }
        }
        // The phone restarts its totals and gyro samples at 0 for a new session; the PC controller's toggle stays.
        self.mouse.reset();
        self.pc_gyro.rebase();
        // The phone starts with its rumble off: a game's ongoing rumble goes to it again.
        self.last_rumble = 0;
        self.rumble_repeats = 0;
        self.acc_wheel = 0;
        self.acc_hwheel = 0;
        self.catch_up.clear();
        self.has_state_phone = false;
        self.stats.reset();
        self.press.reset();
        self.released_for_silence = false;
        self.has_pending = false;
        self.pad_phone_id = Some(phone_id);
        self.plug_pad();
        self.free.wake_timers();
        if self.phones.iter().any(|p| p.id == phone_id) {
            if let Some(p) = self.settings.paired_phones.iter_mut().find(|p| p.phone_id == phone_id) {
                p.last_seen_utc = settings::utc_now();
            }
            self.settings_dirty = true;
        } else if let Some(k) = self.key_phones.iter_mut().find(|k| k.phone_id == phone_id) {
            k.last_seen_utc = settings::utc_now();
        }
        self.phone_list = None;
        self.log(format!("session started with '{phone_name}'"));
        if let Some(r) = self.rec() {
            r.session_started(&phone_name, now_us);
        }
        self.send_status(now_us);
        self.state_changed();
    }

    /// `edge`: a newer STATE with other keys or buttons replaces this one in the same burst.
    pub(super) fn flush_locked(&mut self, now_us: i64, edge: bool) {
        self.send_pending_rumble(now_us, false);
        // Without a new STATE, only a running catch-up has something to move.
        let frame = self.has_pending;
        if !frame && !self.catch_up.catching_up() {
            return;
        }
        self.has_pending = false;
        let mv = self.take_movement(now_us);
        if self.paused || self.locked {
            self.catch_up.clear();
            return; // baseline already updated, nothing injected
        }
        if !frame && mv.dx == 0 && mv.dy == 0 {
            return;
        }
        if frame {
            self.submit_pad(now_us);
            self.note_pad_presses(now_us);
            if edge {
                self.hold_pad_edge(now_us);
            }
        }
        self.inject_keys_and_mouse(mv, frame, now_us);
        if frame && self.settings.measure_buttons {
            let (offset, have) = self.clock_offset();
            let now = self.clock.now_us();
            self.press.on_injected(self.pending.phone_time_us, now, offset, have);
        }
    }

    /// This flush's mouse move (catch-up's share) and wheel; a link test's is counted, never moved.
    pub(super) fn take_movement(&mut self, now_us: i64) -> Movement {
        let (dx, dy) = self.catch_up.take(now_us);
        if self.catch_up.backlog_taken() {
            let (span, px, spread) = (self.catch_up.backlog_span_us(), self.catch_up.backlog_px(), self.catch_up.backlog_catch_up_us());
            if let Some(r) = self.rec() {
                r.catch_up(span, px, spread, now_us);
            }
        }
        let mv = Movement { dx, dy, dw: self.acc_wheel, dh: self.acc_hwheel };
        self.acc_wheel = 0;
        self.acc_hwheel = 0;
        if self.pending.flags & state_flags::LINK_TEST != 0 {
            return Movement::default();
        }
        mv
    }

    /// Sends what changed in keys and mouse since the last flush, with [mv]; times and records the hand-off.
    pub(super) fn inject_keys_and_mouse(&mut self, mv: Movement, frame: bool, now_us: i64) {
        let blocked = self.elevated_foreground;
        let before = self.injected_keys;
        let before_mouse = self.injected_mouse;
        let mut unknown = 0u32;
        let mdx = mv.dx.clamp(-wire::MAX_MOUSE_DELTA, wire::MAX_MOUSE_DELTA);
        let mdy = mv.dy.clamp(-wire::MAX_MOUSE_DELTA, wire::MAX_MOUSE_DELTA);
        let n = input_diff::diff(
            &mut self.injected_keys,
            &self.pending.keys,
            &mut self.injected_mouse,
            self.pending.mouse_buttons,
            mdx,
            mdy,
            mv.dw.clamp(-wire::MAX_WHEEL_DELTA_HIRES, wire::MAX_WHEEL_DELTA_HIRES),
            mv.dh.clamp(-wire::MAX_WHEEL_DELTA_HIRES, wire::MAX_WHEEL_DELTA_HIRES),
            &mut self.inject,
            &mut unknown,
        );
        self.unknown_usages += unknown as i64;
        if blocked {
            self.note_blocked_ups(&before, before_mouse);
        }
        if n == 0 {
            if frame && self.rec_on() {
                // Only the virtual controller changed: time this hand-off too (controller-only play has slow ones as well).
                let now = self.clock.now_us();
                let causes = self.hand_off;
                let recv = self.pending_recv_us;
                if let Some(r) = self.recorder.as_mut() {
                    r.pad_hand_off(recv, now, &causes);
                }
            }
            return;
        }
        let t0_ticks = self.clock.now_ticks();
        let t0 = self.clock.ticks_to_us(t0_ticks);
        let took = self.key_mouse.inject(&self.inject[..n]);
        let after = self.clock.now_us();
        self.hand_off.send_input_us = self.hand_off.send_input_us.saturating_add(after.saturating_sub(t0).max(0));
        self.hand_off.route = Some(self.key_mouse.route());
        // Diagnostics' delivery probe: when this move's hand-off started (numbers only).
        if (mdx | mdy) != 0 && took && self.free.move_watch.load(Ordering::Relaxed) {
            self.hooks.move_sent(t0_ticks, mdx, mdy);
        }
        if !took {
            // Windows dropped them: the ups are sent again once it takes input.
            if !blocked {
                self.note_blocked_ups(&before, before_mouse);
            }
            self.inject_failed();
        }
        if self.rec_on() {
            let recv = if frame { Some(self.pending_recv_us) } else { None };
            let causes = self.hand_off;
            if let Some(r) = self.recorder.as_mut() {
                r.inject(mv.dx, mv.dy, recv, after, !took, &causes);
            }
        }
        self.after_inject(n, now_us);
    }

    /// Counts the injection; a key or button change moves [held_version] (motion alone does not).
    pub(super) fn after_inject(&mut self, n: usize, now_us: i64) {
        self.injections += 1;
        if self.trace.enabled() {
            self.trace.on_inject(&self.inject[..n], now_us);
        }
        let motion_only = mapping::MOUSE_MOVE | mapping::MOUSE_WHEEL | mapping::MOUSE_HWHEEL;
        if self.inject[..n].iter().any(|e| e.kind == InjectKind::Key || e.flags & !motion_only != 0) {
            self.held_version = self.held_version.wrapping_add(1);
        }
    }

    /// Records when each pad button, hat direction and trigger of the frame just submitted was pressed.
    pub(super) fn note_pad_presses(&mut self, now_us: i64) {
        let now = PadPresses::of(&self.pending);
        let new = now.not_in(&self.last_pending);
        let mut pressed = new.buttons;
        let mut i = 0;
        while pressed != 0 {
            if pressed & 1 != 0 {
                self.pad_press_us[i] = now_us;
            }
            i += 1;
            pressed >>= 1;
        }
        if new.hat != HAT_CENTER {
            self.hat_press_us = now_us;
        }
        for i in 0..2 {
            if new.triggers[i] != 0 {
                self.trigger_press_us[i] = now_us;
            }
        }
        self.last_pending = now;
    }

    /// The pending frame was just injected with a newer one right behind it. SendInput queues both edges, but a game
    /// polling the pad would miss a button held for microseconds, so a button, hat direction or trigger pressed
    /// within the last PAD_EDGE_HOLD_US that the newer frame drops stays pressed for PAD_EDGE_HOLD_US. Anything held
    /// longer lets go at once.
    pub(super) fn hold_pad_edge(&mut self, now_us: i64) {
        let recent = now_us.saturating_sub(PAD_EDGE_HOLD_US);
        let mut fresh = self.last_pending.not_in(&PadPresses::of(&self.rx_frame));
        for i in 0..self.pad_press_us.len() {
            if self.pad_press_us[i] <= recent {
                fresh.buttons &= !(1 << i);
            }
        }
        if self.hat_press_us <= recent {
            fresh.hat = HAT_CENTER;
        }
        for i in 0..2 {
            if self.trigger_press_us[i] <= recent {
                fresh.triggers[i] = 0;
            }
        }
        self.hold_presses(fresh, now_us);
    }

    /// Keeps `fresh` pressed on the pad for PAD_EDGE_HOLD_US, whatever newer frames say.
    fn hold_presses(&mut self, fresh: PadPresses, now_us: i64) {
        if fresh == PadPresses::NONE {
            return;
        }
        let held = if now_us >= self.pad_hold_until_us { PadPresses::NONE } else { self.pad_hold };
        self.pad_hold = held.and(&fresh);
        self.pad_hold_until_us = now_us.saturating_add(PAD_EDGE_HOLD_US);
    }

    /// Gives the pad the pending frame (with any presses still held from a burst), when it changed or the pad
    /// refused the last one.
    pub(super) fn submit_pad(&mut self, now_us: i64) {
        self.pad_held = false;
        let mut merged = false;
        if now_us < self.pad_hold_until_us {
            let s = &self.pending;
            let now = PadPresses::of(s);
            let all = self.pad_hold.and(&now);
            if all != now {
                self.pad_merged.clone_from(&self.pending);
                self.pad_merged.buttons = all.buttons;
                self.pad_merged.hat = all.hat;
                self.pad_merged.lt = self.pending.lt.max(all.triggers[0]);
                self.pad_merged.rt = self.pending.rt.max(all.triggers[1]);
                merged = true;
                self.pad_held = true;
            }
        }
        // Buttons and sticks for a game on the local server go there, and the virtual pad rests.
        let local = self.pending.flags & state_flags::LOCAL_PAD != 0;
        let controls = if local { pad_mapper::to_ds4(if merged { &self.pad_merged } else { &self.pending }) } else { Ds4Frame::NEUTRAL };
        self.set_local_pad(local, controls);
        if !self.pad_frame_valid && now_us < self.pad_retry_after_us {
            return;
        }
        let s = if local {
            &self.pad_rest
        } else if merged {
            &self.pad_merged
        } else {
            &self.pending
        };
        let presses = PadPresses::of(s);
        let changed = !self.pad_frame_valid || self.pad_owed != PadOwed::Nothing;
        let submit = match self.pad_out() {
            output_mode::XBOX360 => {
                let x = pad_mapper::to_x360(s);
                let dropped = s.buttons & pad_mapper::X360_DROPPED_BUTTONS != 0;
                if dropped && !self.logged_x360_dropped {
                    self.logged_x360_dropped = true;
                    self.log("M1-M4/SHARE have no Xbox 360 button; dropped");
                }
                if !changed && x == self.last_x360 {
                    return;
                }
                let submit = self.try_submit_x360(&x);
                if submit == Submit::Taken {
                    self.last_x360 = x;
                    if self.trace.enabled() {
                        self.trace.on_x360(&x, now_us);
                    }
                }
                submit
            }
            // The DualSense takes the same buttons, sticks and motion.
            output_mode::DUALSHOCK4 | output_mode::DUALSENSE => {
                let f = pad_mapper::to_ds4(s);
                if !changed && f == self.last_ds4 {
                    return;
                }
                let m = self.ds4_motion.current();
                let submit = self.try_submit_ds4(&f, &m);
                if submit == Submit::Taken {
                    self.last_ds4 = f;
                    if self.trace.enabled() {
                        self.trace.on_ds4(&f, now_us);
                    }
                }
                submit
            }
            _ => return,
        };
        match submit {
            Submit::Taken => {
                self.pad_shown = presses;
                self.pad_frame_valid = true;
                self.pad_owed = PadOwed::Nothing;
            }
            // The next STATE (a repeat or keepalive at the latest) sends it again. A press let go by then still shows.
            Submit::Refused => {
                self.pad_owed = PadOwed::State;
                self.hold_presses(presses.not_in(&self.pad_shown), now_us);
            }
            // The next flush after it sends it again.
            Submit::Failed => self.pad_retry_after_us = now_us.saturating_add(PAD_RETRY_US),
        }
    }

    // A pad failure (bus handle gone after a driver reset, say) must never stop keyboard, mouse or a release.
    pub(super) fn try_submit_x360(&mut self, f: &X360Frame) -> Submit {
        let t0 = self.clock.now_us();
        let result = self.pad.submit_x360(f);
        self.pad_submitted(result, t0)
    }

    pub(super) fn try_submit_ds4(&mut self, f: &Ds4Frame, m: &Ds4Motion) -> Submit {
        let t0 = self.clock.now_us();
        let result = self.pad.submit_ds4(f, m);
        self.pad_submitted(result, t0)
    }

    fn pad_submitted(&mut self, result: Result<bool, SinkError>, t0: i64) -> Submit {
        let taken = match result {
            Ok(taken) => taken,
            Err(e) => {
                self.pad_failed(e);
                return Submit::Failed;
            }
        };
        let took = self.clock.now_us().saturating_sub(t0).max(0);
        self.hand_off.pad_us = self.hand_off.pad_us.saturating_add(took);
        self.logged_pad_failure = false;
        if taken { Submit::Taken } else { Submit::Refused }
    }

    /// MOTION: each new sample goes to the DualShock 4 or DualSense as its own report, with the buttons and sticks it
    /// shows now, so the game sees every turn at the time it was measured.
    pub(super) fn on_motion(&mut self, plain: &[u8], now_us: i64) {
        if !self.motion_frame.decode(plain) {
            return;
        }
        let blocked = self.paused || self.locked || self.released_for_silence;
        if self.motion_frame.for_emulators() && !blocked {
            self.feed_emulators(now_us);
        }
        // With the buttons on the local server the virtual pad's gyro rests too, or a game reading both turns twice.
        if !self.pad_takes_motion() || blocked || self.local_pad {
            return;
        }
        let n = self.ds4_motion.take(&self.motion_frame, &mut self.motion_out, now_us);
        // Each reading is a driver call: inject the STATE this burst holds first, so its keys, mouse and pad frame do
        // not wait for them, and the readings carry its buttons.
        if n > 0 && self.has_pending {
            self.flush_locked(now_us, false);
            self.flushed_for_motion = true;
        }
        self.submit_motion(n);
    }

    /// Motion for emulators: the new samples go to the cemuhook server's queue (the watchdog starts it on its next
    /// tick the first time). Paused or locked, nothing goes and the server's feed comes to rest as the pad's does.
    fn feed_emulators(&mut self, now_us: i64) {
        self.dsu_wanted = true;
        let n = self.dsu_feed.take(&self.motion_frame, &mut self.dsu_out, now_us);
        if let Some(s) = &self.dsu {
            s.push(&self.dsu_out[..n]);
        }
    }

    /// The controls for the cemuhook server, handed over when they changed: a copy and a wake, as for a reading.
    pub(super) fn set_local_pad(&mut self, local: bool, controls: Ds4Frame) {
        if local {
            self.dsu_wanted = true;
        }
        if self.local_pad == local && self.dsu_controls == controls {
            return;
        }
        self.local_pad = local;
        self.dsu_controls = controls;
        if let Some(s) = &self.dsu {
            s.set_controls(controls, local);
        }
    }

    /// Sends the first `n` readings of `motion_out` with the pad's current frame.
    pub(super) fn submit_motion(&mut self, n: usize) {
        let f = if self.pad_frame_valid { self.last_ds4 } else { Ds4Frame::NEUTRAL };
        for i in 0..n.min(motion::MAX_SAMPLES) {
            let m = self.motion_out[i];
            // A refused reading is just skipped: the next one is newer.
            if self.try_submit_ds4(&f, &m) == Submit::Failed {
                return;
            }
        }
    }

    pub(super) fn pad_failed(&mut self, e: SinkError) {
        self.exceptions += 1;
        self.pad_frame_valid = false;
        // The sink says the pad is gone: plugging again blocks in the driver, so the watchdog has the pad thread do it.
        if !self.pad_lost && !self.pad_busy && self.pad_want != output_mode::NONE && self.pad.plugged() == output_mode::NONE {
            self.free.stop_rumble();
            self.pad_lost = true;
            self.pad_replug_at_us = i64::MIN;
            self.pad_replug_gap_us = PAD_REPLUG_US;
        }
        if self.logged_pad_failure {
            return;
        }
        self.logged_pad_failure = true;
        self.log(format!("pad submit failed: {e}"));
    }

}
