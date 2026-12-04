---
paths:
  - "companion/**"
---

# PC companion

- Handle STATE packets first; everything else (overlay, pose, logs) after the hand-off to the input program.
- The input program is the Rust one; the C# one stays as its fallback (after 3 failures) until Olex says to remove it.
- Output goes through SendInput by default; input listeners are read-only and never intercept a press (anti-cheat).
- The companion runs only on the GPU Windows' Graphics settings chose ("Windows' choice" default) and must not load on the other card. WPF's Direct3D 9 path stays blocked for that reason.
- In WinForms overrides (`CreateParams`, `WndProc`, `OnSizeChanged`) never assume subclass fields are set: they run inside the base constructor. Wrap anything reopened from saved settings at start so a failure turns it off and logs.
- The companion never installs or starts anything outside `%LOCALAPPDATA%\Programs\GyroPhone` on its own; a running companion updates itself from `<exe>.new`.
- Protocol changes go with the shared vectors in `core/src/test/resources/protocol/`.
