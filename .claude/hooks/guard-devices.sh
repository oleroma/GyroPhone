#!/usr/bin/env bash
# PreToolUse hook for Bash: blocks adb commands that would look at, press on, or wipe Olex's
# daily phone (AGENTS.md "Traps", docs/agents/devices.md). Reads the tool call's JSON on stdin;
# exit 2 blocks the call and shows the reason to the agent.
input="$(cat)"
grep -q 'adb' <<<"$input" || exit 0
block() { echo "Blocked by .claude/hooks/guard-devices.sh: $1" >&2; exit 2; }
grep -Eq 'adb[^"]*[[:space:]](screencap|screenrecord)([[:space:]]|"|$)' <<<"$input" &&
  block "no screenshots or recordings of Olex's phone. Read state from dumpsys or Diagnostics instead."
grep -Eq 'adb[^"]*[[:space:]]shell[[:space:]]+(input|monkey)([[:space:]]|"|$)' <<<"$input" &&
  block "no injected touches or keys on Olex's phone."
grep -Eq 'adb[^"]*[[:space:]](uninstall|shell[[:space:]]+pm[[:space:]]+(uninstall|clear))([[:space:]]|"|$)' <<<"$input" &&
  block "uninstalling or clearing app data loses Olex's settings and pairings. Ask Olex first."
exit 0
