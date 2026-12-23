//! The direct USB link (Android Open Accessory). Thread gp-usb looks at the USB devices as soon as a device
//! arrives or goes, every 250 ms while a phone is switching to accessory mode, and otherwise as a fallback: a
//! phone in accessory mode with the WinUSB driver gets a `UsbBridge` into the UDP server; an Android phone in
//! normal mode (found by its adb interface, the one interface of a phone Windows lets a program send requests to)
//! is asked to switch to accessory mode, naming GyroPhone, so the app on the phone picks the cable up. Nothing is
//! installed here: the accessory interface needs WinUSB once, which the user does. The system's side (listing
//! devices, WinUSB) is `UsbSystem`. A port of AoaUsb.cs.

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

use crate::host::UsbLink;
use crate::udp::Log;
use crate::usb_bridge::{UsbBridge, UsbPipe};

pub const MANUFACTURER: &str = "GyroPhone";
pub const MODEL: &str = "GyroPhone Companion";

const RETRY_SWITCH: Duration = Duration::from_secs(10);
/// A phone that said it has no accessory mode is asked again only this late.
const RETRY_NO_AOA: Duration = Duration::from_secs(60);
/// A phone that switched to accessory mode shows its accessory interface within a second or two.
const ACCESSORY_WAIT: Duration = Duration::from_secs(20);
const ERROR_ACCESS_DENIED: u32 = 5;
const ERROR_SHARING_VIOLATION: u32 = 32;

/// Where the direct USB link is, for the main window.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum UsbState {
    /// Turned off in the menu.
    Off,
    /// No Android phone with USB debugging on the cable.
    NoPhone,
    /// adb (or another program) holds the phone's USB interface, so it can't be switched.
    AdbBusy,
    /// The phone was asked to switch to accessory mode and should come back as one.
    Switching,
    /// adb is not the phone's first USB function (USB tethering or file transfer is on), and Windows only passes
    /// device requests from the first one, so the switch is refused.
    WrongUsbMode,
    /// The phone is in accessory mode but Windows has no WinUSB driver for it.
    NeedsDriver,
    Connected,
    Failed,
}

impl UsbState {
    pub fn name(self) -> &'static str {
        match self {
            UsbState::Off => "Off",
            UsbState::NoPhone => "NoPhone",
            UsbState::AdbBusy => "AdbBusy",
            UsbState::Switching => "Switching",
            UsbState::WrongUsbMode => "WrongUsbMode",
            UsbState::NeedsDriver => "NeedsDriver",
            UsbState::Connected => "Connected",
            UsbState::Failed => "Failed",
        }
    }
}

/// How long gp-usb sleeps between looks. Each look without a bridge lists every USB device, so with device
/// notifications working the states that only a device change (or the switch in the menu) can end sleep long; a
/// phone held by adb still gets looked at each second, and one waiting for its next try (`next_try` from now) when
/// that is due.
pub fn wait_ms(state: UsbState, notified: bool, next_try: Option<Duration>) -> u64 {
    let wait = match state {
        UsbState::Switching => 250,
        UsbState::Off | UsbState::NoPhone | UsbState::NeedsDriver if notified => 30_000,
        _ => 1000,
    };
    // 1 ms more than what is left, so the look doesn't come just before the try is due.
    next_try.map_or(wait, |d| wait.min(d.as_millis() as u64 + 1))
}

/// A USB device node (a device, or one interface of a composite device).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct UsbNode {
    pub dev_inst: u32,
    pub instance_id: String,
    pub hardware_ids: Vec<String>,
    pub compatible_ids: Vec<String>,
    pub interface_guids: Vec<String>,
}

fn hex(s: &str) -> Option<u32> {
    (!s.is_empty() && s.bytes().all(|b| b.is_ascii_hexdigit())).then(|| u32::from_str_radix(s, 16).ok()).flatten()
}

/// The hex digits (`count` of them) right after the first `tag` in `id`, any letter case.
fn hex_after(id: &str, tag: &str, count: usize) -> Option<u32> {
    let upper = id.to_ascii_uppercase();
    let mut from = 0;
    while let Some(i) = upper[from..].find(tag) {
        let at = from + i + tag.len();
        if let Some(v) = upper.get(at..at + count).and_then(hex) {
            return Some(v);
        }
        from = at;
    }
    None
}

