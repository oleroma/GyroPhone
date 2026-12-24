//! The host protocol engine (docs/spec/protocol.md 3.2): a port of HostEngine.cs.
//!
//! All of its state sits behind one engine lock. Entry points: `on_datagram` (the rx thread: control packets are
//! answered inline, the newest STATE is kept, the one before it injected first when its keys or buttons differ),
//! `flush` (the rx thread: inject once), `on_tick` (the watchdog) and the commands the companion sends. All I/O goes
//! through the traits in `ports`, so the engine runs and is tested without Windows.
//!
//! Where it differs from the C# engine in shape, never in what goes out:
//! - Nothing outside the engine is called while the lock is held, except the sinks on the input path (keys,
//!   mouse, pad) and `EngineHooks::move_sent`. Log lines, "state changed" notices, the pairing prompt, Diagnostics'
//!   lines and the input log's lines are queued under the lock and handed over right after it is let go, in order.
//! - The lock is not re-entrant: the public methods take it and the work is done by the methods of `Inner`.
//! - Driver failures come back as `Err` from the sinks, where the C# sinks throw.

use std::net::{IpAddr, SocketAddr};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicI64, AtomicU64, AtomicU8, Ordering};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, TryLockError, Weak};
use std::time::Duration;

use zeroize::{Zeroize, Zeroizing};

use crate::codec::{self, Announce, Discover, ErrorPacket, HostStatus, KeyEnroll, KeyLabels, LinkInfo, PhoneStats, Pong, Rumble};
use crate::crypto::key_pairing::{self, PubKeyFile};
use crate::crypto::{qr_pairing, P256};
use crate::gyro::{GyroGate, PadGyroConfig, PcGyro, PcPadState};
use crate::key_files::AuthorizedPhone;
use crate::le;
use crate::link_stats::LinkStats;
use crate::mapping::{self, input_diff, pad_mapper, Ds4Frame, InjectEvent, InjectKind, KeyRepeat, X360Frame};
use crate::motion::{self, MotionFrame};
use crate::mouse::{MouseCatchUp, MouseDeltaTracker};
use crate::pairing::{KeyFn, PairEvent, PairingManager};
use crate::ports::{
    Clock, HostEvents, KeyMouseListener, KeyMouseSink, KeyProtector, NullKeyMouseListener, NullPcPad, PadSink, PairPrompt, PcPad, UnprotectError,
    SinkError, PC_PAD_PLACES,
};
use crate::press::{PressCapture, PressLatency};
use crate::rate_limiter::{ipv4_key, RateLimiter};
use crate::recorder::{ms1, HandOffCauses, InputRecorder, RecorderOut};
use crate::flight::FlightRecorder;
use crate::stall_watch::StallWatch;
use crate::watchdog::TickSleepFactory;
use crate::dsu::{self, DsuServer, DsuState};
use crate::reports::{Ds4Motion, Ds4MotionFeed};
use crate::session::{DatagramSender, HostSession, RandomFn, SessionManager, SessionSender};
use crate::settings::{self, HostSettings, PairedPhone};
use crate::shared::{DebugQueue, DebugRaw, HeldMirror, InjectedView, OverlayInbox, OverlayKind, SharedRegion};
use crate::state_frame::{StateFrame, HAT_CENTER, KEY_BITMAP_SIZE};
use crate::wire::{
    self, announce_flags, enroll_status, error_code, host_bye_reason, host_status_flags, host_status_flags2, link_info_flags,
    link_path, output_mode, packet, rumble_pattern, state_flags, test_mode_flags, welcome_flags, Id, KeyId, PublicKey,
};

mod internals;
mod public;
mod rx;
mod watchdog;


const SESSION_TIMEOUT_US: i64 = wire::SESSION_TIMEOUT_MS * 1000;
const STATUS_INTERVAL_US: i64 = wire::STATUS_INTERVAL_MS * 1000;
/// RUMBLE goes out at most 100 times a second.
const RUMBLE_MIN_INTERVAL_US: i64 = 10_000;
const RUMBLE_DIRTY: i32 = 1 << 16;
const RUMBLE_REPEAT_US: i64 = 1_000_000;
const RUMBLE_OFF_REPEATS: i32 = 3;
/// Stray BYE/STATE copies after a session's end draw no ERROR for this long.
const ENDED_SID_QUIET_US: i64 = 1_000_000;
/// How long a pad button pressed and released inside one receive burst stays visible to polling games.
const PAD_EDGE_HOLD_US: i64 = 20_000;
/// A trigger pulled at least this far (of 1023) counts as pressed: about where XInput's own threshold (30 of 255) is.
const TRIGGER_PRESSED: u16 = 120;
/// A broken pad bus is retried at 10 Hz, not per packet.
const PAD_RETRY_US: i64 = 100_000;
/// A pad lost underneath is plugged again after 1 s, then less often while that fails, up to every 10 s.
const PAD_REPLUG_US: i64 = 1_000_000;
/// Motion for emulators: a cemuhook server that could not start is tried again after this long.
const DSU_RETRY_US: i64 = 10_000_000;
const PAD_REPLUG_MAX_US: i64 = 10_000_000;
/// The pad stays plugged this long after a session ends, so a reconnect finds the same controller.
const PAD_IDLE_UNPLUG_US: i64 = 5 * 60 * 1_000_000;
/// OVERLAY's gyro axes byte (OverlayFrame.AxesOffset).
const OVERLAY_AXES_OFFSET: usize = 30;

