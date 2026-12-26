"""Cross-check Java actor decisions against PyTorch on reachable simulator states."""

import csv
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest

import numpy as np
import torch

from neural import learn


BUNDLED = Path(__file__).resolve().parents[1] / "src/main/resources/assets/soprano/cadence/Cadence-1.bin"


class ActorTest(unittest.TestCase):
    @torch.no_grad()
    def test_detailed_report_matches_ordinary_evaluation(self):
        torch.set_num_threads(1)
        # A policy that coasts deliberately mixes different terminal ticks.
        # Some lanes arrive with momentum and others stall in place.
        model = learn.Network((3, 448, 15), 4)
        for parameter in model.parameters():
            parameter.zero_()
        with TemporaryDirectory() as folder:
            path = Path(folder) / "lanes.tsv"
            args = learn.parse_args(["eval", "--model", "fixture", "--details", str(path),
                                     "--split", "challenge_validation", "--eval-episodes", "2011"])
            scored = learn.evaluate_details(model, args)
            self.assertEqual(scored, learn.evaluate(model, args, args.split, lambda: False))
            with path.open() as stream:
                rows = list(csv.DictReader(stream, delimiter="\t"))
            self.assertEqual([int(row["lane"]) for row in rows], list(range(2011)))
            self.assertEqual(rows[2000]["course"], "KEYHOLE")
            self.assertEqual(sum(row["outcome"] == "fall" for row in rows), scored["falls"])
            self.assertEqual(sum(row["outcome"] == "timeout" for row in rows), scored["timeouts"])
            self.assertAlmostEqual(np.mean([int(row["ticks"]) for row in rows]), scored["length_mean"])
            self.assertGreater(sum(int(row["stalls"]) for row in rows), 0)
            with self.assertRaises(FileExistsError):
                learn.evaluate_details(model, args)

    @torch.no_grad()
    def test_game_actor_on_simulated_movement(self):
        torch.set_num_threads(1)
        actor = Path(os.getenv("CADENCE_TEST_ACTOR", BUNDLED))
        model = learn.load_actor(actor)
        self.assertEqual(model.spec, (3, 448, 15))
        self.assertGreater(model.actor_size(), 1_000_000)
        samples = []
        # Sample all 100 course types through the approach, takeoff, landing
        # and stop. The policy drives its own input stream without an expert.
        for size, split in [(64, "validation"), (32, "challenge_validation"), (32, "cave_validation")]:
            with learn.simulator(learn.CLASSES, size, learn.EVAL_SEEDS[split],
                                 split, False, model.spec) as batch:
                for tick in range(105):
                    logits, _ = model(torch.from_numpy(batch.obs))
                    if tick % 7 == 0:
                        samples.append(np.column_stack((batch.obs, logits.numpy())))
                    batch.step(logits.argmax(-1).numpy())
        with TemporaryDirectory() as folder:
            copy = Path(folder) / "export.bin"
            with copy.open("wb") as stream:
                learn.write_actor(model, stream)
            self.assertEqual(learn.sha256_file(copy), learn.sha256_file(actor))
            path = Path(folder) / "observed.txt"
            np.savetxt(path, np.concatenate(samples), fmt="%.9g")
            subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx1g",
                            "-cp", str(learn.CLASSES), "baritone.pathing.neural.InferenceCheck",
                            str(actor), str(path)], check=True, timeout=240)


if __name__ == "__main__":
    unittest.main()