impl UsbNode {
    /// VID and PID, from the instance id (USB\VID_xxxx&PID_xxxx...).
    pub fn vid_pid(&self) -> Option<(u32, u32)> {
        let id = self.instance_id.to_ascii_uppercase();
        let rest = id.strip_prefix(r"USB\VID_")?;
        let vid = hex(rest.get(..4)?)?;
        let pid = hex(rest.get(4..)?.strip_prefix("&PID_")?.get(..4)?)?;
        Some((vid, pid))
    }

    /// The interface number of a composite device's function (MI_xx), or None for a whole device. A vendor's
    /// composite driver names interfaces ...&ADB or ...&MS_COMP_MTP in the instance id, so it is read from any
    /// id that has &MI_xx.
    pub fn interface(&self) -> Option<u32> {
        std::iter::once(&self.instance_id).chain(&self.hardware_ids).find_map(|id| hex_after(id, "&MI_", 2))
    }

    pub fn name(&self) -> &str {
        let id = self.hardware_ids.first().map_or("", |s| s.as_str());
        match id.get(..4) {
            Some(p) if p.eq_ignore_ascii_case(r"USB\") => &id[4..],
            _ => id,
        }
    }

    /// Any node of a phone in accessory mode (18D1:2D00 to 2D05): never asked to switch again.
    pub fn in_accessory_mode(&self) -> bool {
        matches!(self.vid_pid(), Some((0x18D1, 0x2D00..=0x2D05)))
    }

    /// The accessory interface: 18D1:2D00 itself, or interface 0 of 18D1:2D01 (accessory + adb).
    pub fn is_accessory(&self) -> bool {
        matches!((self.vid_pid(), self.interface()), (Some((0x18D1, 0x2D00)), None) | (Some((0x18D1, 0x2D01)), Some(0)))
    }

    /// An adb interface (class FF, subclass 42, protocol 1) of a phone not in accessory mode.
    pub fn is_adb(&self) -> bool {
        !self.in_accessory_mode()
            && !self.interface_guids.is_empty()
            && self.compatible_ids.iter().any(|c| c.to_ascii_uppercase().contains("CLASS_FF&SUBCLASS_42&PROT_01"))
    }
}

/// One USB interface opened for requests (WinUSB).
pub trait UsbDevice: Send {
    /// A control transfer; the bytes moved, or the system's error.
    fn control(&self, request_type: u8, request: u8, value: u16, index: u16, data: &mut [u8]) -> Result<u32, u32>;
    /// Its bulk pipes for the bridge; the text says why not.
    fn into_pipe(self: Box<Self>) -> Result<Arc<dyn UsbPipe>, String>;
}

/// What the link needs from the system.
pub trait UsbSystem: Send + Sync {
    /// The USB device nodes present now.
    fn list(&self) -> Result<Vec<UsbNode>, String>;
    /// The path to open the node with, or None when it has no driver interface (no WinUSB).
    fn interface_path(&self, node: &UsbNode) -> Option<String>;
    /// Opens it, or the system's error (access denied: another program has it).
    fn open(&self, path: &str) -> Result<Box<dyn UsbDevice>, u32>;
    /// Stops the adb server (it starts again on its next use).
    fn stop_adb_server(&self, log: &Log);
    /// Calls `changed` when any device arrives or goes, until what it returns is dropped. None: can't.
    fn watch(&self, changed: Arc<dyn Fn() + Send + Sync>, log: &Log) -> Option<Box<dyn Send + Sync>>;
    /// This PC's name, for the phone.
    fn machine_name(&self) -> String;
    /// Run at the start of each of the bridge's threads (they carry every packet ahead of gp-rx).
    fn on_bridge_thread(&self) -> Option<Arc<dyn Fn() + Send + Sync>> {
        None
    }
}

/// Why a phone did not switch to accessory mode; the text is for the log.
#[derive(Debug)]
pub enum SwitchError {
    /// It didn't answer the first question, so nothing changed on it.
    NoAnswer(String),
    /// It answered that it has no accessory mode.
    Unsupported,
    /// It answered, then refused one of the requests: it may be on its way to accessory mode all the same.
    Refused(String),
}

impl std::fmt::Display for SwitchError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            SwitchError::NoAnswer(why) | SwitchError::Refused(why) => f.write_str(why),
            SwitchError::Unsupported => f.write_str("the phone does not support accessory mode"),
        }
    }
}

