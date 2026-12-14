"""Small CPU tests. The subprocess fixture deliberately needs neither Java nor torch."""

import hashlib
import io
import json
from pathlib import Path
import signal
import struct
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch


def fixture(size, seed, split, mode, offset=0):
    size, seed = int(size), int(seed)
    assert split == "train" or mode == "policy"
    out = sys.stdout.buffer
    out.write(struct.pack("<4i", 0x534E4231, 7, 3, 2))
    course = [(i + int(offset)) % 2 for i in range(size)]
    labels = [(i + int(offset) + seed) % 2 for i in range(size)]
    age, rewards, codes = [[0] * size for _ in range(3)]
    while True:
        for i in range(size):
            label = labels[i] if mode == "teacher" else -1
            out.write(struct.pack("<7f", 2 * labels[i] - 1, age[i], course[i],
                                  label, rewards[i], codes[i], course[i] + 10))
        out.flush()
        actions = sys.stdin.buffer.read(size)
        if not actions:
            break
        assert len(actions) == size and max(actions) < 2
        for i, action in enumerate(actions):
            age[i] += 1
            correct = action == labels[i]
            rewards[i] = 1 if correct else -1
            codes[i] = int(age[i] > course[i]) if correct else 2
            if codes[i]:
                age[i] = 0
                course[i] ^= 1
                labels[i] ^= 1


if __name__ == "__main__" and sys.argv[1:2] == ["fixture"]:
    fixture(*sys.argv[2:])
    sys.exit()

import numpy as np
import torch

if __package__:
    from . import learn
else:
    import learn


def command(classpath, *args):
    return [sys.executable, "-B", __file__, "fixture", *map(str, args)]


