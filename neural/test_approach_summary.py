"""Check the pairing and denominators of the real takeoff comparison."""

import unittest

from neural.reference.approaches import Run, summarize


class ApproachSummaryTest(unittest.TestCase):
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
