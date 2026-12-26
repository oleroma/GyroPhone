#!/usr/bin/env python3
"""Records how evenly GyroPhone's motion reaches a game, while the game plays (Python 3.8+, no packages).

    python timing.py [seconds] [out.csv] [port]

It asks the companion's local server as a second client, so it gets the packets the game gets and disturbs neither.
It writes one line per packet and prints a summary. Format: docs/spec/pc-motion-server.md.

  arrival_us   when this program got it (this PC's clock, from the first packet)
  time_us      the phone's own time of the sample
  new          1 a new sample, 0 only a change or repeat of the buttons (same time_us)
"""
import socket
import struct
import sys
import time
import zlib

DATA = 0x100002


def subscribe():
    b = bytearray(struct.pack("<4sHHIII8x", b"DSUC", 1001, 12, 0, 0x474D4954, DATA))
    struct.pack_into("<I", b, 8, zlib.crc32(b))
    return bytes(b)


def read(b):
    """(server, sequence, time_us, gyro, buttons) of a motion packet, else None."""
    if len(b) != 100 or b[:4] != b"DSUS" or struct.unpack_from("<I", b, 16)[0] != DATA:
        return None
    server, = struct.unpack_from("<I", b, 12)
    seq, = struct.unpack_from("<I", b, 32)
    t, = struct.unpack_from("<Q", b, 68)
    return server, seq, t, struct.unpack_from("<3f", b, 88), b[37] | b[36] << 8


def at(sorted_values, q):
    return sorted_values[min(len(sorted_values) - 1, int(q * len(sorted_values)))] if sorted_values else 0


def spread(name, us):
    v = sorted(us)
    print("  %-34s middle %.2f  99%% %.2f  99.9%% %.2f  longest %.2f ms" % (
        name, at(v, .5) / 1e3, at(v, .99) / 1e3, at(v, .999) / 1e3, (v[-1] if v else 0) / 1e3))


def summary(rows):
    """rows: (arrival_us, server, sequence, time_us, ...), in the order they came. Returns the numbers it prints."""
    lost = sum(max(0, (b[2] - a[2] & 0xFFFFFFFF) - 1) for a, b in zip(rows, rows[1:]) if a[1] == b[1])
    fresh = [r for i, r in enumerate(rows) if i and (r[1] != rows[i - 1][1] or r[3] != rows[i - 1][3])]
    if len(fresh) < 2:
        print("No motion came: is the pad open, in a workspace with Motion for emulators on?")
        return None
    span = (fresh[-1][0] - fresh[0][0]) / 1e6 or 1
    arrival = [b[0] - a[0] for a, b in zip(fresh, fresh[1:])]
    step = [b[3] - a[3] for a, b in zip(fresh, fresh[1:]) if a[1] == b[1]]
    # How much later than the fastest of the last 5 s each came: needs no common clock.
    over, window = [], 5_000_000
    best, edge, prev = None, 0, None
    for r in fresh:
        d = r[0] - r[3]
        if best is None or r[0] - edge > window:
            prev, best, edge = best, d, r[0]
        best = min(best, d)
        over.append(d - min(best, prev if prev is not None else best))
    bunched = sum(1 for a in arrival if a < 200)
    print("%d packets in %.1f s: %d new samples (%.0f a second), %d buttons only, %d lost inside the PC" % (
        len(rows), span, len(fresh), (len(fresh) - 1) / span, len(rows) - len(fresh), lost))
    spread("between arrivals", arrival)
    spread("between the phone's sample times", step)
    spread("later than the fastest ones", over)
    print("  arrived right behind the one before (under 0.2 ms): %.1f%%" % (100 * bunched / len(arrival)))
    print("  gaps between arrivals over 5 / 10 / 20 / 50 ms: " + " / ".join(str(sum(1 for a in arrival if a > n * 1000)) for n in (5, 10, 20, 50)))
    print("  gaps between sample times over 5 / 10 / 20 / 50 ms: " + " / ".join(str(sum(1 for a in step if a > n * 1000)) for n in (5, 10, 20, 50)))
    # What a game at 60 frames a second finds waiting each frame.
    frames = {}
    for r in fresh:
        k = r[0] // 16_667
        frames[k] = frames.get(k, 0) + 1
    ks = range(fresh[0][0] // 16_667 + 1, fresh[-1][0] // 16_667)
    per = sorted(frames.get(k, 0) for k in ks)
    if per:
        print("  new samples per 1/60 s: fewest %d, middle %d, most %d, none in %d of %d" % (per[0], at(per, .5), per[-1], per.count(0), len(per)))
    return {"fresh": len(fresh), "lost": lost, "arrival": arrival, "step": step, "over": over}


def main():
    seconds = float(sys.argv[1]) if len(sys.argv) > 1 else 60
    path = sys.argv[2] if len(sys.argv) > 2 else "gp-timing.csv"
    to = ("127.0.0.1", int(sys.argv[3]) if len(sys.argv) > 3 else 26760)
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 1 << 20)  # so this program's own pauses lose nothing
    s.settimeout(0.05)
    got, asked, end = [], 0.0, time.perf_counter() + seconds
    print("Recording %.0f s: play as usual, and turn the phone all the time." % seconds, flush=True)
    while time.perf_counter() < end:
        if time.perf_counter() - asked >= 1:
            s.sendto(subscribe(), to)
            asked = time.perf_counter()
        try:
            b = s.recv(256)
        except OSError:  # nothing yet, or (Windows) no server on the port
            continue
        got.append((time.perf_counter_ns(), b))
    rows = [(t, r) for t, r in ((t, read(b)) for t, b in got) if r][1:]  # the first repeats an old reading
    if not rows:
        print("Nothing came: is the companion running and the pad open?")
        return
    start = rows[0][0]
    rows = [((t - start) // 1000, *r) for t, r in rows]
    with open(path, "w") as f:
        f.write("arrival_us,server_id,sequence,time_us,new,gyro_x,gyro_y,gyro_z,buttons\n")
        last = None
        for a, server, seq, t, g, b in rows:
            f.write("%d,%u,%u,%d,%d,%.4f,%.4f,%.4f,0x%04X\n" % (a, server, seq, t, (server, t) != last, g[0], -g[1] + 0.0, -g[2] + 0.0, b))
            last = (server, t)
    summary(rows)
    print("Saved " + path)


if __name__ == "__main__":
    main()