/// How long the keep-awake thread rests while no KEEP_AWAKE is wanted (also the catch for a missed wake).
pub const KEEP_AWAKE_IDLE_WAIT_MS: u64 = 1000;
/// How often the watchdog ticks while `watchdog_idle`.
pub const WATCHDOG_IDLE_TICK_MS: u64 = 250;

/// Who holds the engine lock (the input log names it when the rx thread had to wait).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Role {
    Input = 1,
    Watchdog = 2,
    Ui = 3,
    Settings = 4,
    Probes = 5,
    Pad = 6,
}

fn role_name(v: u8) -> &'static str {
    match v {
        1 => "input",
        2 => "watchdog",
        3 => "ui",
        4 => "settings save",
        5 => "probes",
        6 => "pad",
        _ => "",
    }
}

/// The output mode's name as the C# enum prints it (log lines).
pub fn mode_name(mode: u8) -> &'static str {
    match mode {
        output_mode::XBOX360 => "Xbox360",
        output_mode::DUALSHOCK4 => "DualShock4",
        output_mode::DUALSENSE => "DualSense",
        _ => "None",
    }
}

/// A Diagnostics line's kind (DebugTrace.Kind; the number goes to the companion).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum TraceKind {
    In = 0,
    Out = 1,
    Move = 2,
    State = 3,
    Link = 4,
    Note = 5,
}

/// PHONE_STATS on the engine's clock (Perf.PhoneSecond).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct PhoneSecond {
    pub at_us: i64,
    pub states: i32,
    pub packets: i32,
    pub failed: i32,
    pub slow_sends: i32,
    pub send_max_ms: f32,
    pub wake_late_ms: f32,
    pub gap_max_ms: f32,
    pub phone_tx: i64,
    pub rtt_min_ms: f32,
    pub rtt_typ_ms: f32,
    pub drift_ppm: f32,
    pub pings: i32,
    pub battery: i32,
    pub setup_flags: i32,
    pub temp_deci_c: i32,
    pub thermal: i32,
    pub usb_vendor: i32,
    pub usb_product: i32,
    pub wifi_standard: i32,
}

/// What the engine hands to the rest of the input process. Except `move_sent`, every call comes right after the
/// engine lock is let go, on the thread that held it (maybe the rx thread): hand anything slow to another thread.
pub trait EngineHooks: Send + Sync {
    /// A Diagnostics line (only while Diagnostics is on): the companion keeps the log.
    fn debug_line(&self, _us: i64, _kind: TraceKind, _text: &str) {}
    /// The input log's new lines and seconds, in order.
    fn recorder(&self, _out: &[RecorderOut]) {}
    /// Something went into the overlay ring: wake the companion's overlay side.
    fn overlay_wake(&self) {}
    /// Diagnostics: save now (Save on the PC or the phone, or tools/gp-log.sh).
    fn debug_save_requested(&self) {}
    /// Diagnostics switched (true on). Never on the rx thread.
    fn diagnostics_changed(&self, _on: bool) {}
    /// A PHONE_STATS arrived while Diagnostics is on.
    fn phone_second(&self, _s: &PhoneSecond) {}
    /// The delivery probe (`HostEngine::set_move_watch`): a mouse move's hand-off started at `t0_ticks` on the
    /// clock's own count (`Clock::now_ticks`). Called UNDER the engine lock on the input path, so it must only
    /// store the numbers.
    fn move_sent(&self, _t0_ticks: i64, _dx: i32, _dy: i32) {}
}

/// Hooks that do nothing.
pub struct NullHooks;

impl EngineHooks for NullHooks {}

/// "Measure buttons": the middle of the last `count` presses from input to game, its phone part, and the newest
/// press (all µs).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ButtonLatency {
    pub total_us: i64,
    pub phone_us: i64,
    pub count: usize,
    pub last_us: i64,
}

/// A paired phone for the tray: code-paired (in settings) or key-paired (a file in authorized_phones).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PairedPhoneInfo {
    pub phone_id: Vec<u8>,
    pub name: String,
    pub last_seen_utc: String,
    pub by_key: bool,
    pub key_file: Option<String>,
    pub fingerprint: Option<String>,
}

/// Diagnostic counters. Never contain key material.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct HostCounters {
    pub datagrams: i64,
    pub dropped: i64,
    pub bad_auth: i64,
    pub states: i64,
    pub injections: i64,
    pub unknown_usages: i64,
    pub errors: i64,
    pub exceptions: i64,
}

/// What the tray and status window show.
#[derive(Clone, Debug, PartialEq)]
pub struct HostSnapshot {
    pub phone_name: Option<String>,
    pub connected: bool,
    pub silent: bool,
    pub output_mode: u8,
    pub driver_ok: bool,
    pub pad_plugged: bool,
    pub paused: bool,
    pub elevated_foreground: bool,
    pub network_public: bool,
    pub pairing_window_s: i32,
    /// (attempt id, phone name, SAS) while a pairing waits for the user.
    pub pair_prompt: Option<(u32, String, String)>,
    pub rx_per_sec: u16,
    pub loss_permille: u16,
    pub lat_p50_us: u32,
    pub lat_p99_us: u32,
    pub jitter_us: u32,
    pub phone_link: Option<LinkInfo>,
    pub any_datagram_seen: bool,
    pub paired_phones: Arc<Vec<PairedPhoneInfo>>,
    pub counters: HostCounters,
    pub host_key_fingerprint: Option<String>,
    pub qr_pairing_s: i32,
    pub qr_enrolled_phone: Option<String>,
    /// "Use PC controller for gyro ratchet": None while the phone's switch is off, "" while no controller is found.
    pub pc_controller: Option<String>,
    pub dual_sense_ok: bool,
    /// The phone's "Press a key" is open: this PC's keyboard, mouse and controller are read for it.
    pub capturing: bool,
    /// The connected phone's address as the PC sees it (loopback over the direct USB cable).
    pub phone_address: Option<String>,
}

