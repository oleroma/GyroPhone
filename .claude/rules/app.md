---
paths:
  - "app/**"
  - "core/**"
---

# Phone app and core

- Nothing heavy on the UI (screen) thread: Android delivers touches and keys there. Drawing that can be heavy goes on its own thread, as the gyro displays do (`GyroDisplaysRenderer`). Input paths have their own threads.
- Never let the gyro thread sleep long.
- The phone's send thread (WifiPump) only seals and sends ready packets and stays the one sealer, for sequence order. Overlay, pose and stats data are built elsewhere and go in their own packets, never in STATE.
- Measure latency effects with the Ratchet timing and `dumpsys gfxinfo` (slow UI thread, p99) when a change could matter.
- Readouts an agent needs go in a dumpsys section or a Diagnostics line: the release build drops the app's Log lines and isn't debuggable.
- The phone's Diagnostics stores raw numbers in a preallocated ring on the input path; text is built only at Save.
- PC controller presses stay on the PC (ratchet); never send them back to the phone.
- Never set window or system screen brightness; the black screen is a plain black overlay.
- `core/src/test/resources/protocol/` holds the vectors both sides test against: change them only together with the companion.
