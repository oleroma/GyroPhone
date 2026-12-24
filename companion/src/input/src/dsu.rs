//! Motion for emulators: a cemuhook ("DSU") server on this PC, so emulators that read a controller's motion over
//! that protocol (Cemu, Dolphin, Ryujinx and the Switch emulators) get the phone's gyro and accelerometer. Port of
//! DsuServer.cs.
//!
//! The phone sends MOTION with `motion::FLAG_EMULATORS` while its workspace has "Motion for emulators" on. The
//! engine turns each new sample into a reading (`Ds4MotionFeed`, the same as the DualShock 4's) and hands it here
//! with `push`, which only copies it into a fixed queue and wakes gp-dsu-tx; nothing on gp-rx waits on a socket.
//! gp-dsu-tx sends each reading, with its own timestamp, to every emulator subscribed; gp-dsu-rx answers the
//! emulators' requests. The server starts the first time a workspace asks for it and then runs until the input
//! program ends, so a workspace switch never stops it: the emulator just sees a still controller meanwhile.
//!
//! The protocol (little-endian): a 16-byte header (magic `DSUS` from the server or `DSUC` from a client, u16
//! protocol version 1001, u16 length after the header, u32 CRC-32 of the whole packet with this field zeroed, u32
//! sender id), then the u32 message type and its payload. Slot 0 is GP's phone, slots 1 to 3 are empty. Motion
//! goes out in the DualShock 4 convention DS4Windows uses: accelerometer in g, gyro (pitch, yaw, roll) in deg/s.
//!
//! Buttons, sticks and triggers go along only while the phone's workspace sends them here (`state_flags::LOCAL_PAD`,
//! `set_controls`); otherwise they read as at rest. A change goes out at once in a packet of its own, which repeats
//! the last reading with its time, so a client adding up the turn counts nothing twice.

use crate::le;
use crate::mapping::{ds4_buttons, ds4_special, Ds4Frame};
use crate::motion;
use crate::reports::Ds4Motion;
use crate::sys::{self, BindError, Priority};
use std::net::{Ipv4Addr, SocketAddr, SocketAddrV4, UdpSocket};
use std::sync::atomic::{AtomicU16, AtomicU8, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

/// The port emulators look on by default.
pub const DEFAULT_PORT: u16 = 26760;
pub const PROTOCOL_VERSION: u16 = 1001;
pub const HEADER_SIZE: usize = 16;
pub const MSG_VERSION: u32 = 0x10_0000;
pub const MSG_PORTS: u32 = 0x10_0001;
pub const MSG_DATA: u32 = 0x10_0002;
/// Sizes of the server's packets, header included.
pub const VERSION_SIZE: usize = 22;
pub const PORT_INFO_SIZE: usize = 32;
pub const DATA_SIZE: usize = 100;
/// The slots a client can ask about.
pub const SLOTS: u8 = 4;
/// GP's phone's made-up MAC ("GP", then 1): emulators that pick a controller by MAC see the same one every run.
pub const MAC: [u8; 6] = [0x47, 0x50, 0x00, 0x00, 0x00, 0x01];
/// A client that asked for nothing for this long is dropped (clients ask again about every second).
pub const CLIENT_TIMEOUT: Duration = Duration::from_secs(5);
/// The most emulators served at once.
pub const MAX_CLIENTS: usize = 8;
/// Readings waiting for gp-dsu-tx; when full the oldest is dropped.
const QUEUE: usize = 64;
/// gp-dsu-rx's receive timeout, so a stop is seen.
const RX_WAIT: Duration = Duration::from_millis(500);
/// While controls are sent, the state is repeated after this long without a packet, so a lost change arrives.
const KEEPALIVE: Duration = Duration::from_millis(50);

const STATE_CONNECTED: u8 = 2;
const MODEL_FULL_GYRO: u8 = 2;
const CONNECTION_USB: u8 = 1;
const BATTERY_FULL: u8 = 5;

const DATA_BY_SLOT: u8 = 1;
const DATA_BY_MAC: u8 = 2;

// ---------------------------------------------------------------------------------------------
// Packets

const fn crc_table() -> [u32; 256] {
    let mut t = [0u32; 256];
    let mut i = 0;
    while i < 256 {
        let mut c = i as u32;
        let mut k = 0;
        while k < 8 {
            c = if c & 1 != 0 { 0xEDB8_8320 ^ (c >> 1) } else { c >> 1 };
            k += 1;
        }
        t[i] = c;
        i += 1;
    }
    t
}

static CRC_TABLE: [u32; 256] = crc_table();

/// CRC-32 (IEEE, as zlib's), which the header carries.
pub fn crc32(b: &[u8]) -> u32 {
    let mut c = 0xFFFF_FFFFu32;
    for &x in b {
        c = CRC_TABLE[((c ^ x as u32) & 0xFF) as usize] ^ (c >> 8);
    }
    !c
}

/// What a client asked.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Request {
    Version,
    /// Information on up to four slots.
    Ports { count: usize, slots: [u8; SLOTS as usize] },
    /// Stream motion; `ours` when the request covers GP's phone (all, slot 0 or its MAC).
    Data { ours: bool },
}

