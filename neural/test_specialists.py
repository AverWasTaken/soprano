"""Cross-check the two extra actors packaged with every Cadence-1 controller."""

import contextlib
import io
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest

import numpy as np
import torch

from neural import flight, learn, lines
from neural.test_environment import JAVA, PREFIX


ASSETS = Path(__file__).resolve().parents[1] / "src/main/resources/assets/soprano/cadence"
JUMP = ASSETS/"Cadence-1-Flight.bin"
LINE = ASSETS/"Cadence-1-Line.bin"


def run(main, *args):
    return subprocess.check_output([JAVA[0], "-Dflight.audit=true", *JAVA[1:], PREFIX+main, *map(str, args)],
                                   timeout=45, text=True)


class SpecialistTest(unittest.TestCase):
    def setUp(self):
        torch.set_num_threads(1)
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)

    @torch.no_grad()
    def check_actor(self, main, path, data, spec):
        net = learn.load_actor(path)
        self.assertEqual(net.spec, spec)
        self.assertEqual(learn.export(net), path.read_bytes())
        obs = data[:128]
        predictions = torch.cat((obs, net(obs)[0]), 1).numpy()
        file = self.tmp/(main+".txt")
        np.savetxt(file, predictions, fmt="%.9g")
        self.assertIn("128 ", run(main, "verify", path, file))

    def test_parkour_rollouts_and_export(self):
        run("FlightLab", "check", ASSETS/"Cadence-1.bin", JUMP)
        seed = flight.SEEDS["val"]
        directory = self.tmp/"jumps"
        run("FlightLab", "sample", directory, seed, 44, 2)
        with contextlib.redirect_stdout(io.StringIO()):
            x, y = flight.data(directory, "cpu")
        self.assertTrue(torch.isfinite(y).any(1).all())
        self.check_actor("FlightLab", JUMP, x, flight.SPEC)
        result = run("FlightLab", "eval", JUMP, seed, 44, 2)
        header, *rows = result.strip().splitlines()
        self.assertEqual(len(rows), 23)
        total = dict(zip(header.split(), rows[-1].split()))
        self.assertGreaterEqual(int(total["finished"]), 40)
        self.assertEqual((total["contacts"],total["falls"]), ("0","0"))
        replays = []
        for i in range(2):
            out = self.tmp/f"fence{i}.json"
            run("FlightLab", "replay", JUMP, seed, 0, out)
            replays.append(out.read_bytes())
        self.assertEqual(*replays)
        replay = json.loads(replays[0])
        self.assertEqual(replay["outcome"], "success")
        self.assertTrue(any(box[-1]=="FENCE" for box in replay["boxes"]))
        self.assertTrue(any("Jump" in tick["action"] for tick in replay["ticks"]))

    def test_flight_checkpoint_and_resume(self):
        a, b = self.tmp/"train", self.tmp/"val"
        run("FlightLab", "sample", a, flight.SEEDS["train"], 22, 1)
        run("FlightLab", "sample", b, flight.SEEDS["val"], 22, 1)
        args = SimpleNamespace(train=a, val=b, out=self.tmp/"tiny", seed=124, width=24, blocks=1,
                               device="cpu", bf16=False, lr=.002, epochs=1, seconds=30, batch=64,
                               temperature=.28, resume=False)
        with contextlib.redirect_stdout(io.StringIO()):
            flight.train(args)
            with self.assertRaises(FileExistsError):
                flight.train(args)
            args.resume, args.epochs = True, 2
            flight.train(args)
        self.assertEqual(learn.load_actor(args.out/"best.bin").spec, flight.SPEC)
        journal = [json.loads(s) for s in (args.out/"progress.jsonl").read_text().splitlines()]
        self.assertEqual([r["epoch"] for r in journal], [1,2])
        self.assertEqual(journal[-1]["step"], 2*journal[0]["step"])

    def test_local_line_safety_and_time_estimates(self):
        run("LineLab", "check", LINE)
        root = self.tmp/"lines"
        run("LineLab", "sample", root, lines.SEEDS["val"], 128, 2)
        rows = lines.data(root)
        x, _ = lines.examples(rows)
        self.check_actor("LineLab", LINE, x, lines.SPEC)
        result = lines.measure(learn.load_actor(LINE), rows)
        self.assertEqual(result["maps"], 128)
        self.assertGreater(result["completed"], 124)
        self.assertLess(result["regret"], result["direct_regret"])
        self.assertLess(result["paired_ticks"], result["direct_ticks"])
        self.assertLess(result["paired_contacts"], result["direct_contacts"])
        with self.assertRaises(ValueError):
            lines.measure(learn.load_actor(LINE), rows[1:])


if __name__ == "__main__":
    unittest.main()
