# Protocol and pairing

The phone ↔ companion protocol, version 1, over UDP port **47800** (Wi-Fi, USB tethering, or the direct cable bridged to loopback). Bluetooth uses plain HID instead ([Connection](phone-connection.md)).

Reference code: `core/.../net/Wire.kt`, `WireCodec.kt`, `Crypto.kt`, `SessionCipher.kt`, `PhonePairingFlow.kt`, `PhoneSessionFlow.kt`, `KeyPairing.kt`, `QrPairing.kt`, `PcGyroFeed.kt`, `OverlayFeed.kt` on the phone; `companion/src/GyroPhone.Protocol/` (`Wire.cs`, `WireCodec.cs`, `Packets.cs`, `Crypto/`) and `GyroPhone.Host/HostEngine.cs`, `PairingManager.cs`, `SessionManager.cs` on the PC. Shared test vectors are in `core/src/test/resources/protocol/v1/`; both sides must pass them. A change to the wire format changes both sides and the vectors.

## Packets

All integers little-endian. Every packet starts with a 12-byte **header**: `'G' 'P'`, version `1`, type (u8), `sid` (u32, 0 before a session), `seq` (u32). Datagrams are at most 512 bytes; a packet whose length isn't its type's exact size is dropped.

**Unsealed** packets (discovery, pairing, session setup) are sent in the clear; **sealed** ones are AES-128-GCM with the header as AAD: `header ‖ ciphertext ‖ 16-byte tag`, so a sealed packet is 12 + plaintext + 16 bytes.

