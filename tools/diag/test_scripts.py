"""Tests for the scripts beside this folder (gp-packet.sh, link-test-analyze.py): python -m unittest discover tools/diag"""
import os
import socket
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timezone

TOOLS = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


class PacketTest(unittest.TestCase):
    def test_every_value_arrives_in_one_packet(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.addCleanup(s.close)
        try:
            s.bind(("127.0.0.1", 47800))
        except OSError:
            self.skipTest("the companion's port is in use here")
        s.settimeout(5)
        # 10 is the newline byte: Keep 10, and a 43 minute link test (2580 s = 0x0A14).
        for kind, a, b in ((0x7D, 3, 10), (0x7D, 3, 30), (0x7E, 2580 & 255, 2580 >> 8), (0x7E, 10, 10)):
            subprocess.run(["bash", "-c", '. "$1/gp-packet.sh"; send_packet "$2" "$3" "$4"', "-", TOOLS, str(kind), str(a), str(b)], check=True)
            self.assertEqual(s.recv(100), bytes([0x47, 0x50, 1, kind, 0, 0, 0, 0, 0, 0, 0, 0, a, b, 0, 0]))


class LinkTestReportTest(unittest.TestCase):
    ASKED = 1_800_000_000

    def report(self, **logs):
        """The analyser's exit code and text for a run asked for at ASKED, with these logs (name: [(seconds after ASKED, text)])."""
        with tempfile.TemporaryDirectory() as run:
            with open(os.path.join(run, "clock.txt"), "w", encoding="utf-8") as f:
                f.write(f"pc_epoch {self.ASKED}.5\npc_utc_offset +0000\n")
            for name, rows in logs.items():
                with open(os.path.join(run, name.replace("_", ".")), "w", encoding="utf-8") as f:
                    for after, text in rows:
                        wall = datetime.fromtimestamp(self.ASKED + after, timezone.utc)
                        f.write(f"{wall:%Y-%m-%d %H:%M:%S}.000 {after + 5000:10.3f} {text}\n")
            r = subprocess.run([sys.executable, os.path.join(TOOLS, "link-test-analyze.py"), run], capture_output=True, text=True)
            return r.returncode, r.stdout

    START, STOP = "link test     started for 60 s", "link test     stopped"

    def test_an_older_test_is_not_reported_as_the_new_one(self):
        code, out = self.report(input_log=[(-600, self.START), (-590, "lost          5 packets before seq 9"), (-540, self.STOP)])
        self.assertEqual(code, 1)
        self.assertIn("didn't run", out)

    def test_a_start_in_the_log_before_is_found(self):
        code, out = self.report(input_log_old=[(-600, self.START), (-540, self.STOP), (1, self.START)],
                                input_log=[(20, "lost          5 packets before seq 9"), (61, self.STOP)])
        self.assertEqual(code, 0)
        self.assertIn("for 60 s", out)
        self.assertIn("dropout events: lost 1", out)


if __name__ == "__main__":
    unittest.main()
