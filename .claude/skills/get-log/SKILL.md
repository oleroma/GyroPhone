---
name: get-log
description: Save and read GP's Diagnostics from the phone and the PC. Use when Olex says "get log" or "now", or reports a misfire, flicker or stutter he just saw.
---

# Get the Diagnostics log

Diagnostics is one switch (Performance tab) that logs both sides into an in-memory ring of the last N minutes. Agents switch and save it themselves; Olex never has to.

1. Where it belongs: in the project chat, "get log" and misfire or flicker reports go to the log thread, or to the connection comparison thread when it names a connection mode while one runs (see project memory). Inside a thread, it stays with that thread.
2. On the PC (Remote Control session in `D:\dev\gyrophone`, Git Bash), right away, since the ring only holds the last minutes:
   - `tools/gp-log.sh phone status` to see that Diagnostics is on.
   - `tools/debug-collect.sh save` saves both sides now and merges them into `build/debug/merged-<time>.txt`. (`tools/gp-log.sh pc save` saves without merging; the PC's copy also shows in Performance › Results.)
3. Read the merged file around the moment Olex named. Each save starts with a `connection:` header.
4. Report the root cause first, in plain words, with the lines that show it. Don't change the app until Olex says so, and don't call a cause confirmed from one short run.
5. Leave Diagnostics as Olex had it, unless he asked to switch it (`tools/gp-log.sh phone on|off`; one side switches both). `keep N` sets the minutes kept (1 to 30).

Never take screenshots of the phone or PC to read anything; everything needed is in these files.
