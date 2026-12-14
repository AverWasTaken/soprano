"""The downhill comparison must detect different starting geometry."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from .reference import downhills


class DownhillTest(unittest.TestCase):
    def test_route_and_recorded_terrain_match(self):
        scene = "P 0.5 20.0 -1.5\nP 0.5 19.0 -0.5\nB 0 18 -1 1 19 0 STONE\n"
        with TemporaryDirectory() as tmp, patch.object(downhills, "COURSES", ["hill"]):
            root = Path(tmp)
            (root / "scenes").mkdir()
            for mode in ("off", "on"):
                path = root / f"scenes/hill-{mode}.txt"
                path.write_text(scene)
            expected = downhills.scene_digest(root)
            path.write_text(scene + "B 9 18 -1 10 19 0 STONE\n")
            self.assertEqual(expected, downhills.scene_digest(root))
            path.write_text(scene.replace("STONE", "ICE"))
            self.assertNotEqual(expected, downhills.scene_digest(root))
            path.write_text(scene + "B -3 22 -5 -2 23 -4 STONE\n")
            self.assertNotEqual(expected, downhills.scene_digest(root))
            path.write_text(scene.replace("0.5 19.0", "1.5 19.0"))
            self.assertNotEqual(expected, downhills.scene_digest(root))

    def test_read_the_one_block_landing_at_takeoff_and_touchdown(self):
        samples = [dict(course="terraces", mode="on", ground=str(ground).lower(), in_water="false",
                        keys=keys, sprint="true", jump=str("Jump" in keys).lower(), x=str(x), y=str(y), z="0")
                   for x, y, keys, ground in [(0, 1, "W", True), (.47, 1.42, "W Jump", False),
                                              (.76, .1, "W", False), (1.04, 0, "W", True)]]
        with patch.object(downhills.benchmark, "read", return_value=samples):
            event, = downhills.events(Path("unused"), "revised")
        self.assertEqual(event["opening_speed"], .47)
        self.assertEqual(event["landing_speed"], .28)
        self.assertEqual((event["leave"], event["land"], event["sprint_jump"]), (1, 3, 1))