impl HostSnapshot {
    /// The driver the chosen output needs works: ours for the DualSense, ViGEmBus for the others.
    pub fn output_driver_ok(&self) -> bool {
        if self.output_mode == output_mode::DUALSENSE {
            self.dual_sense_ok
        } else {
            self.driver_ok
        }
    }
}

/// Saves a QR-enrolled phone's key file: Ok(Some(path)), Ok(None) when it could not (the phone retries), or Err
/// with what went wrong for the log.
pub type EnrollSave = Arc<dyn Fn(&PubKeyFile) -> Result<Option<PathBuf>, String> + Send + Sync>;

/// A manual-reset event: `wait` returns at once while set.
#[derive(Default)]
pub struct Signal {
    set: Mutex<bool>,
    cv: Condvar,
}

impl Signal {
    pub fn new(set: bool) -> Signal {
        Signal { set: Mutex::new(set), cv: Condvar::new() }
    }

    pub fn set(&self) {
        *self.set.lock().unwrap_or_else(|e| e.into_inner()) = true;
        self.cv.notify_all();
    }

    pub fn reset(&self) {
        *self.set.lock().unwrap_or_else(|e| e.into_inner()) = false;
    }

    /// Waits up to `ms` for the signal; true when it is set.
    pub fn wait(&self, ms: u64) -> bool {
        let g = self.set.lock().unwrap_or_else(|e| e.into_inner());
        let (g, _) = self.cv.wait_timeout_while(g, Duration::from_millis(ms), |set| !*set).unwrap_or_else(|e| e.into_inner());
        *g
    }
}

/// The input process's side of Diagnostics (DebugTrace in forward mode): raw events go into the queue in shared
/// memory, lines to the companion. The input path never makes text.
pub struct Trace {
    on: AtomicBool,
    queue: DebugQueue,
    // One writer at a time into the queue (the rx thread and the pad thread both write).
    q: Mutex<()>,
}

impl Trace {
    fn new(queue: DebugQueue) -> Trace {
        Trace { on: AtomicBool::new(false), queue, q: Mutex::new(()) }
    }

    /// Logging now: Diagnostics is on.
    #[inline]
    pub fn enabled(&self) -> bool {
        self.on.load(Ordering::Relaxed)
    }

    /// Raw events dropped because the queue was full (the companion's diagnostics thread fell behind).
    pub fn dropped(&self) -> i64 {
        self.queue.dropped()
    }

    fn on_inject(&self, events: &[InjectEvent], now_us: i64) {
        let _g = self.q.lock().unwrap_or_else(|e| e.into_inner());
        for e in events {
            self.queue.push(now_us, &DebugRaw::Inject(*e));
        }
    }

    fn on_x360(&self, f: &X360Frame, now_us: i64) {
        let _g = self.q.lock().unwrap_or_else(|e| e.into_inner());
        self.queue.push(now_us, &DebugRaw::X360(*f));
    }

    fn on_ds4(&self, f: &Ds4Frame, now_us: i64) {
        let _g = self.q.lock().unwrap_or_else(|e| e.into_inner());
        self.queue.push(now_us, &DebugRaw::Ds4(*f));
    }
}

/// What the keep-awake thread needs, kept apart from the engine lock so it never holds up input.
/// One flush's mouse move and wheel (hi-res units).
#[derive(Clone, Copy, Default)]
struct Movement {
    dx: i32,
    dy: i32,
    dw: i32,
    dh: i32,
}

#[derive(Default)]
struct KeepAwakeView {
    tx: Option<SessionSender>,
    link: Option<LinkInfo>,
    sender: Option<Arc<dyn DatagramSender>>,
}

/// The parts read without the engine lock.
struct Free {
    holder: AtomicU8,
    injected: InjectedView,
    catching_up: AtomicBool,
    watchdog_idle: AtomicBool,
    link_test_until_us: AtomicI64,
    capture_on: AtomicBool,
    /// (large << 8) | small, plus RUMBLE_DIRTY while unsent. Written by the pad driver's thread.
    rumble_next: AtomicI32,
    keep_awake_wake: Signal,
    tick_wake: Signal,
    pad_idle: Signal,
    keep_awake: Mutex<KeepAwakeView>,
    /// The PC's adapter toward the phone, from the watchdog's probe: bit 63 known, bit 32 Wi-Fi client, low 32 bits
    /// the phone's IPv4 address.
    pc_side: AtomicU64,
    /// The pad sink in use, for the PC controller reader's "which XInput slot is ours" (asked outside the lock).
    pad_now: Mutex<Arc<dyn PadSink>>,
    diag_apply_queued: AtomicBool,
    /// Mouse moves are told to `EngineHooks::move_sent` (Diagnostics' delivery probe, or a Delivery test).
    move_watch: AtomicBool,
}

const PC_SIDE_KNOWN: u64 = 1 << 63;
const PC_SIDE_WIFI: u64 = 1 << 32;

/// Queued under the lock, done right after it is let go.
enum Effect {
    Log(String),
    StateChanged,
    Trace(i64, TraceKind, String),
    PromptShow(u32, String, String),
    PromptClose(u32),
    DebugSave,
    ApplyDiagnostics,
    /// The kept minutes changed while Diagnostics runs: the flight record is made again for them, off the lock.
    ResizeFlight,
    PhoneSecond(PhoneSecond),
    StartPadJob,
    StartEnroll(u64, EnrollSave, PubKeyFile),
}