class TrainingTest(unittest.TestCase):
    def setUp(self):
        torch.set_num_threads(1)
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.object(learn, "java_command", command))
        for sig in (signal.SIGINT, signal.SIGTERM):
            self.addCleanup(signal.signal, sig, signal.getsignal(sig))
        self.enterContext(redirect_stdout(io.StringIO()))

    def test_train_resume(self):
        full, split = self.root / "full", self.root / "split"
        common = ("--batch 8 --hidden 16 --rollout 4 --epochs 2 --minibatch 16 "
                  "--lr 0.01 --pretrain-steps 256 --ppo-start 512 --teacher-mix 0.25 "
                  "--eval-every 256 --eval-episodes 8 --seed 42").split()
        for path, steps in ((full, 1024), (split, 768)):
            learn.main(["train", "--out", str(path), "--steps", str(steps), *common])
        with (split / "progress.jsonl").open("a") as f:
            f.write('{"step":800}\n{"step":832')  # Interrupted after the checkpoint.
        learn.main(["resume", "--out", str(split), "--steps", "1024"])
        self.assertEqual((full / "latest.bin").read_bytes(), (split / "latest.bin").read_bytes())
        rows = [json.loads(s) for s in (split / "progress.jsonl").read_text().splitlines()]
        self.assertEqual([r["step"] for r in rows], list(range(32, 1025, 32)))
        self.assertEqual({r["phase"] for r in rows}, {"expert", "dagger", "ppo"})
        self.assertTrue(all(r["sps"] > 0 and np.isfinite(r["loss"]) for r in rows))
        self.assertEqual(rows[-1]["env_seed"], 42 + 768)
        self.assertEqual(rows[-1]["success"], 1.0)
        self.assertEqual(rows[-1]["best_step"], 256)
        best = torch.load(split / "best.pt", weights_only=True)
        self.assertEqual(best["step"], 256)
        self.assertEqual(learn.main(["eval", "--model", str(split / "best.bin"),
                                     "--split", "test", "--min-success", "1"]), 0)

    def test_teacher_mix_and_reset(self):
        model = learn.Network((7, 3, 2), 8)
        for p in model.parameters():
            p.data.zero_()  # Always choose action 0.
        args = learn.parse_args(["train", "--out", str(self.root), "--steps", "16",
                                 "--eval-episodes", "4"])
        for mix in (0, 1):
            args.teacher_mix = mix
            with learn.simulator("", 4, 1, "train", True) as env:
                _, labels, _ = learn.collect(env, model, "dagger", 1, args)
                self.assertEqual(labels.tolist(), [1, 0, 1, 0])
                self.assertEqual(env.rewards.tolist(), [2 * mix - 1, 1] * 2)
        result = learn.evaluate(model, args, "validation", lambda: False)
        self.assertEqual(result["success"], 0.5)
        self.assertEqual(result["return_mean"], 0.5)
        self.assertEqual(result["by_course"]["10"]["falls"], 2)
        self.assertEqual(result["failures"], [
            dict(lane=i, course=10, ticks=1, result="fall") for i in (0, 2)])
        self.assertEqual(result["by_course"]["11"]["length_mean"], 2)
        path = self.root / "zero.bin"
        path.write_bytes(learn.export(model))
        self.assertEqual(learn.main(["eval", "--model", str(path), "--min-success", "0.75"]), 1)

    def test_ppo_stops_at_terminal(self):
        model = learn.Network((7, 3, 2), 8)
        with torch.no_grad():
            for p in model.parameters():
                p.zero_()
            model.actor.bias[0] = 1000  # Force action zero.
            model.value.bias[0] = 5
        args = learn.parse_args(["train", "--out", str(self.root), "--steps", "4"])
        with learn.simulator("", 2, 1, "train", False) as env:
            _, _, (_, _, targets) = learn.collect(env, model, "ppo", 2, args)
        # Lane 0 falls then starts over. Lane 1 needs both ticks to succeed.
        expected = [-1, 1 + 0.99 * (5 + 0.95 * (1 - 5)), 1 + 0.99 * 5, 1]
        np.testing.assert_allclose(targets.numpy(), expected, atol=1e-6)

    def test_anchored_ppo_resume(self):
        full, split = self.root / "all", self.root / "part"
        common = ("--batch 8 --hidden 16 --rollout 4 --minibatch 16 --explore 0.1 "
                  "--pretrain-steps 64 --ppo-start 128 --ppo-lr 0.00005 --ppo-anchor 0.25 "
                  "--eval-every 64 --eval-episodes 8 --seed 12").split()
        for path, steps in ((full, 256), (split, 192)):
            learn.main(["train", "--out", str(path), "--steps", str(steps), *common])
        learn.main(["resume", "--out", str(split), "--steps", "256"])
        self.assertEqual((full / "latest.bin").read_bytes(), (split / "latest.bin").read_bytes())
        saved = torch.load(split / "latest.pt", weights_only=True)
        self.assertIsNotNone(saved["anchor"])
        self.assertEqual(saved["optimizer"]["param_groups"][0]["lr"], 0.00005)

    def test_chunked_eval(self):
        model = learn.Network((7, 3, 2), 8)
        for p in model.parameters():
            p.data.zero_()
        args = learn.parse_args(["eval", "--model", "fixture", "--eval-episodes", "2010"])
        result = learn.evaluate(model, args, "validation", lambda: False)
        self.assertEqual(result["success"], 0.5)
        self.assertEqual(result["by_course"]["10"]["episodes"], 1005)
        self.assertEqual(len(result["failures"]), 32)

    def test_export_and_verify(self):
        model = learn.Network((7, 3, 2), 8)
        path, samples = self.root / "actor.bin", self.root / "samples.txt"
        data = learn.export(model)
        path.write_bytes(data)
        self.assertEqual(struct.unpack_from(">5i", data), (0x534E4D31, 7, 3, 8, 2))
        self.assertEqual(hashlib.sha256(data[:-32]).digest(), data[-32:])
        learn.main(["verify", "--model", str(path), "--out", str(samples)])
        rows = np.loadtxt(samples, dtype=np.float32)
        self.assertEqual(rows.shape, (16, 5))
        x = rows[:, :3]
        expected = model(torch.from_numpy(x))[0].detach().numpy()
        np.testing.assert_allclose(rows[:, 3:], expected, atol=1e-6)
        weights = np.frombuffer(data[20:-32], ">f4")
        for width, output in ((3, 8), (8, 8), (8, 2)):
            count = width * output
            x = x @ weights[:count].reshape(output, width).T + weights[count:count + output]
            weights = weights[count + output:]
            if output == 8:
                x = np.tanh(x)
        self.assertEqual(len(weights), 0)
        np.testing.assert_allclose(x, expected, atol=1e-6)
        path.write_bytes(data[:-1] + bytes([data[-1] ^ 1]))
        with self.assertRaisesRegex(ValueError, "checksum"):
            learn.load_actor(path)

    def test_residual_export(self):
        model = learn.Network((7, 3, 2), 16, 3)
        path = self.root / "teacher.bin"
        data = learn.export(model)
        path.write_bytes(data)
        self.assertEqual(struct.unpack_from(">6i", data), (0x534E4D32, 7, 3, 16, 2, 3))
        self.assertEqual(learn.export(learn.load_actor(path)), data)
        self.assertEqual(len(data), 56 + 4 * model.actor_size())
        x = torch.randn(19, 3)
        ref = x.numpy()
        weights = np.frombuffer(data[24:-32], ">f4")

        def affine(values, width):
            nonlocal weights
            n = width * values.shape[1]
            matrix = weights[:n].reshape(width, -1)
            bias = weights[n:n+width]
            weights = weights[n+width:]
            return values @ matrix.T + bias

        ref = np.tanh(affine(ref, 16))
        for _ in range(3):
            ref = ref + 0.5 * np.tanh(affine(np.tanh(affine(ref, 16)), 16))
        np.testing.assert_allclose(affine(ref, 2), model(x)[0].detach().numpy(), atol=1e-6)
        self.assertEqual(len(weights), 0)
        path.write_bytes(data + b"trailing data")
        with self.assertRaises(ValueError):
            learn.load_actor(path)

    def test_distill_and_resume(self):
        teacher = self.root / "large.bin"
        teacher.write_bytes(learn.export(learn.Network((7, 3, 2), 32, 2)))
        full, part = self.root / "full", self.root / "part"
        common = ("--batch 8 --hidden 8 --blocks 1 --rollout 4 --epochs 2 --minibatch 16 "
                  "--lr 0.003 --warmup-steps 128 --pretrain-steps 128 --teacher-mix 0.1 "
                  "--explore 0.1 --eval-every 128 --eval-episodes 8 --seed 12 --keep-actors").split()
        for path, steps in ((full, 512), (part, 256)):
            learn.main(["train", "--out", str(path), "--steps", str(steps), "--distill", str(teacher), *common])
        teacher.unlink()  # Only the run directory is needed to resume.
        first = (part / "candidates/128.bin").read_bytes()
        learn.main(["resume", "--out", str(part), "--steps", "512"])
        self.assertEqual((full / "latest.bin").read_bytes(), (part / "latest.bin").read_bytes())
        self.assertEqual(first, (part / "candidates/128.bin").read_bytes())
        self.assertEqual((part / "latest.bin").read_bytes(), (part / "candidates/512.bin").read_bytes())
        self.assertEqual(len(list((part / "candidates").iterdir())), 4)
        rows = [json.loads(s) for s in (part / "progress.jsonl").read_text().splitlines()]
        self.assertEqual({r["phase"] for r in rows}, {"distill_expert", "distill_dagger"})
        self.assertLess(rows[0]["lr"], rows[-1]["lr"])
        self.assertNotEqual((part / "latest.bin").read_bytes(), (part / "teacher.bin").read_bytes())
        (part / "teacher.bin").write_bytes((part / "latest.bin").read_bytes())
        with self.assertRaisesRegex(ValueError, "teacher changed"):
            learn.main(["resume", "--out", str(part), "--steps", "768"])

    def test_distillation_targets_and_no_scripted_labels(self):
        model = learn.Network((7, 3, 2), 8)
        teacher = learn.Network(model.spec, 16, 2)
        args = learn.parse_args(["train", "--out", str(self.root), "--steps", "24"])
        with learn.simulator("", 8, 1, "train", False) as env:
            x, y, _ = learn.distill_rollout(env, model, teacher, "dagger", 3, args)
        torch.testing.assert_close(y, teacher(x)[0])
        self.assertEqual(len(y), 24)
        self.assertFalse(y.requires_grad)
        with learn.simulator("", 8, 1, "train", True) as env:
            with self.assertRaisesRegex(ValueError, "scripted"):
                learn.distill_rollout(env, model, teacher, "expert", 3, args)

    def test_stop_after_rollout(self):
        update = learn.update

        def stop_during_update(*args):
            self.assertTrue(callable(signal.getsignal(signal.SIGTERM)))
            signal.raise_signal(signal.SIGTERM)
            return update(*args)

        with patch.object(learn, "update", stop_during_update):
            learn.main(["train", "--out", str(self.root), "--steps", "512",
                        "--batch", "8", "--rollout", "4", "--seed", "123"])
        saved = torch.load(self.root / "latest.pt", weights_only=True)
        self.assertEqual(saved["step"], 32)
        self.assertFalse((self.root / "best.bin").exists())
        self.assertEqual(saved["next_env_seed"], 123 + 32)


if __name__ == "__main__":
    unittest.main()