/// Reads a client's packet; `None` when it isn't one (wrong magic, short, a bad CRC) or asks something GP doesn't
/// answer.
pub fn parse(b: &[u8]) -> Option<Request> {
    if b.len() < HEADER_SIZE + 4 || &b[0..4] != b"DSUC" {
        return None;
    }
    let len = HEADER_SIZE + le::u16(b, 6) as usize;
    if len < HEADER_SIZE + 4 || b.len() < len {
        return None;
    }
    let b = &b[..len];
    let mut zeroed = [0u8; 4];
    zeroed.copy_from_slice(&b[8..12]);
    let crc = u32::from_le_bytes(zeroed);
    let mut sum = 0xFFFF_FFFFu32;
    for (i, &x) in b.iter().enumerate() {
        let x = if (8..12).contains(&i) { 0 } else { x };
        sum = CRC_TABLE[((sum ^ x as u32) & 0xFF) as usize] ^ (sum >> 8);
    }
    if !sum != crc {
        return None;
    }
    let p = &b[HEADER_SIZE + 4..];
    match le::u32(b, HEADER_SIZE) {
        MSG_VERSION => Some(Request::Version),
        MSG_PORTS if p.len() >= 4 => {
            let asked = (le::i32(p, 0).max(0) as usize).min(SLOTS as usize).min(p.len() - 4);
            let mut slots = [0u8; SLOTS as usize];
            slots[..asked].copy_from_slice(&p[4..4 + asked]);
            Some(Request::Ports { count: asked, slots })
        }
        MSG_DATA => {
            let flags = p.first().copied().unwrap_or(0);
            let by_slot = flags & DATA_BY_SLOT != 0 && p.get(1).copied().unwrap_or(0) == 0;
            let by_mac = flags & DATA_BY_MAC != 0 && p.len() >= 8 && p[2..8] == MAC;
            Some(Request::Data { ours: flags == 0 || by_slot || by_mac })
        }
        _ => None,
    }
}

/// Writes the header and the CRC around a server packet of `len` bytes whose payload is already in place.
fn seal(out: &mut [u8], len: usize, server_id: u32, msg: u32) {
    out[0..4].copy_from_slice(b"DSUS");
    le::put_u16(out, 4, PROTOCOL_VERSION);
    le::put_u16(out, 6, (len - HEADER_SIZE) as u16);
    le::put_u32(out, 8, 0);
    le::put_u32(out, 12, server_id);
    le::put_u32(out, HEADER_SIZE, msg);
    let crc = crc32(&out[..len]);
    le::put_u32(out, 8, crc);
}

/// The 11 bytes describing a slot, at `off`: GP's phone in slot 0, nothing in the others.
fn slot_header(out: &mut [u8], off: usize, slot: u8) {
    out[off..off + 11].fill(0);
    out[off] = slot;
    if slot != 0 {
        return;
    }
    out[off + 1] = STATE_CONNECTED;
    out[off + 2] = MODEL_FULL_GYRO;
    out[off + 3] = CONNECTION_USB;
    out[off + 4..off + 10].copy_from_slice(&MAC);
    out[off + 10] = BATTERY_FULL;
}

