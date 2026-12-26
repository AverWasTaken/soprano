"""End-to-end checks for the compiled, dependency-free simulator."""

import csv
import hashlib
import json
import os
from pathlib import Path
import zipfile
import struct
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent
CLASSES = os.environ.get("CADENCE_CLASSPATH", str(ROOT / "build/classes"))
JAVA = ["java", "-XX:ActiveProcessorCount=2", "-Xmx256m", "-cp", CLASSES]
PREFIX = "baritone.pathing.neural."


def includes_caves():
    if Path(CLASSES).is_dir():
        return (Path(CLASSES) / "terrain/train.scv.gz").is_file()
    with zipfile.ZipFile(CLASSES) as bundle:
        return "terrain/train.scv.gz" in bundle.namelist()


def stream(threads, n=80, split="validation", steps=100, policy=False, offset=0, seed=372091):
    h = hashlib.sha256()
    first, count = (64, 32) if split.startswith("challenge_") else (0, 96 if split == "mixed" else 64)
    if split.startswith("cave_"):
        first, count = 96, 4
    if split == "mixed_caves":
        first, count = 0, 100
    ordered = split.endswith(("validation", "test", "audit", "reserve"))
    courses = [None] * n
    with subprocess.Popen([*JAVA, PREFIX + "Batch", str(n), str(seed), split,
                           "policy" if policy else "teacher", str(offset)],
                          env={**os.environ, "CADENCE_SIM_THREADS": str(threads)},
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        try:
            magic, schema, width, actions = struct.unpack("<4i", proc.stdout.read(16))
            if magic != 0x534E4231 or min(schema, width, actions) < 1:
                raise ValueError("Bad simulator header")
            stride = (width + 4) * 4
            completed = 0
            for t in range(steps + 1):
                frame = proc.stdout.read(n * stride)
                if len(frame) != n * stride:
                    raise EOFError("Truncated simulator frame")
                h.update(frame)
                choices = bytearray()
                for i in range(n):
                    label, reward, code, course = struct.unpack_from("<4f", frame, (i + 1) * stride - 16)
                    if not first <= course < first + count:
                        raise ValueError(f"Course {course} outside {split}")
                    if t == 0:
                        if reward != 0 or code != 0:
                            raise ValueError("Unexpected starting state")
                        if ordered and course != first + (offset + i) % count:
                            raise ValueError("Wrong initial course for lane")
                    elif ordered and course != first + (courses[i] - first + int(code != 0)) % count:
                        raise ValueError("Reset advanced to the wrong course")
                    courses[i] = int(course)
                    completed += int(code == 1)
                    if policy:
                        if label != -1:
                            raise ValueError("Teacher data leaked into evaluation")
                        choices.append(2)
                    else:
                        if int(label) != label or not 0 <= label < actions:
                            raise ValueError("Invalid teacher label")
                        choices.append(int(label))
                if t < steps:
                    proc.stdin.write(choices)
                    proc.stdin.flush()
        finally:
            proc.stdin.close()
            proc.stdout.close()
            proc.wait(timeout=10)
        if proc.returncode:
            raise RuntimeError(f"Simulator exited with {proc.returncode}")
    return h.hexdigest(), completed, courses


class EnvironmentTest(unittest.TestCase):
    def test_flying_finish(self):
        text = subprocess.check_output([*JAVA, PREFIX + "Pace"], timeout=10, text=True)
        trials = {(r["course"], r["controller"]): r for r in csv.DictReader(text.splitlines(), delimiter="\t")}
        self.assertEqual(len(trials), 30)
        for (course, strategy), row in trials.items():
            ticks = int(row["ticks"])
            self.assertAlmostEqual(64 * 20 / ticks, float(row["blocks_per_second"]), places=3)
            self.assertEqual(int(row["sprint_ticks"]), 0 if course == "HUNGRY" else ticks)
            self.assertEqual(int(row["jumps"]) == 0, strategy == "RUN")
        for course, quicker, slower in [("STONE", "HOLD_JUMP", "RUN"), ("SPEED_II", "RUN", "HOLD_JUMP"),
                                       ("TUNNEL", "JUMP_ON_LANDING", "HOLD_JUMP")]:
            self.assertLess(int(trials[course, quicker]["ticks"]), int(trials[course, slower]["ticks"]))

    def test_schedule_independence(self):
        serial = stream(1)
        self.assertGreater(serial[1], 40)
        self.assertEqual(serial, stream(2))

    def test_evaluation_without_teacher(self):
        validation = stream(1, steps=5, policy=True)
        self.assertNotEqual(validation, stream(1, steps=5, split="test", policy=True))

    def test_challenge_schedule(self):
        serial = stream(1, split="challenge_validation", steps=150, offset=1993)
        self.assertGreater(serial[1], 0)
        self.assertEqual(serial, stream(2, split="challenge_validation", steps=150, offset=1993))
        for split in ("challenge_train", "challenge_test"):
            stream(1, split=split, steps=5, policy=True)

    def test_mixed_training(self):
        _, _, courses = stream(1, n=512, split="mixed", steps=0, policy=True)
        self.assertAlmostEqual(sum(k >= 64 for k in courses) / len(courses), 0.5, delta=0.08)

    def test_cave_streams(self):
        if not includes_caves():
            self.skipTest("Mask-free simulator bundle")
        subprocess.run([*JAVA, PREFIX + "CaveSet"], check=True, timeout=30)
        _, _, courses = stream(2, n=512, split="mixed_caves", steps=2, policy=True)
        for lo, hi in [(0, 64), (64, 96), (96, 100)]:
            self.assertAlmostEqual(sum(lo <= k < hi for k in courses) / len(courses), 1/3, delta=0.08)
        serial = stream(1, split="cave_validation", steps=140, offset=209)
        self.assertEqual(serial, stream(2, split="cave_validation", steps=140, offset=209))
        audit = stream(1, split="cave_audit", steps=140, offset=209, seed=493127)
        self.assertNotEqual(serial, audit)
        self.assertEqual(audit, stream(2, split="cave_audit", steps=140, offset=209, seed=493127))
        reserve = stream(1, split="cave_reserve", steps=0, offset=209, seed=632873, policy=True)
        self.assertEqual(reserve, stream(2, split="cave_reserve", steps=0, offset=209, seed=632873, policy=True))
        self.assertNotEqual(reserve, stream(1, split="cave_audit", steps=0, offset=209, seed=632873, policy=True))
        self.assertGreater(serial[1], 0)

    def test_cave_coordinates(self):
        if not includes_caves():
            self.skipTest("Mask-free simulator bundle")
        for split, lane, expected in [
                ("cave_test", 421, "26040302 start=416,-18,330 goal=405,-16,335 low=-19 kit=NORMAL"),
                ("cave_audit", 7023, "26040401 start=411,-39,413 goal=390,-46,424 low=-46 kit=SPEED_II")]:
            line = subprocess.check_output([*JAVA, PREFIX + "CaveSet", split, str(lane)],
                                           text=True, timeout=15).strip()
            self.assertIn(f"{split} {lane} seed={expected} sprint=", line)

    def test_gallery_keeps_multiple_descents(self):
        if not includes_caves():
            self.skipTest("Mask-free simulator bundle")
        with tempfile.TemporaryDirectory(dir=ROOT / "build") as directory:
            subprocess.run([*JAVA, PREFIX + "Lab", "gallery", "teacher", directory,
                            "auto,7023,cave_audit", "auto,18771,cave_audit"],
                           check=True, timeout=15, stdout=subprocess.DEVNULL)
            for lane in (7023, 18771):
                data = json.loads((Path(directory) / f"cave_audit-{lane}.json").read_bytes())
                self.assertEqual((data["split"], data["course"], data["lane"]),
                                 ("cave_audit", "natural descent", lane))

    def test_cave_descents(self):
        if not includes_caves():
            self.skipTest("Mask-free simulator bundle")
        with tempfile.TemporaryDirectory(dir=ROOT / "build") as directory:
            target = Path(directory) / "descent.json"
            # Three consecutive drops with Speed II, then two tight turns
            # where steering into the next hallway too early clips the jamb.
            for seed, lane in [(372091, 791), (372091, 915), (901371, 335)]:
                subprocess.run([*JAVA, PREFIX + "Lab", "replay", "teacher", "auto",
                                str(target), str(lane), "cave_validation", str(seed)],
                               check=True, timeout=15, stdout=subprocess.DEVNULL)
                data = json.loads(target.read_bytes())
                self.assertEqual(data["outcome"], "success", (seed, lane))
                self.assertEqual(data["course"], "natural descent")

    def test_cave_stair_corners(self):
        if not includes_caves():
            self.skipTest("Mask-free simulator bundle")
        with tempfile.TemporaryDirectory(dir=ROOT / "build") as directory:
            target = Path(directory) / "stair.json"
            # These two original test routes became regression cases after
            # exposing a premature cursor advance below a stair landing.
            for split, lane, name in (("cave_test", 421, "natural tunnel"),
                                      ("cave_test", 1337, "natural tunnel"),
                                      ("cave_audit", 4238, "natural ascent")):
                subprocess.run([*JAVA, PREFIX + "Lab", "replay", "teacher", "auto",
                                str(target), str(lane), split],
                               check=True, timeout=15, stdout=subprocess.DEVNULL)
                data = json.loads(target.read_bytes())
                self.assertEqual(data["outcome"], "success", lane)
                self.assertEqual(data["course"], name)

    def test_replay_by_lane(self):
        with tempfile.TemporaryDirectory(dir=ROOT / "build") as directory:
            for split, lane, name in (("test", 41820, "CAVERN"),
                                      ("challenge_validation", 65, "TALUS_SPINE"),
                                      ("mixed", 96, "FLAT")):
                data = []
                for kind in ("auto", name):
                    target = Path(directory) / (kind + ".json")
                    subprocess.run([*JAVA, PREFIX + "Lab", "replay", "teacher", kind,
                                    str(target), str(lane), split], check=True, timeout=15,
                                   stdout=subprocess.DEVNULL)
                    data.append(target.read_bytes())
                self.assertEqual(data[0], data[1])
                record = json.loads(data[0])
                self.assertEqual(record["course"], name.lower().replace("_", " "))
                self.assertEqual((record["lane"], record["split"]), (lane, split))
                self.assertNotIn("guard", record["ticks"][0])
                self.assertTrue(all(r["guard"] in {"CARRY","CUSHION","BRAKE","RELEASE","REJECT"}
                                    for r in record["ticks"][1:]))

    def test_challenge_geometry(self):
        subprocess.run([*JAVA, PREFIX + "ChallengeCheck"], check=True, timeout=30)

    def test_exits(self):
        subprocess.run([*JAVA, PREFIX + "SafetyCheck"], check=True, timeout=30)


if __name__ == "__main__":
    unittest.main()
