"""Check the pairing and denominators of the real takeoff comparison."""

from dataclasses import replace
import unittest

from neural.reference.approaches import Run, assisted, summarize


class ApproachSummaryTest(unittest.TestCase):
    def test_strides_can_only_add_landings_to_declines(self):
        common = (1., 2., .17, -.1)
        old = Run(common, "success", 8, True, True, 1, trajectory="abc")
        rejected = Run(common, "declined", 0, False, False, 0)
        first, second = (("covered", "W-2", "JUMP_I", 4, i) for i in range(2))
        before = {first: old, second: rejected}
        after = {first: old, second: replace(old, lead=3, preparation=2, first=False)}
        total, specific = assisted(after, before)
        for row in (total, specific):
            self.assertEqual((row["landed"], row["first"], row["one"], row["two"], row["gained"]),
                             (2, 1, 0, 1, 1))
        with self.assertRaisesRegex(ValueError, "original jump"):
            list(assisted({**after, first: replace(old, trajectory="changed")}, before))
        with self.assertRaisesRegex(ValueError, "same covered starts"):
            list(assisted({second: old}, before))

    def test_only_identical_pairs_enter_timing(self):
        def samples(*results):
            data = {}
            for i, ticks in enumerate(results):
                data["tunnel", "N-E-3", "JUMP_II", 2, i] = Run((i, 1, .14, .2),
                    "success" if ticks > 0 else "declined" if ticks == 0 else "failed", ticks, True, False, 3)
            return data
        old, new = samples(11, 0, 9, 0), samples(10, 15, 0, -1, 7)
        total, _, _ = summarize(new, old)
        self.assertEqual((total["starts"], total["landed"], total["failed"], total["declined"]), (5, 3, 1, 1))
        self.assertEqual((total["matched"], total["both"], total["gained"], total["lost"]), (4, 1, 1, 1))
        self.assertEqual((total["earlier_ticks"], total["current_ticks"]), (11, 10))
        with self.assertRaisesRegex(ValueError, "Missing previous start"):
            list(summarize(old, new))
        key = next(iter(old))
        new[key] = Run((0, 1, .14, .201), "success", 8, True, True, 3)
        with self.assertRaisesRegex(ValueError, "Different position or velocity"):
            list(summarize(new, old))


if __name__ == "__main__":
    unittest.main()
