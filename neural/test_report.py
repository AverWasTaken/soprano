"""The results page must refer to the actor and recorded controls actually measured."""

import json
import re
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from .report import ACTORS, BENCHMARKS, records, render, seven_way
from .reference.benchmark import read, write, summarize
from .test_compare import write as write_lanes


class ReportTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.file = self.root / "matched.tsv"
        self.page = self.root / "report.html"
        runs, courses, sim = [], [], []
        for name in ("BASELINE", "DISTILLED"):
            runs.append(dict(jar_sha256="release", parameters=32, model_sha256=name, model=name))
            sim.append(dict(model=name.title(), actor_sha256=name, group="Caves", attempts=10,
                            success=9, common=9, common_ticks=450, stalls=1, jumps=9, overshoot_gt_half=0,
                            falls=0, off_course=0, timeouts=1))
            for mode in ("on", "off"):
                courses.append(dict(preset="normal", course="test</script>", group="tracks", model=name,
                    mode=mode, ticks=50 if mode=="on" else 60, travel_ticks=40, settle_ticks=9,
                    elapsed_ms=2440, ticks_over_75ms=1, motion_tick=2, result="success", stalls=0, falls=0,
                    timeouts=0, jumps=1, sprint_ticks=24, overshoots=0, goal_exits=0, replans=0,
                    sprint_jumps=1, cadence_sprint_jumps=int(mode=="on"), cadence_vetoes=0, cadence_exit_actions=0,
                    cadence_offset_over_one=0, cadence_offset_max=.7 if mode=="on" else None,
                    cadence_actions=24 if mode=="on" else 0, cadence_resumes=0, cadence_yields=0, shortcut_blocks=.4,
                    cadence_last_action="SPRINT" if mode=="on" else None, ticks_since_cadence=12 if mode=="on" else None))
        write(self.root / "runs.tsv", runs)
        write(self.root / "courses.tsv", courses)
        write(self.root / "summary.tsv", list(summarize(courses, [])))
        write(self.file, sim)

    def test_embedded_records(self):
        render(self.root, self.file, self.page)
        page = self.page.read_text()
        self.assertNotIn("test</script>", page)
        ids = re.findall(r'<[^>]+\bid="([^"]+)"', page)
        self.assertEqual(len(set(ids)), len(ids), "Tables for different tests must have distinct IDs")
        data = json.loads(page.partition('id="scores">')[2].partition('</script>')[0])
        self.assertEqual(len(data["courses"]), 2)
        self.assertEqual(data["courses"][0]["on"]["cadence_sprint_jumps"], 1)
        self.assertEqual(data["courses"][0]["on"]["since"], 12)
        self.assertEqual(data["courses"][0]["on"]["last"], "SPRINT")
        self.assertIsNone(data["courses"][0]["off"]["since"])
        self.assertIsNone(data["courses"][0]["off"]["cadence_offset_max"])
        self.assertEqual(data["modes"]["normal"]["all"]["Distilled"]["off"]["common_ticks"], 60)
        for key in ("falls", "damage", "no_path", "miss", "timeouts", "lava"):
            self.assertEqual(data["modes"]["normal"]["all"]["Distilled"]["on"][key], 0)
        self.assertEqual(data["modes"]["sim"]["Caves"]["Baseline"]["on"]["timeouts"], 1)
        self.assertEqual(records(self.root, self.file, True)["courses"], [])
        with self.assertRaisesRegex(ValueError, "new HTML"):
            render(self.root, self.file, self.page)

    def test_compare_models_when_stock_cannot_path_to_a_landing(self):
        template = read(self.root / "courses.tsv")
        trials = []
        for name in ("postrun", "postmix", "postfinish", "flat"):
            for original in template:
                row = dict(original, group="tracks" if name == "flat" else "parkour", course=name, elapsed_ms=2450)
                if row["mode"] == "off" and name != "flat":
                    row.update(result="no_path", ticks=2, travel_ticks=None, elapsed_ms=101)
                if row["model"] == "BASELINE" and row["mode"] == "on":
                    if name == "postrun":
                        row.update(ticks=56, travel_ticks=44)
                    elif name == "postmix":
                        row.update(ticks=49, travel_ticks=None, elapsed_ms=None)
                    elif name == "postfinish":
                        row.update(result="fall", falls=1, ticks=15)
                trials.append(row)
        (self.root / "courses.tsv").unlink()
        (self.root / "summary.tsv").unlink()
        write(self.root / "courses.tsv", trials)
        write(self.root / "summary.tsv", list(summarize(trials, [])))
        for inline in (True, False):
            modes = records(self.root, self.file, inline)["modes"]["normal"]
            self.assertEqual(modes["all"]["Distilled"]["on"]["common"], 1)
            self.assertEqual(modes["all"]["Distilled"]["on"]["shared"]["common"], 3)
            student = modes["parkour"]["Distilled"]["on"]
            self.assertEqual((student["success"], student["common"]), (3, 0))
            models = student["shared"]
            self.assertEqual((models["common"], models["common_ticks"]), (2, 100))
            self.assertEqual((models["timed"], models["travel_ticks"]), (1, 40))
            self.assertEqual((models["clocked"], models["elapsed_ms"]), (1, 2450))
            self.assertEqual(models["record"]["Baseline"], dict(faster=1, slower=1, ties=0))
            self.assertEqual(modes["parkour"]["Baseline"]["on"]["shared"]["common_ticks"], 105)

    def test_compare_rejects_unmatched_models_even_in_the_small_chart(self):
        trials = read(self.root / "courses.tsv")
        for trial in trials:
            if trial["model"] == "BASELINE":
                trial["course"] = "other"
        (self.root / "courses.tsv").unlink()
        write(self.root / "courses.tsv", trials)
        with self.assertRaisesRegex(ValueError, "Different courses"):
            records(self.root, self.file, True)

    def test_stress_tests_use_separate_denominators_and_identical_weights(self):
        import shutil
        separate = self.root / "extra"
        separate.mkdir()
        for name in ("runs", "summary"):
            shutil.copy(self.root / f"{name}.tsv", separate)
        trials = read(self.root / "courses.tsv")
        for t in trials:
            t.update(active=24, direct=13, flight=8, recovery=1, unowned=2, unknown=0,
                     contacts=2, climb_contacts=1, clean_ascents=2, ascents=3,
                     down_steps=5, step_jumps=2, held_sprints=4)
        write(separate / "courses.tsv", trials)
        data = records(self.root, self.file, False, runways=separate, interactions=separate, landings=separate, field=separate,
                       risers=separate)
        self.assertIn("tracks", data["modes"]["field"])
        self.assertEqual(data["courses"][-1]["on"]["flight"], 8)
        self.assertEqual(data["courses"][-1]["on"]["clean_ascents"], 2)
        self.assertEqual(data["courses"][-1]["on"]["held_sprints"], 4)
        for mode in ("normal", "runways", "interactions", "landings", "field", "risers"):
            self.assertEqual(data["modes"][mode]["all"]["Distilled"]["on"]["attempts"], 1)
            self.assertEqual(sum(c["preset"] == mode for c in data["courses"]), 2)
        path = separate / "runs.tsv"
        path.write_text(path.read_text().replace("release", "different"))
        with self.assertRaisesRegex(ValueError, "Different jar or models"):
            records(self.root, self.file, True, runways=separate)

    def test_single_file_preserves_both_pages_and_escapes_names(self):
        import base64
        import gzip
        from .view import bundle
        for name in ("Simulator", "Minecraft"):
            path = self.root / f"{name}.json"
            path.write_text(json.dumps(dict(version=1, ticks=[{}], course="test</script>")))
            bundle(path, None, path.with_suffix(".html"))
        render(self.root, self.file, self.page, embed=self.root)
        document = self.page.read_text()
        for name in ("Simulator", "Minecraft"):
            raw = document.split(f'id="{name}" type="application/octet-stream">')[1].split("</script>")[0]
            self.assertEqual(gzip.decompress(base64.b64decode(raw)), (self.root / f"{name}.html").read_bytes())
        self.assertNotIn("test</script>", document)
        path = self.root / "Minecraft.html"
        path.write_text(path.read_text().replace(r"\u003c", "<"))
        with self.assertRaisesRegex(ValueError, "Rebuild Minecraft"):
            render(self.root, self.file, self.root / "modified.html", embed=self.root)

    def test_takeoff_full_matches_the_file_and_route_name(self):
        for path in ("runs.tsv", "courses.tsv", "summary.tsv", "matched.tsv"):
            file = self.root / path
            file.write_text(file.read_text().replace("DISTILLED", "TAKEOFF_FULL").replace("Distilled", "Takeoff-Full"))
        data = records(self.root, self.file, False)
        self.assertEqual(data["weights"]["Takeoff-Full"], "TAKEOFF_FULL")
        self.assertEqual(data["modes"]["normal"]["all"]["Takeoff-Full"]["on"]["success"], 1)
        self.assertEqual(data["courses"][1]["model"], "Takeoff-Full")

    def test_optional_physics_replays_use_the_same_viewer(self):
        import base64
        import gzip
        from .view import bundle
        data = self.root / "record.json"
        data.write_text(json.dumps(dict(version=1, ticks=[{}], source="reference")))
        for name in ("Simulator", "Minecraft"):
            bundle(data, None, self.root / f"{name}.html")
        with self.assertRaisesRegex(ValueError, "Physics.html"):
            render(self.root, self.file, self.page, embed=self.root, physics=True)
        gallery = self.root / "Physics.html"
        bundle(data, None, gallery)
        render(self.root, self.file, self.page, embed=self.root, physics=True)
        document = self.page.read_text()
        raw = document.split('id="Physics" type="application/octet-stream">')[1].split("</script>")[0]
        self.assertEqual(gzip.decompress(base64.b64decode(raw)), gallery.read_bytes())
        self.assertIn('"physics":true', document)

    def test_wrong_model(self):
        self.file.write_text(self.file.read_text().replace("DISTILLED", "OTHER"))
        with self.assertRaisesRegex(ValueError, "different Distilled"):
            records(self.root, self.file, True)

    def test_unpaired_recording(self):
        path = self.root / "courses.tsv"
        path.write_text("\n".join(path.read_text().splitlines()[:-1]))
        with self.assertRaisesRegex(ValueError, "Missing trial"):
            records(self.root, self.file, False)

    def test_seven_way_uses_one_intersection_and_preserves_checkpoint_times(self):
        target = self.root / "seven.tsv"
        for suffix, (group, split) in BENCHMARKS.items():
            for name in ACTORS:
                path = self.root / f"{name}-{suffix}.tsv"
                missed = name == "Direct"
                write_lanes(path, [{}, {"outcome": "fall" if missed else "success"}], runway=suffix == "runway")
                meta = dict(split=split, seed=123, episodes=2, simulator_sha256="sim", actor_sha256=name,
                            success=.5 if missed else 1, length_mean=24, falls=int(missed), timeouts=0, off_course=0)
                path.with_suffix(".json").write_text(json.dumps(meta))
        seven_way(self.root, target)
        self.assertTrue(all(line == line.rstrip() for line in target.read_text().splitlines()))
        rows = read(target)
        self.assertEqual(len(rows), 28)
        for row in rows:
            self.assertEqual(row["common"], "1")
            self.assertEqual(row["common_ticks"], "24")
            if row["split"] == "runway_test":
                self.assertEqual(row["common_checkpoint_ticks"], "13")
                self.assertEqual(row["common_remaining_ticks"], "11")
            else:
                self.assertEqual(row["common_checkpoint_ticks"], "")
        for path in self.root.glob("*-std.json"):
            path.write_text(path.read_text().replace('"sim"', '"another"'))
        with self.assertRaisesRegex(ValueError, "one simulator"):
            seven_way(self.root, self.root / "bad.tsv")


if __name__ == "__main__":
    unittest.main()
