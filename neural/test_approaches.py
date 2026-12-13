"""Compare closed-loop 26.4 player captures with the shipped takeoff policy."""

import csv
import gzip
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest

from .test_environment import JAVA, PREFIX
from .report import jump_checks


HERE = Path(__file__).resolve().parent
SAMPLES = HERE / "results/parkour/approach"
NETWORK = HERE.parent / "src/main/resources/assets/soprano/cadence/Cadence-1-Approach.bin"


def replay(*captures):
    return subprocess.run([*JAVA, PREFIX + "Verify", "--approaches", NETWORK, *captures],
                          cwd=HERE.parent, capture_output=True, text=True)


class LearnedApproachTest(unittest.TestCase):
    def test_report_keeps_declines_and_matched_sessions(self):
        groups = jump_checks(SAMPLES)["groups"]
        self.assertEqual(sum(r["starts"] for r in groups), 36864)
        self.assertEqual(sum(r["matched"] for r in groups), 18432)
        self.assertEqual(sum(r["failed"] for r in groups), 0)
        for row in groups:
            self.assertEqual(row["starts"], row["landed"]+row["declined"])
            self.assertLessEqual(row["first"], row["landed"])

    def test_replay_covered_stairs_with_the_walking_model(self):
        assisted = jump_checks(SAMPLES)["setup"]
        self.assertEqual(sum(r["starts"] for r in assisted), 9216)
        self.assertEqual(sum(r["failed"] + r["lost"] for r in assisted), 0)
        self.assertGreater(sum(r["gained"] for r in assisted), 0)
        for row in assisted:
            self.assertEqual(row["gained"], row["one"] + row["two"])
        files = sorted((SAMPLES / "setup").glob("*.tsv.gz"))
        self.assertEqual(len(files), 4)
        walking = NETWORK.with_name("Cadence-1.bin")
        result = subprocess.run([*JAVA, PREFIX + "Verify", "--setup", NETWORK, walking, *files],
                                cwd=HERE.parent, capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.count("Setup seed"), 4)

    def test_recorded_trajectories(self):
        files = sorted(SAMPLES.glob("*.tsv.gz"))
        self.assertEqual(len(files), 12)
        result = replay(*files)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.count("matching jumps"), 12)
        for seed in (43570217, 78330427, 21994339, 99726129):
            for category in ("Steps", "Tunnels", "Covered"):
                self.assertIn(f"{category} seed {seed},", result.stdout)

    def test_detect_different_motion_before_touchdown(self):
        with gzip.open(SAMPLES / "blind-tunnels.tsv.gz", "rt") as source:
            data = csv.DictReader(source, delimiter="\t")
            with TemporaryDirectory() as d:
                path = Path(d) / "changed.tsv"
                with path.open("w", newline="") as target:
                    write = csv.DictWriter(target, fieldnames=data.fieldnames, delimiter="\t")
                    write.writeheader()
                    for row in data:
                        if row["result"] == "success":
                            row["trajectory_sha256"] = "0" * 64
                            write.writerow(row)
                            break
                        write.writerow(row)
                result = replay(path)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Different player trajectory", result.stderr)


if __name__ == "__main__":
    unittest.main()
