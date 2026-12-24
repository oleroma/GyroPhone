//! The engine's public face: what the input host, the server and the watchdog call (HostEngine).

use super::*;

// =====================================================================================================================
// The public face
// =====================================================================================================================

impl HostEngine {
    // One struct literal: every field of the engine's state is set here, in one place.
    #[allow(clippy::too_many_lines)]
    pub fn new(
        mut settings: HostSettings,
        pad: Arc<dyn PadSink>,
        key_mouse: Arc<dyn KeyMouseSink>,
        protector: Arc<dyn KeyProtector>,
        options: EngineOptions,
    ) -> Arc<HostEngine> {
        let shared = options.shared.unwrap_or_else(SharedRegion::in_process);
        let before = settings.serialize();
        settings.normalize();
        let settings_dirty = settings.serialize() != before;
        let trace = Arc::new(Trace::new(shared.debug()));
        let free = new_free(&pad);
        let slot_free = free.clone();
        let slot_fn: Arc<dyn Fn() -> i32 + Send + Sync> = Arc::new(move || {
            // The slot question may block briefly: asked with the sink's own handle, outside every lock.
            let pad = slot_free.pad_now.lock().unwrap_or_else(|e| e.into_inner()).clone();
            pad.xinput_slot()
        });
        let host_key = options.host_key.map(Arc::new);
        let mut catch_up = MouseCatchUp::new();
        catch_up.max_us = settings.catch_up_ms as i64 * 1000;
        let mut inner = Inner {
            free: free.clone(),
            clock: options.clock.clone(),
            hooks: options.hooks.clone(),
            trace: trace.clone(),
            effects: Vec::new(),
            inline_workers: options.inline_workers,
            datagram_wait: (0, None),
            hand_off: HandOffCauses::NONE,
            held: shared.held(),
            connected_shown: false,
            pad_gyro_shown: false,
            held_outputs_dirty: false,
            overlay_inbox: shared.overlays(),
            overlay_queued: false,
            keep_awake_dirty: false,
            key_mouse,
            protector,
            phones: Vec::new(),
            code_keys_waiting: false,
            host_key_id: host_key.as_ref().map(|k| key_pairing::key_id(k.public_key())),
            host_key_fingerprint: host_key.as_ref().map(|k| key_pairing::fingerprint(k.public_key())),
            host_key,
            key_phones: Vec::new(),
            authorized_key_ids: Vec::new(),
            authorized_list: Vec::new(),
            qr: None,
            qr_serial: 0,
            sessions: SessionManager::new(options.session_random.unwrap_or_else(crate::session::system_random)),
            pairing: PairingManager::new(
                options.pairing_random.unwrap_or_else(crate::session::system_random),
                options.new_pair_key.unwrap_or_else(|| Box::new(P256::generate)),
            ),
            error_limiter: RateLimiter::new(wire::ERROR_RATE_PER_IP, wire::ERROR_RATE_GLOBAL),
            foreign_open_limiter: RateLimiter::new(wire::ERROR_RATE_PER_IP, wire::ERROR_RATE_GLOBAL),
            stats: LinkStats::new(),
            pad: pad.clone(),
            pad_want: output_mode::NONE,
            pad_busy: false,
            pad_retired: Vec::new(),
            pad_lost: false,
            pad_replug_at_us: 0,
            pad_replug_gap_us: 0,
            pad_idle_from_us: 0,
            pad_phone_id: None,
            sender: None,
            rx_frame: StateFrame::default(),
            pc_pad: Arc::new(NullPcPad),
            slot_fn,
            key_listener: Arc::new(NullKeyMouseListener),
            capture: PressCapture::new(),
            captured_plain: [0; wire::CAPTURED_PLAIN],
            pad_gyro: PadGyroConfig::default(),
            gate: GyroGate::default(),
            pc_gyro: PcGyro::default(),
            motion_frame: MotionFrame::default(),
            ds4_motion: Ds4MotionFeed::new(),
            motion_out: [Ds4Motion::NEUTRAL; motion::MAX_SAMPLES],
            dsu: None,
            dsu_wanted: false,
            dsu_port: dsu::DEFAULT_PORT,
            dsu_state: DsuState::Starting,
            dsu_retry_us: i64::MIN,
            dsu_logged_failure: false,
            dsu_feed: Ds4MotionFeed::new(),
            dsu_out: [Ds4Motion::NEUTRAL; motion::MAX_SAMPLES],
            local_pad: false,
            dsu_controls: Ds4Frame::NEUTRAL,
            pad_rest: StateFrame::default(),
            pc_presses: [0; PC_PAD_PLACES],
            pc_reading: false,
            pending: StateFrame::default(),
            has_pending: false,
            mouse: MouseDeltaTracker::new(),
            acc_wheel: 0,
            acc_hwheel: 0,
            catch_up,
            last_state_phone_us: 0,
            has_state_phone: false,
            last_state_link_test: false,
            flushed_for_motion: false,
            lost_at_state: 0,
            pending_recv_us: -1,
            injected_keys: [0; KEY_BITMAP_SIZE],
            injected_mouse: 0,
            held_version: 0,
            blocked_ups: [0; KEY_BITMAP_SIZE],
            blocked_mouse_ups: 0,
            inject: [InjectEvent::default(); input_diff::MAX_EVENTS],
            key_repeat: KeyRepeat::new(),
            release_events: [InjectEvent::default(); input_diff::MAX_RELEASE_EVENTS],
            last_x360: X360Frame::NEUTRAL,
            last_ds4: Ds4Frame::NEUTRAL,
            pad_frame_valid: false,
            pad_retry_after_us: i64::MIN,
            pad_owed: PadOwed::Nothing,
            pad_shown: PadPresses::NONE,
            pad_hold: PadPresses::NONE,
            pad_hold_until_us: i64::MIN,
            pad_held: false,
            pad_merged: StateFrame::default(),
            last_pending: PadPresses::NONE,
            pad_press_us: [i64::MIN; 16],
            hat_press_us: i64::MIN,
            trigger_press_us: [i64::MIN; 2],
            paused: false,
            locked: false,
            released_for_silence: false,
            elevated_foreground: false,
            network_public: false,
            pc_setup: 0,
            inject_failed: false,
            overlay: OverlayAsks::default(),
            press: PressLatency::new(),
            link_test_until_us: i64::MIN,
            test_mode_off_repeats: 0,
            status_second: i64::MIN,
            key_labels: None,
            last_rumble: 0,
            rumble_repeats: 0,
            last_rumble_us: -RUMBLE_MIN_INTERVAL_US,
            settings_dirty,
            any_datagram: false,
            logged_x360_dropped: false,
            logged_pad_failure: false,
            ended_sids: [0; 4],
            ended_until_us: [0; 4],
            ended_next: 0,
            issued_token_ids: [None; 4],
            issued_next: 0,
            datagrams: 0,
            dropped: 0,
            bad_auth: 0,
            states: 0,
            injections: 0,
            unknown_usages: 0,
            errors: 0,
            exceptions: 0,
            debug_saves: -1,
            phone_diag_seen: None,
            diag_saves: 0,
            recorder: None,
            link_watch: false,
            phone_list: None,
            settings,
        };
        if inner.settings.diagnostics {
            inner.trace_set_on(true, "on since the last run");
        }
        pad.set_rumble_handler(Some(rumble_handler(&free)));
        inner.load_code_phones();
        let diag = inner.settings.diagnostics;
        let engine = Arc::new_cyclic(|me| HostEngine {
            me: me.clone(),
            inner: Mutex::new(inner),
            free,
            clock: options.clock,
            events: options.events,
            prompt: options.prompt,
            hooks: options.hooks,
            trace,
            shared,
            inline_workers: options.inline_workers,
            rec_out: Mutex::new(Vec::new()),
            diag_applied: Mutex::new(diag),
            flight_gate: Mutex::new(()),
            stall_sleep: Mutex::new(None),
            stall_watch: Mutex::new(None),
        });
        // Hands over what the construction queued (unreadable keys, "diagnostics on").
        drop(engine.lock(Role::Ui));
        engine
    }

