# Code cleanup plan

Bring GyroPhone up to the shared code rules: AGENTS.md step 2 (read `.agents/docs/style.md` before
writing code, every bug fix adds a test, scratch files go in `build/`) and complexity limits in the
full checks. One feature branch per step. Refactors only: behaviour doesn't change, and the tests
pass before and after. Show Olex each step's plan before starting it, and tick steps off here as they merge.

## Where it stands (audit of main, 2026-12-04)
- Stray files: 379 Rust build files in `companion/src/input/target/` (43 MB) were committed on
  20 Nov (commit 622211dc). `.gitignore` doesn't cover `target/`.
- Complexity: 106 functions over 100 lines (41 Kotlin, 56 C#, 9 Rust), 86 with cyclomatic
  complexity over 25. Worst: `LaserDrawing.Draw` (475 lines, CCN 129), `OverlayForm.TickCore`
  (CCN 118), `OverlayRenderer.DrawPhone` (CCN 117), `PerfRecording.Finish`, `PadScreen.kt`
  `LeftColumn`, `OverlayKeysReader.Read`, `ButtonLatency.Handle`, `Describe.kt shortTarget`.
- Huge files: `MappingEngine.kt` 4,362 lines, `PadScreen.kt` 4,090, `ControlMappingScreen.kt`
  3,903, `engine.rs` 3,772, `HostEngine.cs` 2,908, `GamepadRuntime.kt` 2,510, `TrayApp.cs` (2,100
  lines of top-level statements), `OverlaysPage.cs`, `OverlayForm.cs`.
- Style: about 1,200 lines with bare numbers, 315 ifs nested 6+ levels, 64 `size == 0`-style checks,
  95 `== true/false` (many fine in Kotlin for nullable Booleans).
- Rust: all 403 tests pass in the cloud; clippy has 105 warnings (most common: passing a unit value,
  very complex types, manual is_multiple_of), and full-check doesn't run clippy for the Rust part.
- Tests: about 45k lines of tests for 139k lines of code; 64 of 145 fix commits since October touched
  tests (most others were build fixes).
- Kotlin and C# tests were not run (need the Android SDK and Windows): run them on the PC first.

## Plan
1. ✅ **Stray files.** `git rm -r --cached companion/src/input/target`, add `target/` to `.gitignore`.
   Check `git ls-files` for any other build output, logs or scratch files.
2. ✅ **Baseline.** Run every test on the PC (quick-test and full-check, both parts) on main and note
   the result, so later steps can show nothing broke.
   Result on main 08433f42 (PC, 2026-12-04):
   - Kotlin `:core:test` (fresh run): 1,052 passed, 0 failed.
   - Companion `GyroPhone.Tests` (full `.sln`): 549 passed, 0 failed.
   - Android lint (`:app:lintRelease`): passes.
   - Rust `cargo test --release --no-fail-fast`: 402 passed, 1 failed. The failure is
     `host::exit_releases_saves_and_stops_everything` ("shutdown hangs", `tests/host.rs:569`): on
     Windows `host.shutdown()` never returns after Exit with a phone connected and W held (3 of 3
     runs, exactly at the 15 s limit). It passes in the cloud on Linux. `host` and `pipe` each take
     about 120 s on Windows even when passing. This is a real bug in existing code, not part of the
     cleanup: it waits for Olex.
   - Rust clippy: 0 errors, 72 warnings on Windows (22 unit value passed, 16 very complex type,
     10 manual is_multiple_of, 5 manual RangeInclusive::contains, a few one-offs).
3. ✅ **Checks in full-check** (a hook change: Olex tests it himself):
   - Rust: `cargo clippy --all-targets -- -D warnings` for `companion/src/input`, with
     `cognitive_complexity` and `too_many_lines` on in Cargo.toml `[lints.clippy]` and limits in
     `clippy.toml`. Fix today's 105 warnings first, or allow the listed ones by name.
   - C#: CA1502 and CA1505 as errors (`.editorconfig` / `Directory.Build.props`), limits loose
     enough that today's code passes, with each existing offender listed in a suppression file.
   - Kotlin: none for now (detekt would be a new tool; ask Olex first).
   The limits stop new code getting worse; each later step lowers them.
   Done: the Rust warnings are fixed (`needless_range_loop` allowed crate-wide for parallel-array
   loops, `unit_arg` on `control::dispatch`); `too_many_lines` 100 and `cognitive_complexity` 25 with
   10 offenders marked `#[allow(..)] // split in the code cleanup`. C#: CA1502 25 and CA1505 10 run in
   every build (warnings are errors), with 36 offenders marked `[SuppressMessage(..)]`. Remove a
   marker when its function is split.
   Rust is pinned in `rust-toolchain.toml` (1.100.1), so a new clippy can't fail the checks by
   surprise: bump it on its own branch.
4. **Split the worst functions,** one area per branch, worst first: the overlay drawing
   (`LaserDrawing`, `OverlayRenderer`, `OverlayForm`), then `PerfRecording`, `HostEngine`, then
   the Kotlin UI (`PadScreen`, `ControlMappingScreen`, `GyroVisuals`, `ValueBars`), then
   `MappingEngine` and `engine.rs`. Add tests first where a function has none. After each, remove its
   suppressions and lower the limits.
   Overlay drawing done: `companion/tests/GyroPhone.Tray.Tests` draws 47 fixed scenes through a
   canvas that records every call and compares them with golden hashes (they run on Linux too, see
   `docs/agents/cloud-checks.md`); `LaserDrawing.Draw`, `OverlayRenderer.DrawPhone`/`DrawContent`
   and `OverlayForm.TickCore` are split into named steps, their markers removed.
   Diagnostics record done: `PerfGoldenTests` finishes three fixed records and compares their text
   and results page with `tests/GyroPhone.Tests/golden/`; `PerfRecording.Finish` and `PerfReport.Html`
   are split, their markers removed.
   Input engine done: the replay files (`companion/tests/replay/v1`, `ReplayCompareTests`) already
   cover `HostEngine.Handle`, `FlushLocked` and `OnTick` line by line; small tests add the few cases
   they missed (bad handshakes, an unknown log switch, which overlay data the gyro gate sees). All three
   are split into named steps, their markers removed.
   Pad screen done: play-mode finger routing moved out of `PadScreen` into `core` `PadTouches` (tested by
   `PadTouchesTest` with recording fakes); the pad's edit menu, add chips, gyro display frame step, pointer,
   ball and Snake drawing, and value bars are split into named pieces.
   Mapping editor: `ActionCard` takes its row as a `CardLine` and its shared settings as `ChipContext` and
   `CardButtons` (48 parameters down to 13), its title row and lines drawn by their own functions.
   Mapping engine (`MappingEngine.kt`): `endOnNextInput`, `value`, `accumulate`, `collectHaptics`, `out`,
   `refreshSens` and `chipValue` are split into named steps, with no new allocations on the input path.
   Rust engine: `handle`, `flush_locked` and `tick` split as `HostEngine`'s were; `InputHost::start` and
   `push_payload` too. Their markers are gone; `HostEngine::new` keeps one, as a single struct literal.
5. **Split the huge files** by responsibility while doing step 4 (no file over ~1,500 lines).
   Done where the language splits a type across files: the Rust engine is a module (`src/engine/`: `mod.rs`,
   `public.rs`, `rx.rs`, `watchdog.rs`, `internals.rs`, each under 1,100 lines) and `HostEngine.cs` a partial
   class (`HostEngine.cs`, `.Rx.cs`, `.Commands.cs`, `.Internals.cs`). Still over: `PadScreen.kt` and
   `ControlMappingScreen.kt` (each mostly one composable of about 2,700 lines) and `MappingEngine.kt` (one
   class); splitting them needs state moved into holder classes, a redesign of its own.
6. **Style pass** per area, alongside step 4: named constants for bare numbers, `when`/`match` for
   nested ifs, early returns, `isEmpty()`. Don't churn code you aren't otherwise touching.
7. ✅ Go back to the three Rust test files with no tests (`test result: ok. 0 passed`) and check
   they're meant to be empty. Now only the doc-tests run none: the crate's doc comments have no code
   examples, so that is expected.
