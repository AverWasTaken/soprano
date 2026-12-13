"""Keep the split-screen clip aligned with the two recorded game attempts."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from .reference.film import pairs, captions, timestamp


class FilmTest(unittest.TestCase):
    def setUp(self):
        scratch = TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name)
        (self.root/"ffmpeg.log").write_text("Input #0, x11grab, from ':1.0':\n  Duration: N/A, start: 1234567890.50, bitrate: 1\n")
        (self.root/"gradle.log").write_text(
            "SOPRANO_COURSE_BEGIN course=flat mode=on tick=0 playerTick=62 model=BUNDLED fastMode=true wallMs=1234567891800\n"
            "SOPRANO_COURSE_BEGIN course=flat mode=off tick=0 playerTick=99 model=BUNDLED fastMode=true wallMs=1234567893600\n")
        self.ticks = self.root / "course-ticks.tsv"
        self.ticks.write_text("course\tmode\tresult\ttick\telapsed_ns\n"
                              "flat\ton\tsuccess\t20\t1013000000\nflat\toff\tmiss\t27\t1350000000\n")

    def test_clocks_and_outcomes(self):
        flat = pairs(self.root)["flat"]
        self.assertAlmostEqual(flat["on"].start,1.3,places=5)
        self.assertAlmostEqual(flat["off"].start,3.1,places=5)
        self.assertEqual(flat["on"].seconds,1.013)
        script = captions(1,"Sprint",[flat["off"],flat["on"]],40)
        self.assertIn("Soprano Fast",script)
        self.assertIn("miss  /  27 ticks",script)
        self.assertIn("20 ticks",script)
        self.assertIn("0:00:01.30,0:00:04.00",script)
        self.assertEqual(timestamp(659),"0:01:05.90")

    def test_solo_records_only_cadence_at_capture_width(self):
        script = captions(1, "Catwalk", [pairs(self.root)["flat"]["on"]], 30)
        self.assertIn("PlayResY: 840", script)
        self.assertIn(r"\pos(1258,810)", script)
        self.assertIn("Cadence-1", script)
        self.assertIn("20 ticks", script)
        self.assertNotIn("Soprano Fast", script)
        self.assertNotIn("27 ticks", script)

    def test_chase_keeps_the_same_clock_at_twenty_frames_per_second(self):
        player = pairs(self.root)["flat"]["off"]
        self.assertEqual(timestamp(1318,20), timestamp(659))
        self.assertEqual(timestamp(1319,20), "0:01:05.95")
        script = captions(1, "Chase", [player], 81, fps=20)
        self.assertIn("0:00:01.65,0:00:04.05", script)

    def test_missing_pair(self):
        self.ticks.write_text("\n".join(self.ticks.read_text().splitlines()[:2]))
        with self.assertRaisesRegex(ValueError,"Missing paired"):
            pairs(self.root)

    def test_inconsistent_time(self):
        self.ticks.write_text(self.ticks.read_text().replace("1013000000","3000000000"))
        with self.assertRaisesRegex(ValueError,"alignment"):
            pairs(self.root)


if __name__ == "__main__":
    unittest.main()
