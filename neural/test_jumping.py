"""Check the change caused by enabling stock sprint jumps on the same finishes."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from .reference import jumping
from .reference.benchmark import write


class JumpSettingTest(unittest.TestCase):
    def setUp(self):
        self.rows = []
        for i, name in enumerate(("flat", "cave", "slab")):
            for j, setting in enumerate(jumping.ORDER):
                for mode in ("off", "on"):
                    values = dict.fromkeys(jumping.VALUES, 0)
                    ticks = 120-10*j if mode == "off" else 99
                    values.update(ticks=ticks, travel_ticks=ticks-10, sprint_jumps=j*3 if mode=="off" else 7)
                    self.rows.append(dict(course=name, preset=setting, mode=mode, run=setting, first="on",
                                          section="minecraft", group="tracks", result="success", **values))

    def test_timing_uses_the_same_finishes(self):
        self.rows[12]["result"] = "no_path"  # third route missing in Normal
        self.rows[10]["result"] = "miss"     # second missing in Fast only
        scores = {(r["pool"],r["preset"]):r for r in jumping.summarize(self.rows) if r["group"]=="Core courses"}
        self.assertEqual(scores["jump_setting","normal"]["common"], 2)
        jumps = scores["jump_setting","sprint"]
        self.assertEqual((jumps["attempts"],jumps["paired"],jumps["common"]), (3,3,2))
        self.assertEqual((jumps["off_sprint_jumps"],jumps["on_sprint_jumps"]), (6,14))
        self.assertEqual((jumps["off_ticks"],jumps["on_ticks"],jumps["saved"]), (220,198,22))
        self.assertEqual(scores["all_settings","normal"]["common"], 1)
        self.assertEqual(scores["all_settings","fast"]["off_success"], 2)
        self.assertEqual(scores["all_settings","fast"]["saved"], 1)

    def test_count_breakdown_keeps_the_same_timed_routes(self):
        self.rows[3]["sprint_jumps"] = 3
        self.rows[9]["sprint_jumps"] = 2
        self.rows[9]["ticks"] = 125
        row = next(r for r in jumping.summarize(self.rows) if r["group"] == "All travel courses"
                   and r["pool"] == "jump_setting" and r["preset"] == "sprint")
        self.assertEqual((row["fewer_jumps"], row["equal_jumps"], row["more_jumps"]), (1,1,1))
        self.assertEqual((row["fewer_saved"], row["equal_saved"], row["more_saved"]), (-15,11,11))
        self.assertEqual(row["saved"], 7)

    def test_full_comparison_without_optional_fast_field_runs(self):
        for row in self.rows:
            if row["course"] == "slab":
                row.update(section="field", group="outside")
        subset = [r for r in self.rows if r["section"] != "field" or r["preset"] != "fast"]
        groups = list(jumping.summarize(subset))
        self.assertEqual([(r["preset"], r["common"]) for r in groups if r["group"] == "All travel courses"],
                         [("normal",3),("sprint",3)])
        self.assertTrue(any(r["preset"] == "fast" and r["common"] == 2 for r in groups))

    def test_failures_and_stops_stay_visible(self):
        self.rows[0]["travel_ticks"] = None
        for r in jumping.summarize(self.rows):
            self.assertEqual((r["common"],r["timed"]), (3,2))
        for r in self.rows:
            if r["preset"]=="sprint" and r["mode"]=="off":
                r["result"]="timeout"
        for r in jumping.summarize(self.rows):
            self.assertEqual(r["common"],0)
            self.assertEqual(r["attempts"],3)

    def test_reject_wrong_order_and_partial_modes(self):
        for sample in (self.rows[1:], self.rows[:-2], self.rows+[self.rows[-1]],
                       self.rows[:3]+[dict(self.rows[3], first="off")]+self.rows[4:]):
            with self.assertRaises(ValueError):
                list(jumping.summarize(sample))

    def test_stops_never_enter_the_travel_group(self):
        for row in self.rows:
            if row["course"]=="slab":
                row["section"]="runways"
        for r in jumping.summarize(self.rows):
            if r["group"] in ("Tracks","Core courses"):
                self.assertEqual(r["attempts"], 2)
            if r["group"]=="Runways":
                self.assertEqual(r["attempts"], 1)

    def test_reject_wrong_starting_region(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            folders = (*jumping.SECTIONS, "sprint")
            for i, folder in enumerate(folders):
                path = root/folder
                path.mkdir()
                preset = "sprint" if folder=="sprint" else "normal"
                run = dict(run=folder, model="DISTILLED", jar_sha256="jar", model_sha256="weights",
                           seed="12", region_sha256="changed" if preset=="sprint" else "original",
                           preset=preset, first="on")
                write(path/"runs.tsv",[run])
                sample = self.rows[0] | dict(course="flat" if folder=="sprint" else "flat"+str(i),
                                              run=folder, preset=preset, model="DISTILLED", cadence_actions=0)
                if folder=="minecraft":
                    sample["course"]="flat"
                write(path/"courses.tsv",[sample])
            with self.assertRaisesRegex(ValueError,"starting blocks"):
                jumping.collect(root)