struct CodePhone {
    id: Id,
    name: String,
    pair_key: Zeroizing<Vec<u8>>,
}

struct KeyPhone {
    file: PathBuf,
    name: String,
    phone_id: Id,
    pair_key: Zeroizing<[u8; 32]>,
    fingerprint: String,
    /// The phone key's id, as the phone's DISCOVER carries it.
    key_id: KeyId,
    /// The phone's public key, so a reload of the same key needs no ECDH.
    public_key: PublicKey,
    last_seen_utc: String,
}

/// The QR code on screen: its one-time token and the phone that used it.
struct QrSession {
    serial: u64,
    token: Zeroizing<[u8; wire::QR_TOKEN_SIZE]>,
    token_id: KeyId,
    expires_us: i64,
    save: EnrollSave,
    enrolled_key: Option<PublicKey>,
    /// The key file is being saved off the rx thread.
    saving: bool,
    enrolled_name: Option<String>,
}

/// What a QR enrolment worked out before the lock: the saved file and the phone's secrets.
struct Enrolled {
    file: Option<PathBuf>,
    failed: Option<String>,
    secrets: Option<(Id, Zeroizing<[u8; 32]>)>,
}

/// How the engine is put together; `Default` is what the input process uses except for its ports.
pub struct EngineOptions {
    pub clock: Arc<dyn Clock>,
    pub events: Arc<dyn HostEvents>,
    pub prompt: Arc<dyn PairPrompt>,
    pub hooks: Arc<dyn EngineHooks>,
    /// Random bytes for session ids and nonces; None: the system's generator.
    pub session_random: Option<RandomFn>,
    /// Random bytes for pairing; None: the system's generator.
    pub pairing_random: Option<RandomFn>,
    /// A new pairing key; None: a fresh P-256 key.
    pub new_pair_key: Option<KeyFn>,
    pub host_key: Option<P256>,
    pub shared: Option<SharedRegion>,
    /// Tests: pad plugs and QR key saves run at once, in place, instead of on their own threads.
    pub inline_workers: bool,
}

struct Inner {
    free: Arc<Free>,
    clock: Arc<dyn Clock>,
    hooks: Arc<dyn EngineHooks>,
    trace: Arc<Trace>,
    effects: Vec<Effect>,
    inline_workers: bool,

