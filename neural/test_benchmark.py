"""Real trial comparisons use paired controls, equal routes and raw timings."""

import unittest

from .reference.benchmark import category, quantiles, summarize


class BenchmarkTest(unittest.TestCase):
    def setUp(self):
        self.rows, self.times = [], []
        for actor in ("FULL", "DISTILLED"):
            for course in ("flat", "grotto", "slope"):
                for mode in ("off", "on"):
                    count = int(mode == "on")
                    row = dict(model=actor, preset="normal", mode=mode, course=course,
                               ticks=100-count*10, cadence_actions=count, result="success")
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
            self.assertEqual(groups[model, "off"]["common_ticks"], 200)
            self.assertEqual(groups[model, "on"]["decisions"], 3)
            self.assertEqual(groups[model, "off"]["decisions"], 0)
        self.assertEqual(category("grotto"), "caves")
        self.assertEqual(category("slope"), "unseen")

    def test_unsafe_comparisons(self):
        for rows in [self.rows[1:], self.rows[2:], self.rows + self.rows[:2],
                     self.rows[:-1] + [self.rows[-1] | {"mode": "off"}],
                     [self.rows[0] | {"cadence_actions": 1}] + self.rows[1:]]:
            with self.assertRaises(ValueError):
                list(summarize(rows, self.times))

    def test_percentiles(self):
        q = quantiles([{"actor_ns": value*1_000_000} for value in range(1, 101)], "actor")
        self.assertEqual(q, {"actor_p50": 50, "actor_p95": 95, "actor_p99": 99, "actor_over50": 50})


if __name__ == "__main__":
    unittest.main()