pub fn write_version(out: &mut [u8; VERSION_SIZE], server_id: u32) {
    out.fill(0);
    le::put_u16(out, HEADER_SIZE + 4, PROTOCOL_VERSION);
    seal(out, VERSION_SIZE, server_id, MSG_VERSION);
}

pub fn write_port_info(out: &mut [u8; PORT_INFO_SIZE], server_id: u32, slot: u8) {
    out.fill(0);
    slot_header(out, HEADER_SIZE + 4, slot);
    seal(out, PORT_INFO_SIZE, server_id, MSG_PORTS);
}

/// One motion reading as the protocol takes it: the time in µs and the floats in its order.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Reading {
    pub time_us: u64,
    /// Accelerometer x, y, z in g.
    pub accel: [f32; 3],
    /// Gyro pitch, yaw, roll in deg/s.
    pub gyro: [f32; 3],
}

impl Reading {
    /// From the pad's reading (DualShock 4 frame: x right, y out of the face, z toward the player), the way
    /// DS4Windows turns a DualShock 4's raw motion into DSU: every accelerometer axis negated (lying flat reads
    /// y = -1 g), pitch as it is, yaw and roll negated.
    pub fn from_pad(m: &Ds4Motion, time_us: u64) -> Reading {
        let a = |v: i16| -(v as f32) / motion::ACCEL_SCALE;
        let g = |v: i16| v as f32 / motion::GYRO_SCALE;
        Reading { time_us, accel: [a(m.ax), a(m.ay), a(m.az)], gyro: [g(m.gx), -g(m.gy), -g(m.gz)] }
    }
}

/// A DualShock 4 stick byte (down = +) as the protocol's (up = +), 128 still the centre.
#[inline]
fn up(v: u8) -> u8 {
    if v == 0 { 255 } else { (256 - v as u16) as u8 }
}

/// The 32 bytes of buttons, sticks and analog buttons (`c`), at `out[0]`; touches stay 0.
fn write_controls(out: &mut [u8], c: &Ds4Frame) {
    let hat = |ways: [u8; 3]| ways.contains(&c.hat);
    let on = |b: u16| c.buttons & b != 0;
    // In the order of the analog bytes; the two masks take them from their high bits down.
    let dpad = [hat([5, 6, 7]), hat([3, 4, 5]), hat([1, 2, 3]), hat([7, 0, 1])]; // left, down, right, up
    let first = [on(ds4_buttons::OPTIONS), on(ds4_buttons::THUMB_RIGHT), on(ds4_buttons::THUMB_LEFT), on(ds4_buttons::SHARE)];
    let face = [
        on(ds4_buttons::SQUARE),
        on(ds4_buttons::CROSS),
        on(ds4_buttons::CIRCLE),
        on(ds4_buttons::TRIANGLE),
        on(ds4_buttons::SHOULDER_RIGHT),
        on(ds4_buttons::SHOULDER_LEFT),
        on(ds4_buttons::TRIGGER_RIGHT),
        on(ds4_buttons::TRIGGER_LEFT),
    ];
    for i in 0..4 {
        out[0] |= (dpad[i] as u8) << (7 - i) | (first[i] as u8) << (3 - i);
        out[8 + i] = if dpad[i] { 255 } else { 0 };
    }
    for i in 0..8 {
        out[1] |= (face[i] as u8) << (7 - i);
        out[12 + i] = if face[i] { 255 } else { 0 };
    }
    (out[18], out[19]) = (c.rt, c.lt);
    out[2] = (c.special & ds4_special::PS != 0) as u8;
    out[3] = (c.special & ds4_special::TOUCHPAD != 0) as u8;
    out[4..8].copy_from_slice(&[c.lx, up(c.ly), c.rx, up(c.ry)]);
}

