"""End-to-end checks for the compiled, dependency-free simulator."""

import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent
CLASSES = os.environ.get("CADENCE_CLASSPATH", str(ROOT / "build/classes"))
JAVA = ["java", "-XX:ActiveProcessorCount=2", "-Xmx256m", "-cp", CLASSES]
PREFIX = "baritone.pathing.neural."


def stream(threads, n=80, split="validation", steps=100, policy=False, offset=0, seed=372091):
    h = hashlib.sha256()
    first, count = (64, 32) if split.startswith("challenge_") else (0, 96 if split == "mixed" else 64)
    ordered = split.endswith(("validation", "test"))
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
                self.assertEqual(json.loads(data[0])["course"], name.lower().replace("_", " "))

    def test_challenge_geometry(self):
        subprocess.run([*JAVA, PREFIX + "ChallengeCheck"], check=True, timeout=30)

    def test_exits(self):
        subprocess.run([*JAVA, PREFIX + "SafetyCheck"], check=True, timeout=30)


if __name__ == "__main__":
    unittest.main()
