"""The practice save must match the four live 26.4 test lanes."""

import json
from pathlib import Path
import re
from tempfile import TemporaryDirectory
import unittest

from .reference import practice


class PracticeWorldTest(unittest.TestCase):
    def test_every_finish_matches_the_chat_destination(self):
        lanes = practice.lanes()
        functions = dict(practice.functions())
        build = set(practice.build_commands())
        self.assertEqual(len(lanes), 4)
        for i, (name, x) in enumerate(zip(lanes, practice.CENTERS), 1):
            self.assertIn(f"setblock {x} 279 362 lime_concrete", build)
            self.assertIn(f"tp @s {x+.5} 280 306.5 0 10", functions[f"start{i}"])
            self.assertIn(f"#goto {x} 280 362", functions[f"select{i}"][1])
            self.assertGreater(len(lanes[name]), 60)
            for (dx, dy, dz), material in lanes[name].items():
                if material == "stone_slab":
                    material += "[type=bottom]"
                self.assertIn(f"setblock {x+dx} {280+dy} {306+dz} {material}", build)
            self.assertIn(f"scoreboard players operation @s cd_pb{i} < @s cd_time", functions[f"finish{i}"])

    def test_only_the_timer_goes_in_the_save(self):
        with TemporaryDirectory() as folder:
            world = Path(folder)
            pack = world / "datapacks/cadence"
            builder = practice.write_pack(pack)
            self.assertIn("setworldspawn", builder.read_text())
            builder.unlink()
            for item in ("session.lock", "server.properties", "players/data/sample.dat", "level.dat"):
                path = world / item
                path.parent.mkdir(exist_ok=True, parents=True)
                path.touch()
            names = [member for _, member in practice.world_files(world)]
            self.assertIn(practice.NAME + "/level.dat", names)
            self.assertFalse(any(re.search(r"player|lock|properties|build.mcfunction", name) and
                                 not name.endswith("/player.mcfunction") for name in names))
            for path in pack.rglob("*.mcfunction"):
                text = path.read_text()
                self.assertNotRegex(text, r"\b(fill|setblock|kill|give|clear)\b")
                for line in text.splitlines():
                    if line.startswith("tellraw @s "):
                        json.loads(line.removeprefix("tellraw @s "))
                    for called in re.findall(r"function cadence:(\w+)", line):
                        self.assertTrue((path.parent / (called+".mcfunction")).is_file())
            self.assertEqual(json.loads((pack/"pack.mcmeta").read_text())["pack"]["max_format"], 129)

    def test_rejects_an_out_of_bounds_or_unrecognized_placement(self):
        with TemporaryDirectory() as folder:
            maps = Path(folder) / "lanes.txt"
            for text in ["catwalk packed_ice 0 -1 99", "encore minecraft:stone 1 -1 4", "skylift oak_fence 2 0 4 0 0 4"]:
                maps.write_text(practice.MAPS.read_text()+"\n"+text+"\n")
                with self.assertRaises(ValueError):
                    practice.lanes(maps)


if __name__ == "__main__":
    unittest.main()