    /// Takes the engine lock for `role`. When the rx thread had to wait, how long and for whom is kept for the input
    /// log's slow hand-offs.
    pub(super) fn lock(&self, role: Role) -> Guard<'_> {
        let g = match self.inner.try_lock() {
            Ok(mut g) => {
                if role == Role::Input {
                    g.datagram_wait = (0, None);
                }
                g
            }
            Err(TryLockError::Poisoned(p)) => p.into_inner(),
            Err(TryLockError::WouldBlock) => {
                let by = role_name(self.free.holder.load(Ordering::Relaxed));
                let t0 = self.clock.now_us();
                let mut g = self.inner.lock().unwrap_or_else(|e| e.into_inner());
                if role == Role::Input {
                    let waited = self.clock.now_us().saturating_sub(t0).max(0);
                    g.datagram_wait = (waited, Some(by));
                    // A wait while a STATE is pending holds up its hand-off too.
                    if g.has_pending {
                        g.hand_off.add_lock_wait(waited, Some(by));
                    }
                }
                g
            }
        };
        self.free.holder.store(role as u8, Ordering::Relaxed);
        Guard { e: self, g: Some(g), role }
    }

    pub(super) fn run_effect(&self, effect: Effect, role: Role) {
        match effect {
            Effect::Log(m) => self.events.log(&m),
            Effect::StateChanged => self.events.state_changed(),
            Effect::Trace(us, kind, text) => self.hooks.debug_line(us, kind, &text),
            Effect::PromptShow(id, name, sas) => self.prompt.show(id, &name, &sas),
            Effect::PromptClose(id) => self.prompt.close(id),
            Effect::DebugSave => self.hooks.debug_save_requested(),
            Effect::PhoneSecond(s) => self.hooks.phone_second(&s),
            Effect::ResizeFlight => {
                // A ring of tens of MB: never made on the rx thread.
                if role != Role::Input || self.inline_workers {
                    self.set_flight(true);
                } else if let Some(me) = self.me.upgrade() {
                    let _ = std::thread::Builder::new().name("gp-flight".into()).spawn(move || me.set_flight(true));
                }
            }
            Effect::ApplyDiagnostics => {
                // DiagnosticsChanged starts or stops threads (the delivery probe): never on the rx thread.
                if role != Role::Input || self.inline_workers {
                    self.apply_diagnostics();
                } else if !self.free.diag_apply_queued.swap(true, Ordering::SeqCst) {
                    if let Some(me) = self.me.upgrade() {
                        let spawned = std::thread::Builder::new().name("gp-diag-switch".into()).spawn(move || me.apply_diagnostics());
                        if spawned.is_err() {
                            self.free.diag_apply_queued.store(false, Ordering::SeqCst);
                        }
                    }
                }
            }
            Effect::StartPadJob => {
                if let Some(me) = self.me.upgrade() {
                    let spawned = std::thread::Builder::new().name("gp-pad".into()).spawn(move || me.pad_job());
                    if spawned.is_err() {
                        // No thread to be had: the pad stays as it is; the next request tries again.
                        let mut g = self.lock(Role::Pad);
                        g.pad_busy = false;
                        g.retry_unplugged_pad();
                        g.free.pad_idle.set();
                        g.log("pad thread could not start");
                    }
                }
            }
            Effect::StartEnroll(serial, save, key) => {
                if let Some(me) = self.me.upgrade() {
                    let (save2, key2) = (save.clone(), key.clone());
                    let spawned = std::thread::Builder::new().name("gp-enroll".into()).spawn(move || me.save_enrolled(serial, save2, key2));
                    if spawned.is_err() {
                        let mut g = self.lock(Role::Ui);
                        if let Some(q) = g.qr.as_mut().filter(|q| q.serial == serial) {
                            q.saving = false; // the phone's next KEY_ENROLL tries again
                        }
                    }
                }
            }
        }
    }

    /// Tells `diagnostics_changed` Diagnostics as it is now; outside the engine lock.
    pub(super) fn apply_diagnostics(&self) {
        let mut applied = self.diag_applied.lock().unwrap_or_else(|e| e.into_inner());
        self.free.diag_apply_queued.store(false, Ordering::SeqCst);
        let on = self.lock(Role::Ui).settings.diagnostics;
        if on == *applied {
            return;
        }
        *applied = on;
        self.set_stall_watch(on);
        self.set_flight(on);
        self.hooks.diagnostics_changed(on);
    }

    /// The exact sleep Diagnostics' PC stall watch uses (a high-resolution waitable timer on Windows); None: no stall
    /// watch. Starts it when Diagnostics is on already.
    pub fn set_stall_sleep(&self, sleep: Option<TickSleepFactory>) {
        *self.stall_sleep.lock().unwrap_or_else(|e| e.into_inner()) = sleep;
        let on = self.lock(Role::Ui).settings.diagnostics;
        if on {
            self.set_stall_watch(true);
        }
    }

    /// Diagnostics' per-packet record (`FlightRecorder`): made outside the engine lock, sized for the minutes Diagnostics
    /// keeps, handed to the input log under the lock, dropped when Diagnostics goes off. A new size (Keep) takes the
    /// old record's packets over: nearly all before the lock, the few that came meanwhile under it.
    pub(super) fn set_flight(&self, on: bool) {
        let _one = self.flight_gate.lock().unwrap_or_else(|e| e.into_inner());
        let (minutes, old) = {
            let g = self.lock(Role::Ui);
            (g.settings.diagnostics_minutes, g.recorder.as_ref().and_then(|r| r.flight.clone()))
        };
        let new = on.then(|| Arc::new(FlightRecorder::new(minutes)));
        let carry = new.as_ref().zip(old.as_ref());
        let next = carry.map_or(0, |(new, old)| new.take_over(old, 0, false));
        let mut g = self.lock(Role::Ui);
        if let Some((new, old)) = carry {
            new.take_over(old, next, true);
        }
        if let Some(r) = g.recorder.as_mut() {
            r.flight = new;
        }
    }

    /// Writes the per-packet record of the minutes Diagnostics keeps into `folder`; None without one. Any thread but
    /// the rx thread: the copy runs outside the engine lock.
    pub fn save_flight(&self, folder: &std::path::Path) -> Option<std::io::Result<std::path::PathBuf>> {
        let (f, now, from) = {
            let g = self.lock(Role::Ui);
            let f = g.recorder.as_ref().and_then(|r| r.flight.clone());
            let now = self.clock.now_us();
            (f, now, now - g.settings.diagnostics_minutes as i64 * 60_000_000)
        };
        let f = f?;
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0)
            .to_string();
        Some(f.save(folder, &stamp, from, now))
    }

    /// Diagnostics' PC stall watch (`StallWatch`): runs only while Diagnostics is on; outside the engine lock.
    pub(super) fn set_stall_watch(&self, on: bool) {
        let Some(sleep) = self.stall_sleep.lock().unwrap_or_else(|e| e.into_inner()).clone() else { return };
        let watch = {
            let mut w = self.stall_watch.lock().unwrap_or_else(|e| e.into_inner());
            if on {
                let watch = w.get_or_insert_with(|| Arc::new(StallWatch::new(sleep, self.clock.clone()))).clone();
                watch.start();
                Some(watch)
            } else {
                if let Some(watch) = w.as_ref() {
                    watch.stop();
                }
                None
            }
        };
        let mut g = self.lock(Role::Ui);
        if let Some(r) = g.recorder.as_mut() {
            r.stall = watch;
        }
    }

    /// The pad thread: plugs or unplugs outside the lock until the pad is what was last asked for.
    pub(super) fn pad_job(&self) {
        let mut done: Option<(Arc<dyn PadSink>, u8)> = None;
        let mut failed: Option<String> = None;
        loop {
            let (retired, pad, want) = {
                let mut g = self.lock(Role::Pad);
                if let Some(f) = failed.take() {
                    g.log(f);
                }
                if let Some((pad, want)) = &done {
                    if Arc::ptr_eq(pad, &g.pad) && *want == g.pad_want && g.pad_retired.is_empty() {
                        g.pad_job_done(false);
                        return;
                    }
                }
                (std::mem::take(&mut g.pad_retired), g.pad.clone(), g.pad_want)
            };
            failed = pad_work(&retired, &pad, want, &self.free);
            done = Some((pad, want));
        }
    }

    /// The QR enrolment's worker: saves the phone's key file, then authorizes it.
    pub(super) fn save_enrolled(&self, serial: u64, save: EnrollSave, key: PubKeyFile) {
        let host_key = self.lock(Role::Ui).host_key.clone();
        let enrolled = enroll_work(&save, &key, host_key.as_deref());
        self.lock(Role::Ui).finish_enroll(serial, key, enrolled);
    }

    /// Diagnostics' raw-event side (for the companion's header lines).
    pub fn trace(&self) -> &Trace {
        &self.trace
    }

    /// The memory the companion's side reads.
    pub fn shared(&self) -> &SharedRegion {
        &self.shared
    }

    /// The input log; None = none. Set before `start`.
    pub fn set_recorder(&self, recorder: Option<InputRecorder>) {
        let mut g = self.lock(Role::Ui);
        g.recorder = recorder;
        let writing = g.writing();
        if let Some(r) = g.recorder.as_mut() {
            r.write_lines = writing;
        }
    }

    /// A copy of the settings as they are now.
    pub fn settings(&self) -> HostSettings {
        self.lock(Role::Ui).settings.clone()
    }

    pub fn attach_sender(&self, sender: Arc<dyn DatagramSender>) {
        let mut g = self.lock(Role::Ui);
        g.sender = Some(sender);
        g.keep_awake_dirty = true;
    }

    /// Call once after construction: opens the pairing window on first run when nothing is paired.
    pub fn start(&self, now_us: i64) {
        let mut g = self.lock(Role::Ui);
        if g.phones.is_empty() && g.key_phones.is_empty() {
            g.pairing.open(now_us);
        }
    }

    /// Validates and handles one datagram (SPEC 1.7 order). Control replies go out inline; a STATE is kept for flush.
    pub fn on_datagram(&self, d: &[u8], from: SocketAddr, now_us: i64) {
        let mut g = self.lock(Role::Input);
        g.datagrams += 1;
        if !g.any_datagram {
            g.any_datagram = true;
            g.state_changed();
        }
        g.handle(d, from, now_us);
    }

    /// Injects the newest STATE received since the last flush: pad only when the mapped frame changed, keys and mouse
    /// only with events.
    pub fn flush(&self, now_us: i64) {
        let mut g = self.lock(Role::Input);
        g.flushed_for_motion = false; // the burst ended
        g.flush_locked(now_us, false);
    }

    /// A lost or late stretch of mouse motion is still catching up: `flush` should run within a millisecond, even
    /// without packets. Lock-free.
    pub fn mouse_catching_up(&self) -> bool {
        self.free.catching_up.load(Ordering::Relaxed)
    }

    /// A Link test runs: the input log's lines go to input.log for tools/link-test.sh. Lock-free.
    pub fn link_test_running(&self) -> bool {
        self.free.link_test_until_us.load(Ordering::Relaxed) != i64::MIN
    }

    /// Watchdog tick (every WATCHDOG_TICK_MS): silence release, session drop, pending expiry, pairing timers, 1 Hz
    /// HOST_STATUS.
    pub fn on_tick(&self, now_us: i64) {
        self.lock(Role::Watchdog).tick(now_us);
    }

    /// Motion for emulators: the port the cemuhook server takes when it starts (default `dsu::DEFAULT_PORT`; 0, any
    /// free port, for tests).
    pub fn set_emulator_motion_port(&self, port: u16) {
        self.lock(Role::Ui).dsu_port = port;
    }

    /// The port the cemuhook server listens on, 0 while none runs.
    pub fn emulator_motion_port(&self) -> u16 {
        self.lock(Role::Ui).dsu.as_ref().map_or(0, |s| s.port())
    }

    /// The Performance page is shown or an FPS overlay is on: the link's seconds are counted for them (nothing is
    /// written without the input log).
    pub fn set_link_watch(&self, on: bool) {
        let mut g = self.lock(Role::Ui);
        if on == g.link_watch {
            return;
        }
        let was = g.rec_on();
        let was_writing = g.writing();
        g.link_watch = on;
        g.recorder_switched(was, was_writing, if on { "link shown" } else { "link no longer shown" });
    }

    /// "Diagnostics": every log at once, told to the phone (whose switch follows) and started at once for a session
    /// already up. Off, all of it stops.
    pub fn set_diagnostics(&self, on: bool) {
        self.lock(Role::Ui).set_diagnostics(on, "switched on the PC");
    }

    /// "Keep" under Diagnostics: how many minutes it keeps and a Save writes.
    pub fn set_diagnostics_minutes(&self, minutes: i32) {
        self.lock(Role::Ui).set_diagnostics_minutes(minutes);
    }

    /// Diagnostics' Save on the PC: tells the phone to save its side (TEST_MODE counter) and saves this side.
    pub fn save_diagnostics(&self) {
        self.lock(Role::Ui).save_diagnostics();
    }

    /// Saves "Read this PC's keys for Press a key"; turned off while the phone listens, the PC stops being read at once.
    pub fn set_press_key_listen(&self, on: bool) {
        let mut g = self.lock(Role::Ui);
        if on == g.settings.press_key_listen {
            return;
        }
        g.settings.press_key_listen = on;
        g.settings_dirty = true;
        if !on {
            g.stop_capture();
        }
    }

    pub fn set_press_key_notice(&self, on: bool) {
        let mut g = self.lock(Role::Ui);
        if on == g.settings.press_key_notice {
            return;
        }
        g.settings.press_key_notice = on;
        g.settings_dirty = true;
    }

    /// Uses `listener` to read this PC's keyboard and mouse for "Press a key" (Windows: raw input).
    pub fn set_key_mouse_listener(&self, listener: Arc<dyn KeyMouseListener>) {
        let mut g = self.lock(Role::Ui);
        let on = g.capture.on();
        if on {
            g.key_listener.stop();
        }
        g.key_listener = listener;
        if on {
            g.key_listener.start();
        }
    }

    /// Uses `pad` as the controller plugged into this PC (Windows: XInput).
    pub fn set_pc_pad(&self, pad: Arc<dyn PcPad>) {
        let mut g = self.lock(Role::Ui);
        let reading = g.pc_reading;
        let capturing = g.capture.on();
        g.stop_pc_pad();
        g.pc_pad.stop();
        g.pc_pad = pad;
        if reading {
            g.start_pc_pad();
        }
        if capturing {
            g.pc_pad.start(g.slot_fn.clone());
        }
    }

    /// The PC keyboard layout's key labels from the watchdog's probe; sent with every HOST_STATUS, at once when they
    /// change. Returns true when they changed (the companion's key names follow).
    pub fn set_key_labels(&self, labels: Option<KeyLabels>) -> bool {
        let Some(labels) = labels else { return false };
        let mut g = self.lock(Role::Probes);
        if g.key_labels.as_ref() == Some(&labels) {
            return false;
        }
        g.key_labels = Some(labels);
        let now = g.clock.now_us();
        g.send_status(now);
        true
    }

    /// Environment flags from the watchdog's probes (taken outside the lock).
    pub fn set_environment(&self, elevated_foreground: bool, network_public: bool) {
        let mut g = self.lock(Role::Probes);
        if elevated_foreground == g.elevated_foreground && network_public == g.network_public {
            return;
        }
        let was_blocked = g.blocked();
        g.elevated_foreground = elevated_foreground;
        g.network_public = network_public;
        if was_blocked && !g.blocked() {
            g.resync_after_block();
        }
        g.state_changed();
    }

    /// The PC's setup bits from the watchdog's probe; sent with the next HOST_STATUS.
    pub fn set_pc_setup(&self, bits: u8) {
        self.lock(Role::Probes).pc_setup = bits & host_status_flags2::SETUP_MASK;
    }

    /// The injected held set into `keys`; returns the mouse buttons and the set's version. Lock-free.
    pub fn held_snapshot(&self, keys: &mut [u8; KEY_BITMAP_SIZE]) -> (u8, i32) {
        self.free.injected.read(keys)
    }

    /// The settings as JSON if they changed (written by the caller). The JSON is made after the lock is let go, so
    /// a slow serialization never holds up input.
    pub fn take_dirty_settings(&self) -> Option<String> {
        let copy = {
            let mut g = self.lock(Role::Settings);
            if !g.settings_dirty {
                return None;
            }
            g.settings_dirty = false;
            g.settings.clone()
        };
        Some(copy.serialize())
    }

    /// A write of what `take_dirty_settings` returned failed: it is written again later.
    pub fn mark_settings_dirty(&self) {
        self.lock(Role::Settings).settings_dirty = true;
    }

    pub fn answer_pair(&self, attempt_id: u32, allow: bool) {
        let mut g = self.lock(Role::Ui);
        let now = g.clock.now_us();
        g.pairing.answer(attempt_id, allow, now);
        g.pair_events();
        g.state_changed();
    }

    /// Shows a QR code: returns its one-time token (None without a host key). The first phone that sends KEY_ENROLL
    /// with it is authorized: `save` writes its key file. Lasts QR_PAIRING_S or until `close_qr_pairing`; opening
    /// again replaces the token.
    pub fn open_qr_pairing(&self, save: EnrollSave) -> Option<[u8; wire::QR_TOKEN_SIZE]> {
        let mut g = self.lock(Role::Ui);
        g.host_key.as_ref()?;
        let token = qr_pairing::new_token();
        let token_id = qr_pairing::token_id(&token);
        g.qr_serial += 1;
        let now = g.clock.now_us();
        g.qr = Some(QrSession {
            serial: g.qr_serial,
            token: Zeroizing::new(token),
            token_id,
            expires_us: now.saturating_add(wire::QR_PAIRING_S * 1_000_000),
            save,
            enrolled_key: None,
            saving: false,
            enrolled_name: None,
        });
        let at = g.issued_next;
        g.issued_token_ids[at] = Some(token_id);
        g.issued_next = (at + 1) % g.issued_token_ids.len();
        g.state_changed();
        Some(token)
    }

    pub fn close_qr_pairing(&self) {
        let mut g = self.lock(Role::Ui);
        g.qr = None;
        g.state_changed();
    }

    /// The host key, when it could not be read at start-up (host.key held by another program) and a later try got
    /// it: key file and QR code pairing start working. Ignored once there is a key.
    pub fn set_host_key(&self, key: P256) -> bool {
        let mut g = self.lock(Role::Ui);
        if g.host_key.is_some() {
            return false;
        }
        g.host_key_id = Some(key_pairing::key_id(key.public_key()));
        g.host_key_fingerprint = Some(key_pairing::fingerprint(key.public_key()));
        g.host_key = Some(Arc::new(key));
        g.state_changed();
        true
    }

    /// This host's public key, for the QR code (None without key pairing).
    pub fn host_public_key(&self) -> Option<PublicKey> {
        self.lock(Role::Ui).host_key.as_ref().map(|k| *k.public_key())
    }

    pub fn open_pairing_window(&self) {
        let mut g = self.lock(Role::Ui);
        let now = g.clock.now_us();
        g.pairing.open(now);
        g.state_changed();
    }

    pub fn close_pairing_window(&self) {
        let mut g = self.lock(Role::Ui);
        g.pairing.close();
        g.pair_events();
        g.state_changed();
    }

    pub fn set_output_mode(&self, mode: u8) {
        let mut g = self.lock(Role::Ui);
        if mode == g.settings.output_mode {
            return;
        }
        g.release_all_locked();
        g.settings.output_mode = mode;
        g.settings_dirty = true;
        // The old pad goes and, with a session, the new one comes, on the pad thread: the menu never waits.
        if g.sessions.active().is_some() {
            g.plug_pad();
        } else {
            g.request_pad(output_mode::NONE);
        }
        g.state_changed();
    }

    /// "Start with Windows" preference; the caller updates the HKCU Run entry.
    pub fn set_start_with_windows(&self, enabled: bool) {
        let mut g = self.lock(Role::Ui);
        if enabled == g.settings.start_with_windows {
            return;
        }
        g.settings.start_with_windows = enabled;
        g.settings_dirty = true;
    }

    /// "Catch-up time" (ms; 0 = off): the longest a lost or late stretch of mouse motion is spread over.
    pub fn set_catch_up_ms(&self, ms: i32) {
        let mut g = self.lock(Role::Ui);
        let ms = settings::clamp_catch_up_ms(ms);
        if ms == g.settings.catch_up_ms {
            return;
        }
        g.settings.catch_up_ms = ms;
        g.catch_up.max_us = ms as i64 * 1000;
        g.settings_dirty = true;
    }

    /// "Hold keys through gaps" (ms): how long held input stays held while the phone's packets stop.
    pub fn set_hold_through_gap_ms(&self, ms: i32) {
        let mut g = self.lock(Role::Ui);
        let ms = settings::clamp_hold_through_gap_ms(ms);
        if ms == g.settings.hold_through_gap_ms {
            return;
        }
        g.settings.hold_through_gap_ms = ms;
        g.settings_dirty = true;
    }

    /// "Pause Wi-Fi scans while playing" is on.
    pub fn pause_wifi_scans(&self) -> bool {
        self.lock(Role::Ui).settings.pause_wifi_scans
    }

    /// "Pause Wi-Fi scans while playing": the watchdog's probe reads it each second.
    pub fn set_pause_wifi_scans(&self, on: bool) {
        let mut g = self.lock(Role::Ui);
        if on == g.settings.pause_wifi_scans {
            return;
        }
        g.settings.pause_wifi_scans = on;
        g.settings_dirty = true;
    }

    /// "Use input driver" (Performance): saves it and lets `apply` switch the keyboard and mouse route, under the
    /// engine lock and after letting go of every key and button on the route it leaves; the next STATE presses what
    /// is held again on the new one. `apply` must not call the engine.
    pub fn set_use_input_driver(&self, on: bool, apply: impl FnOnce(bool)) {
        let mut g = self.lock(Role::Ui);
        if on != g.settings.use_input_driver {
            g.settings.use_input_driver = on;
            g.settings_dirty = true;
        }
        g.change_key_mouse_route(|| apply(on), if on { "Use input driver on" } else { "Use input driver off" });
    }

    /// Changes the keyboard and mouse route (the input driver found or lost) under the engine lock, letting go of
    /// everything first. `change` must not call the engine.
    pub fn change_key_mouse_route(&self, change: impl FnOnce(), why: &str) {
        self.lock(Role::Ui).change_key_mouse_route(change, why);
    }

    /// Reads or protects the keys of paired phones that Windows could not handle before. Off the engine lock, which
    /// only the results take. The host calls it every few seconds; with nothing waiting it returns at once.
    pub fn retry_code_keys(&self) {
        let (protector, read, save) = {
            let g = self.lock(Role::Ui);
            if !g.code_keys_waiting {
                return;
            }
            let known = |id: &[u8]| g.phones.iter().find(|p| p.id == id);
            let (mut read, mut save) = (Vec::new(), Vec::new());
            for p in &g.settings.paired_phones {
                match known(&p.phone_id) {
                    None if !p.protected_key.is_empty() => read.push((p.phone_id.clone(), p.protected_key.clone())),
                    Some(c) if p.protected_key.is_empty() => save.push((c.id, c.pair_key.clone())),
                    _ => {}
                }
            }
            (g.protector.clone(), read, save)
        };
        let mut waiting = false;
        let mut keys = Vec::new();
        for (id, blob) in read {
            match protector.unprotect(&blob) {
                Ok(key) => keys.push((id, blob, Zeroizing::new(key))),
                Err(UnprotectError::NotNow(_)) => waiting = true,
                Err(UnprotectError::Unusable) => {} // it needs pairing again
            }
        }
        let mut blobs = Vec::new();
        for (id, key) in save {
            match protector.protect(&key) {
                Ok(blob) => blobs.push((id, key, blob)),
                Err(_) => waiting = true,
            }
        }
        // Forgotten or paired anew meanwhile: only an entry that is still the one looked at takes its result.
        let mut g = self.lock(Role::Ui);
        for (id, blob, pair_key) in keys {
            let Some(p) = g.settings.paired_phones.iter().find(|p| p.phone_id == id && p.protected_key == blob) else { continue };
            let (Ok(id), name) = (Id::try_from(id.as_slice()), p.name.clone()) else { continue };
            g.log(format!("paired phone '{name}' key read"));
            g.phones.retain(|c| c.id != id);
            g.phones.push(CodePhone { id, name, pair_key });
        }
        for (id, key, blob) in blobs {
            if !g.phones.iter().any(|c| c.id == id && c.pair_key == key) {
                continue;
            }
            if let Some(p) = g.settings.paired_phones.iter_mut().find(|p| p.phone_id == id && p.protected_key.is_empty()) {
                p.protected_key = blob;
                let line = format!("the key of '{}' is saved now", p.name);
                g.settings_dirty = true;
                g.log(line);
            }
        }
        let anew = g.settings.paired_phones.iter().any(|p| p.protected_key.is_empty() && g.phones.iter().any(|c| c.id == *p.phone_id));
        g.code_keys_waiting = waiting || anew;
    }

    pub fn set_usb_direct(&self, on: bool) {
        let mut g = self.lock(Role::Ui);
        if on == g.settings.usb_direct {
            return;
        }
        g.settings.usb_direct = on;
        g.settings_dirty = true;
        // Tell the phone at once (HOST_STATUS UsbDirect): turned on, it tries the cable now.
        let now = g.clock.now_us();
        g.send_status(now);
    }

    /// Replaces the pad sink ("Retry driver" after installing a driver). The engine owns the old one: the pad
    /// thread unplugs and drops it.
    pub fn set_pad_sink(&self, pad: Arc<dyn PadSink>) {
        let mut g = self.lock(Role::Ui);
        g.pad.set_rumble_handler(None);
        let old = std::mem::replace(&mut g.pad, pad.clone());
        g.pad_retired.push(old);
        *g.free.pad_now.lock().unwrap_or_else(|e| e.into_inner()) = pad.clone();
        pad.set_rumble_handler(Some(rumble_handler(&g.free)));
        g.pad_frame_valid = false;
        let want = if g.sessions.active().is_some() { g.settings.output_mode } else { output_mode::NONE };
        g.request_pad(want);
        g.state_changed();
    }

    /// The live session's id, its Diagnostics file key and the phone's address, for the companion to fetch the phone's
    /// save over TCP (LogFileWire); None without a session.
    pub fn log_file_access(&self) -> Option<(u32, [u8; 16], IpAddr)> {
        self.lock(Role::Ui).sessions.active().map(|a| (a.session_id, a.log_key(), a.endpoint().ip()))
    }

    /// The connected phone's address as the PC sees it (loopback over the direct USB cable), or None.
    pub fn phone_address(&self) -> Option<IpAddr> {
        self.lock(Role::Ui).sessions.active().map(|a| a.endpoint().ip())
    }

    /// Buzzes and beeps the connected phone once, whatever the output mode. Sent twice against a lost packet; the
    /// phone plays one buzz per second at most.
    pub fn buzz(&self) {
        let g = self.lock(Role::Ui);
        let mut p = [0u8; wire::RUMBLE_PLAIN];
        codec::encode_rumble(Rumble { large: 0, small: 0, pattern: rumble_pattern::BUZZ }, &mut p);
        for _ in 0..2 {
            g.send_active(packet::RUMBLE, &p);
        }
    }

    /// Sends KEEP_AWAKE to the active session (the keep-awake thread, every KEEP_AWAKE_MS): a Wi-Fi client in power
    /// save wakes only at each beacon, so without it the phone's packets arrive in 100 ms batches while it sends
    /// little. Skipped over USB, Ethernet and loopback, and where the PC's own adapter toward the phone is no Wi-Fi
    /// client. Takes no engine lock, so it never holds up input.
    pub fn keep_awake(&self) -> bool {
        let (tx, sender) = {
            let k = self.free.keep_awake.lock().unwrap_or_else(|e| e.into_inner());
            let Some(tx) = &k.tx else { return false };
            let to = tx.endpoint();
            if !keep_awake_wanted(k.link.as_ref(), to, self.pc_wifi_client_for(to)) {
                return false;
            }
            (tx.clone(), k.sender.clone())
        };
        tx.send_sealed(packet::KEEP_AWAKE, &[0u8; wire::KEEP_AWAKE_PLAIN], sender.as_deref());
        true
    }

    /// The keep-awake thread's rest after `keep_awake` sent nothing: no 100 Hz timer while no phone is connected, or
    /// over a wire. Woken when a session starts or a LINK_INFO comes; else it looks again after
    /// KEEP_AWAKE_IDLE_WAIT_MS.
    pub fn rest_keep_awake(&self) {
        self.free.keep_awake_wake.reset();
        {
            let k = self.free.keep_awake.lock().unwrap_or_else(|e| e.into_inner());
            if let Some(tx) = &k.tx {
                let to = tx.endpoint();
                if keep_awake_wanted(k.link.as_ref(), to, self.pc_wifi_client_for(to)) {
                    return;
                }
            }
        }
        self.free.keep_awake_wake.wait(KEEP_AWAKE_IDLE_WAIT_MS);
    }

    /// Nothing on the PC needs the watchdog's 50 ms tick: no session, pending session, pairing or QR code, Link
    /// test, "Press a key", held input or dropped ups. Set by each tick.
    pub fn watchdog_idle(&self) -> bool {
        self.free.watchdog_idle.load(Ordering::Relaxed)
    }

    /// The watchdog's rest while idle, up to WATCHDOG_IDLE_TICK_MS; a new session ends it at once.
    pub fn rest_watchdog(&self) {
        self.free.tick_wake.reset();
        if !self.watchdog_idle() {
            return;
        }
        self.free.tick_wake.wait(WATCHDOG_IDLE_TICK_MS);
    }

    /// Ends both rests (a session started, the link changed, or the threads stop).
    pub fn wake_timers(&self) {
        self.free.wake_timers();
    }

    /// The PC's adapter on `phone`'s subnet, from the watchdog's probe (every second; `wifi_client` None: not
    /// found). It holds only for that address: a session from another address is "not known" again until the next
    /// probe.
    pub fn set_pc_adapter(&self, phone: Option<IpAddr>, wifi_client: Option<bool>) {
        let side = match (phone, wifi_client) {
            (Some(IpAddr::V4(ip)), Some(wifi)) => PC_SIDE_KNOWN | if wifi { PC_SIDE_WIFI } else { 0 } | u32::from(ip) as u64,
            _ => 0,
        };
        let was = self.free.pc_side.swap(side, Ordering::Relaxed);
        let known_not_wifi = |v: u64| v & PC_SIDE_KNOWN != 0 && v & PC_SIDE_WIFI == 0;
        if !known_not_wifi(side) && known_not_wifi(was) {
            self.free.keep_awake_wake.set();
        }
    }

    /// Whether the PC reaches `to` as a Wi-Fi client; None while not known for that address.
    pub(super) fn pc_wifi_client_for(&self, to: SocketAddr) -> Option<bool> {
        let v = self.free.pc_side.load(Ordering::Relaxed);
        match to {
            SocketAddr::V4(a) if v & PC_SIDE_KNOWN != 0 && u32::from(*a.ip()) == v as u32 => Some(v & PC_SIDE_WIFI != 0),
            _ => None,
        }
    }

    /// "Pause input": releases everything; STATEs keep updating the baseline but inject nothing.
    pub fn set_paused(&self, paused: bool) {
        let mut g = self.lock(Role::Ui);
        if paused == g.paused {
            return;
        }
        g.paused = paused;
        if paused {
            g.release_all_locked();
        }
        g.state_changed();
    }

    /// Workstation locked or suspending: behaves like Pause and is reported as INPUT_PAUSED.
    pub fn set_locked(&self, locked: bool) {
        let mut g = self.lock(Role::Ui);
        if locked == g.locked {
            return;
        }
        let was_blocked = g.blocked();
        g.locked = locked;
        if locked {
            g.release_all_locked();
        } else if was_blocked && !g.blocked() {
            g.resync_after_block();
        }
        g.state_changed();
    }

    /// The companion's overlays show the phone's pose: HOST_STATUS asks the phone for its pose, layout and presses
    /// (told at once), with its compass readings and each gyro sample when they want those, and they go into the
    /// overlay ring. Off: the phone stops sending them.
    pub fn set_overlay(&self, asks: OverlayAsks) {
        let mut g = self.lock(Role::Ui);
        let was = g.overlay;
        g.overlay = asks;
        if asks.keys != was.keys {
            // TEST_MODE carries it (HOST_STATUS has no room): told at once, an "off" a few times.
            g.test_mode_changed();
        }
        if (OverlayAsks { keys: was.keys, ..asks }) == was {
            return;
        }
        let now = g.clock.now_us();
        if asks.pose != was.pose {
            g.overlay_inbox.mark(OverlayKind::Clear, now, !asks.pose);
            g.overlay_queued = true;
        }
        g.send_status(now);
    }

    /// "Measure buttons": the phone sends PRESS_TIME for each press and release (told at once), and
    /// `press_latency_now` has the newest presses. Off: the phone stops and they are forgotten.
    pub fn set_measure_buttons(&self, on: bool) {
        let mut g = self.lock(Role::Ui);
        if on == g.settings.measure_buttons {
            return;
        }
        g.settings.measure_buttons = on;
        g.settings_dirty = true;
        g.press.reset();
        g.test_mode_changed();
    }

    /// A Link test runs.
    pub fn link_testing(&self) -> bool {
        self.lock(Role::Ui).link_test_until_us != i64::MIN
    }

    /// Starts a Link test for `seconds` (0 stops one): the phone sends fake moving input at its full rate, which the
    /// input log counts like real input but which is never injected.
    pub fn set_link_test(&self, seconds: i32, why: &str) {
        self.lock(Role::Ui).set_link_test(seconds, why);
    }

    /// "Measure buttons": the middle of the last presses, how many, and the newest; None while off or before any.
    pub fn press_latency_now(&self) -> Option<ButtonLatency> {
        let g = self.lock(Role::Ui);
        if !g.settings.measure_buttons {
            return None;
        }
        let (total_us, phone_us) = g.press.median()?;
        Some(ButtonLatency { total_us, phone_us, count: g.press.count(), last_us: g.press.last_total_us() })
    }

    /// Tells each mouse move's hand-off to `EngineHooks::move_sent` (the delivery probe runs) or stops telling.
    pub fn set_move_watch(&self, on: bool) {
        self.free.move_watch.store(on, Ordering::Relaxed);
    }

    /// Release-all for external triggers (session switch, suspend, exit).
    pub fn release_all(&self) {
        self.lock(Role::Ui).release_all_locked();
    }

    /// Forgets a code-paired phone; false when it is not one.
    pub fn forget(&self, phone_id: &[u8]) -> bool {
        let Ok(id) = Id::try_from(phone_id) else { return false };
        let mut g = self.lock(Role::Ui);
        let Some(at) = g.phones.iter().position(|p| p.id == id) else { return false };
        g.phones.remove(at);
        g.settings.paired_phones.retain(|p| p.phone_id != id);
        g.settings_dirty = true;
        g.phone_list = None;
        g.sessions.remove_pending(&id);
        if g.sessions.active().is_some_and(|a| a.same_phone(&id)) {
            g.end_active(Some(host_bye_reason::FORGOTTEN), "ended");
        }
        g.forgot_pad_phone(&id);
        g.state_changed();
        true
    }

    /// The phone keys in authorized_phones (from the folder watcher). New keys are paired at once; a phone whose
    /// file is gone is dropped, live session included.
    pub fn set_authorized_phones(&self, phones: Vec<AuthorizedPhone>) {
        self.lock(Role::Ui).set_authorized_phones(phones, None);
    }

    /// Exit: release-all, then HOST_BYE(EXIT) and unplug (waits up to 5 s for the pad thread).
    pub fn shutdown(&self) {
        {
            let mut g = self.lock(Role::Ui);
            g.release_all_locked();
            if g.sessions.active().is_some() {
                g.end_active(Some(host_bye_reason::EXIT), "ended");
            }
            g.request_pad(output_mode::NONE);
        }
        self.free.pad_idle.wait(5000);
    }

    /// A session is active. Lock-free, so cheap enough for every overlay frame, unlike `snapshot`.
    pub fn connected(&self) -> bool {
        self.shared.held().connected()
    }

    /// The phone's "Press a key" is open. Lock-free.
    pub fn capturing(&self) -> bool {
        self.free.capture_on.load(Ordering::Relaxed)
    }

    /// What the tray and the main window show.
    pub fn snapshot(&self) -> HostSnapshot {
        let (mut snap, pad_gyro, pc_pad) = {
            let mut g = self.lock(Role::Ui);
            let now = g.clock.now_us();
            let a = g.sessions.active();
            let phone_name = a.map(|a| a.phone_name.clone());
            let phone_address = a.map(|a| a.endpoint().ip().to_string());
            let connected = a.is_some();
            let phones = match &g.phone_list {
                Some(p) => p.clone(),
                None => {
                    let list = Arc::new(g.paired_phone_list());
                    g.phone_list = Some(list.clone());
                    list
                }
            };
            let snap = HostSnapshot {
                phone_name,
                connected,
                silent: g.released_for_silence,
                output_mode: g.settings.output_mode,
                driver_ok: g.pad.driver_ok(),
                pad_plugged: g.pad_out() != output_mode::NONE,
                paused: g.paused || g.locked,
                elevated_foreground: g.elevated_foreground || g.inject_failed,
                network_public: g.network_public,
                pairing_window_s: g.pairing.window_remaining_s(now),
                pair_prompt: g.pairing.prompt_info().map(|(id, name, sas)| (id, name.to_owned(), sas.to_owned())),
                rx_per_sec: g.stats.rx_per_sec,
                loss_permille: g.stats.loss_permille,
                lat_p50_us: g.stats.lat_p50_us,
                lat_p99_us: g.stats.lat_p99_us,
                jitter_us: g.stats.jitter_us,
                phone_link: g.stats.last_link_info,
                any_datagram_seen: g.any_datagram,
                paired_phones: phones,
                counters: HostCounters {
                    datagrams: g.datagrams,
                    dropped: g.dropped,
                    bad_auth: g.bad_auth,
                    states: g.states,
                    injections: g.injections,
                    unknown_usages: g.unknown_usages,
                    errors: g.errors,
                    exceptions: g.exceptions,
                },
                host_key_fingerprint: g.host_key_fingerprint.clone(),
                qr_pairing_s: match &g.qr {
                    Some(q) if now < q.expires_us => ((q.expires_us - now).saturating_add(999_999) / 1_000_000) as i32,
                    _ => 0,
                },
                qr_enrolled_phone: g.qr.as_ref().and_then(|q| q.enrolled_name.clone()),
                pc_controller: None,
                dual_sense_ok: g.pad.dual_sense_ok(),
                capturing: g.capture.on(),
                phone_address,
            };
            (snap, g.pad_gyro.enabled, g.pc_pad.clone())
        };
        // The controller's name is asked outside the lock.
        if pad_gyro {
            snap.pc_controller = Some(pc_pad.name().unwrap_or_default());
        }
        snap
    }
}