/// Writes a controller-data packet for slot 0: the controls `c` and `r`'s motion.
pub fn write_data(out: &mut [u8; DATA_SIZE], server_id: u32, packet: u32, c: &Ds4Frame, r: &Reading) {
    out.fill(0);
    let p = HEADER_SIZE + 4;
    slot_header(out, p, 0);
    out[p + 11] = 1; // connected
    le::put_u32(out, p + 12, packet);
    write_controls(&mut out[p + 16..p + 48], c);
    out[p + 48..p + 56].copy_from_slice(&r.time_us.to_le_bytes());
    for i in 0..3 {
        out[p + 56 + i * 4..p + 60 + i * 4].copy_from_slice(&r.accel[i].to_le_bytes());
        out[p + 68 + i * 4..p + 72 + i * 4].copy_from_slice(&r.gyro[i].to_le_bytes());
    }
    seal(out, DATA_SIZE, server_id, MSG_DATA);
}

// ---------------------------------------------------------------------------------------------
// Server

/// How the server's start went.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DsuState {
    Starting,
    Running,
    /// The port is taken (often DS4Windows or another DSU server).
    InUse,
    Failed,
}

impl DsuState {
    fn from_u8(v: u8) -> DsuState {
        match v {
            1 => DsuState::Running,
            2 => DsuState::InUse,
            3 => DsuState::Failed,
            _ => DsuState::Starting,
        }
    }

    fn to_u8(self) -> u8 {
        match self {
            DsuState::Starting => 0,
            DsuState::Running => 1,
            DsuState::InUse => 2,
            DsuState::Failed => 3,
        }
    }
}

/// What gp-dsu-tx sends next: a new reading (`motion`) or only a change of the controls, with the controls of then.
#[derive(Clone, Copy)]
struct Item {
    motion: Option<Ds4Motion>,
    controls: Ds4Frame,
}

const NO_ITEM: Item = Item { motion: None, controls: Ds4Frame::NEUTRAL };

struct Queue {
    items: [Item; QUEUE],
    head: usize,
    len: usize,
    /// The newest controls: every item carries them, so dropping an old one never loses a press or release for good.
    controls: Ds4Frame,
    /// Controls are being sent: the state is repeated every `KEEPALIVE`.
    live: bool,
}

impl Queue {
    fn put(&mut self, motion: Option<Ds4Motion>) {
        if self.len == QUEUE {
            self.head = (self.head + 1) % QUEUE;
            self.len -= 1;
        }
        self.items[(self.head + self.len) % QUEUE] = Item { motion, controls: self.controls };
        self.len += 1;
    }
}

#[derive(Clone, Copy)]
struct Client {
    addr: SocketAddr,
    seen: Instant,
    packet: u32,
}

struct Subscribers {
    clients: [Option<Client>; MAX_CLIENTS],
    /// The last reading sent, in the protocol's form, for a client that just subscribed.
    current: Reading,
    /// The controls sent with it.
    controls: Ds4Frame,
    /// The pad clock (1/3 µs, wrapping) of the last reading, extended into `current.time_us`.
    last_clock: Option<u32>,
}

struct Shared {
    queue: Mutex<Queue>,
    wake: Condvar,
    subs: Mutex<Subscribers>,
    state: AtomicU8,
    port: AtomicU16,
    server_id: u32,
}

/// The running server: cheap to hold; its threads live until the program ends.
pub struct DsuServer {
    shared: Arc<Shared>,
}

impl DsuServer {
    /// Starts the server on 127.0.0.1:`port` (0: any free port, for tests). Binding happens on gp-dsu-rx, so this
    /// only makes the queue and starts the thread; `state` tells how it went.
    pub fn start(port: u16) -> DsuServer {
        let mut id = [0u8; 4];
        let _ = getrandom::getrandom(&mut id);
        let shared = Arc::new(Shared {
            queue: Mutex::new(Queue { items: [NO_ITEM; QUEUE], head: 0, len: 0, controls: Ds4Frame::NEUTRAL, live: false }),
            wake: Condvar::new(),
            subs: Mutex::new(Subscribers {
                clients: [None; MAX_CLIENTS],
                current: Reading::from_pad(&Ds4Motion::NEUTRAL, 0),
                controls: Ds4Frame::NEUTRAL,
                last_clock: None,
            }),
            state: AtomicU8::new(DsuState::Starting.to_u8()),
            port: AtomicU16::new(0),
            server_id: u32::from_le_bytes(id),
        });
        let for_rx = shared.clone();
        let spawned = std::thread::Builder::new().name("gp-dsu-rx".into()).spawn(move || rx_main(for_rx, port));
        if spawned.is_err() {
            shared.state.store(DsuState::Failed.to_u8(), Ordering::SeqCst);
        }
        DsuServer { shared }
    }