/// Android Open Accessory requests (protocol v1): asks the phone to come back as an accessory.
pub fn aoa_switch(dev: &dyn UsbDevice, machine_name: &str) -> Result<(), SwitchError> {
    const GET_PROTOCOL: u8 = 51;
    const SEND_STRING: u8 = 52;
    const START_ACCESSORY: u8 = 53;
    let mut version = [0u8; 2];
    match dev.control(0xC0, GET_PROTOCOL, 0, 0, &mut version) {
        Ok(got) if got >= 2 => {}
        Ok(_) => return Err(SwitchError::NoAnswer("no AOA answer (error 0)".to_string())),
        Err(e) => return Err(SwitchError::NoAnswer(format!("no AOA answer (error {e})"))),
    }
    if u16::from_le_bytes(version) < 1 {
        return Err(SwitchError::Unsupported);
    }
    let strings = [MANUFACTURER, MODEL, "Gamepad, keyboard and mouse for this PC", "1", "https://github.com/oleroma/GyroPhone", machine_name];
    for (i, s) in strings.iter().enumerate() {
        let mut bytes: Vec<u8> = s.bytes().chain(std::iter::once(0)).collect();
        dev.control(0x40, SEND_STRING, 0, i as u16, &mut bytes).map_err(|e| SwitchError::Refused(format!("string {i} refused (error {e})")))?;
    }
    dev.control(0x40, START_ACCESSORY, 0, 0, &mut []).map_err(|e| SwitchError::Refused(format!("start refused (error {e})")))?;
    Ok(())
}

/// How the last try to switch a phone ended.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Outcome {
    /// It was asked and should come back as an accessory.
    Asked,
    /// Windows doesn't pass the requests in the phone's USB mode.
    WrongMode,
    NoAnswer,
    Refused,
    Unsupported,
}

struct Tried {
    at: Instant,
    outcome: Outcome,
}

impl Tried {
    /// What is left of its wait, or None when the phone may be asked again.
    fn left(&self, now: Instant) -> Option<Duration> {
        let wait = if self.outcome == Outcome::Unsupported { RETRY_NO_AOA } else { RETRY_SWITCH };
        wait.checked_sub(now.duration_since(self.at)).filter(|d| !d.is_zero())
    }

    /// Still counts once the phone left the USB bus. One that was asked may come back by itself in normal mode, and
    /// asking it at once would have it switch back and forth; any other one was plugged in again by the person.
    fn outlives_unplugging(&self) -> bool {
        matches!(self.outcome, Outcome::Asked | Outcome::Refused)
    }
}

struct Status {
    state: UsbState,
    detail: String,
}

/// An event a waiter sleeps on: set from any thread, cleared by the waiter.
#[derive(Default)]
struct Wake {
    set: Mutex<bool>,
    cv: Condvar,
}

impl Wake {
    fn set(&self) {
        *self.set.lock().unwrap_or_else(|e| e.into_inner()) = true;
        self.cv.notify_all();
    }

    fn reset(&self) {
        *self.set.lock().unwrap_or_else(|e| e.into_inner()) = false;
    }

    fn wait(&self, ms: u64) {
        let guard = self.set.lock().unwrap_or_else(|e| e.into_inner());
        let _ = self.cv.wait_timeout_while(guard, Duration::from_millis(ms), |set| !*set);
    }
}

struct Inner {
    system: Arc<dyn UsbSystem>,
    server_port: u16,
    log: Log,
    wake: Wake,
    enabled: AtomicBool,
    stopping: AtomicBool,
    stop_adb: AtomicBool,
    status: Mutex<Status>,
    watching: AtomicBool,
    accessory_wait: Duration,
}

/// gp-usb's own state.
struct Scanner {
    tried: HashMap<String, Tried>,
    bridge: Option<UsbBridge>,
    last_logged: String,
    /// Since when a phone is in accessory mode without its accessory interface listed.
    no_interface_since: Option<Instant>,
}

impl Inner {
    fn set(&self, sc: &mut Scanner, state: UsbState, detail: &str) {
        {
            let mut s = self.status.lock().unwrap_or_else(|e| e.into_inner());
            s.state = state;
            if s.detail != detail {
                s.detail = detail.to_string();
            }
        }
        // The connected bridge's counters change all the time: logged once.
        let line = if state == UsbState::Connected { "Connected".to_string() } else { format!("{} {detail}", state.name()) };
        if line != sc.last_logged {
            (self.log)(&format!("usb: {line}"));
            sc.last_logged = line;
        }
    }

    fn state(&self) -> UsbState {
        self.status.lock().unwrap_or_else(|e| e.into_inner()).state
    }