| Type | Code | Dir | Size | Fields (offset) |
|---|---|---|---|---|
| DISCOVER | 0x01 | P→H, broadcast | 64 | reqId@12, phoneId@16 (16), flags@32, hostKeyId@34 (8), phoneKeyId@42 (8) |
| ANNOUNCE | 0x02 | H→P | 64 | reqId@12, hostId@16 (16), flags@32, name@34 (u8 length + ≤29 bytes UTF-8) |
| PAIR_START | 0x03 | P→H | 160 | phoneId@12, pkP@28 (65), commit@93 (32), name@125 |
| PAIR_HOST | 0x04 | H→P | 145 | attemptId@12, hostId@16, pkH@32 (65), nH@97 (16), name@113 |
| PAIR_REVEAL | 0x05 | P→H | 48 | attemptId@12, phoneId@16, nP@32 (16) |
| PAIR_ACK | 0x06 | H→P | 17 | attemptId@12, status@16 |
| PAIR_CONFIRM | 0x07 | P→H | 64 | attemptId@12, phoneId@16, confirmP@32 (32) |
| PAIR_DONE | 0x08 | H→P | 49 | attemptId@12, status@16, confirmH@17 (32) |
| KEY_ENROLL | 0x09 | P→H, broadcast | 137 | reqId@12, tokenId@16 (8), pkP@24 (65), name@89, mac@121 (16) |
| KEY_ENROLL_ACK | 0x0A | H→P | 41 | reqId@12, tokenId@16, status@24, mac@25 (16) |
| HELLO | 0x10 | P→H | 68 | phoneId@12, nP@28 (16), caps@44 (u32), maxRateHz@48 (u32), mac@52 (16) |
| WELCOME | 0x11 | H→P | 80 | sid in header; hostId@12, nP@28, nH@44, outputMode@60, hostFlags@61, keepaliveMs@62 (u16), mac@64 (16) |
| LOG_CTL | 0x7D | PC program → companion, loopback only | 16 | what@12 (1 Diagnostics on/off, 2 Save, 3 Keep minutes), value@13: `tools/gp-log.sh pc …`; from any other address it is dropped |
| LINK_TEST_CTL | 0x7E | PC program → companion, loopback only | 16 | seconds@12 (u16, 0 = stop, at most 3600): starts or stops a [Link test](pc-companion.md#link-test); from any other address it is dropped |
| ERROR | 0x7F | H→P | 16 | code@12 (u16), maxVersion@14 |

Sealed plaintext sizes:

| Type | Code | Dir | Plaintext | Contents |
|---|---|---|---|---|
| STATE | 0x20 | P→H | 66 | time u32 (phone ms), flags u16, buttons u16, hat u8, mouseButtons u8, lx ly rx ry i16, lt rt u16 (0..1023), keyBitmap[32]@22 (HID usages; bitmap byte 28 = the modifiers 0xE0..0xE7), mouseTotalX i32@54, mouseTotalY i32@58, wheelTotal i32@62 |
| STATE_HIRES | 0x23 | P→H | 70 | STATE + hwheelTotal i32@66; wheels in 1/120 notch |
| STATE_GYRO | 0x26 | P→H | 404 | STATE_HIRES + 334-byte gyro tail (below) |
| PING | 0x21 | P→H | 8 | t1 u64: phone send time (µs) |
| PONG | 0x30 | H→P | 24 | t1 (echoed), t2 host receive, t3 host send, u64 each: the phone works out the clock offset and round trip |
| LINK_INFO | 0x22 | P→H | 22 | clock offset i64, rttMin u32, rate u16, rssi i8, band, link Mbps u16, MHz u16, flags, path u8 (UNKNOWN 0 from older phones, WIFI 1 the phone's Wi-Fi client, HOTSPOT 2 the phone's own hotspot, USB_TETHER 3, USB_DIRECT 4, ETHERNET 5) |
| HOST_STATUS | 0x31 | H→P | 23 | lastSeq, rx/s, loss ‰, latency p50, p99, jitter, output mode, flags, flags2 (USB_DIRECT 1: "Use the phone over the USB cable" is on; the PC's setup, for the phone's [Setup tips](phone-connection.md#setup-tips): PC_WIFI 2 the PC reaches the phone as a Wi-Fi client, PC_WIFI_24 4 on 2.4 GHz, PC_WIFI_WEAK 8 below −70 dBm, PC_ON_BATTERY 16, PC_POWER_SAVING 32 energy saver or "Best power efficiency". OVERLAY_SAMPLES 64: send OVERLAY_SAMPLES with each OVERLAY; PC_LOGGING 128: the PC's Diagnostics is on, the phone follows it and shows its red dot. Older phones ignore them) |
| PAD_GYRO | 0x27 | P→H | 4 + 2 × buttons | ratchet/toggle buttons by pad place, toggle epoch |
| PAD_GYRO_SET | 0x28 | P→H | 184 | u8 place, u8 0, a 182-byte gyro config block |
| OVERLAY | 0x24 | P→H | 152 | pose input: raw motion, ratchet, non-gyro mouse, touches, presses (`OverlayFeed`) |
| OVERLAY_SAMPLES | 0x2C | P→H | 264 | each gyro sample's turn since the last OVERLAY, sent just before it with the same phone time while HOST_STATUS flags2 has OVERLAY_SAMPLES: u32 phone time, u8 count (≤32), 3 bytes 0, then per sample i16 yaw, pitch, roll (millidegrees) and u16 dt (10 µs). They add up to the OVERLAY's turn; the PC uses them only when they do (a pointer that paints follows every sample; the Speed graph's speeds) |
| OVERLAY_LAYOUT | 0x25 | P→H | 200 | the workspace layout, in chunks (`OverlayFeed`), when it changes and every few seconds. After its controls, how they look (`OverlayLooks` on both sides, vectors in `overlay-looks-v1.json`; older PCs stop before it, and a layout from an older phone has none and is drawn plain): u8 0x4C; u8 version (1; another is passed over); u16 one dp (pad px × 100); u32 the app's accent colour (ARGB); u8 look count, per look u8 its length and that many bytes (a newer phone may add to the end); then per control u8 shape (`TouchShape` ordinal, + 64 per quarter turn) and u8 look index (0xFF none: drawn plain). A look has every level resolved: u16 flags (1 bold label, 2 slider scale, 4 its main colour is its own, then 8, 16, … 512 which colours follow); u8 each fill, outline, depth, press effect, hold effect, label style, slider, slider handle (enum ordinals: new values only at the end, the last ones shape 11 `SEGMENT`, fill 8 `DEEP`, outline 10 `DIAL` and press effect 10 `ARC`; an older PC draws a shape it doesn't know as a square, a fill as solid, an outline as a line, and plays no effect); u8 each fill opacity, rounding, depth amount, glow, pressed glow, sink (0..255 = 0..1); u16 fill angle; u8 outline width (dp × 20); u8 press time (10 ms); u8 label size (× 100); then u32 ARGB for each colour flagged: main (none: the accent, or plain white lines on an own-colour look; By action: what it sends), second, outline, pressed, label, slider, slider's full end. Controls that look the same share one look, so 20 controls in one style add 71 bytes |
| OVERLAY_FRAMES | 0x2E | P→H | 200 | what the pad shows over its buttons (each button's frame: its mappings active now, its Toggles on or off, its sliders' values, and where the frame sits; its sliders icon; its Position bars, and which of them are overridden: bits 8 to 64 of the mark's flags, which older PCs ignore), for one layout version, in chunks like OVERLAY_LAYOUT's (`OverlayFeed.encodeFrames`), when it changes (at most with each OVERLAY) and every second, only while the PC's overlay is on. While TEST_MODE has OVERLAY_KEYS, the Keys overlay's table of the attached pad follows the marks, sent again only when the workspace, the set in use or the controller changes: u8 0x4B; u16 tap time (ms); per stick (left, right) u8 inner, u8 outer, u8 Outer ring (0..255 = 0..1), u8 Left/Right pie, u8 Up/Down pie (degrees); per trigger (left, right) u8 Press, u8 Full pull (0..255 = 0..1); u8 key count, per key u8 input (0..31 an OVERLAY button bit; 0x40 \| stick<<2 \| way (0 up, 1 right, 2 down, 3 left); 0x50 \| stick: Outer any way; 0x60 \| stick: the whole stick; 0x70 \| trigger<<2 \| stage (0 pulled, 1 Press, 2 Full pull)), u8 flags (gesture in bits 0-2: 0 held, 1 tap, 2 double tap, 3 long press, 4 release, 5 press; 0x40 Outer; 0x80 Toggle), str8 name, str8 what it sends; u8 touch key count, per touch key u8 control index, u8 flags (as a key's), str8 what it sends (`OverlayKeys`). The PC works out what fires from the OVERLAY's pad fields and its pressed and latched bitmaps. The blob fits 16 pieces: when it would not, whole records are left out (the Keys table's keys and touch keys first get their room, then the marks take what is left) and the counts say what is there. While curve frames are on the pad, after that: u8 0x43; u8 count; per frame u8 control index (its layout kind 4, CURVE), u8 flags (1 smooth, 2 speed from its axis, 4 show values, 8 in effect, 16 unlocked, 32 RWS), u8 axis (0 yaw, 1 pitch, 2 roll, 3 the whole phone), u16 across (deg/s), u16 up (× 100), f32 what 1× gives at the sensitivity in effect, u8 point dragged (0xFF none), u8 point count, per point u16 speed (× 10), u16 gain (× 1000) (`OverlayCurve`); it takes its room first. Older PCs drop it (and stop at the marks) |
| MOTION | 0x29 | P→H | 120 | raw gyro and accelerometer for the PC's DualShock 4 or DualSense (below) |
| RUMBLE | 0x32 | H→P | 4 | large u8, small u8 motor, pattern u8: MOTORS 0 (the game's rumble on the virtual controller, held until the next RUMBLE; sent on change, at most 100 Hz, and again every second while on, 3 more times a second apart after it stops, and to each new session) or BUZZ 1 (a notice buzz and double beep, sent twice; nothing sends it now: the timed Performance test record that used it is gone; motors unused). Older phones ignore it |
| FOREGROUND | 0x33 | H→P | 66 | reserved, never sent |
| KEY_LABELS | 0x34 | H→P | 100 | layout id u32, then a u16 character per character key (`KeyLabels.USAGES`: 0x04..0x27, 0x2D..0x31, 0x33..0x38, 0x64; 0 = types nothing): what each key types on the PC's current layout, sent with every HOST_STATUS. Older phones drop it as an unknown type |
| PRESS_TIME | 0x2A | P→H | 8 | STATE time u32, input event time u32 (both the phone's µs clock, low 32 bits): sent while TEST_MODE has PRESS_TIMES, after the STATE that first carries a new press or release ([Latency test](pc-latency-test.md#measure-buttons)) |
| PHONE_STATS | 0x2D | P→H | 64 | phone time u32 (the second's end, µs clock low 32 bits), u16 STATEs sent, u16 packets sent, u16 failed sends, u16 sends of 2 ms or more, u32 µs in send, u32 longest send µs, u32 latest send-thread wake µs, u32 longest gap between STATEs µs, u32 packets the whole phone sent; i32 best round trip µs, i32 typical round trip µs (-1 unknown), i32 clock drift ppb, u16 pings answered; the phone's setup: u8 battery % (255 unknown), u8 flags (1 charging, 2 battery saver, 4 USB network adapter, 8 Doze), i16 battery temperature 0.1 °C (-32768 unknown), u8 thermal status (255 unknown), u8 Wi-Fi standard, u16 USB network adapter vendor and product (0 none), u16 Wi-Fi channel width MHz, 6 reserved: once a second while TEST_MODE has PHONE_STATS (a Performance record runs). Older PCs drop it |
| TEST_MODE | 0x35 | H→P | 4 | u8 flags: PRESS_TIMES 1 ("Measure buttons"), 2 unused (was the video latency test's markers), LINK_TEST 4 (a Link test runs: the phone sends fake moving input marked LINK_TEST), PHONE_STATS 8 (Diagnostics is on: the phone sends PHONE_STATS each second), a Diagnostics save counter in 0x70 (the PC saved: the phone saves too), OVERLAY_KEYS 0x80 (not a test: a Keys overlay is shown, so the phone adds its attached pad's mapping table to OVERLAY_FRAMES); 3 reserved bytes. Sent on change, with every HOST_STATUS while a flag is set, and with the 3 after one ends. Older phones drop it |
| KEEP_AWAKE | 0x36 | H→P | 4 | zeros. Sent every 10 ms during a session in which the PC is a Wi-Fi client (not over USB, Ethernet or loopback, and not when the PC reaches the phone by cable to the router or as its own Mobile hotspot) so the PC's Wi-Fi never dozes in power save, which would batch the phone's packets at the 100 ms beacon. The phone drops it unopened (it has no size there), as older phones do |
| CAPTURE | 0x2B | P→H | 4 | u8 flags: ON 1. Sent at once and every second while the mapping editor's "Press a key" listens, then off three times 100 ms apart; the PC stops listening 3 s after the last ON, or when the session ends |
| CAPTURED | 0x37 | H→P | 64 | u8 count (≤ 15), u8 0, then 15 × (kind u8, arg i8, code u16): what is held on the PC while it listens: KEY 1 (HID usage), MOUSE 2 (0 left, 1 right, 2 middle, 3 back, 4 forward), WHEEL 3 (arg +1 up / -1 down), PAD_BUTTON 4 (XInput bit), PAD_AXIS 5 (code 0..5 left x, y, right x, y, left, right trigger, y down; arg the way, past half way). On change and every 200 ms; a press stays listed 150 ms after it was last seen, so a tap between two 50 ms ticks or one lost packet still arrives. Older phones drop it |
| BYE | 0x2F | P→H | 4 | reason: USER, TRANSPORT_SWITCH, SHUTDOWN, REKEY |
| HOST_BYE | 0x3F | H→P | 4 | reason: EXIT, FORGOTTEN, REPLACED |

STATE's mouse and wheel values are **cumulative wrapping totals**, so a lost packet loses no motion; the PC injects the difference (each step capped at 16384). A lost or late stretch of mouse motion is not injected as one jump: the newest motion goes out at once, and older motion covering more than 4 ms of phone time (lost packets, found by gaps in seq, or a late burst) catches up over half the time it covers, at most the PC's **Catch-up time** (default 16 ms; `MouseCatchUp`). STATE flags: GYRO_ACTIVE 1, REPEAT 2, KEEPALIVE 4, LINK_TEST 8 (fake Link test input: counted, never injected).

**Gyro tail** (STATE_GYRO): flags, count, seq u16, time u32, 8 samples × 15 bytes (u16 dtUs, i16 × 3 rate in 1/16 °/s, u8 axes, i16 × 3 the world's up in the phone's frame in 1/16384, all 0 when not known), 3 × i64 per-axis running totals, then the 182-byte config block: sensitivities f32 × 3, glide f32 × 3, glide bits, route count, tightening, smoothing, 12 routes × 6 bytes @34, 3 curves × 25 bytes @106, u8 spaces @181 (2 bits per axis: Local 0, World 1, Player 2; others read as Local). The samples are in the phone's own axes; the PC applies the spaces. Layout in `PcGyroFeed.encodeTail` / `PcGyroTail.cs`.

**MOTION**: sent while WELCOME has MOTION and HOST_STATUS says the PC's pad is a plugged DualShock 4 or DualSense (output mode 2 or 3; before the first HOST_STATUS, WELCOME's output mode), at once for each gyro sample and every 50 ms while still. u8 flags (MAY_MOVE 1: input allowed), u8 count, u16 newest seq, u32 newest phone time (µs), then 8 samples, oldest first, × 14 bytes: u16 µs since the one before (0 after a stop), gyro i16 × 3 in 1/16 deg/s, accelerometer i16 × 3 in 1/8192 g. Already in the DualShock 4's own frame and units (x right, y out of its face, z toward the player; right-hand turns; +1 g on y lying flat), mapped from the phone's axes by the workspace's pad axes (`PadGyro`). Layout in `MotionFeed` / `MotionFrame.cs`.

### Flags and codes

- **Announce flags**: PAIRING_OPEN 1, VIGEM_OK 2, PAIRED_WITH_YOU 4, BUSY 8, KEY_MATCH 16, KNOWS_YOUR_KEY 32.
- **Host flags** (WELCOME): VIGEM 1, FOREGROUND 2, HIRES_WHEEL 4, PC_GYRO 16, MOTION 32. The host sends VIGEM, HIRES_WHEEL, PC_GYRO and MOTION.
- **Caps** (HELLO): RUMBLE 1, FOREGROUND 2. **Output modes**: 0 none, 1 Xbox 360, 2 DualShock 4, 3 DualSense (the companion's own driver).
- **LINK_INFO flags**: LOW_LATENCY 1, USB 2, USB_DIRECT 4, DEBUG_TRACE 8 (the phone's Diagnostics is on), a Diagnostics save counter in 0x70, ETHERNET 0x80 (a wired Ethernet adapter on the phone).
- **HOST_STATUS flags**: VIGEM 1, PAD_PLUGGED 2, PAUSED 4, ELEVATED_FG 8, NET_PUBLIC 16, OVERLAY 32, OVERLAY_COMPASS 64, OVERLAY_TOTALS 128.
- **PAIR_ACK**: OK 0, BAD_COMMIT 1, CLOSED 2, BUSY 3, COOLDOWN 4, UNKNOWN_ATTEMPT 5. **PAIR_DONE**: ACCEPTED 0, DENIED 1, TIMEOUT 2, BAD_CONFIRM 3, PENDING 4. **KEY_ENROLL_ACK**: OK 0, EXPIRED 1, USED 2, NO_KEY 3.
- **ERROR**: VERSION 1, NOT_PAIRED 2, SESSION_UNKNOWN 3. Sent only for requests of at least 16 bytes, at most 10 per second per IP and 50 overall. ERROR is unauthenticated, so the phone takes it as advice: SESSION_UNKNOWN starts a new HELLO only when it comes from the live PC's address after 500 ms without an authenticated packet from it, at most once per 3 s; NOT_PAIRED and VERSION count only from the address being tried. An ANNOUNCE is only a HELLO target for a HELLO attempt that is running (it never moves a live session's PC address): the phone remembers the PC's address once a WELCOME or sealed packet comes from there.

## Discovery

The phone broadcasts DISCOVER (255.255.255.255 and the subnet broadcast) once a second while looking, carrying its phone id and, for key pairing, its key id and the key id of the PC it is looking for. Each companion answers with ANNOUNCE (name, flags). A found PC is dropped 3 s after its last answer. With a known PC the phone sends HELLO to its last address first and falls back to DISCOVER after 500 ms.

## Code pairing

An ECDH P-256 exchange with a commitment and a 6-digit code (SAS) both people compare. The PC's pairing window is open for **120 s** (Pair new phone, or the first run with nothing paired).

1. Phone → PAIR_START: its ephemeral public key pkP and `commit = SHA256("GP-commit-v1" ‖ pkP ‖ nP)`.
2. PC → PAIR_HOST: its attemptId, hostId, ephemeral pkH and nonce nH.
3. Phone → PAIR_REVEAL: nP. PC checks the commit → PAIR_ACK.
4. Both compute `th = SHA256("GP-pair-v1" ‖ phoneId ‖ hostId ‖ pkP ‖ pkH ‖ nP ‖ nH ‖ u32le attemptId)` and show `SAS = u32le(SHA256("GP-sas-v1" ‖ th)[0..4]) mod 1 000 000`, zero-padded, as six digits. The person taps Confirm on the phone and Allow on the PC (60 s to answer).
5. `pairKey = HKDF-SHA256(z = ECDH, salt th, "GP-pair-key-v1", 32)`. Phone → PAIR_CONFIRM with `confirmP = HMAC(pairKey, "GP-confirm-P" ‖ th)`; PC → PAIR_DONE with `confirmH = HMAC(pairKey, "GP-confirm-H" ‖ th)` (PENDING while the person hasn't answered).

Retransmits every 250 ms (confirm 500 ms). One attempt at a time: another phone gets BUSY once the attempt is revealed, and no answer before that (it resends). An attempt not revealed within 2 s of its phone's first start ends (a phone that starts over before revealing keeps that deadline), so the next PAIR_START takes its place. New attempts (each a fresh key) are limited to 2 a second per address and 8 in total; extra starts get no answer. After 3 failures the PC refuses for 5 s (COOLDOWN). Both sides then store pairKey (phone: wrapped by the Android Keystore; PC: DPAPI).

## Key pairing

Each side has a **static P-256 key**: the phone's in the Android Keystore, the PC's in `host.key`. Public keys are files `gyrophone-p256 <base64 uncompressed point> <name>` (`phone.pub`, `host.pub`); a key's **keyId** is `SHA256(pk)[0..8]`. When each side trusts the other's key (by file swap, import, or QR):

- `ss = ECDH(own private, other public)`;
- `pairKey = HKDF(ss, salt SHA256("GP-key-v1" ‖ pkP ‖ pkH), "GP-key-pair-v1", 32)`;
- the session's phone id is `SHA256("GP-key-phone-id-v1" ‖ pkP ‖ pkH)[0..16]`.

ANNOUNCE KEY_MATCH / KNOWS_YOUR_KEY tell the phone the PC holds its key, so it can connect at once (automatically while on screen, if Connect automatically is on).

## QR pairing

The PC's pairing window shows `gyrophone://pair?v=1&n=<name>&k=<host public key>&t=<token>&a=<addresses>&p=<port>` (base64url values; up to four IPv4 addresses). The token is one-time, valid **300 s** (renewed while the window is open).

1. The phone trusts the PC key from the QR and sends KEY_ENROLL (to each address and as broadcast): `tokenId = SHA256("GP-qr-id-v1" ‖ token)[0..8]`, its public key pkP, its name, and `mac = HMAC(token, "GP-qr-enroll-v1" ‖ packet[0..121])[0..16]`.
2. The PC holding that token saves the phone key to `authorized_phones` (off its input thread; it answers nothing until the file is written, and the phone resends every 250 ms) and answers KEY_ENROLL_ACK with `mac = HMAC(token, "GP-qr-ack-v1" ‖ packet[0..25] ‖ pkP)[0..16]`. A PC that never issued the token doesn't answer at all, so it can't spoil a real pairing. Repeats of the same key are acked again.
3. Retransmit every 250 ms; the phone gives up after 10 s. Then key pairing connects.

## Sessions

1. Phone → **HELLO**: phoneId (code-paired id or key phone id), fresh nonce nP, caps, max rate, `mac = HMAC(pairKey, packet[0..52])[0..16]`. Sent at 0, 100, 200, 400, 800 ms, then every second.
2. PC: a bad mac gets **no reply**; an unknown phone gets ERROR NOT_PAIRED; a retransmitted HELLO gets the cached WELCOME. A HELLO whose nonce the PC already answered gets no reply while that phone has a pending session with a newer nonce (first seen later), so a replayed HELLO never replaces the phone's newer attempt. Otherwise it makes a **pending** session (2 s) and answers **WELCOME** with the new sid, both nonces, output mode, host flags, keepalive and its own mac.
3. Session keys: `HKDF(pairKey, salt nP ‖ nH, "GP-session-v1" ‖ u32le sid, 32)`; bytes 0..16 = **kPH** (phone → host), 16..32 = **kHP**.
4. Nonce for AES-GCM: `u32le direction (P→H 1, H→P 2) ‖ u32le sid ‖ u32le seq`. Each direction counts seq up from 1; a packet is accepted only with seq above the highest seen (replay protection). The PC follows the phone to whatever address a packet that opens came from; packets for a session from any other address are tried at most 10 a second per IP and 50 overall, so forged ones cannot keep its rx thread busy failing to open them. The phone rekeys (BYE REKEY, new HELLO) before seq reaches 0xF0000000.
5. The first valid STATE **promotes** the pending session to the active one; a different phone's session then gets HOST_BYE REPLACED.

**While live**: STATE as described in [Connection](phone-connection.md) (on change, ≤ report rate, +2/+6 ms repeats after a discrete change, keepalive every 20 ms, every 150 ms while the phone can send no input); PING and LINK_INFO each second; HOST_STATUS from the PC each second. The phone calls the PC silent after **3 s** without anything and reconnects; the PC releases everything held after **Hold keys through gaps** without a STATE (Performance › Link gaps, default **1 s**), stops carrying mouse motion over after **250 ms** (the first STATE after a longer gap starts a new baseline, so the gap's motion is dropped, never landed as one jump), and drops the session after **10 s**. BYE / HOST_BYE end it at once.

## Diagnostics file

The phone's Diagnostics save goes to the PC over a TCP connection of its own, apart from the input packets, so getting it needs no adb (`core/.../net/LogFileWire.kt`, `LogFileServer.kt` on the phone; `GyroPhone.Protocol/LogFileWire.cs`, `GyroPhone.Host/PhoneLogFetch.cs` on the PC; vectors in `logfile-v1.json`). While Diagnostics is on the phone listens on TCP **47800**; the PC connects out to it (so Windows Firewall needs no rule) after every Save, to the address the session's packets come from.

- **Log key**: `HKDF-SHA256(kPH, salt = none, info = "GP-log-file-v1" || u32le(sid), 16)`, never used on the input link.
- **Request** (PC → phone, 40 bytes): `"GPLF"`, version 1, kind (1 the newest save), u16 max age (s), u32 sid, 8-byte random reqId, 4 zero bytes, then `HMAC-SHA256(logKey, bytes[0..24))[0..16]`.
- **Head** (phone → PC, 8 bytes): `"GPLF"`, version 1, status (OK 0, NOT_YET 1: no save that new yet, ask again; REFUSED 2: a bad mac; OFF 3: Diagnostics off or not this session), 2 zero bytes.
- **Frames** after OK: `u32le len || AES-128-GCM(logKey, nonce = reqId || u32le(index), no AAD)`, len counting the 16-byte tag. Frame 0 is the meta (u32 raw size, u32 zipped size, str8 name), then the gzip data in frames of at most 16 KB, then an empty frame, so a cut transfer never passes for a whole one.

The phone sends from a background-priority thread at most 1 MB a second, one PC at a time; the PC asks again every second for up to 20 s while the phone is still writing. Over the direct USB cable there is no TCP: that save stays on the phone.

## USB framing

USB tethering carries the UDP packets unchanged. The direct cable (Android Open Accessory) is a byte stream, so each datagram is framed as `0x47, u16le length, bytes`, plus one pad byte when a frame's size is a multiple of 64 (so no transfer ends on a full USB packet) (`core/.../net/UsbFrames.kt`, `GyroPhone.Protocol/UsbFraming.cs`). Both ends bridge it to a loopback UDP socket, so the protocol above is unchanged.

## Key files

See the reference list at the top.
