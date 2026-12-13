"""Every natural-route comparison starts from a private copy of the same block region."""

import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from .reference import benchmark
from .reference.terrain_worlds import EXPEDITION_SEED, LIVE, REGION, SEEDS, stage_region


class RegionTest(unittest.TestCase):
    def setUp(self):
        root = TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.root = Path(root.name)
        self.source = self.root / "worlds"
        self.server = self.root / "trial/server"
        self.seed = EXPEDITION_SEED

    def prepare(self, name, seed):
        folder = self.source / name / str(seed)
        (folder / REGION).parent.mkdir(parents=True, exist_ok=True)
        (folder / REGION).write_bytes(b"original terrain")
        (folder / "ready").write_text(f"26.4 {seed}\n")
        (folder / "world/players").mkdir()
        (folder / "world/players/location").write_bytes(b"ignore this")
        return folder

    def test_isolated_copy_and_receipt(self):
        folder = self.prepare("expedition", self.seed)
        expected = hashlib.sha256(b"original terrain").hexdigest()
        for group in ("expedition", "outside"):
            target = self.root / group / "server"
            self.assertEqual(stage_region(target, self.seed, group, self.source), expected)
            self.assertFalse((target / "world/players").exists())
            self.assertEqual((target / REGION).read_bytes(), b"original terrain")
            (target / REGION).write_bytes(b"changed during the run")
            self.assertEqual((folder / REGION).read_bytes(), b"original terrain")
            self.assertEqual((target.parent / "region.sha256").read_text(), f"{expected}  {self.seed}\n")
            with self.assertRaises(FileExistsError):
                stage_region(target, self.seed, group, self.source)

    def test_tied_to_seed_version_and_group(self):
        folder = self.prepare("expedition", self.seed)
        for seed, group in ((self.seed, "all"), (self.seed, "unseen"), (self.seed, "revisit"),
                            (self.seed, "circuits"), (self.seed + 1, "outside"), (26040101, "revisit")):
            with self.assertRaisesRegex(ValueError, "No matching region"):
                stage_region(self.server, seed, group, self.source)
        (folder / "ready").write_text(f"26.3 {self.seed}")
        with self.assertRaisesRegex(ValueError, "Generate"):
            stage_region(self.server, self.seed, "outside", self.source)
        self.assertFalse((self.server / REGION).exists())

    def test_fixed_caves_keep_their_own_seed(self):
        for seed in LIVE.values():
            self.assertTrue(all(seed not in seeds for seeds in SEEDS.values()))
        for group, split, seed in (("all", "development", LIVE["development"]),
                                   ("unseen", "unseen", LIVE["unseen"]),
                                   ("risers", "test", 26040302), ("revisit", "reserve", 26040501)):
            self.prepare(split, seed)
            stage_region(self.root / group / "server", seed, group, self.source)

    def test_rollup_rejects_mixed_worlds_with_the_same_seed(self):
        def trial(region):
            return (dict(model="FULL", model_sha256="a", jar_sha256="b", seed=str(self.seed),
                         region_sha256=region), [dict(course="grove")], [])

        for other in ("", "y" * 64):
            with patch.object(benchmark, "run_data", side_effect=[trial("a" * 64), trial(other)]):
                with self.assertRaisesRegex(ValueError, "starting terrain"):
                    benchmark.assemble(["one", "two"])