    fn scan(&self, sc: &mut Scanner) {
        let no_interface_since = sc.no_interface_since.take(); // kept only while that lasts
        if self.stop_adb.swap(false, Ordering::AcqRel) {
            self.system.stop_adb_server(&self.log);
            sc.tried.clear();
        }
        if !self.enabled.load(Ordering::Acquire) {
            sc.bridge = None;
            sc.tried.clear(); // switched on again, the phone is asked at once
            return self.set(sc, UsbState::Off, "");
        }
        if let Some(b) = &sc.bridge {
            if b.alive() {
                let detail = format!("{} in, {} out, {} unsent", b.from_phone(), b.to_phone(), b.write_failures());
                return self.set(sc, UsbState::Connected, &detail);
            }
            sc.bridge = None;
        }
        let nodes = match self.system.list() {
            Ok(n) => n,
            Err(e) => return self.set(sc, UsbState::Failed, &e),
        };
        if let Some(accessory) = nodes.iter().find(|n| n.is_accessory()) {
            return self.open_accessory(sc, accessory);
        }
        if nodes.iter().any(|n| n.in_accessory_mode()) {
            // Switched, but its accessory interface isn't listed (yet): still starting, unless it lasts.
            let since = *sc.no_interface_since.insert(no_interface_since.unwrap_or_else(Instant::now));
            if since.elapsed() < self.accessory_wait {
                return self.set(sc, UsbState::Switching, "");
            }
            return self.set(sc, UsbState::Failed, "the phone switched but Windows doesn't show its accessory: unplug the cable and plug it in again");
        }
        let (mut busy, mut waiting, mut wrong_mode) = (false, false, false);
        let now = Instant::now();
        sc.tried.retain(|key, t| t.outlives_unplugging() || nodes.iter().any(|n| n.instance_id.eq_ignore_ascii_case(key)));
        for n in nodes.iter().filter(|n| n.is_adb()) {
            let key = n.instance_id.to_ascii_uppercase();
            if let Some(t) = sc.tried.get(&key).filter(|t| t.left(now).is_some()) {
                waiting |= t.outcome == Outcome::Asked;
                wrong_mode |= t.outcome == Outcome::WrongMode;
                continue;
            }
            let Some(path) = self.system.interface_path(n) else { continue };
            let dev = match self.system.open(&path) {
                Ok(d) => d,
                Err(e) => {
                    busy |= e == ERROR_ACCESS_DENIED || e == ERROR_SHARING_VIOLATION;
                    continue;
                }
            };
            match aoa_switch(dev.as_ref(), &self.system.machine_name()) {
                Ok(()) => {
                    sc.tried.insert(key, Tried { at: now, outcome: Outcome::Asked });
                    (self.log)(&format!("usb: asked {} to switch to accessory mode", n.name()));
                    return self.set(sc, UsbState::Switching, n.name());
                }
                Err(why) => {
                    // Windows hands device requests only from a composite device's first interface to it.
                    let not_first = n.interface().is_some_and(|mi| mi != 0);
                    let outcome = match why {
                        _ if not_first => Outcome::WrongMode,
                        SwitchError::NoAnswer(_) => Outcome::NoAnswer,
                        SwitchError::Refused(_) => Outcome::Refused,
                        SwitchError::Unsupported => Outcome::Unsupported,
                    };
                    sc.tried.insert(key, Tried { at: now, outcome });
                    wrong_mode |= not_first;
                    (self.log)(&format!("usb: {} did not switch: {why}", n.name()));
                }
            }
        }
        let state = if waiting {
            UsbState::Switching
        } else if wrong_mode {
            UsbState::WrongUsbMode
        } else if busy {
            UsbState::AdbBusy
        } else {
            UsbState::NoPhone
        };
        self.set(sc, state, "");
    }

    fn open_accessory(&self, sc: &mut Scanner, n: &UsbNode) {
        let Some(path) = self.system.interface_path(n) else { return self.set(sc, UsbState::NeedsDriver, n.name()) };
        let dev = match self.system.open(&path) {
            Ok(d) => d,
            Err(e) => return self.set(sc, UsbState::Failed, &format!("cannot open the accessory (error {e})")),
        };
        let pipe = match dev.into_pipe() {
            Ok(p) => p,
            Err(why) => return self.set(sc, UsbState::Failed, &why),
        };
        let bridge = UsbBridge::new(pipe, self.server_port, Some(self.log.clone()), self.system.on_bridge_thread()).and_then(|b| b.start().map(|()| b));
        match bridge {
            Ok(b) => {
                (self.log)(&format!("usb: accessory open ({}), bridged to UDP {} from {}", n.name(), self.server_port, b.local_addr()));
                sc.bridge = Some(b);
                self.set(sc, UsbState::Connected, "");
            }
            Err(e) => self.set(sc, UsbState::Failed, &format!("no bridge: {e}")),
        }
    }

