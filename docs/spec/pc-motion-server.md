# PC: raw motion and controls for games

A game on the PC can read the phone's raw gyro and accelerometer, and its buttons and sticks, from the companion, without a virtual controller. It is the same local server as [Motion for emulators](pc-virtual-devices.md#motion-for-emulators-cemuhook): the cemuhook ("DSU") protocol, UDP on **127.0.0.1:26760**. This page is what a game needs to use it. A header-only C++20 decoder and a small recorder are in `tools/motion-client/`.

## What must run

- The companion on the same PC, connected to the phone. Finding and pairing the phone is theirs; the game does neither.
- On the phone: **Motion for emulators** on in the workspace being played (Workspace › Gyro, off by default), and the pad open. The server starts with the first motion that arrives with it on, and then runs until the companion closes.
- For buttons and sticks: **Controls for games** on in that workspace too (off by default). GP's virtual pad then stays at rest. Off, they read as at rest here and go to the virtual pad.
- GP's own gyro mouse off in that workspace, or it moves the mouse as well.
- The **Off Kilter** workspace ("+" capsule › Off Kilter) has all of this set.

## Axes and units

The frame is the phone's, as the player holds it, right-handed:

| Axis | Points | Positive turn (right-hand rule), phone flat | Accelerometer |
|---|---|---|---|
| x | right | the far edge rises (pitch up) | + when the right edge is raised |
| y | out of the screen | counterclockwise seen from above (yaw left) | +1 g flat and still |
| z | toward the player | the right edge rises (roll left) | + when the near edge is raised |

Gyro in deg/s, in steps of 1/16 (the rounding remainder is carried to the next sample, so slow turns add up right). Accelerometer in g, gravity included, in steps of 1/8192.

The phone turns the axes for the way the screen is rotated, and by the workspace's **Yaw axis**, **Set orientation** and **PC pad yaw / pitch / roll** settings. The table holds for their defaults.

**The packets carry the opposite sign on five of the six values**, the convention other DSU servers use: `gyro.x = pitch`, `gyro.y = -yaw`, `gyro.z = -roll`, and `accel = -(x, y, z)`. `gp_motion.hpp` undoes this.

## Samples

- Every gyro sample is its own packet, about 950 a second on the OnePlus 15. Other phones give what their sensor gives.
- The accelerometer runs at about 200 Hz. Each packet carries its newest reading, so one reading repeats over several packets.
- Not smoothed. The phone's calibrated gyro bias is already taken off; what is left is small and drifts slowly.
- **Sequence** counts the packets sent to this client: a gap is a packet lost inside the PC. Samples lost on the way from the phone (more than the 8 each phone packet repeats) leave no gap in it, but the time steps over them.
- **Time** is in µs and starts near 0 when the server starts. Its steps are the phone sensor's own; only a rest (below) moves it on by the PC's clock. After a rest a step can be 0. Multiply each rate by the step since the sample before.
- **Rest**: when the pad closes, the companion is paused or the phone goes silent (60 ms), one sample with gyro 0 comes, if it was turning, and then no new sample (`time` stands still). Take 100 ms without one as not turning.
- The first packet after subscribing repeats the last known reading, however old. Use it only as a starting point.

## Packets

Little-endian. Header of every packet:

