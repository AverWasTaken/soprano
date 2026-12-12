"""Pair a committed guard action with the client's next state."""

import csv
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from .reference.forecast import matches, trials, summarize, preview_summary


class ForecastTest(unittest.TestCase):
    def setUp(self):
        root = TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.folder = Path(root.name)
        self.log = self.folder / "gradle.log"
        self.log.write_text("SOPRANO_COURSE_BEGIN course=ice mode=on tick=0\n"
                            "CADENCE tick=12 action=LEAP index=1 playerTick=91\n"
                            "CADENCE_FORECAST 91 1 3 2 0 0.1 0.4 false true 1 0 true false 360 true 0.1 true true\n"
                            "SOPRANO_COURSE_END course=ice mode=on tick=12\n")
        self.live = self.folder / "course-ticks.tsv"
        with self.live.open("w") as f:
            writer = csv.writer(f,delimiter="\t")
            writer.writerow("course mode tick player_tick x y z vx vy vz ground jump sprint keys yaw movement_speed".split())
            for i in (91,92):
                writer.writerow(["ice","on",i-80,i,1 if i==92 else 0,3 if i==92 else 2.58,2,0,.1,.4,
                                 "false" if i==92 else "true","true","true","W Jump",0,.13])

    def test_exact(self):
        rows = list(trials(self.folder))
        self.assertEqual(len(rows),1)
        self.assertEqual((rows[0]["tick"],rows[0]["yaw_error"]),("12",0))
        group = list(summarize(rows))[0]
        self.assertEqual((group["jumps"],group["changed_keys"],group["position_max"]),(1,0,0))
        self.assertTrue(matches(group))
        self.assertFalse(matches(group | {"sprint_error": 1}))

    def test_changes(self):
        self.live.write_text(self.live.read_text().replace("W Jump","S").replace("92\t1","92\t1.5"))
        total = next(summarize(list(trials(self.folder))))
        self.assertEqual(total["position_max"], .5)
        self.assertEqual(total["changed_keys"], 1)
        self.assertFalse(matches(total))

    def test_rendered_curve(self):
        rows = list(trials(self.folder))
        self.assertEqual(preview_summary(self.folder, rows), [])
        self.log.write_text(self.log.read_text().replace("CADENCE tick=",
                            "CADENCE_PROJECTION 91 0 2.58 2 1 3 2 1.3 3.2 2\nCADENCE tick="))
        totals = preview_summary(self.folder, rows)
        self.assertEqual([(r["group"],r["horizon"],r["maximum"]) for r in totals],
                         [("all",1,0.0),("ground",1,0.0)])
        self.log.write_text(self.log.read_text().replace("PROJECTION 91","PROJECTION 92"))
        with self.assertRaisesRegex(ValueError, "Missing displayed"):
            preview_summary(self.folder, rows)

    def test_unmatched(self):
        self.log.write_text(self.log.read_text().replace("playerTick=91","playerTick=92"))
        with self.assertRaisesRegex(ValueError, "exactly one"):
            list(trials(self.folder))


if __name__ == "__main__":
    unittest.main()