    /// The rx thread's wait for the lock to take its newest datagram (µs), and who had it.
    datagram_wait: (i64, Option<&'static str>),
    /// What held up the pending STATE's hand-off so far.
    hand_off: HandOffCauses,

    held: HeldMirror,
    connected_shown: bool,
    pad_gyro_shown: bool,
    held_outputs_dirty: bool,
    overlay_inbox: OverlayInbox,
    /// Something went into the inbox: the overlay side is woken once the input is handed off.
    overlay_queued: bool,
    keep_awake_dirty: bool,

    key_mouse: Arc<dyn KeyMouseSink>,
    protector: Arc<dyn KeyProtector>,
    settings: HostSettings,
    phones: Vec<CodePhone>,
    /// A paired phone's key couldn't be read or protected yet (Windows' key service): `retry_code_keys` tries again.
    code_keys_waiting: bool,
    host_key: Option<Arc<P256>>,
    key_phones: Vec<KeyPhone>,
    authorized_key_ids: Vec<KeyId>,
    host_key_id: Option<KeyId>,
    host_key_fingerprint: Option<String>,
    authorized_list: Vec<AuthorizedPhone>,
    qr: Option<QrSession>,
    qr_serial: u64,
    sessions: SessionManager,
    pairing: PairingManager,
    error_limiter: RateLimiter,
    // Decrypt attempts for a session from an address other than its own (a migration, or forged packets that reuse
    // the sid seen in clear): a flood must not reach the cipher.
    foreign_open_limiter: RateLimiter,
    stats: LinkStats,

    pad: Arc<dyn PadSink>,
    /// What the pad thread makes the pad: the output mode, or NONE to unplug.
    pad_want: u8,
    /// A plug or unplug is running on the pad thread.
    pad_busy: bool,
    /// Pad sinks replaced by `set_pad_sink`: the pad thread unplugs and drops them.
    pad_retired: Vec<Arc<dyn PadSink>>,
    /// The pad went away underneath (driver reset, disabled): the watchdog has the pad thread plug it again.
    pad_lost: bool,
    pad_replug_at_us: i64,
    pad_replug_gap_us: i64,
    /// Host time the last session ended: the pad is unplugged PAD_IDLE_UNPLUG_US later if none started.
    pad_idle_from_us: i64,
    /// The phone of the last session: forgetting it with no session up unplugs the pad it would come back to.
    pad_phone_id: Option<Id>,
    sender: Option<Arc<dyn DatagramSender>>,

    rx_frame: StateFrame,
    pc_pad: Arc<dyn PcPad>,
    slot_fn: Arc<dyn Fn() -> i32 + Send + Sync>,
    key_listener: Arc<dyn KeyMouseListener>,
    capture: PressCapture,
    captured_plain: [u8; wire::CAPTURED_PLAIN],
    pad_gyro: PadGyroConfig,
    gate: GyroGate,
    pc_gyro: PcGyro,
    motion_frame: MotionFrame,
    ds4_motion: Ds4MotionFeed,
    motion_out: [Ds4Motion; motion::MAX_SAMPLES],
    /// Motion for emulators: the cemuhook server, started on the watchdog's tick once a MOTION asks for it
    /// (`dsu_wanted`) and kept until the program ends; its own feed, so it doesn't depend on the pad.
    dsu: Option<DsuServer>,
    dsu_wanted: bool,
    dsu_port: u16,
    dsu_state: DsuState,
    dsu_retry_us: i64,
    dsu_logged_failure: bool,
    dsu_feed: Ds4MotionFeed,
    dsu_out: [Ds4Motion; motion::MAX_SAMPLES],
    /// The newest STATE's workspace sends its buttons and sticks to that server: the virtual pad rests, gyro too.
    local_pad: bool,
    dsu_controls: Ds4Frame,
    /// A STATE with nothing pressed, for the virtual pad meanwhile.
    pad_rest: StateFrame,
    pc_presses: [u32; PC_PAD_PLACES],
    pc_reading: bool,
    pending: StateFrame,
    has_pending: bool,
    mouse: MouseDeltaTracker,
    /// Wheel motion since the last flush, both in 1/120 notch.
    acc_wheel: i32,
    acc_hwheel: i32,
    /// Mouse motion since the last flush; a lost or late stretch catches up over a few ms instead of jumping.
    catch_up: MouseCatchUp,
    last_state_phone_us: u32,
    has_state_phone: bool,
    /// The last STATE was a Link test frame (fake totals).
    last_state_link_test: bool,
    /// A MOTION injected the pending STATE mid-burst; the next STATE of the burst still gets the edge hold.
    flushed_for_motion: bool,
    lost_at_state: i64,
    pending_recv_us: i64,

    injected_keys: [u8; KEY_BITMAP_SIZE],
    injected_mouse: u8,
    held_version: i32,
    // Ups injected while UIPI or the secure desktop may have dropped them; sent again when that ends.
    blocked_ups: [u8; KEY_BITMAP_SIZE],
    blocked_mouse_ups: u8,
    inject: [InjectEvent; input_diff::MAX_EVENTS],
    key_repeat: KeyRepeat,
    release_events: [InjectEvent; input_diff::MAX_RELEASE_EVENTS],
    last_x360: X360Frame,
    last_ds4: Ds4Frame,
    pad_frame_valid: bool,
    /// After a failed pad submit, the pad waits until then instead of failing on every packet.
    pad_retry_after_us: i64,
    /// The report the pad has yet to take after refusing one.
    pad_owed: PadOwed,
    /// What is pressed in the last report the pad took.
    pad_shown: PadPresses,
    // Presses the pad showed too briefly or not at all, kept until pad_hold_until_us.
    pad_hold: PadPresses,
    pad_hold_until_us: i64,
    /// The last pad submit carried held buttons the newest STATE no longer has.
    pad_held: bool,
    pad_merged: StateFrame,
    // What the last frame flush submitted pressed, and when each was pressed: only a press younger than
    // PAD_EDGE_HOLD_US is held, never a button held from long before.
    last_pending: PadPresses,
    pad_press_us: [i64; 16],
    hat_press_us: i64,
    trigger_press_us: [i64; 2],

    paused: bool,
    locked: bool,
    released_for_silence: bool,
    elevated_foreground: bool,
    network_public: bool,
    /// HOST_STATUS flags2's setup bits: how the PC's side could be better.
    pc_setup: u8,
    /// The sink took fewer events than given (UIPI or the secure desktop): resynced once it takes them again.
    inject_failed: bool,

    overlay: OverlayAsks,
    press: PressLatency,
    /// Host time a Link test ends; i64::MIN: none.
    link_test_until_us: i64,
    /// HOST_STATUSes still to carry a TEST_MODE of 0 after the last test ended.
    test_mode_off_repeats: i32,
    /// The clock's whole second the last 1 Hz STATUS (and link second) went in.
    status_second: i64,
    key_labels: Option<KeyLabels>,
    /// The rumble the phone was last sent (a new phone starts at 0).
    last_rumble: i32,
    /// Repeats of `last_rumble` still to send; i32::MAX while it is on.
    rumble_repeats: i32,
    last_rumble_us: i64,
    settings_dirty: bool,
    any_datagram: bool,
    logged_x360_dropped: bool,
    logged_pad_failure: bool,

    ended_sids: [u32; 4],
    ended_until_us: [i64; 4],
    ended_next: usize,
    /// Token ids of the last QR codes this PC showed: only these get an (unauthenticated) EXPIRED.
    issued_token_ids: [Option<KeyId>; 4],
    issued_next: usize,

    datagrams: i64,
    dropped: i64,
    bad_auth: i64,
    states: i64,
    injections: i64,
    unknown_usages: i64,
    errors: i64,
    exceptions: i64,

    /// The save counter of the last LINK_INFO with the debug flag; -1 until one in this session.
    debug_saves: i32,
    /// The phone's Diagnostics bit in the last LINK_INFO this session, or None before the first.
    phone_diag_seen: Option<bool>,
    /// Counts the PC's Saves (3 bits in TEST_MODE): the phone saves its side when it changes.
    diag_saves: u8,
    recorder: Option<InputRecorder>,
    link_watch: bool,
    phone_list: Option<Arc<Vec<PairedPhoneInfo>>>,
}

/// The engine. Shared by the rx thread, the watchdog, the keep-awake thread and the pipe's command thread.
pub struct HostEngine {
    me: Weak<HostEngine>,
    inner: Mutex<Inner>,
    free: Arc<Free>,
    clock: Arc<dyn Clock>,
    events: Arc<dyn HostEvents>,
    prompt: Arc<dyn PairPrompt>,
    hooks: Arc<dyn EngineHooks>,
    trace: Arc<Trace>,
    shared: SharedRegion,
    inline_workers: bool,
    /// The input log's lines on their way out; held while they are handed over, never while waiting for the engine.
    rec_out: Mutex<Vec<RecorderOut>>,
    /// What `EngineHooks::diagnostics_changed` was last told.
    diag_applied: Mutex<bool>,
    /// One change of the flight record at a time (`set_flight`).
    flight_gate: Mutex<()>,
    /// The exact sleep Diagnostics' PC stall watch uses; None: no stall watch.
    stall_sleep: Mutex<Option<TickSleepFactory>>,
    stall_watch: Mutex<Option<Arc<StallWatch>>>,
}

struct Guard<'a> {
    e: &'a HostEngine,
    g: Option<MutexGuard<'a, Inner>>,
    role: Role,
}