    fn run(&self) {
        let mut sc = Scanner { tried: HashMap::new(), bridge: None, last_logged: String::new(), no_interface_since: None };
        while !self.stopping.load(Ordering::Acquire) {
            // Cleared before the scan, not after the wait: a device change during the scan wakes the next wait.
            self.wake.reset();
            self.scan(&mut sc);
            // Each step of the switch (the phone leaving, coming back as an accessory, its driver loading) is a
            // device arrival, which wakes this at once; the short wait only backs up a missed one.
            let now = Instant::now();
            let next_try = sc.tried.values().filter_map(|t| t.left(now)).min();
            self.wake.wait(wait_ms(self.state(), self.watching.load(Ordering::Acquire), next_try));
        }
        sc.bridge = None;
    }
}

/// The link thread, and the device watch it keeps alive.
type RunningLink = (std::thread::JoinHandle<()>, Option<Box<dyn Send + Sync>>);

/// The direct USB link, as `host::Platform` takes it.
pub struct AoaUsbLink {
    inner: Arc<Inner>,
    running: Mutex<Option<RunningLink>>,
}

impl AoaUsbLink {
    pub fn new(system: Arc<dyn UsbSystem>, server_port: u16, log: Log) -> AoaUsbLink {
        AoaUsbLink::with_accessory_wait(system, server_port, log, ACCESSORY_WAIT)
    }

    /// `new`, with how long a switched phone may take to show its accessory interface (tests wait less).
    pub fn with_accessory_wait(system: Arc<dyn UsbSystem>, server_port: u16, log: Log, accessory_wait: Duration) -> AoaUsbLink {
        AoaUsbLink {
            inner: Arc::new(Inner {
                system,
                server_port,
                log,
                wake: Wake::default(),
                enabled: AtomicBool::new(false),
                stopping: AtomicBool::new(false),
                stop_adb: AtomicBool::new(false),
                status: Mutex::new(Status { state: UsbState::Off, detail: String::new() }),
                watching: AtomicBool::new(false),
                accessory_wait,
            }),
            running: Mutex::new(None),
        }
    }
}

impl UsbLink for AoaUsbLink {
    fn start(&self) {
        let mut running = self.running.lock().unwrap_or_else(|e| e.into_inner());
        if running.is_some() || self.inner.stopping.load(Ordering::Acquire) {
            return;
        }
        let inner = self.inner.clone();
        let watch = self.inner.system.watch(Arc::new(move || inner.wake.set()), &self.inner.log);
        self.inner.watching.store(watch.is_some(), Ordering::Release);
        let inner = self.inner.clone();
        match std::thread::Builder::new().name("gp-usb".to_string()).spawn(move || inner.run()) {
            Ok(t) => *running = Some((t, watch)),
            Err(e) => (self.inner.log)(&format!("usb: no thread: {e}")),
        }
    }

    fn stop(&self) {
        self.inner.stopping.store(true, Ordering::Release);
        let Some((thread, watch)) = self.running.lock().unwrap_or_else(|e| e.into_inner()).take() else { return };
        drop(watch);
        self.inner.wake.set();
        // Up to 3 s: a scan may be inside a device request. A thread stuck longer ends on its own.
        for _ in 0..300 {
            if thread.is_finished() {
                let _ = thread.join();
                return;
            }
            std::thread::sleep(Duration::from_millis(10));
        }
    }

    fn enabled(&self) -> bool {
        self.inner.enabled.load(Ordering::Acquire)
    }

    fn set_enabled(&self, on: bool) {
        self.inner.enabled.store(on, Ordering::Release);
        self.inner.wake.set();
    }

    fn state(&self) -> String {
        self.inner.state().name().to_string()
    }

    fn detail(&self) -> String {
        self.inner.status.lock().unwrap_or_else(|e| e.into_inner()).detail.clone()
    }

    /// The user asked to take the phone from adb: stops the adb server (it starts again on its next use, and
    /// finds the phone on the accessory's own adb interface) and switches the phone.
    fn take_from_adb(&self) {
        self.inner.stop_adb.store(true, Ordering::Release);
        self.inner.wake.set();
    }
}

impl Drop for AoaUsbLink {
    fn drop(&mut self) {
        self.stop();
    }
}
