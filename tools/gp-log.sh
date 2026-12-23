#!/usr/bin/env bash
# Switches GP's Diagnostics (Performance tab) without Olex touching anything (Git Bash on the PC).
# Phone and PC switch together, so either side's on/off does both; a Save on either side saves both.
#   tools/gp-log.sh phone on|off      Diagnostics on or off (both sides)
#   tools/gp-log.sh phone save        save the kept minutes on the phone and the PC
#   tools/gp-log.sh phone keep N      keep the last N minutes on the phone (1-30)
#   tools/gp-log.sh phone status      what is on, and the phone's newest events
#   tools/gp-log.sh phone workspace [name]   the active (or named) workspace's settings, as an export file
#   tools/gp-log.sh phone everything  every workspace, the Defaults, presets and library, as an export file
#   tools/gp-log.sh pc on|off         the same switch, from the PC
#   tools/gp-log.sh pc save           save both sides (the PC's becomes a record in Performance › Results)
#   tools/gp-log.sh pc keep N         keep the last N minutes on the PC (1-30)
# The phone goes over adb (dumpsys); the PC over a loopback LOG_CTL packet the companion takes only from this PC.
set -euo pipefail
export MSYS_NO_PATHCONV=1
# shellcheck source=tools/gp-packet.sh
. "$(dirname "$0")/gp-packet.sh"
usage() { sed -n '2,12p' "$0" >&2; exit 2; }
side="${1:-}"; shift || true
minutes() { [[ "${1:-}" =~ ^[0-9]+$ ]] && (( $1 >= 1 && $1 <= 30 )) || usage; }

case "$side" in
  phone)
    case "${1:-}" in
      on|off|save) arg="$1" ;;
      keep) minutes "${2:-}"; arg="keep $2" ;;
      status) arg="" ;;
      workspace|everything)
        # Printed whole (not cut at the saves list).
        # dumpsys wraps it in its own header and indents it: keep the JSON from its first brace, dedented.
        adb shell dumpsys activity service com.oleroma.gyrophone/.service.GamepadService "$@" | tr -d '\r' | sed -n '/^ *[{n]/,$p' | sed 's/^    //'
        exit 0 ;;
      *) usage ;;
    esac
    # shellcheck disable=SC2086
    adb shell dumpsys activity service com.oleroma.gyrophone/.service.GamepadService $arg | sed -n '1,/^--- saves/p' | grep -v '^--- saves'
    ;;
  pc)
    # LOG_CTL: type 0x7D, u8 what (1 Diagnostics, 2 Save, 3 Keep), u8 value.
    case "${1:-}" in
      on) what=1; value=1 ;;
      off) what=1; value=0 ;;
      save) what=2; value=0 ;;
      keep) minutes "${2:-}"; what=3; value="$2" ;;
      *) usage ;;
    esac
    send_packet 0x7D "$what" "$value"
    echo "pc: diagnostics $* (sent; the companion notes it in companion.log)"
    ;;
  *) usage ;;
esac