impl std::ops::Deref for Guard<'_> {
    type Target = Inner;
    fn deref(&self) -> &Inner {
        self.g.as_ref().expect("held")
    }
}

impl std::ops::DerefMut for Guard<'_> {
    fn deref_mut(&mut self) -> &mut Inner {
        self.g.as_mut().expect("held")
    }
}

impl Drop for Guard<'_> {
    /// Letting go: what changed is published for the lock-free readers; then, with the lock free, the queued
    /// notices and the input log's new lines are handed over.
    fn drop(&mut self) {
        let Some(mut g) = self.g.take() else { return };
        let wake = g.publish_view();
        let effects = if g.effects.is_empty() { Vec::new() } else { std::mem::take(&mut g.effects) };
        let mut lines = None;
        // Never on the rx thread: the events' text is made where they are handed over, so they wait for the next
        // other holder (the watchdog's tick at the latest).
        if self.role != Role::Input && g.recorder.as_ref().is_some_and(|r| r.has_pending()) {
            // Busy (another thread is handing lines over): they stay queued for the next time.
            if let Ok(mut buf) = self.e.rec_out.try_lock() {
                if let Some(r) = g.recorder.as_mut() {
                    r.take(&mut buf);
                }
                lines = Some(buf);
            }
        }
        drop(g);
        if let Some(mut buf) = lines {
            self.e.hooks.recorder(&buf);
            buf.clear();
        }
        if wake {
            self.e.hooks.overlay_wake();
        }
        for effect in effects {
            self.e.run_effect(effect, self.role);
        }
    }
}

/// The engine's lock-free side, read without its lock (the pad thread, the watchdog, rumble).
fn new_free(pad: &Arc<dyn PadSink>) -> Arc<Free> {
    Arc::new(Free {
        holder: AtomicU8::new(0),
        injected: InjectedView::new(),
        catching_up: AtomicBool::new(false),
        watchdog_idle: AtomicBool::new(false),
        link_test_until_us: AtomicI64::new(i64::MIN),
        capture_on: AtomicBool::new(false),
        rumble_next: AtomicI32::new(0),
        keep_awake_wake: Signal::new(false),
        tick_wake: Signal::new(false),
        pad_idle: Signal::new(true),
        keep_awake: Mutex::new(KeepAwakeView::default()),
        pc_side: AtomicU64::new(0),
        pad_now: Mutex::new(pad.clone()),
        diag_apply_queued: AtomicBool::new(false),
        move_watch: AtomicBool::new(false),
    })
}


fn rumble_handler(free: &Arc<Free>) -> Arc<dyn Fn(u8, u8) + Send + Sync> {
    let free = free.clone();
    // The driver's thread only records the newest value: it never takes the engine lock, so it can never stall
    // behind (or deadlock with) a report submitted under it.
    Arc::new(move |large, small| {
        free.rumble_next.swap(RUMBLE_DIRTY | ((large as i32) << 8) | small as i32, Ordering::SeqCst);
    })
}

/// Unplugs the retired sinks, then makes `pad` what is wanted. Returns what failed, for the log.
/// A pad that goes away takes its rumble with it: no game tells the driver to stop it any more.
fn pad_work(retired: &[Arc<dyn PadSink>], pad: &Arc<dyn PadSink>, want: u8, free: &Free) -> Option<String> {
    let mut failed = None;
    for r in retired {
        if let Err(e) = r.unplug() {
            failed = Some(format!("old pad unplug failed: {e}"));
        }
    }
    if want == output_mode::NONE {
        if let Err(e) = pad.unplug() {
            failed = Some(format!("pad unplug failed: {e}"));
        }
        free.stop_rumble();
    } else if pad.plugged() != want {
        free.stop_rumble();
        match pad.plug(want) {
            Ok(true) => {}
            Ok(false) => failed = Some(format!("could not plug {} pad", mode_name(want))),
            Err(e) => failed = Some(format!("pad plug failed: {e}")),
        }
    }
    failed
}

/// Saves the key file and works out the phone's secrets: everything a QR enrolment does outside the lock.
fn enroll_work(save: &EnrollSave, key: &PubKeyFile, host_key: Option<&P256>) -> Enrolled {
    match save(key) {
        Err(e) => Enrolled { file: None, failed: Some(e), secrets: None },
        Ok(None) => Enrolled { file: None, failed: None, secrets: None },
        Ok(Some(file)) => {
            // The ECDH too, before the lock (the host key, once set, never changes).
            let secrets = host_key.and_then(|h| key_pairing::host_secrets(h, &key.public_key));
            Enrolled { file: Some(file), failed: None, secrets }
        }
    }
}

