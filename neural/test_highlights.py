"""The compact sampler must keep the real controller and its own ghost together."""

import base64
import gzip
import json
from pathlib import Path
import tempfile
import unittest

from .highlights import records, sampler, select
from .view import bundle


class HighlightsTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.game, self.sim, self.out = (self.root / (name+".html") for name in ("real", "sim", "best"))
        self.ghost = {"policy": "Stock Soprano", "ticks": [{"x": 1}, {"x": 2}]}
        self.race = dict(version=1, policy="Cadence-1 Distilled", ticks=[{"x": 1}], comparison=self.ghost,
                         course="widelane", label="Wide ridges", paired={"Prior": self.ghost},
                         scenes={"Prior": [[1, 2, 3]]}, alternatives=[self.ghost | {"policy": "Prior"}])
        self.simulated = self.race | dict(course="ICE_STEP", source="simulator", label="Brake on ice",
                                           policy="Flight Approach", comparison=self.ghost | dict(policy="Flight"))
        self.page(self.game, [self.race | dict(profile="Fast Mode"),
                              self.race | dict(course="other"), self.race], lazy=True)
        self.page(self.sim, [self.simulated], lazy=False)

    def page(self, name, data, lazy):
        files = []
        for i, item in enumerate(data):
            path = self.root / f"{i}.json"
            path.write_text(json.dumps(item))
            files.append(path)
        bundle(files, [], name, lazy=lazy)

    def test_short_selection(self):
        log = self.root / "progress.jsonl"
        log.write_text('{"step":1,"loss":2,"by_course":{"12":{}}}\n{"step":2,"loss":1}\n')
        sampler(self.game, self.sim, self.out, ["widelane"], ["Brake on ice"], [("Training", log)])
        real, sim = list(records(self.out))
        self.assertEqual(real["data"]["label"], "Minecraft · Wide ridges")
        self.assertEqual(sim["data"]["label"], "Simulator · Brake on ice")
        data = json.loads(gzip.decompress(base64.b64decode(real["compressed"])))
        self.assertEqual(data["comparison"], self.ghost)
        self.assertFalse({"scenes", "paired", "alternatives", "profile"} & data.keys())
        payload = self.out.read_text().partition('id="bundle">')[2].partition("</script>")[0]
        self.assertEqual(json.loads(payload)[-1]["data"], [dict(step=1,loss=2), dict(step=2,loss=1)])

    def test_sprint_races_have_their_own_control(self):
        normal = self.race
        sprint = normal | dict(profile="Sprint jumping", comparison=self.ghost | dict(policy="Soprano + sprint jumps"))
        self.page(self.game, [sprint,normal], lazy=True)
        ordinary, = select(self.game, ["widelane"], True)
        jumps, = select(self.game, ["widelane"], True, sprint=True)
        self.assertEqual(ordinary["comparison"]["policy"], "Stock Soprano")
        self.assertEqual(jumps["comparison"]["policy"], "Soprano + sprint jumps")
        self.page(self.game, [normal | dict(profile="Sprint jumping")], lazy=True)
        with self.assertRaisesRegex(ValueError, "Distilled"):
            select(self.game, ["widelane"], True, sprint=True)

    def test_before_after_keeps_the_earlier_control_and_terrain(self):
        label = "Earlier Cadence"
        old = self.ghost | dict(policy=label)
        control = self.ghost | dict(ticks=[{"x": 12}])
        data = self.race | dict(course="terraces", alternatives=[old, self.ghost | dict(policy="Full")],
                                scenes={label: [[4, 5, 6]], "Full": []}, paired={label: control, "Full": self.ghost})
        self.page(self.game, [data], lazy=True)
        saved, = select(self.game, ["terraces"], True)
        self.assertEqual(saved["comparison"], self.ghost)
        self.assertEqual(saved["alternatives"], [old])
        self.assertEqual(saved["paired"], {label: control})
        self.assertEqual(saved["scenes"], {label: [[4, 5, 6]]})
        self.page(self.game, [data | dict(paired={})], lazy=False)
        with self.assertRaisesRegex(ValueError, "matching stock"):
            select(self.game, ["terraces"], True)

    def test_order_and_established_gallery_format(self):
        content = self.game.read_text()
        self.game.write_text(content.replace("},\n{", "},{"))
        self.assertEqual([x["course"] for x in select(self.game, ["widelane", "other"], True)],
                         ["widelane", "other"])

    def test_no_mismatched_ghost_or_incomplete_collection(self):
        with self.assertRaisesRegex(ValueError, "Missing replays"):
            select(self.game, ["widelane", "postrun"], True)
        self.page(self.game, [self.race, self.race], lazy=True)
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            select(self.game, ["widelane"], True)
        self.page(self.game, [self.race | {"policy": "Cadence-1 Full"}], lazy=True)
        with self.assertRaisesRegex(ValueError, "Distilled"):
            select(self.game, ["widelane"], True)
