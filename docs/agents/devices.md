# Olex's phone and PC

Read this before installing on, or reading data from, Olex's phone or PC. The shared rules' `.agents/docs/pc.md` covers Remote Control sessions and PC builds; this page adds what is GyroPhone's own.

## Installing builds

Olex allows agents to install builds of this repository on his own Android phone and Windows PC. No per-install approval is needed. This covers:

- **Phone**: the APK of a build made the way the shared rules say (on the PC by `agent-build pc`, or in CI or the cloud when Olex asked for that), installed over adb as an in-place update (`adb install -r`). Settings and pairings must survive, so never uninstall, clear app data or change the signing key (`~/.android-keys/gyrophone.jks` on the PC, the repo's secrets in CI).
- **PC**: the companion from the same build, installed to `%LOCALAPPDATA%\Programs\GyroPhone` by `.agents/hooks/install` (which `agent-build pc` runs after each PC build), plus the key file exchange that hook does.

Limits:

- Never install third-party builds, and nothing but this repository's own app and companion on either device.
- Installing is not launching. Start or close apps only when Olex asks. The one standing exception is the companion's watcher (`GyroPhoneCompanion.exe --watch`), which Olex turns on or off with the tray switch "Start when my phone appears".
- Never interrupt Olex's use of the PC or phone: no input injection, no focus-stealing windows, no reboots.
- Anything beyond an in-place update needs Olex's go-ahead first: removing the app, deleting settings or keys, changing drivers or firewall rules.
- Several threads share one PC and one installed companion. Look-and-feel iterations are judged from previews (`.claude/skills/design-preview/`), not installs.

## Reading data

- adb only when truly needed (installs, and the dumpsys reads below). Logs and data travel over GP's own phone-PC link where it can carry them.
- Never take screenshots or recordings of the phone or the PC. Anything an agent must read gets a dumpsys section or a Diagnostics line, built in from the start.
- Diagnostics: `tools/gp-log.sh` switches it on and off and saves it on both sides; `tools/debug-collect.sh` merges the two saves into `build/debug/`. See `.claude/skills/get-log/`.
- Olex's settings: `tools/gp-log.sh phone workspace [name]` or `phone everything` prints the export JSON. See `.claude/skills/read-phone-settings/`. Don't ask Olex to export.
- Profile exports Olex makes are copied on the PC to `D:\dev\gyrophone-profiles`.
- In Git Bash, set `MSYS_NO_PATHCONV=1` for adb paths like `/sdcard` (the tools do).