/// False over a wire (the phone's LINK_INFO says USB or Ethernet), loopback (USB direct), or when the PC's own
/// adapter toward the phone is known to be no Wi-Fi client (a cable, or the PC's hotspot); true otherwise, also
/// before the first LINK_INFO and while the PC's adapter isn't known.
pub fn keep_awake_wanted(link: Option<&LinkInfo>, to: SocketAddr, pc_wifi_client: Option<bool>) -> bool {
    if pc_wifi_client == Some(false) {
        return false;
    }
    if let Some(l) = link {
        if l.flags & (link_info_flags::USB | link_info_flags::ETHERNET) != 0
            || matches!(l.path, link_path::USB_TETHER | link_path::USB_DIRECT | link_path::ETHERNET)
        {
            return false;
        }
    }
    !is_loopback(to)
}

fn is_loopback(a: SocketAddr) -> bool {
    match a {
        SocketAddr::V4(v4) => v4.ip().octets()[0] == 127,
        SocketAddr::V6(v6) => {
            // ::1, or ::ffff:127.x.x.x
            let b = v6.ip().octets();
            if b[..10].iter().any(|&x| x != 0) {
                return false;
            }
            if b[10] == 0 && b[11] == 0 {
                return b[12] == 0 && b[13] == 0 && b[14] == 0 && b[15] == 1;
            }
            b[10] == 0xFF && b[11] == 0xFF && b[12] == 127
        }
    }
}

/// A control packet only a program on this PC may send (tools/link-test.sh, tools/gp-log.sh).
fn from_this_pc(from: SocketAddr) -> bool {
    matches!(from, SocketAddr::V4(v4) if v4.ip().octets()[0] == 127)
}

impl Free {
    fn wake_timers(&self) {
        self.watchdog_idle.store(false, Ordering::Relaxed);
        self.keep_awake_wake.set();
        self.tick_wake.set();
    }

    /// The pad is gone: the phone is told to stop vibrating as if the game had.
    fn stop_rumble(&self) {
        self.rumble_next.store(RUMBLE_DIRTY, Ordering::SeqCst);
    }
}

/// Discrete input differs: what one injection per burst could lose (a press and its release).
fn edges_differ(a: &StateFrame, b: &StateFrame) -> bool {
    a.buttons != b.buttons
        || a.hat != b.hat
        || a.mouse_buttons != b.mouse_buttons
        || a.keys != b.keys
        || trigger_pressed(a.lt) != trigger_pressed(b.lt)
        || trigger_pressed(a.rt) != trigger_pressed(b.rt)
}

fn trigger_pressed(v: u16) -> bool {
    v >= TRIGGER_PRESSED
}

/// What became of a report given to the pad.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Submit {
    Taken,
    /// The driver refused this one report: the pad still shows the one before.
    Refused,
    /// The driver can't be reached.
    Failed,
}

/// The report the pad has yet to take: it refused the last one.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum PadOwed {
    Nothing,
    /// The newest STATE's: the next flush sends it again, changed or not.
    State,
    /// The neutral one of a release: the watchdog sends it again.
    Neutral,
}

/// What a frame presses on the pad: buttons, hat direction and pulled triggers (0: not pulled).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct PadPresses {
    buttons: u16,
    hat: u8,
    triggers: [u16; 2],
}

impl PadPresses {
    const NONE: PadPresses = PadPresses { buttons: 0, hat: HAT_CENTER, triggers: [0; 2] };

    fn of(f: &StateFrame) -> PadPresses {
        let pulled = |v: u16| if trigger_pressed(v) { v } else { 0 };
        PadPresses { buttons: f.buttons, hat: pad_mapper::hat_of(f), triggers: [pulled(f.lt), pulled(f.rt)] }
    }

    /// What is pressed here and not in `other`.
    fn not_in(self, other: &PadPresses) -> PadPresses {
        let trigger = |i: usize| if other.triggers[i] == 0 { self.triggers[i] } else { 0 };
        PadPresses {
            buttons: self.buttons & !other.buttons,
            hat: if self.hat == other.hat { HAT_CENTER } else { self.hat },
            triggers: [trigger(0), trigger(1)],
        }
    }

    /// These and `more`; a hat direction or trigger pressed in both is `more`'s.
    fn and(self, more: &PadPresses) -> PadPresses {
        let trigger = |i: usize| if more.triggers[i] != 0 { more.triggers[i] } else { self.triggers[i] };
        PadPresses {
            buttons: self.buttons | more.buttons,
            hat: if more.hat == HAT_CENTER { self.hat } else { more.hat },
            triggers: [trigger(0), trigger(1)],
        }
    }
}

// =====================================================================================================================
// Under the lock
// =====================================================================================================================

impl Inner {
    /// The phones paired with a code, their keys unprotected; one that can't be read is left out and logged. One that
    /// only can't be read now is tried again (`HostEngine::retry_code_keys`).
    fn load_code_phones(&mut self) {
        for i in 0..self.settings.paired_phones.len() {
            let p = &self.settings.paired_phones[i];
            let id: Option<Id> = p.phone_id.as_slice().try_into().ok();
            match (id, self.protector.unprotect(&p.protected_key)) {
                (Some(_), Err(UnprotectError::NotNow(why))) => {
                    self.code_keys_waiting = true;
                    let line = format!("paired phone '{}' key can't be read now, trying again: {why}", p.name);
                    self.log(line);
                }
                (Some(id), Ok(key)) => {
                    let name = p.name.clone();
                    self.phones.retain(|c| c.id != id);
                    self.phones.push(CodePhone { id, name, pair_key: Zeroizing::new(key) });
                }
                _ => {
                    let line = format!("paired phone '{}' key unreadable; pair it again", p.name);
                    self.log(line);
                }
            }
    }
    }