| Offset | Type | Field |
|---|---|---|
| 0 | 4 bytes | `DSUC` from the game, `DSUS` from the server |
| 4 | u16 | protocol version, 1001 |
| 6 | u16 | length after these 16 bytes |
| 8 | u32 | CRC-32 (IEEE, as zlib's) of the whole packet with this field 0 |
| 12 | u32 | sender's id; the server's is new each time it starts |
| 16 | u32 | message type (counted in the length) |

**Subscribe** (game to server, 28 bytes): type `0x100002`, then 8 zero bytes (all controllers). Send it now and once a second, from the socket that receives. A client silent for 5 s is dropped; at most 8 are served.

**Motion** (server to game, 100 bytes): type `0x100002`, then:

| Offset | Type | Field |
|---|---|---|
| 20 | u8 | slot, 0 |
| 21 | u8 × 3 | state 2 (connected), model 2 (full gyro), connection 1 (USB) |
| 24 | 6 bytes | `47 50 00 00 00 01` |
| 30 | u8 | battery, 5 (full) |
| 31 | u8 | 1: connected |
| 32 | u32 | sequence |
| 36 | u8 | bits: 0x80 D-pad left, 0x40 down, 0x20 right, 0x10 up, 0x08 Options, 0x04 R3, 0x02 L3, 0x01 Share |
| 37 | u8 | bits: 0x80 Square, 0x40 Cross, 0x20 Circle, 0x10 Triangle, 0x08 R1, 0x04 L1, 0x02 R2, 0x01 L2 (the triggers' as soon as they leave 0) |
| 38 | u8 | PS button, 0 or 1 |
| 39 | u8 | touchpad click, 0 or 1 |
| 40 | u8 × 4 | left x, left y, right x, right y: 128 centre, right and up larger |
| 44 | u8 × 12 | D-pad left, down, right, up, Square, Cross, Circle, Triangle, R1, L1: 0 or 255; then R2, L2: 0..255 |
| 56 | 12 bytes | touches: always 0 |
| 68 | u64 | time, µs |
| 76 | f32 × 3 | accelerometer x, y, z in g, each negated |
| 88 | f32 × 3 | gyro pitch (x), yaw (y, negated), roll (z, negated) in deg/s |

On Windows, asking before the server is up makes the next receive fail with `WSAECONNRESET`: ignore it and keep asking. A new server id means the companion restarted: start sequence and time afresh.

## Controls

With **Controls for games** on:

- Every packet carries the controls as they are now. A press stays in the packets until its release; one shorter than 20 ms is held for 20 ms.
- A change is sent at once in a packet of its own, also with the phone still. It repeats the last sample with the **same time**, so the step is 0 and it turns nothing twice.
- After 50 ms without a packet the state is repeated. Take 250 ms of silence as everything let go.
- Paused, locked or without the phone, one packet with everything at rest comes.
- Outputs are the workspace's gamepad ones: A Cross, B Circle, X Square, Y Triangle, LB / RB L1 / R1, View Share, Menu Options, Guide PS, Share the touchpad click. M1 to M4 have no place here.
- What Off Kilter does with each is in `core/.../model/PeakActions.kt`, the mapping library's Off Kilter tab.

## Latency

Nothing on the input path waits for a game. gp-rx copies each new sample, and each change of the controls, into a fixed queue and wakes gp-dsu-tx, which sends it: one thread wake and one local datagram on top of GP's own path. That added time has not been measured on Windows. The game should read the socket on its own thread and use every sample waiting, not one a frame.

## Checking for stutter

`python tools/motion-client/timing.py [seconds] [out.csv]` on the PC, while the game plays: a second client of the server, so it gets the packets the game gets. It writes each packet's arrival beside the sample's own time and sums up the rate, the gaps, the bunching and how much later than the fastest each came. Even sample times with uneven arrivals: held up on the way (Wi-Fi, or a busy PC), so a game must play samples by their times, not turn by what has come since its last picture. Gaps in the sample times: more packets in a row were lost than each repeats. Both even while the game stutters: look in the game. A game that reads one packet a picture falls behind for good.

## Recording a capture

`tools/motion-client/capture.cpp` (build lines at its top) asks for four moves in turn (still, yaw left, pitch up, roll left), writes every sample to a CSV with the move's name, and prints the rate and the degrees turned. It needs someone holding the phone.

## Key files

`companion/src/input/src/dsu.rs`, `companion/src/GyroPhone.Host/DsuServer.cs`, `core/.../net/MotionFeed.kt`, `core/.../engine/PadGyro.kt`, `tools/motion-client/`. `test.cpp` there and `dsu.rs` check the same packets, so the decoder and the server can't drift apart.
