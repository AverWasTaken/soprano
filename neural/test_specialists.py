"""Cross-check the specialist actors packaged with every Cadence-1 controller."""

import contextlib
import io
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest

import numpy as np
import torch

from neural import demo, flight, learn, lines
from neural.test_environment import JAVA, PREFIX


ASSETS = Path(__file__).resolve().parents[1] / "src/main/resources/assets/soprano/cadence"
JUMP = ASSETS/"Cadence-1-Flight.bin"
LINE = ASSETS/"Cadence-1-Line.bin"
NEO = ASSETS/"Cadence-1-Neo.bin"
CORNER = ASSETS/"Cadence-1-Corner.bin"


def run(main, *args):
    return subprocess.check_output([JAVA[0], "-Dflight.audit=true", *JAVA[1:], PREFIX+main, *map(str, args)],
                                   timeout=45, text=True)


def ice_turns(*args):
    return subprocess.check_output([JAVA[0], "-Dcorners.ice=true", *JAVA[1:], PREFIX+"CornerLab", *map(str, args)],
                                   timeout=45, text=True)


class SpecialistTest(unittest.TestCase):
    def setUp(self):
        torch.set_num_threads(1)
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.tmp = Path(tmp.name)

    @torch.no_grad()
    def check_actor(self, main, path, data, spec):
        net = learn.load_actor(path)
        self.assertEqual(net.spec, spec)
        self.assertEqual(learn.export(net), path.read_bytes())
        obs = data[:128]
        predictions = torch.cat((obs, net(obs)[0]), 1).numpy()
        file = self.tmp/(main+".txt")
        np.savetxt(file, predictions, fmt="%.9g")
        self.assertIn("128 ", run(main, "verify", path, file))

    def test_parkour_rollouts_and_export(self):
        run("FlightLab", "check", ASSETS/"Cadence-1.bin", JUMP, LINE)
        seed = flight.SEEDS["val"]
        directory = self.tmp/"jumps"
        run("FlightLab", "sample", directory, seed, 44, 2)
        with contextlib.redirect_stdout(io.StringIO()):
            x, y = flight.data(directory, "cpu")
        self.assertTrue(torch.isfinite(y).any(1).all())
        self.check_actor("FlightLab", JUMP, x, flight.SPEC)
        result = run("FlightLab", "eval", JUMP, seed, 44, 2)
        header, *rows = result.strip().splitlines()
        self.assertEqual(len(rows), 23)
        total = dict(zip(header.split(), rows[-1].split()))
        self.assertGreaterEqual(int(total["finished"]), 40)
        self.assertEqual((total["contacts"],total["falls"]), ("0","0"))
        replays = []
        for i in range(2):
            out = self.tmp/f"fence{i}.json"
            run("FlightLab", "replay", JUMP, seed, 0, out)
            replays.append(out.read_bytes())
        self.assertEqual(*replays)
        replay = json.loads(replays[0])
        self.assertEqual(replay["outcome"], "success")
        self.assertTrue(any(box[-1]=="FENCE" for box in replay["boxes"]))
        self.assertTrue(any("Jump" in tick["action"] for tick in replay["ticks"]))

    def test_parkour_gallery_races_and_committed_positions(self):
        files = demo.parkour(self.tmp, start=22)
        self.assertEqual(len(files), 22)
        maps = [json.loads(f.read_bytes()) for f in files]
        self.assertEqual({r["lane"] for r in maps}, set(range(22,44)))
        self.assertEqual(len({r["course"] for r in maps}), 22)
        walls = [json.loads(f.read_bytes()) for f in demo.neos(self.tmp)]
        self.assertEqual(len(walls), 6)
        for wall in walls:
            self.assertEqual(wall["policy"], "Neo")
            self.assertEqual(wall["outcome"], "success")
            self.assertEqual(len(wall["route"]), 2)
            self.assertEqual(sum("Jump" in tick["action"] for tick in wall["ticks"]), 1)
        maps.extend(walls)
        for data in maps:
            self.assertEqual(data["comparison"]["policy"], "Fixed order")
            self.assertEqual(data["alternatives"][0]["policy"], "Simulated expert")
            for race in [data, data["comparison"], *data["alternatives"]]:
                frames = race["ticks"]
                self.assertNotIn("preview", frames[-1])
                for i, frame in enumerate(frames):
                    if "preview" not in frame:
                        continue
                    arc = frame["preview"]
                    self.assertEqual(len(arc) % 3, 0)
                    landing = frames[i + len(arc)//3]
                    self.assertTrue(landing["ground"])
                    for axis, delta in zip("xyz", arc[-3:]):
                        self.assertAlmostEqual(landing[axis], frame[axis]+delta/256, delta=.002)

    def test_unseen_descending_parkour(self):
        files = demo.parkour(self.tmp, seed=4380571, descents=True)
        maps = [json.loads(f.read_bytes()) for f in files]
        self.assertEqual(len({m["course"] for m in maps}), 8)
        for m in maps:
            heights = [p[1] for p in m["route"]]
            self.assertLess(min(heights), heights[0])
            self.assertLessEqual(max(abs(a-b) for a,b in zip(heights,heights[1:])), 1.)
            self.assertEqual(m["ticks"][0], m["alternatives"][0]["ticks"][0])

    def test_corner_export_footprint_and_mirrors(self):
        run("CornerLab", "check", CORNER)
        folder=self.tmp/"corners"
        folder.mkdir()
        run("CornerLab", "sample", 6387217, 160, folder/"part-0.f32")
        with contextlib.redirect_stdout(io.StringIO()):
            x,y=flight.data(folder,"cpu",flight.CORNER)
        self.assertGreaterEqual(len(y), 128)
        self.check_actor("CornerLab", CORNER, x, flight.CORNER)
        rows = []
        for model in (CORNER, "fixed"):
            columns,row=run("CornerLab", "eval", model, 6387217, 256).splitlines()
            rows.append(dict(zip(columns.split(),row.split())))
        self.assertEqual(rows[0]["completed"],rows[1]["completed"])
        self.assertLess(int(rows[0]["ticks"]),int(rows[1]["ticks"]))

    def test_neo_export_safety_and_ranking(self):
        run("NeoLab", "check", NEO)
        folder=self.tmp/"neos"
        folder.mkdir()
        run("NeoLab", "sample", 9623419, 160, folder/"part-0.f32")
        with contextlib.redirect_stdout(io.StringIO()):
            x,y=flight.data(folder,"cpu",flight.NEO)
        self.assertGreaterEqual(len(y), 128)
        self.assertEqual(set(x[:,4].tolist()),{0.,1.})
        self.check_actor("NeoLab", NEO, x, flight.NEO)
        scores=[]
        for model in (NEO, "fixed"):
            header,*rows=run("NeoLab", "eval", model, 9623419, 256).splitlines()
            self.assertEqual(len(rows),2)
            scores.append([dict(zip(header.split(),r.split())) for r in rows])
        for trained,fixed in zip(*scores):
            self.assertEqual(trained["completed"],fixed["completed"])
            self.assertLess(int(trained["checks"]),int(fixed["checks"]))
            self.assertEqual(int(trained["contacts"])+int(trained["falls"]),0)

    def test_corner_ice_traction_and_ordering(self):
        folder=self.tmp/"ice"
        folder.mkdir()
        ice_turns("sample",6614797,256,folder/"part-0.f32")
        with contextlib.redirect_stdout(io.StringIO()):
            x,y=flight.data(folder,"cpu",flight.CORNER)
        self.assertGreater(len(y),220)
        self.assertTrue(torch.all(x[:,24]>.94))
        self.assertEqual(len(x[:,24].unique()),2)
        self.check_actor("CornerLab", CORNER, x, flight.CORNER)
        rows=[]
        for model in (CORNER,"fixed"):
            columns,row=ice_turns("eval",model,6614797,256).splitlines()
            rows.append(dict(zip(columns.split(),row.split())))
        self.assertEqual(int(rows[0]["completed"]),len(y))
        self.assertEqual(rows[0]["completed"],rows[1]["completed"])
        self.assertLess(int(rows[0]["checks"]),int(rows[1]["checks"]))

    def test_flight_checkpoint_and_resume(self):
        a, b = self.tmp/"train", self.tmp/"val"
        run("FlightLab", "sample", a, flight.SEEDS["train"], 22, 1)
        run("FlightLab", "sample", b, flight.SEEDS["val"], 22, 1)
        args = SimpleNamespace(train=a, val=b, out=self.tmp/"tiny", seed=124, width=24, blocks=1,
                               device="cpu", bf16=False, lr=.002, epochs=1, seconds=30, batch=64,
                               temperature=.28, resume=False)
        with contextlib.redirect_stdout(io.StringIO()):
            flight.train(args)
            with self.assertRaises(FileExistsError):
                flight.train(args)
            args.resume, args.epochs = True, 2
            flight.train(args)
        self.assertEqual(learn.load_actor(args.out/"best.bin").spec, flight.SPEC)
        journal = [json.loads(s) for s in (args.out/"progress.jsonl").read_text().splitlines()]
        self.assertEqual([r["epoch"] for r in journal], [1,2])
        self.assertEqual(journal[-1]["step"], 2*journal[0]["step"])

    def test_local_line_safety_and_time_estimates(self):
        run("LineLab", "check", LINE)
        root = self.tmp/"lines"
        run("LineLab", "sample", root, lines.SEEDS["val"], 128, 2)
        rows = lines.data(root)
        x, _ = lines.examples(rows)
        self.check_actor("LineLab", LINE, x, lines.SPEC)
        result = lines.measure(learn.load_actor(LINE), rows)
        self.assertEqual(result["maps"], 128)
        self.assertGreater(result["completed"], 124)
        self.assertLess(result["regret"], result["direct_regret"])
        self.assertLess(result["paired_ticks"], result["direct_ticks"])
        self.assertLess(result["paired_contacts"], result["direct_contacts"])
        with self.assertRaises(ValueError):
            lines.measure(learn.load_actor(LINE), rows[1:])
        hills = self.tmp/"terraces"
        run("LineLab", "relief", hills, lines.RELIEF["val"], 256, 2)
        terraces = lines.data(hills)
        combined = lines.merge_maps(root, hills)
        self.assertEqual(len(np.unique(combined[:,0])), 384)
        self.assertEqual(len(combined), len(terraces)+len(rows))
        with self.assertRaises(ValueError):
            lines.merge_maps(root, root)
        x, failures = lines.examples(terraces)
        self.assertTrue(failures[:, 2].any())
        self.assertTrue(torch.equal(failures[:, 2], torch.from_numpy(1-terraces[:, -1])))
        self.assertTrue((x[:, 52] < 0).any())
        self.assertTrue((x[:, 53] >= 1).any())
        self.assertTrue((x[:, 128] > .6).any())
        self.check_actor("LineLab", LINE, x, lines.SPEC)
        steep = lines.measure(learn.load_actor(LINE), terraces)
        self.assertGreater(steep["completed"], 250)
        self.assertLess(steep["paired_ticks"], steep["direct_ticks"])
        self.assertLess(steep["paired_contacts"], steep["direct_contacts"])
        self.assertLess(steep["regret"], steep["direct_regret"])


if __name__ == "__main__":
    unittest.main()
