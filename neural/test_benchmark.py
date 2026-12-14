"""Real trial comparisons use paired controls, equal routes and raw timings."""

import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from .reference.benchmark import actions, category, geometry, movement, quantiles, sprint_preset, summarize, wall_time


class BenchmarkTest(unittest.TestCase):
    def test_keep_field_suites_independent(self):
        for name, group in (("tornfield", "flanks"), ("eastbank", "flanks"), ("widelane", "detours"),
                            ("loneledge", "downhills"), ("dropturn", "downhills"),
                            ("beamshort", "beams"), ("beamwide", "beams"),
                            ("bendfirst", "elbows"), ("shelfwalk", "elbows"),
                            ("stepnear", "ascents"), ("riseleft", "ascents"), ("riseright", "ascents"),
                            ("crosshill", "outside"), ("postfinish", "parkour"),
                            ("pillars", "skyline"), ("hairpin", "skyline"), ("farmrow","village"),
                            ("highbank","foothills"), ("bluff","foothills"), ("railneo","neos"),
                            ("rightgrade","grades"), ("lowpass","grades"),
                            ("millrace","streams"), ("reedbed","streams"), ("floe","frost"), ("slick","frost"),
                            ("catwalk","circuits"), ("encore","circuits")):
            self.assertEqual(category(name), group)

    def setUp(self):
        self.rows, self.times = [], []
        for actor in ("FULL", "DISTILLED"):
            for course in ("flat", "grotto", "slope"):
                for mode in ("off", "on"):
                    count = int(mode == "on")
                    row = dict(model=actor, preset="normal", mode=mode, course=course,
                               ticks=100-count*10, cadence_actions=count, result="success",
                               motion_tick=4, travel_ticks=85-count*10, settle_ticks=12,
                               cadence_offset_max=1.5 if count else None, cadence_offset_over_one=count,
                               sprint_jumps=3, cadence_sprint_jumps=count, cadence_exit_actions=0, cadence_vetoes=0)
                    for key in ("stalls", "falls", "timeouts", "replans", "overshoots", "goal_exits",
                                "jumps", "sprint_ticks", "cadence_resumes", "cadence_yields"):
                        row[key] = 0
                    self.rows.append(row)
                self.times.append(dict(model=actor, preset="normal", course=course,
                                       actor_ns=1_000_000, control_ns=2_000_000))

    def test_paired_and_common(self):
        self.rows[2]["result"] = "timeout"
        results = list(summarize(self.rows, self.times))
        groups = {(r["model"], r["mode"]): r for r in results if r["group"] == "all"}
        self.assertEqual(groups["FULL", "off"]["paired_ticks"], 200)
        self.assertEqual(groups["DISTILLED", "off"]["paired_ticks"], 300)
        for model in ("FULL", "DISTILLED"):
            self.assertEqual(groups[model, "on"]["common_ticks"], 180)
            self.assertEqual(groups[model, "on"]["timed"], 2)
            self.assertEqual(groups[model, "on"]["before_motion_ticks"], 6)
            self.assertEqual(groups[model, "on"]["travel_ticks"], 150)
            self.assertEqual(groups[model, "on"]["settle_ticks"], 24)
            self.assertEqual(groups[model, "on"]["faster"], 2)
            self.assertEqual(groups[model, "on"]["median_saved_pct"], 10)
            self.assertEqual(groups[model, "off"]["common_ticks"], 200)
            self.assertEqual(groups[model, "on"]["decisions"], 3)
            self.assertEqual(groups[model, "on"]["cadence_sprint_jumps"], 3)
            self.assertEqual(groups[model, "on"]["cadence_offset_max"], 1.5)
            self.assertIsNone(groups[model, "off"]["cadence_offset_max"])
            self.assertEqual(groups[model, "off"]["decisions"], 0)
        self.assertEqual(category("grotto"), "caves")
        self.assertEqual(category("glacierwide"), "landings")
        self.assertEqual(category("turnleft"), "turns")
        self.assertEqual(category("slope"), "unseen")
        self.assertEqual(category("outcrop"), "expedition")

    def test_distinguish_planned_damage_from_falling_off_course(self):
        for row, reason in zip(self.rows[:6:2], ("damage", "miss", "no_path")):
            row["result"] = reason
        rows = [r for r in summarize(self.rows, self.times)
                if r["group"] == "all" and r["model"] == "FULL" and r["mode"] == "off"]
        self.assertEqual([(r["success"], r["falls"], r["damage"], r["miss"], r["no_path"], r["lava"])
                          for r in rows], [(0, 0, 1, 1, 1, 0)])

    def test_match_takeoff_to_live_command(self):
        key = ("grotto","on")
        inputs, vetoes = actions(["SOPRANO_COURSE_BEGIN course=grotto mode=on",
                                  "CADENCE tick=1 action=LEAP index=1 playerTick=7",
                                  "CADENCE veto t=2 action=COAST index=1",
                                  "CADENCE veto t=2 action=brake index=1",
                                  "CADENCE tick=2 action=landing index=1 playerTick=8",
                                  "SOPRANO_COURSE_END course=grotto mode=on"])
        self.assertEqual(vetoes[key], 1)
        first = dict(player_tick=7, ground="true", sprint="true", y=1, deviation="")
        hop = dict(first, player_tick=8, ground="false", y=1.2, keys="W Jump", deviation="1.3")
        rows = [first, hop, dict(first, player_tick=9, keys="", deviation="0.4"),
                dict(hop, player_tick=10, deviation="2.3")]
        self.assertEqual(movement(rows, inputs[key]),
                         dict(jumps=2, sprint_jumps=2, cadence_sprint_jumps=1, cadence_offset_max=1.3,
                              cadence_offset_over_one=1, cadence_exit_actions=1, cadence_last_action="landing",
                              ticks_since_cadence=1))
        self.assertIsNone(movement(rows, {})["ticks_since_cadence"])
        self.assertEqual(movement(rows[:3], inputs[key])["ticks_since_cadence"], 0)
        with self.assertRaisesRegex(ValueError, "No recorded"):
            movement(rows[:2], inputs[key])

    def test_elapsed_time_is_separate_from_ticks(self):
        self.assertIsNone(wall_time([{}])["elapsed_ms"])
        with self.assertRaisesRegex(ValueError, "client clock"):
            wall_time([{"elapsed_ns": n} for n in [0, 80, 50]])
        for r in self.rows:
            r.update(wall_time([dict(elapsed_ns=t*1_000_000) for t in (0, 50, 100, 180)]))
            self.assertEqual(r["max_tick_ms"], 80)
        self.rows[0]["elapsed_ms"] = None
        for r in summarize(self.rows, self.times):
            if r["group"] == "all":
                self.assertEqual(r["common"], 3)
                self.assertEqual((r["clocked"], r["elapsed_ms"], r["ticks_over_75ms"]), (2, 360, 2))

    def test_cancel_does_not_inflate_average_speed(self):
        self.rows[0]["travel_ticks"] = ""
        results = [r for r in summarize(self.rows, self.times) if r["group"] == "all"]
        for r in results:
            self.assertEqual((r["common"], r["timed"]), (3, 2))

    def test_shortcut_distance_includes_remaining_offset(self):
        samples = [dict(course="test", x=x, z=z, goal_x=4, goal_z=3, result="success")
                   for x, z in ((0, 0), (2, 1.5), (3.6, 2.7))]
        with TemporaryDirectory() as folder:
            path = Path(folder) / "scene.txt"
            self.assertIsNone(geometry(path, samples)["shortcut_blocks"])
            path.write_text("P 0 1 0\nP 4 1 0\nP 4 3 3\n")
            self.assertEqual(geometry(path, samples),
                             dict(horizontal_blocks=4.5, plan_blocks=7, shortcut_blocks=2))
            samples[-1]["result"] = "miss"
            self.assertIsNone(geometry(path, samples)["shortcut_blocks"])

    def test_unsafe_comparisons(self):
        for rows in [self.rows[1:], self.rows[2:], self.rows + self.rows[:2],
                     self.rows[:-1] + [self.rows[-1] | {"mode": "off"}],
                     [self.rows[0] | {"cadence_actions": 1}] + self.rows[1:]]:
            with self.assertRaises(ValueError):
                list(summarize(rows, self.times))

    def test_sprint_control_is_separate_from_fast_and_normal(self):
        rows = [dict(course="flat",mode=m) for m in ("on","off")]
        starts = ["SOPRANO_COURSE_BEGIN course=flat mode=" + row["mode"]
                  + " fastMode=false sprintJumping=true parkour=false sprintPreset=true "
                    "allowSprint=true diagonalJumps=true wallMs=11223" for row in rows]
        self.assertTrue(sprint_preset(starts, rows, "false"))
        self.assertFalse(sprint_preset([s.split(" sprintPreset")[0] for s in starts], rows, "false"))
        with self.assertRaises(ValueError):
            sprint_preset(starts, rows, "true")
        for key in ("sprintJumping","sprintPreset","allowSprint","diagonalJumps"):
            with self.assertRaises(ValueError):
                sprint_preset([starts[0], starts[1].replace(key+"=true",key+"=false")], rows, "false")
        with self.assertRaises(ValueError):
            sprint_preset(starts[:1], rows, "false")

    def test_percentiles(self):
        samples = [{"actor_ns": t, "control_ns": t+200000} for t in (0, 0, 3000000)]
        self.assertEqual(quantiles(samples, "actor")["actor_p50"], 3)
        self.assertEqual(quantiles(samples, "control")["control_p50"], 0.2)
        q = quantiles([{"actor_ns": value*1_000_000} for value in range(1, 101)], "actor")
        self.assertEqual(q, {"actor_p50": 50, "actor_p95": 95, "actor_p99": 99, "actor_over50": 50})


if __name__ == "__main__":
    unittest.main()
