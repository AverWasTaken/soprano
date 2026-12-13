"""Offline checks for the midair interaction recorder."""
import unittest

from neural.reference.airclicks import evaluate


class MidairClicks(unittest.TestCase):
    trial = dict(course="ledge", mode="on", result="success", falls="0", min_health="20")

    @staticmethod
    def interaction(action="FLIGHT", exit_plan="RELEASE"):
        return [
            f"CADENCE tick=1 action={action} jump=true exit={exit_plan} playerTick=31",
            "SOPRANO_COURSE_AIR_CLICK course=ledge mode=on playerTick=32",
            "[lab/INFO]: [STDOUT]: CADENCE landingBeforeInteraction playerTick=32",
            f"CADENCE tick=2 action={action} jump=false exit=RELEASE playerTick=32",
            "SOPRANO_COURSE_AIR_RELEASE course=ledge mode=on playerTick=33",
        ]

    def test_launch_or_required_continuation(self):
        for action, plan, label in [("FLIGHT", "RELEASE", "FLIGHT"), ("NEO", "RELEASE", "NEO"),
                                    ("LEAP", "CARRY", "CARRY"), ("BOUND", "CUSHION", "CUSHION")]:
            with self.subTest(label=label):
                counts, errors = evaluate(self.interaction(action, plan), [self.trial])
                self.assertEqual(counts, {label: 1})
                self.assertFalse(errors)

    def test_yield_or_missing_input_fails_even_when_the_player_recovers(self):
        for index in [2, 3]:
            lines = self.interaction("LEAP", "CARRY")
            del lines[index]
            _, errors = evaluate(lines, [self.trial])
            self.assertIn("lost CARRY controls", errors[0])

    def test_held_attack_is_a_bad_recording(self):
        with self.assertRaisesRegex(ValueError, "released exactly one tick"):
            evaluate(self.interaction()[:-1], [self.trial])