    fn log(&mut self, message: impl Into<String>) {
        let message = message.into();
        if self.trace.enabled() {
            self.effects.push(Effect::Trace(self.clock.now_us(), TraceKind::State, message.clone()));
        }
        self.effects.push(Effect::Log(message));
    }

    fn state_changed(&mut self) {
        if !matches!(self.effects.last(), Some(Effect::StateChanged)) {
            self.effects.push(Effect::StateChanged);
        }
    }

    fn trace_line(&mut self, kind: TraceKind, text: String, us: i64) {
        self.effects.push(Effect::Trace(us, kind, text));
    }

    /// Diagnostics switched: the companion keeps the log and drains the queue.
    fn trace_set_on(&mut self, on: bool, why: &str) {
        if on == self.trace.enabled() {
            return;
        }
        self.trace.on.store(on, Ordering::Relaxed);
        if on {
            let now = self.clock.now_us();
            self.trace_line(TraceKind::Note, format!("diagnostics on ({why})"), now);
        }
    }

    /// The input log's lines are made: for Diagnostics, or for a Link test's input.log.
    fn writing(&self) -> bool {
        self.settings.diagnostics || self.link_test_until_us != i64::MIN
    }

    /// The recorder counts the link's seconds only when something needs them: Diagnostics, a Link test, or the
    /// Performance page or an FPS overlay showing the link.
    fn rec_on(&self) -> bool {
        self.writing() || self.link_watch
    }

    fn rec(&mut self) -> Option<&mut InputRecorder> {
        if self.rec_on() {
            self.recorder.as_mut()
        } else {
            None
        }
    }

    /// After a switch that feeds `rec_on` changed: starts or ends the recorder's session, and writes lines only with
    /// the input log.
    fn recorder_switched(&mut self, was_on: bool, was_writing: bool, why: &str) {
        let now = self.clock.now_us();
        let on = self.rec_on();
        let writing = self.writing();
        let phone = self.sessions.active().map(|a| a.phone_name.clone());
        let Some(r) = self.recorder.as_mut() else { return };
        if was_on && (!on || was_writing != writing) {
            r.session_ended(why, now);
        }
        r.write_lines = writing;
        if on && (!was_on || was_writing != writing) {
            if let Some(phone) = phone {
                r.session_started(&phone, now);
            }
        }
    }

    /// Copies what changed into the lock-free views (as their one writer). The copies wait while a STATE is
    /// pending: the flush right after the burst publishes them once the input is handed off. True: wake the overlays.
    fn publish_view(&mut self) -> bool {
        let connected = self.sessions.active().is_some();
        if self.connected_shown != connected {
            self.connected_shown = connected;
            self.held.set_connected(connected);
        }
        if self.pad_gyro_shown != self.pad_gyro.enabled {
            self.pad_gyro_shown = self.pad_gyro.enabled;
            self.held.set_pad_gyro(self.pad_gyro_shown);
        }
        let catching = self.catch_up.catching_up();
        if self.free.catching_up.load(Ordering::Relaxed) != catching {
            self.free.catching_up.store(catching, Ordering::Relaxed);
        }
        let capturing = self.capture.on();
        if self.free.capture_on.load(Ordering::Relaxed) != capturing {
            self.free.capture_on.store(capturing, Ordering::Relaxed);
        }
        if self.keep_awake_dirty {
            self.keep_awake_dirty = false;
            let mut k = self.free.keep_awake.lock().unwrap_or_else(|e| e.into_inner());
            k.tx = self.sessions.active().map(|a| a.sender().clone());
            k.link = self.stats.last_link_info;
            k.sender = self.sender.clone();
        }
        if self.has_pending {
            return false;
        }
        if self.held_version != self.free.injected.version() {
            self.free.injected.publish(&self.injected_keys, self.injected_mouse, self.held_version);
        }
        // What a pointer's Fire and Aim displays read: after the hand-off (or a release that dropped the pending
        // STATE, such as the release after silence), so it never delays it.
        if self.held_outputs_dirty {
            self.held_outputs_dirty = false;
            self.held.publish_held_outputs(&self.pending);
        }
        std::mem::take(&mut self.overlay_queued)
    }

    fn reply(&self, datagram: &[u8], to: SocketAddr) {
        if let Some(s) = &self.sender {
            s.send(datagram, to);
        }
    }

    fn send_active(&self, ptype: u8, plain: &[u8]) {
        if let Some(a) = self.sessions.active() {
            a.send_sealed(ptype, plain, self.sender.as_deref());
        }
    }

}

/// What the companion's overlays ask of the phone (`HostEngine::set_overlay`): its pose, layout and presses (`pose`:
/// the phone sends OVERLAY), and with it its compass readings, each gyro sample and its pad's keys (a Keys overlay).
/// Without `pose` it asks nothing. As C#'s OverlayAsks.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct OverlayAsks {
    pub pose: bool,
    pub compass: bool,
    pub samples: bool,
    pub keys: bool,
}

impl OverlayAsks {
    /// The asks of `on` and the rest, as the pipe and replay files carry them (nothing without `on`).
    pub fn of(on: bool, compass: bool, samples: bool, keys: bool) -> Self {
        Self { pose: on, compass: compass && on, samples: samples && on, keys: keys && on }
    }
}
