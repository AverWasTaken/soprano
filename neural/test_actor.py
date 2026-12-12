"""Cross-check Java actor decisions against PyTorch on reachable simulator states."""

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
    def test_game_actor_on_simulated_movement(self):
        torch.set_num_threads(1)
        model = learn.load_actor(BUNDLED)
        self.assertEqual(model.spec, (3, 448, 15))
        self.assertEqual(model.hidden, 2048)
        self.assertEqual(learn.export(model), BUNDLED.read_bytes())
        samples = []
        # Sample all 64 course types through the approach, takeoff, landing
        # and stop. The policy drives its own input stream without an expert.
        with learn.simulator(learn.CLASSES, 64, learn.EVAL_SEEDS["validation"],
                             "validation", False, model.spec) as batch:
            for tick in range(105):
                logits, _ = model(torch.from_numpy(batch.obs))
                if tick % 7 == 0:
                    samples.append(np.column_stack((batch.obs, logits.numpy())))
                batch.step(logits.argmax(-1).numpy())
        with TemporaryDirectory() as folder:
            path = Path(folder) / "observed.txt"
            np.savetxt(path, np.concatenate(samples), fmt="%.9g")
            subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx256m",
                            "-cp", str(learn.CLASSES), "baritone.pathing.neural.InferenceCheck",
                            str(BUNDLED), str(path)], check=True, timeout=60)


if __name__ == "__main__":
    unittest.main()
