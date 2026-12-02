---
name: read-phone-settings
description: Read Olex's current GP settings (a workspace, or everything) straight from the phone. Use when a task depends on how his pad, mappings or workspaces are set up.
---

# Read the phone's settings

Don't ask Olex to export. On the PC (Remote Control session in `D:\dev\gyrophone`, Git Bash, phone on adb):

- `tools/gp-log.sh phone workspace` prints the active workspace's settings as export JSON; `tools/gp-log.sh phone workspace <name>` a named one.
- `tools/gp-log.sh phone everything` prints every workspace, the Defaults, presets and library (the `GPEverything` export).

It goes through `dumpsys`, since the app isn't debuggable (`run-as` fails on purpose). Save output you keep under `build/debug/`. Read only; nothing here changes the phone.
