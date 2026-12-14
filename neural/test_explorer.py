"""Run the portable simulator exactly as an extracted kit, with no game classpath."""

import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import zipfile

from .pack import jar_bytes


ROOT = Path(__file__).resolve().parent.parent
BUNDLED = ROOT / "src/main/resources/assets/soprano/cadence/Cadence-1.bin"


class ExplorerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        folder = tempfile.TemporaryDirectory(prefix="Cadence Lab ")
        cls.addClassCleanup(folder.cleanup)
        cls.home = Path(folder.name)
        cls.jar = cls.home / "Cadence-1-Lab.jar"
        cls.jar.write_bytes(jar_bytes(desktop=True))
        models = cls.home / "baritone/cadence"
        models.mkdir(parents=True)
        shutil.copyfile(BUNDLED, models / "Cadence-1-Distilled.bin")
        cls.java = ["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-Djava.awt.headless=true"]

    def launch(self, *args, fail=False):
        result = subprocess.run([*self.java, "-jar", self.jar, *args], timeout=30, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, cwd=self.home)
        self.assertEqual(result.returncode != 0, fail, result.stdout[:380])
        return result.stdout

    def watch(self, *args):
        path = self.home / (self._testMethodName + ".html")
        try:
            self.launch(*args, path)
            text = path.read_text()
            data = text.partition('id="bundle">')[2].partition('</script>')[0]
            return json.loads(data)[0]["data"]
        finally:
            path.unlink(missing_ok=True)

    def test_portable_manifest_and_help(self):
        with zipfile.ZipFile(self.jar) as jar:
            self.assertIn("viewer.html", jar.namelist())
            self.assertTrue(all(not n.endswith(".bin") and not n.startswith("net/minecraft/") for n in jar.namelist()))
        self.assertIn("cave_reserve", self.launch())

    def test_standalone_lane_matches_recorder(self):
        data = self.watch("lane", "cave_audit", "7023", "Distilled", "Script")
        target = self.home / "original.json"
        subprocess.run([*self.java, "-cp", self.jar, "baritone.pathing.neural.Lab",
                        "replay", "baritone/cadence/Cadence-1-Distilled.bin", "auto", target,
                        "7023", "cave_audit"], timeout=30, check=True, stdout=subprocess.DEVNULL, cwd=self.home)
        original = json.loads(target.read_bytes())
        for key in ("boxes", "outcome", "ticks", "profile", "route", "seed"):
            self.assertEqual(data[key], original[key], key)
        self.assertEqual(data["comparison"]["route"], data["route"])
        self.assertEqual(data["comparison"]["policy"], "Scripted expert")
        self.assertEqual(data["outcome"], "fall")
        self.assertTrue(any(t.get("guard") == "REJECT" for t in data["ticks"]))

    def test_adjustable_runway(self):
        for floor, kit, roof, elevation in (("soul_sand", "soul_speed_iii", "open", -.125),
                                             ("blue_ice", "normal", "open", 0),
                                             ("stone", "speed_ii", "tunnel", 0),
                                             ("honey", "hungry", "open", -.0625)):
            data = self.watch("runway", floor, kit, "25", roof, "Distilled", "None")
            self.assertEqual(data["profile"], kit.upper())
            self.assertEqual(data["route"][-1], [.5, elevation, 25.5])
            self.assertNotIn("comparison", data)
            self.assertIn(floor.upper(), {b[-1] for b in data["boxes"]})
            self.assertEqual(any(b[1] == 2 for b in data["boxes"]), roof == "tunnel")
            if kit == "hungry":
                self.assertFalse(any(t["sprint"] for t in data["ticks"]))

    def test_starter_lab_reads_distilled_from_the_game_jar(self):
        args = ("lane", "cave_reserve", "740", "Distilled", "Script")
        expected = self.watch(*args)
        loose = self.home/"baritone/cadence/Cadence-1-Distilled.bin"
        hidden = loose.rename(self.home/"held.bin")
        self.addCleanup(hidden.rename, loose)
        mods = self.home/"mods"
        mods.mkdir(exist_ok=True)
        jar = mods/"soprano-starter.jar"
        self.addCleanup(jar.unlink, missing_ok=True)
        with zipfile.ZipFile(jar, "x") as game:
            game.write(hidden, "assets/soprano/cadence/Cadence-1.bin")
        self.assertEqual(self.watch(*args), expected)
        self.assertFalse(loose.exists())
        self.launch(*args[:3], "Full", "Script", "missing.html", fail=True)

    def test_parkour_and_ghost_from_packaged_models(self):
        mods = self.home/"mods"
        mods.mkdir(exist_ok=True)
        # A copy of the ordinary mod cannot supply the jump networks.
        older = mods/"soprano-previous.jar"
        self.addCleanup(older.unlink, missing_ok=True)
        with zipfile.ZipFile(older, "x") as other:
            other.writestr("fabric.mod.json", "{}")
        jar = mods/"soprano-test.jar"
        self.addCleanup(jar.unlink, missing_ok=True)
        with zipfile.ZipFile(jar, "x") as game:
            for name in ("Flight", "Approach"):
                actor = BUNDLED.with_name(f"Cadence-1-{name}.bin")
                game.write(actor, "assets/soprano/cadence/"+actor.name)
        for layout, number, surface in (("fence_line", "0", "FENCE"), ("pane_run", "1", "PANE"),
                                        ("ice_rail", "8", "BLUE_ICE")):
            with self.subTest(layout=layout):
                race = self.watch("parkour", layout, "normal", number, "Flight", "Search")
                self.assertEqual(race["policy"], "Flight")
                self.assertEqual(race["split"], "parkour")
                self.assertEqual(race["comparison"]["policy"], "Search")
                self.assertEqual(race["route"], race["comparison"]["route"])
                self.assertEqual(race["comparison"]["ticks"][0], race["ticks"][0])
                self.assertEqual(race["ticks"][0]["vx"], 0)
                self.assertEqual(race["ticks"][0]["vz"], 0)
                self.assertGreaterEqual(len(race["route"]), 5)
                kinds = {box[-1] for box in race["boxes"]}
                if layout == "ice_rail":
                    self.assertTrue(kinds & {"BLUE_ICE", "PACKED_ICE"})
                    self.assertTrue(kinds & {"WALL", "PANE", "FENCE"})
                else:
                    self.assertIn(surface, kinds)
                self.assertEqual(race["outcome"], "success")
                self.assertTrue(any("Jump" in tick["action"] for tick in race["ticks"]))
                self.assertTrue(any("preview" in tick for tick in race["ticks"]))
                self.assertTrue(all(t["ground"] for t in race["ticks"][-3:]))

    def test_parkour_without_game_or_weights(self):
        args = ("parkour", "fence_bends", "speed_ii", "5", "Search", "Fixed")
        trial = self.watch(*args)
        self.assertEqual(trial, self.watch(*args))
        self.assertNotEqual(trial["route"], self.watch(*args[:3], "6", *args[4:])["route"])
        self.assertEqual(trial["comparison"]["policy"], "Fixed")
        self.assertIn("Speed II", trial["course"])
        self.launch(*args[:4], "Flight", "None", "bad.html", fail=True)
        self.launch(*args[:4], "Distilled", "None", "bad.html", fail=True)
        self.launch(*args[:3], "-1", "Search", "Fixed", "bad.html", fail=True)
        self.assertFalse((self.home/"bad.html").exists())

    def test_reject_invalid_lane_and_keep_existing_file(self):
        out = self.home / "existing.html"
        out.write_text("kept")
        self.launch("lane", "test", "0", "Distilled", "None", out, fail=True)
        self.assertEqual(out.read_text(), "kept")
        self.launch("lane", "train", "0", "Distilled", "None", "bad.html", fail=True)
        self.launch("lane", "test", "-1", "Distilled", "None", "bad.html", fail=True)
        self.launch("lane", "test", "0", "Full", "None", "bad.html", fail=True)
        self.assertFalse((self.home / "bad.html").exists())


if __name__ == "__main__":
    unittest.main()
