"""Pair the optional launch search with the real headless server, including episode resets."""

import csv
import io
import json
import os
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

import numpy as np
import torch

from . import learn
from .test_environment import CLASSES, includes_caves


class LaunchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        torch.set_num_threads(1)

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def actor(self):
        torch.manual_seed(217)
        net = learn.Network((3, 448, 15), 32, 1)
        with torch.no_grad():
            net.actor.bias[12] += 4  # Start by preferring LINE even at steps.
        return net

    def test_timing_loss_preserves_unchanged_scores(self):
        args = learn.parse_args(["train", "--out", str(self.root), "--steps", "32"])
        target = torch.tensor([[1.2, .4, -.5], [1.5, 1.3, -.1]])
        output = target.detach().clone().requires_grad_()
        loss = learn.timing_loss(output, target, torch.tensor([[0., 0.], [1., .8]]), args)
        loss.backward()
        torch.testing.assert_close(output.grad[0], torch.zeros(3), atol=1e-6, rtol=0)
        self.assertLess(output.grad[1, 1].item(), 0)
        self.assertGreater(output.grad[1, 0].item(), 0)

    @unittest.skipUnless(includes_caves(), "Need a cave training bundle")
    def test_returned_action_belongs_to_previous_observation(self):
        n = 96
        settings = (CLASSES, n, 18497, "mixed_caves", False)
        with patch.dict(os.environ, CADENCE_SIM_THREADS="2"), \
                learn.simulator(*settings, lookahead=True) as assisted, \
                learn.simulator(*settings, runways=True) as replay:
            improved = resets = 0
            for tick in range(95):
                # Vary the proposal by lane and tick. COAST and WALK never go to search.
                proposals = np.full(n, 12, dtype=np.uint8)
                proposals[::2] = (tick + np.arange(n//2)) % 2
                control = np.full(n, 255, dtype=np.uint8)
                if tick % 5 == 3:
                    control[1::2] = 2  # Student disagrees with demonstration.
                assisted.step(np.stack((proposals, control)))
                np.testing.assert_array_equal(assisted.labels[::2], proposals[::2])
                changed = assisted.labels != proposals
                np.testing.assert_array_equal(changed, assisted.rewards > 0)
                improved += changed.sum()
                resets += (assisted.codes != 0).sum()
                replay.step(np.where(control == 255, assisted.labels, control))
                np.testing.assert_array_equal(assisted.obs, replay.obs)
                np.testing.assert_array_equal(assisted.codes, replay.codes)
            self.assertGreater(improved, 0)
            self.assertGreater(resets, 0)
        with self.assertRaises(ValueError):
            with learn.simulator(CLASSES, n, 18497, "cave_test", False, lookahead=True):
                self.fail("Evaluation cannot ask for corrections")

    def test_runways_are_teacher_free_and_lengths_are_disjoint(self):
        net = self.actor()
        for split, remainder in (("runway_validation", 1), ("runway_test", 2)):
            path = self.root / f"{split}.tsv"
            args = learn.parse_args(["eval", "--model", "unused", "--classpath", CLASSES, "--split", split,
                                     "--eval-episodes", "32", "--details", str(path)])
            stats = learn.evaluate_details(net, args)
            self.assertEqual(stats["episodes"], 32)
            self.assertEqual(len(stats["by_course"]), 16)
            with path.open() as f:
                rows = list(csv.DictReader(f, delimiter="\t"))
            self.assertEqual({int(float(r["route_length"]))%3 for r in rows}, {remainder})
            self.assertTrue(all(0 <= int(r["checkpoint_ticks"]) <= int(r["ticks"]) for r in rows))
            self.assertTrue(any(int(r["checkpoint_ticks"]) > 0 for r in rows))

    @unittest.skipUnless(includes_caves(), "Need a cave training bundle")
    def test_checkpoints_preserve_lookahead_training(self):
        path = self.root / "actor.bin"
        path.write_bytes(learn.export(self.actor()))
        options = ["--classpath", CLASSES, "--batch", "64", "--rollout", "8", "--minibatch", "256",
                   "--epochs", "1", "--seed", "71", "--hidden", "32", "--blocks", "1",
                   "--distill", str(path), "--init-actor", str(path), "--lookahead",
                   "--curriculum", "mixed_caves", "--eval-episodes", "24", "--eval-every", "4096",
                   "--pretrain-steps", "2048", "--explore", ".02"]
        direct, part = self.root / "direct", self.root / "resume"
        with redirect_stdout(io.StringIO()):
            learn.main(["train", "--out", str(direct), "--steps", "8192", *options])
            learn.main(["train", "--out", str(part), "--steps", "4096", *options])
            learn.main(["resume", "--out", str(part), "--steps", "8192", "--classpath", CLASSES])
        self.assertEqual((part / "latest.bin").read_bytes(), (direct / "latest.bin").read_bytes())
        rows = [json.loads(line) for line in (part / "progress.jsonl").read_text().splitlines()]
        self.assertEqual({r["phase"] for r in rows}, {"lookahead_expert", "lookahead_dagger"})
        self.assertGreater(sum(r["changed_labels"] for r in rows), 0)
        self.assertNotEqual((part / "latest.bin").read_bytes(), path.read_bytes())