    pub fn state(&self) -> DsuState {
        DsuState::from_u8(self.shared.state.load(Ordering::SeqCst))
    }

    /// The port it listens on, 0 until it runs.
    pub fn port(&self) -> u16 {
        self.shared.port.load(Ordering::SeqCst)
    }

    /// Hands readings to gp-dsu-tx: a copy into the queue and a wake, nothing else (called on gp-rx).
    pub fn push(&self, readings: &[Ds4Motion]) {
        if readings.is_empty() {
            return;
        }
        {
            let mut q = self.shared.queue.lock().unwrap_or_else(|e| e.into_inner());
            for &m in readings {
                q.put(Some(m));
            }
        }
        self.shared.wake.notify_one();
    }

    /// The controls from now on (called on gp-rx, as cheap as `push`): a packet of their own goes out when they
    /// changed. `live`: the phone's workspace sends them here, so they are repeated while nothing else goes out.
    pub fn set_controls(&self, c: Ds4Frame, live: bool) {
        {
            let mut q = self.shared.queue.lock().unwrap_or_else(|e| e.into_inner());
            if q.controls == c && q.live == live {
                return;
            }
            q.controls = c;
            q.live = live;
            q.put(None);
        }
        self.shared.wake.notify_one();
    }
}

fn rx_main(shared: Arc<Shared>, port: u16) {
    let addr = SocketAddr::V4(SocketAddrV4::new(Ipv4Addr::LOCALHOST, port));
    let socket = match sys::bind_udp(addr) {
        Ok(s) => s,
        Err((kind, _)) => {
            let s = if kind == BindError::InUse { DsuState::InUse } else { DsuState::Failed };
            shared.state.store(s.to_u8(), Ordering::SeqCst);
            return;
        }
    };
    let tx_socket = match (socket.try_clone(), socket.set_read_timeout(Some(RX_WAIT))) {
        (Ok(s), Ok(())) => s,
        _ => {
            shared.state.store(DsuState::Failed.to_u8(), Ordering::SeqCst);
            return;
        }
    };
    let for_tx = shared.clone();
    if std::thread::Builder::new().name("gp-dsu-tx".into()).spawn(move || tx_main(for_tx, tx_socket)).is_err() {
        shared.state.store(DsuState::Failed.to_u8(), Ordering::SeqCst);
        return;
    }
    shared.port.store(socket.local_addr().map(|a| a.port()).unwrap_or(0), Ordering::SeqCst);
    shared.state.store(DsuState::Running.to_u8(), Ordering::SeqCst);
    let mut buf = [0u8; 1500];
    loop {
        let (n, from) = match socket.recv_from(&mut buf) {
            Ok(r) => r,
            Err(_) => continue, // a timeout, or an emulator that went away (port unreachable)
        };
        if let Some(r) = parse(&buf[..n]) {
            answer(&shared, &socket, from, r);
        }
    }
}

fn answer(shared: &Shared, socket: &UdpSocket, from: SocketAddr, r: Request) {
    match r {
        Request::Version => {
            let mut out = [0u8; VERSION_SIZE];
            write_version(&mut out, shared.server_id);
            let _ = socket.send_to(&out, from);
        }
        Request::Ports { count, slots } => {
            let mut out = [0u8; PORT_INFO_SIZE];
            for &slot in &slots[..count] {
                if slot < SLOTS {
                    write_port_info(&mut out, shared.server_id, slot);
                    let _ = socket.send_to(&out, from);
                }
            }
        }
        Request::Data { ours: false } => {}
        Request::Data { ours: true } => {
            let mut subs = shared.subs.lock().unwrap_or_else(|e| e.into_inner());
            let now = Instant::now();
            if let Some(c) = subs.clients.iter_mut().flatten().find(|c| c.addr == from) {
                c.seen = now;
                return;
            }
            // A new emulator: it gets the reading of now at once, so it knows the controller is there.
            let slot = subs.clients.iter().position(|c| c.is_none_or(|c| now.duration_since(c.seen) >= CLIENT_TIMEOUT));
            let Some(slot) = slot else { return };
            let (current, controls) = (subs.current, subs.controls);
            let mut c = Client { addr: from, seen: now, packet: 0 };
            let mut out = [0u8; DATA_SIZE];
            write_data(&mut out, shared.server_id, c.packet, &controls, &current);
            let _ = socket.send_to(&out, from);
            c.packet = c.packet.wrapping_add(1);
            subs.clients[slot] = Some(c);
        }
    }
}

