"""Keep the physics gallery tied to the captured 26.4 player, including lost footing."""

import csv
import gzip
import json
import math
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from .view import physics


ROOT = Path(__file__).resolve().parent


class ReferenceTest(unittest.TestCase):
    def test_full_trajectories_and_measured_ice_inputs(self):
        with TemporaryDirectory() as folder:
            page = Path(folder) / "Physics.html"
            physics(page)
            payload = page.read_text().partition('id="bundle">')[2].partition("</script>")[0]
            gallery = [record["data"] for record in json.loads(payload)]
            with self.assertRaises(ValueError):
                physics(page)

        ice = {}
        rises = {}
        strafes = {}
        with gzip.open(ROOT / "reference/minecraft-26.4.tsv.gz", "rt") as recording:
            self.assertIn("Minecraft 26.4 LocalPlayer", next(recording))
            rows = csv.DictReader(recording, delimiter="\t")
            for trial in gallery:
                self.assertEqual(trial["source"], "reference")
                self.assertTrue(trial["boxes"])
                self.assertEqual(trial["ticks"][0]["action"], "Start")
                for i, tick in enumerate(trial["ticks"][1:]):
                    row = next(rows)
                    self.assertEqual((trial["course"], i), (row["trial"], int(row["tick"])))
                    for keys, field in ((["x", "y", "z"], "positionError"), (["vx", "vy", "vz"], "velocityError")):
                        error = math.dist([float(row[k]) for k in keys], [tick[k] for k in keys])
                        self.assertAlmostEqual(error, tick[field], delta=1e-15)
                        self.assertLessEqual(error, 1e-5)
                    if trial["course"].startswith("ice-rise-"):
                        rises.setdefault(trial["course"], []).append(row)
                    if trial["course"].startswith("rise-strafe-"):
                        strafes.setdefault(trial["course"], []).append(row)
                    for key in ("ground", "sprint"):
                        self.assertEqual(tick[key], row[key] == "true")
                if trial["course"].startswith("ice-stop-"):
                    ice[trial["course"]] = trial
            self.assertIsNone(next(rows, None))

        self.assertEqual(len(rises), 18)
        for rows in rises.values():
            action = rows[0]["trial"].rsplit("-", 1)[1]
            self.assertEqual(len(rows), 24)
            self.assertEqual(float(rows[-1]["y"]), 1.)
            self.assertEqual(rows[-1]["ground"], "true")
            self.assertEqual(sum(r["horizontal"] == "true" for r in rows), {"press": 2, "back": 1}.get(action, 0))

        self.assertEqual(len(strafes), 16)
        for name, rows in strafes.items():
            self.assertEqual(len(rows), 24)
            steer = int("-back-" in name)
            sign = 1 if name.endswith("-left") else -1
            self.assertEqual(int(rows[steer]["left"]), sign)
            self.assertEqual(rows[steer]["sprint"], "true")
            self.assertTrue(all(r["horizontal"] == "false" for r in rows))
            self.assertEqual((rows[8]["ground"], float(rows[8]["y"])), ("true", 1.))
            self.assertEqual((rows[-1]["ground"], float(rows[-1]["y"])), ("true", 1.))

        for label in "distilled medium baseline direct".split():
            endings, starts = {}, set()
            for action in ("brake", "press", "coast"):
                trial = ice[f"ice-stop-{label}-{action}"]
                first, last = trial["ticks"][0], trial["ticks"][-1]
                starts.add(tuple(first[k] for k in ("x", "z", "vx", "vz")))
                self.assertTrue(last["ground"])
                self.assertEqual(last["y"], -40 if action == "press" else 0)
                endings[action] = math.hypot(last["x"] - .5, last["z"] - 2.5)
            self.assertEqual(len(starts), 1)
            self.assertLessEqual(endings["brake"], .32)
            self.assertEqual(endings["coast"] <= .32, label == "distilled")

        for action in ("coast", "brake", "align"):
            last = ice[f"ice-stop-offset-{action}"]["ticks"][-1]
            self.assertEqual(last["y"], 0)
            self.assertEqual(math.hypot(last["x"] - .5, last["z"] - 2.5) <= .32, action == "align")
        self.assertEqual(ice["ice-stop-offset-press"]["ticks"][-1]["y"], -40)
        for action in ("coast", "brake", "align", "twice"):
            last = ice[f"ice-stop-roof-{action}"]["ticks"][-1]
            self.assertEqual(last["y"], 0)
            self.assertEqual(math.hypot(last["x"] - .5, last["z"] - 2.5) <= .32, action == "twice")
        self.assertEqual(ice["ice-stop-roof-press"]["ticks"][-1]["y"], -40)
        self.assertAlmostEqual(ice["ice-stop-runout-coast"]["ticks"][-1]["z"], 3.006789, places=5)
        self.assertTrue(2 <= ice["ice-stop-runout-brake"]["ticks"][-1]["z"] < 3)


if __name__ == "__main__":
    unittest.main()
