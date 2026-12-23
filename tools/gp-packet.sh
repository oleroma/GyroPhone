# shellcheck shell=bash
# Sourced by gp-log.sh and link-test.sh (Git Bash on the PC): one packet to the companion on this PC, over loopback UDP.

# send_packet TYPE A B: 'G' 'P', version 1, type, sid 0, seq 0, the bytes A and B, 2 reserved bytes (numbers 0-255).
# dd sends it whole: bash's own printf writes after each newline byte (10), which would cut the packet in two.
send_packet() {
  local type="$1" a="$2" b="$3" bytes
  bytes="$(printf 'GP\\x01\\x%02x\\x00\\x00\\x00\\x00\\x00\\x00\\x00\\x00\\x%02x\\x%02x\\x00\\x00' "$type" "$a" "$b")"
  # shellcheck disable=SC2059
  if (set -o pipefail; printf "$bytes" | dd bs=16 count=1 iflag=fullblock >/dev/udp/127.0.0.1/47800) 2>/dev/null; then return 0; fi
  powershell.exe -NoProfile -Command "\$u = New-Object Net.Sockets.UdpClient; \$b = [byte[]](0x47,0x50,1,$type,0,0,0,0,0,0,0,0,$a,$b,0,0); [void]\$u.Send(\$b, \$b.Length, '127.0.0.1', 47800); \$u.Close()" >/dev/null 2>&1
}
