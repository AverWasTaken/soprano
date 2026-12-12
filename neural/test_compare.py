"""Do not credit a model for finishing fewer of the slow routes."""

import csv
import gzip
from pathlib import Path
import tempfile
import unittest

from .compare import compare


def write(path, samples):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "wt", newline="") as stream:
        row = dict(lane=0, course="CAVERN", outcome="success", jumps=1, sprint_ticks=12, ticks=24,
                   collision_ticks=1, stalls=0, overshoot=0, max_deviation=1, travelled=11, route_length=13)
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


if __name__ == "__main__":
    unittest.main()