fn tx_main(shared: Arc<Shared>, socket: UdpSocket) {
    sys::set_thread_priority(Priority::AboveNormal);
    let mut batch = [NO_ITEM; QUEUE];
    let mut out = [0u8; DATA_SIZE];
    loop {
        let n = {
            let mut q = shared.queue.lock().unwrap_or_else(|e| e.into_inner());
            while q.len == 0 {
                if !q.live {
                    q = shared.wake.wait(q).unwrap_or_else(|e| e.into_inner());
                    continue;
                }
                let (woken, waited) = shared.wake.wait_timeout(q, KEEPALIVE).unwrap_or_else(|e| e.into_inner());
                q = woken;
                if q.len == 0 && q.live && waited.timed_out() {
                    q.put(None);
                }
            }
            let n = q.len;
            for (i, slot) in batch.iter_mut().enumerate().take(n) {
                *slot = q.items[(q.head + i) % QUEUE];
            }
            q.head = (q.head + n) % QUEUE;
            q.len = 0;
            n
        };
        let mut subs = shared.subs.lock().unwrap_or_else(|e| e.into_inner());
        let now = Instant::now();
        for c in subs.clients.iter_mut() {
            if c.is_some_and(|k| now.duration_since(k.seen) >= CLIENT_TIMEOUT) {
                *c = None;
            }
        }
        for item in &batch[..n] {
            if let Some(m) = &item.motion {
                let time_us = match subs.last_clock {
                    Some(last) => subs.current.time_us + (m.clock.wrapping_sub(last) / 3) as u64,
                    None => 0,
                };
                subs.last_clock = Some(m.clock);
                subs.current = Reading::from_pad(m, time_us);
            }
            subs.controls = item.controls;
            let (current, controls) = (subs.current, subs.controls);
            for c in subs.clients.iter_mut().flatten() {
                write_data(&mut out, shared.server_id, c.packet, &controls, &current);
                let _ = socket.send_to(&out, c.addr);
                c.packet = c.packet.wrapping_add(1);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const DATA_VECTOR: &str = concat!(
        "44535553e90354002b99887244332211020010000002020147500000000105012a0000000000000080808080000000000000",
        "0000000000000000000000000000000000007bf2052a01000000000080be000080bf0000003f000020410000a041000080bf"
    );
    const CONTROLS_VECTOR: &str = concat!(
        "44535553e9035400927be58d44332211020010000002020147500000000105012b0000003a460001a0ff80010000ffff00ff",
        "000000ff80000000000000000000000000007bf2052a01000000000080be000080bf0000003f000020410000a041000080bf"
    );
    const SUBSCRIBE_VECTOR: &str = "44535543e9030c00af2066dc4b414550020010000000000000000000";

    /// D-pad up and right, Options, L3, Cross, L1, R2 half pulled, the touchpad's click; left stick up and a bit right.
    fn pressed() -> Ds4Frame {
        Ds4Frame {
            buttons: ds4_buttons::OPTIONS | ds4_buttons::THUMB_LEFT | ds4_buttons::CROSS | ds4_buttons::SHOULDER_LEFT | ds4_buttons::TRIGGER_RIGHT,
            special: ds4_special::TOUCHPAD,
            hat: 1,
            lx: 160,
            ly: 0,
            rx: 128,
            ry: 255,
            lt: 0,
            rt: 128,
        }
    }

    fn client_packet(msg: u32, payload: &[u8]) -> Vec<u8> {
        let len = HEADER_SIZE + 4 + payload.len();
        let mut b = vec![0u8; len];
        b[0..4].copy_from_slice(b"DSUC");
        le::put_u16(&mut b, 4, PROTOCOL_VERSION);
        le::put_u16(&mut b, 6, (len - HEADER_SIZE) as u16);
        le::put_u32(&mut b, 12, 0xC0FFEE);
        le::put_u32(&mut b, HEADER_SIZE, msg);
        b[HEADER_SIZE + 4..].copy_from_slice(payload);
        let crc = crc32(&b);
        le::put_u32(&mut b, 8, crc);
        b
    }

    fn crc_ok(b: &[u8]) -> bool {
        let mut z = b.to_vec();
        z[8..12].fill(0);
        crc32(&z) == le::u32(b, 8)
    }

    #[test]
    fn crc32_matches_zlib() {
        assert_eq!(crc32(b"123456789"), 0xCBF4_3926);
    }

    #[test]
    fn parses_requests() {
        assert_eq!(parse(&client_packet(MSG_VERSION, &[])), Some(Request::Version));
        assert_eq!(
            parse(&client_packet(MSG_PORTS, &[2, 0, 0, 0, 0, 3])),
            Some(Request::Ports { count: 2, slots: [0, 3, 0, 0] })
        );
        assert_eq!(parse(&client_packet(MSG_DATA, &[0; 8])), Some(Request::Data { ours: true }));
        assert_eq!(parse(&client_packet(MSG_DATA, &[1, 0, 0, 0, 0, 0, 0, 0])), Some(Request::Data { ours: true }));
        assert_eq!(parse(&client_packet(MSG_DATA, &[1, 2, 0, 0, 0, 0, 0, 0])), Some(Request::Data { ours: false }));
        let mut by_mac = vec![2, 0];
        by_mac.extend_from_slice(&MAC);
        assert_eq!(parse(&client_packet(MSG_DATA, &by_mac)), Some(Request::Data { ours: true }));
    }

    #[test]
    fn drops_bad_packets() {
        let mut bad = client_packet(MSG_VERSION, &[]);
        bad[12] ^= 1; // CRC no longer matches
        assert_eq!(parse(&bad), None);
        let mut server = client_packet(MSG_VERSION, &[]);
        server[3] = b'S';
        assert_eq!(parse(&server), None);
        assert_eq!(parse(&client_packet(MSG_VERSION, &[])[..10]), None);
        assert_eq!(parse(&client_packet(0x11_0002, &[0; 10])), None);
    }

    #[test]
    fn data_packet_layout() {
        let m = Ds4Motion { clock: 0, gx: 160, gy: -320, gz: 16, ax: 0, ay: 8192, az: -4096 };
        let r = Reading::from_pad(&m, 123_456);
        let mut out = [0u8; DATA_SIZE];
        write_data(&mut out, 7, 42, &Ds4Frame::NEUTRAL, &r);
        assert_eq!(&out[0..4], b"DSUS");
        assert_eq!(le::u16(&out, 4), PROTOCOL_VERSION);
        assert_eq!(le::u16(&out, 6) as usize, DATA_SIZE - HEADER_SIZE);
        assert_eq!(le::u32(&out, 12), 7);
        assert_eq!(le::u32(&out, 16), MSG_DATA);
        assert!(crc_ok(&out));
        let p = 20;
        assert_eq!(out[p], 0);
        assert_eq!(out[p + 1], STATE_CONNECTED);
        assert_eq!(out[p + 2], MODEL_FULL_GYRO);
        assert_eq!(&out[p + 4..p + 10], &MAC);
        assert_eq!(out[p + 11], 1);
        assert_eq!(le::u32(&out, p + 12), 42);
        assert_eq!(&out[p + 20..p + 24], &[128; 4]);
        assert_eq!(le::u64(&out, p + 48), 123_456);
        let f = |o: usize| f32::from_le_bytes([out[o], out[o + 1], out[o + 2], out[o + 3]]);
        // Lying flat: -1 g on y; pitch 10, yaw 20, roll -1 deg/s.
        assert_eq!([f(p + 56), f(p + 60), f(p + 64)], [0.0, -1.0, 0.5]);
        assert_eq!([f(p + 68), f(p + 72), f(p + 76)], [10.0, 20.0, -1.0]);
    }

    /// Also in tools/motion-client/test.cpp: the C++ decoder reads what this server writes.
    #[test]
    fn matches_the_cpp_decoder_vectors() {
        let hex = |b: &[u8]| b.iter().map(|x| format!("{x:02x}")).collect::<String>();
        let m = Ds4Motion { clock: 0, gx: 160, gy: -320, gz: 16, ax: 2048, ay: 8192, az: -4096 };
        let mut out = [0u8; DATA_SIZE];
        write_data(&mut out, 0x1122_3344, 42, &Ds4Frame::NEUTRAL, &Reading::from_pad(&m, 5_000_000_123));
        assert_eq!(hex(&out), DATA_VECTOR);
        write_data(&mut out, 0x1122_3344, 43, &pressed(), &Reading::from_pad(&m, 5_000_000_123));
        assert_eq!(hex(&out), CONTROLS_VECTOR);
        let ask: Vec<u8> = (0..SUBSCRIBE_VECTOR.len() / 2)
            .map(|i| u8::from_str_radix(&SUBSCRIBE_VECTOR[i * 2..i * 2 + 2], 16).unwrap())
            .collect();
        assert_eq!(parse(&ask), Some(Request::Data { ours: true }));
    }

    #[test]
    fn port_info_marks_only_slot_zero() {
        let mut out = [0u8; PORT_INFO_SIZE];
        write_port_info(&mut out, 1, 0);
        assert!(crc_ok(&out));
        assert_eq!(le::u32(&out, 16), MSG_PORTS);
        assert_eq!((out[20], out[21], out[22]), (0, STATE_CONNECTED, MODEL_FULL_GYRO));
        write_port_info(&mut out, 1, 2);
        assert_eq!((out[20], out[21]), (2, 0));
        let mut v = [0u8; VERSION_SIZE];
        write_version(&mut v, 1);
        assert!(crc_ok(&v));
        assert_eq!(le::u16(&v, 20), PROTOCOL_VERSION);
    }

    #[test]
    fn serves_an_emulator() {
        let server = DsuServer::start(0);
        let t0 = Instant::now();
        while server.state() == DsuState::Starting && t0.elapsed() < Duration::from_secs(5) {
            std::thread::sleep(Duration::from_millis(5));
        }
        assert_eq!(server.state(), DsuState::Running);
        let emu = UdpSocket::bind("127.0.0.1:0").unwrap();
        emu.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        let to = SocketAddr::V4(SocketAddrV4::new(Ipv4Addr::LOCALHOST, server.port()));
        emu.send_to(&client_packet(MSG_DATA, &[0; 8]), to).unwrap();
        let mut buf = [0u8; 200];
        // The reading of now, at once.
        let (n, _) = emu.recv_from(&mut buf).unwrap();
        assert_eq!(n, DATA_SIZE);
        assert_eq!(le::u32(&buf, 32), 0);
        // Then every pushed reading, its time from the pad clock (1/3 µs).
        let m = Ds4Motion { clock: 3_000, gx: 16, ..Ds4Motion::NEUTRAL };
        server.push(&[m, Ds4Motion { clock: 9_000, ..m }]);
        let (n, _) = emu.recv_from(&mut buf).unwrap();
        assert_eq!((n, le::u32(&buf, 32), le::u64(&buf, 68)), (DATA_SIZE, 1, 0));
        let (_, _) = emu.recv_from(&mut buf).unwrap();
        assert_eq!((le::u32(&buf, 32), le::u64(&buf, 68)), (2, 2_000));
        // Version and slot questions get answers.
        emu.send_to(&client_packet(MSG_PORTS, &[1, 0, 0, 0, 0]), to).unwrap();
        let (n, _) = emu.recv_from(&mut buf).unwrap();
        assert_eq!((n, buf[21]), (PORT_INFO_SIZE, STATE_CONNECTED));
    }
}
