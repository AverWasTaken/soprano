"""Small end-of-player-tick fixtures for the HP ownership report."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from .reference import benchmark, ownership


def tick(number, keys="", y=0, ground=True, contact=False, minor=False):
    return dict(tick=str(number), player_tick=str(600+number), keys=keys, x="0", y=str(y), z="0",
                ground=str(ground).lower(), horizontal=str(contact).lower(), minor=str(minor).lower())


class OwnershipTest(unittest.TestCase):
    def test_stationary_keys_and_command_alignment(self):
        samples = [tick(i, keys) for i, keys in enumerate(
            ["W", "W Sneak", "", "Jump", "Sneak", "S", "D A", "W Jump"])]
        commands, _ = benchmark.actions([
            "SOPRANO_COURSE_BEGIN course=flat mode=on",
            "CADENCE tick=1 action=LINE index=1 playerTick=600",
            "CADENCE tick=2 action=COAST index=1 playerTick=601",
            "CADENCE tick=3 action=FLIGHT index=1 playerTick=602",
            "CADENCE tick=4 action=edge-brake index=2 playerTick=604",
            "CADENCE tick=5 action=landing index=2 playerTick=605",
        ])
        self.assertEqual(ownership.ownership(samples, commands["flat", "on"]),
                         dict(active=5, direct=1, flight=1, recovery=2, unowned=1, unknown=0))

    def test_missing_evidence(self):
        samples = [tick(0), tick(1, "A")]
        for controls in (None, {702: "LINE"}):
            self.assertEqual(ownership.ownership(samples, controls)["unknown"], 1)
        for row in samples:
            del row["keys"], row["horizontal"], row["minor"]
            row["jump"] = "false"
        self.assertIsNone(ownership.ownership(samples, {})["active"])
        self.assertIsNone(ownership.landings(samples)["clean_ascents"])

    def test_contacts_before_clearance_and_signed_height(self):
        samples = [
            tick(0, contact=True), tick(1, "Jump", .42, False, True, True),
            tick(2, "W", .75, False, True), tick(3, "W", 1.2, False, True),
            tick(4, y=1, contact=True), tick(5, "Jump", 1.42, False),
            tick(6, "W", 1.75, False, True), tick(7, y=1.5),
            tick(8, "Jump", 1.92, False, True), tick(9, y=.5),
            tick(10, "Jump", .92, False, True),
        ]
        self.assertEqual(ownership.landings(samples),
                         dict(contacts=7, major_contacts=6, climb_contacts=2, major_climb_contacts=1,
                              ascents=2, clean_ascents=1, unfinished_jumps=1, jump_dy=.5))

    def test_one_block_drops_require_a_lower_landing(self):
        # Jump, run off, turn, interrupt a sprint, drop two, wade, unfinished.
        heights = (3, 3, 3.42, 2, 1.92, 1, 1, 1, .92, 0, -.4, -2, -2.3, -3, -3.2)
        samples = [tick(i, "W Jump" if i in (2, 4, 8) else "W", y,
                        i in (0, 1, 3, 5, 6, 7, 9, 11, 13)) | dict(
                            sprint="false" if i == 6 else "true", in_water="true" if i == 12 else "false")
                   for i,y in enumerate(heights)]
        self.assertEqual(ownership.downhill_counts(samples),
                         dict(down_steps=3, step_jumps=1, held_sprints=2))
        del samples[4]["sprint"]
        self.assertIsNone(ownership.downhill_counts(samples)["held_sprints"])

    def test_zero_actor_and_slow_control(self):
        result = ownership.timing([dict(actor_ns=a*1_000_000, control_ns=c*1_000_000)
                                   for a, c in [(0, 1), (0, 2), (50, 50), (70, 80)]])
        self.assertEqual([result[k] for k in ("actor_n", "actor_zero", "actor_p50", "actor_p95",
                                              "actor_p99", "actor_over50")], [2, 2, 50, 70, 70, 1])
        self.assertEqual([result[k] for k in ("control_n", "control_p50", "control_p99", "control_over50")],
                         [4, 2, 80, 1])

    def test_pairs_labels_and_no_path(self):
        with TemporaryDirectory() as folder:
            run = Path(folder)
            rows, samples, log = [], [], []
            for course in ("flat", "gap", "cancelgap"):
                for mode in ("on", "off"):
                    result = "no_path" if course == "gap" and mode == "off" else "success"
                    n = 2 if mode == "on" else 1
                    key = dict(course=course, mode=mode)
                    rows.append(key | dict(ticks=n, result=result, cadence_actions=int(mode == "on")))
                    log.append(f"SOPRANO_COURSE_BEGIN course={course} mode={mode}")
                    if mode == "on":
                        log.append("CADENCE tick=1 action=FLIGHT index=0 playerTick=600")
                    log.append("SOPRANO_COURSE_END")
                    for i in range(n+1):
                        samples.append(key | tick(i, "D" if i and result == "success" else "")
                                       | dict(result=result if i == n else ""))
            benchmark.write(run / "courses.tsv", rows)
            benchmark.write(run / "course-ticks.tsv", samples)
            (run / "gradle.log").write_text("\n".join(log))
            courses, summary = ownership.assemble([("candidate", run)])
            self.assertEqual(len(courses), 6)
            totals = {r["mode"]: r for r in summary if r["group"] == "all"}
            on = totals["on"]
            self.assertEqual((on["variant"], on["paired"], on["gain_ticks"]), ("candidate", 1, -1))
            self.assertEqual((on["owned"], on["active"], on["owned_pct"]), (3, 6, 50))
            self.assertIn("cancelled=1", on["results"])
            self.assertIn("no_path=1", totals["off"]["results"])
            self.assertIsNone(next(r for r in courses if r["result"] == "no_path")["owned_pct"])
            self.assertEqual(on["control_n"], 0)
