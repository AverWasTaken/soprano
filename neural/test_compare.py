"""Do not credit a model for finishing fewer of the slow routes."""

import csv
import gzip
import json
from pathlib import Path
import tempfile
import unittest

from .compare import checked_comparison, compare
from .selection import rank, SPLITS


def write(path, samples, *, runway=False):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "wt", newline="") as stream:
        row = dict(lane=0, course="CAVERN", outcome="success", jumps=1, sprint_ticks=12, ticks=24,
                   collision_ticks=1, stalls=0, overshoot=0, max_deviation=1, travelled=11, route_length=13)
        if runway:
            row.update(course="PACKED", route_length=28, checkpoint_ticks=13)
        writer = csv.DictWriter(stream, fieldnames=row, delimiter="\t")
        writer.writeheader()
        for i, sample in enumerate(samples):
            writer.writerow(row | {"lane": i} | sample)


class ComparisonTest(unittest.TestCase):
    def test_matched_speeds(self):
        with tempfile.TemporaryDirectory() as directory:
            a, b, c = (Path(directory) / name for name in ("a.tsv", "b.tsv.gz", "c.tsv"))
            write(a, [{}, {"outcome": "fall"}, {"course": "LOW_ARCHES", "ticks": 80}])
            write(b, [{"ticks": 20}, {"ticks": 9}, {"course": "LOW_ARCHES", "ticks": 110}])
            write(c, [{"ticks": 17}, {"ticks": 99}, {"course": "LOW_ARCHES", "outcome": "timeout"}])
            rows = list(compare({"a": a, "b": b, "c": c}))
            self.assertEqual([r["common_ticks"] for r in rows[:3]], [24, 20, 17])
            self.assertEqual([r["success"] for r in rows[:3]], [2, 3, 2])
            self.assertEqual([r["mean_blocks_saved"] for r in rows[:3]], [2, 2, 2])
            self.assertEqual((rows[0]["falls"], rows[2]["timeouts"]), (1, 1))
            self.assertEqual([r["mean_common_ticks"] for r in rows[-3:]], ["", "", ""])

    def test_mismatched_lanes(self):
        with tempfile.TemporaryDirectory() as directory:
            a, b = (Path(directory) / name for name in ("a.tsv", "b.tsv"))
            write(a, [{}, {}])
            for bad in [[{}], [{}, {"lane": 0}], [{}, {"course": "PIT"}], [{}, {"route_length": 23}]]:
                write(b, bad)
                with self.assertRaises(ValueError):
                    list(compare({"a": a, "b": b}))

    def test_checked_comparison_matches_the_experiment(self):
        with tempfile.TemporaryDirectory() as directory:
            a, b = (Path(directory) / name for name in ("a.tsv", "b.tsv.gz"))
            meta = dict(split="cave_test", seed=42, episodes=2, simulator_sha256="sim",
                        success=0.5, length_mean=24.0, falls=1, timeouts=0, off_course=0)
            for name, path in [("a", a), ("b", b)]:
                write(path, [{}, {"outcome": "fall"}])
                report = path.parent / (name + ".json")
                report.write_text(json.dumps(meta | dict(actor_sha256=name)))
            models = dict(a=a, b=b)
            rows = list(checked_comparison(models))
            self.assertEqual([r["actor_sha256"] for r in rows[:2]], ["a", "b"])
            for bad in [dict(seed=69), dict(split="test"), dict(simulator_sha256="other"),
                        dict(falls=0), dict(length_mean=12.0), dict(success=1.0)]:
                report.write_text(json.dumps(meta | dict(actor_sha256="b") | bad))
                with self.assertRaises(ValueError):
                    list(checked_comparison(models))

    def test_approach_times_cover_the_same_finishes(self):
        with tempfile.TemporaryDirectory() as directory:
            runs = {name: Path(directory) / name for name in ("safe", "fast")}
            for name, stem in runs.items():
                for tag, split in (SPLITS | {"runway":"runway_validation"}).items():
                    runway = tag == "runway"
                    samples = [{}] if not runway else [{}, {}]
                    if runway and name=="fast":
                        samples = [dict(ticks=18,checkpoint_ticks=6),dict(outcome="fall",checkpoint_ticks=0)]
                    write(Path(f"{stem}-{tag}.tsv"), samples, runway=runway)
                    meta = dict(split=split,seed=410078 if runway else 372091,simulator_sha256="sim",
                                actor_sha256=name,episodes=len(samples))
                    Path(f"{stem}-{tag}.json").write_text(json.dumps(meta))
            safe, fast = rank(runs, runways=True)
            self.assertEqual((safe["candidate"], safe["success"], fast["falls"]), ("safe",5,1))
            self.assertEqual((safe["runway_common"], safe["runway_checkpoint_ticks"]), (1,13))
            self.assertEqual((fast["runway_checkpoint_ticks"], fast["runway_remaining_ticks"]), (6,12))
            for invalid in ({"split":"runway_test"}, {"seed":42}, {"simulator_sha256":"other"}):
                Path(f"{stem}-runway.json").write_text(json.dumps(meta | invalid))
                with self.assertRaises(ValueError):
                    rank(runs, runways=True)

    def test_selection_uses_validation_and_prioritizes_finishing(self):
        with tempfile.TemporaryDirectory() as directory:
            runs = {name: Path(directory) / name for name in ("slow", "quick", "miss")}
            for name, path in runs.items():
                for tag, split in SPLITS.items():
                    samples = [{}, {"ticks": {"slow": 90, "quick": 21, "miss": 5}[name]}]
                    if name == "miss" and tag == "cave":
                        samples[1]["outcome"] = "fall"
                    write(Path(f"{path}-{tag}.tsv"), samples)
                    meta = dict(split=split, seed=372091, episodes=2, actor_sha256=name, simulator_sha256="a")
                    Path(f"{path}-{tag}.json").write_text(json.dumps(meta))
            scores = rank(runs)
            self.assertEqual([r["candidate"] for r in scores], ["quick", "slow", "miss"])
            self.assertEqual(scores[2]["falls"], 1)
            self.assertEqual(scores[0]["common_ticks"], 24*3+21*2)
            source = Path(f"{runs['miss']}-cave.json")
            for bad in [dict(seed=1), dict(split="cave_test"), dict(simulator_sha256="b"),
                        dict(actor_sha256="slow"), dict(episodes=900)]:
                source.write_text(json.dumps(meta | bad))
                with self.assertRaises(ValueError):
                    rank(runs)


if __name__ == "__main__":
    unittest.main()
