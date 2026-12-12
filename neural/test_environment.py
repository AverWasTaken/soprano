"""End-to-end checks for the compiled, dependency-free simulator."""

import hashlib
import os
from pathlib import Path
import struct
import subprocess
import unittest


ROOT = Path(__file__).resolve().parent
CLASSES = os.environ.get("CADENCE_CLASSPATH", str(ROOT / "build/classes"))
JAVA = ["java", "-XX:ActiveProcessorCount=2", "-Xmx256m", "-cp", CLASSES]
PREFIX = "baritone.pathing.neural."


def stream(threads, n=80, split="validation", steps=100, policy=False):
    h = hashlib.sha256()
    with subprocess.Popen([*JAVA, PREFIX + "Batch", str(n), "372091", split,
                           "policy" if policy else "teacher"],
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
                    if t == 0 and (reward != 0 or code != 0 or course != i % 40):
                        raise ValueError("Unexpected starting state")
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
    return h.hexdigest(), completed


class EnvironmentTest(unittest.TestCase):
    def test_schedule_independence(self):
        serial = stream(1)
        self.assertGreater(serial[1], 40)
        self.assertEqual(serial, stream(2))

    def test_evaluation_without_teacher(self):
        validation = stream(1, steps=5, policy=True)
        self.assertNotEqual(validation, stream(1, steps=5, split="test", policy=True))

    def test_exits(self):
        subprocess.run([*JAVA, PREFIX + "SafetyCheck"], check=True, timeout=30)


if __name__ == "__main__":
    unittest.main()
