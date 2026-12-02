---
paths:
  - "docs/**"
---

# Docs

- `docs/spec/` describes only what `main` builds and is the source of truth. A code change updates its page in the same branch; ideas not built go under "Not built yet".
- Guides point out hidden or non-obvious actions (long presses, drags, gestures with no button).
- Guide pictures are drawn from the app's real layout by `docs/guide/mockups/` (`node render.js ../images` there). They must match the real UI; never use screenshots of Olex's devices.
- Words: "GP", the "pointer" display (not "laser"), the "controller" for the physical 8BitDo, the "pad" only for GP's on-screen pad.
