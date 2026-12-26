"""Check that equal finish counts cannot mask a different missed start."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from neural.reference.strides import COLUMNS, compare


class StrideTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.old = Path(tmp.name) / "old"
        self.new = Path(tmp.name) / "new"
        for root in (self.old, self.new):
            root.mkdir()
            (root / "actors.sha256").write_text("flight\napproach\n" + ("walking\n" if root == self.new else ""))
            for mode in ("combo", "mouse"):
                path = root / f"held-{mode}-sample.tsv"
                path.write_text("kind\tmaps\tfinished\tlandings\tunsolved\tcontacts\tfalls\n"
                                "ALL\t3\t2\t2\t1\t0\t0\n")
                path.with_suffix(".log").write_text(f"JUMP lane={1 if root == self.old else 2} leg=1/1\n")

    def test_gains_do_not_hide_losses(self):
        rows = list(compare(self.old, self.new, ["sample"]))
        self.assertEqual(len(rows), 4)
        for record in rows:
            values = dict(zip(COLUMNS, record))
            self.assertEqual((values["gained"], values["lost"]), (1, 1))

    def test_incomplete_refusals(self):
        (self.new / "held-combo-sample.log").write_text("")
        with self.assertRaisesRegex(ValueError, "declined jumps"):
            list(compare(self.old, self.new, ["sample"]))

    def test_different_models(self):
        (self.old / "actors.sha256").write_text("flight\nother\n")
        with self.assertRaisesRegex(ValueError, "same Flight"):
            list(compare(self.old, self.new, ["sample"]))
