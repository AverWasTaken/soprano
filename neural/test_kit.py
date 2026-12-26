"""Only matching actors and the designated Fabric client belong in the install kit."""

from contextlib import redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zipfile

from .kit import CHOICES, LOCATION, TAKEOFFS, build, inspect_actor


def actor(w, residual, spec=(3,448,15)):
    schema, inputs, outputs = spec
    header = struct.pack(">5I", 0x534E4D32 if residual else 0x534E4D31, schema, inputs, w, outputs)
    if residual:
        header += struct.pack(">I", 1)
    count = w*(inputs+1) + (w+1)*w*(2 if residual else 1) + outputs*(w+1)
    body = header + bytes(4*count)
    return body + hashlib.sha256(body).digest()


class InstallTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.jar = self.root / "soprano.jar"
        self.archive = self.root / "cadence.zip"
        self.files = {name: self.root / f"Cadence-1-{name}.bin" for name in CHOICES}
        for i, path in enumerate(self.files.values()):
            path.write_bytes(actor(i+1, i!=2))
        with zipfile.ZipFile(self.jar, "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps(dict(id="baritone", depends=dict(minecraft="~26.4",
                                                                                       fabricloader=">=0.20.1"))))
            jar.write(self.files["Distilled"], LOCATION)
            jar.writestr(LOCATION.replace(".bin","-Flight.bin"), actor(3, True, (42,64,256)))
            jar.writestr(LOCATION.replace(".bin","-Approach.bin"), actor(3, True, (42,64,256)))
            jar.writestr(LOCATION.replace(".bin","-Line.bin"), actor(3, False, (46,192,3)))
            jar.writestr(LOCATION.replace(".bin","-Neo.bin"), actor(3, True, (45,32,512)))
            jar.writestr(LOCATION.replace(".bin","-Corner.bin"), actor(3, True, (44,25,128)))

    def test_install(self):
        (self.root / "unrelated.txt").write_text("excluded")
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive)
        with zipfile.ZipFile(self.archive) as bundle:
            self.assertEqual(set(bundle.namelist()), {"mods/soprano.jar", "SHA256SUMS", "Cadence-1.txt",
                             *("baritone/cadence/"+p.name for p in self.files.values())})
            for row in bundle.read("SHA256SUMS").decode().splitlines():
                sha, name = row.split("  ")
                self.assertEqual(sha, hashlib.sha256(bundle.read(name)).hexdigest())
        with self.assertRaises(ValueError):
            build(self.jar, self.root, self.archive)

    def test_starter_needs_only_the_models_inside_the_mod(self):
        self.files["Full"].unlink()
        self.files["Baseline"].unlink()
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, starter=True)
        with zipfile.ZipFile(self.archive) as bundle:
            self.assertEqual(set(bundle.namelist()), {"mods/soprano.jar", "SHA256SUMS", "Cadence-1.txt"})
            text = bundle.read("Cadence-1.txt").decode()
            self.assertIn("#cadenceModel bundled", text)
            self.assertNotIn("#cadenceModel full", text)
            self.assertNotIn("baritone folder", text)
        with self.assertRaisesRegex(ValueError, "bundled"):
            build(self.jar, self.root, self.root/"mixed.zip", starter=True, takeoffs=True)
        self.files["Distilled"].write_bytes(actor(9, False))
        with self.assertRaisesRegex(ValueError, "Distilled"):
            build(self.jar, self.root, self.root/"wrong.zip", starter=True)

    def test_takeoff_model_names_and_commands(self):
        for i, name in enumerate(TAKEOFFS):
            (self.root / f"Cadence-1-{name}.bin").write_bytes(actor(i+5, True))
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, takeoffs=True)
        with zipfile.ZipFile(self.archive) as kit:
            instructions = kit.read("Cadence-1.txt").decode()
            for name in CHOICES + TAKEOFFS:
                self.assertIn(f"baritone/cadence/Cadence-1-{name}.bin", kit.namelist())
                self.assertIn("#cadenceModel " + name.lower().replace("-", "_"), instructions)
            self.assertEqual(6, instructions.count("parameters."))
            self.assertIn("#cadencePreview", instructions)
            self.assertIn("15 blocks", instructions)

    def test_model_mismatch(self):
        self.files["Distilled"].write_bytes(actor(17, True))
        with self.assertRaisesRegex(ValueError, "Bundled"):
            build(self.jar, self.root, self.archive)
        self.assertFalse(self.archive.exists())

    def test_explicit_offline_galleries(self):
        pages = [self.root / name for name in ("demo.html", "real.html")]
        for i, page in enumerate(pages):
            page.write_text('<script id="bundle">[{"sample":' + str(i) + '}]</script>')
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, pages)
        with zipfile.ZipFile(self.archive) as kit:
            for page, dest in zip(pages, ("Watch/Simulator.html", "Watch/Minecraft.html")):
                self.assertEqual(kit.read(dest), page.read_bytes())
                self.assertIn(dest, kit.read("SHA256SUMS").decode())
                self.assertIn(dest, kit.read("Cadence-1.txt").decode())
        pages[0].write_text("No recordings")
        with self.assertRaisesRegex(ValueError, "bundle"):
            build(self.jar, self.root, self.root / "bad.zip", pages)

    def test_highlights_work_without_the_full_gallery(self):
        page = self.root / "short.html"
        page.write_text('<script id="bundle">[{"sample":1}]</script>')
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, highlights=page)
        with zipfile.ZipFile(self.archive) as kit:
            self.assertEqual(kit.read("Watch/Highlights.html"), page.read_bytes())
            self.assertIn(b"Watch/Highlights.html", kit.read("Cadence-1.txt"))
            self.assertIn(b"Watch/Highlights.html", kit.read("SHA256SUMS"))

    def test_practice_save_is_ready_to_copy_and_contains_no_player_data(self):
        arena = self.root / "world.zip"
        world = "Cadence-1 Parkour/"
        with zipfile.ZipFile(arena, "x") as z:
            for suffix in ("level.dat", "dimensions/minecraft/overworld/region/r.0.0.mca",
                           "datapacks/cadence/data/cadence/function/tick.mcfunction"):
                z.writestr(world+suffix, "test")
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, practice=arena)
        with zipfile.ZipFile(self.archive) as kit:
            self.assertEqual(kit.read("saves/"+world+"level.dat"), b"test")
            self.assertIn(b"/trigger race set 6", kit.read("Cadence-1.txt"))
            self.assertIn("saves/"+world+"level.dat", kit.read("SHA256SUMS").decode())
        with zipfile.ZipFile(arena, "a") as z:
            z.writestr(world+"players/data/sample.dat", "unwanted")
        with self.assertRaisesRegex(ValueError, "Unexpected file"):
            build(self.jar, self.root, self.root / "bad-world.zip", practice=arena)

    def test_bad_weights(self):
        path = self.files["Full"]
        raw = path.read_bytes()
        for bad in (raw[:-1], raw + b"more", raw[:49]+b"X"+raw[50:]):
            path.write_bytes(bad)
            with self.assertRaises(ValueError):
                inspect_actor(path)

    def test_physics_gallery(self):
        page = self.root / "Physics.html"
        page.write_text('<script id="bundle">[{"source":"simulator"}]</script>')
        with self.assertRaisesRegex(ValueError, "physics"):
            build(self.jar, self.root, self.archive, physics=page)
        page.write_text('<script id="bundle">[{"source":"reference"}]</script>')
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, physics=page)
        with zipfile.ZipFile(self.archive) as kit:
            self.assertEqual(kit.read("Watch/Physics.html"), page.read_bytes())
            self.assertIn("Watch/Physics.html", kit.read("SHA256SUMS").decode())

    def test_results_match_the_installed_models(self):
        pages = [self.root / name for name in ("simulator.html", "minecraft.html")]
        for page in pages:
            page.write_text('<script id="bundle">[{}]</script>')
        report = self.root / "Results.html"
        scores = {"inline": False, "jar": hashlib.sha256(self.jar.read_bytes()).hexdigest(),
                  "weights": {k: inspect_actor(p)[1] for k,p in self.files.items()}}
        def save():
            report.write_text('<script id="scores">' + json.dumps(scores) + '</script>')
        save()
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, pages, report=report)
        with zipfile.ZipFile(self.archive) as bundle:
            self.assertEqual(bundle.read("Watch/Results.html"), report.read_bytes())
        scores["approaches"] = {"actor": "other"}
        save()
        with self.assertRaisesRegex(ValueError, "different Approach"):
            build(self.jar, self.root, self.root / "bad.zip", pages, report=report)
        del scores["approaches"]
        scores["weights"]["Full"] = "older"
        save()
        with self.assertRaisesRegex(ValueError, "matching game"):
            build(self.jar, self.root, self.root / "bad.zip", pages, report=report)

    def test_lab_is_separate_from_game_mods(self):
        lab = self.root / "practice.jar"
        with zipfile.ZipFile(lab, "w") as app:
            app.writestr("META-INF/MANIFEST.MF", "Main-Class: baritone.pathing.neural.Explorer\n")
            app.writestr("viewer.html", '<script id="bundle">null</script>')
            for name in ("Explorer", "TimeTrial", "RoutePreview", "ParkourTrial", "LocalModel"):
                app.writestr(f"baritone/pathing/neural/{name}.class", b"test")
            for name in ("train", "validation", "test", "audit", "reserve"):
                app.writestr(f"terrain/{name}.scv.gz", b"test")
        with redirect_stdout(io.StringIO()):
            build(self.jar, self.root, self.archive, lab=lab)
        with zipfile.ZipFile(self.archive) as kit:
            self.assertEqual(kit.read("Cadence-1-Lab.jar"), lab.read_bytes())
            self.assertEqual([name for name in kit.namelist() if name.startswith("mods/")], ["mods/soprano.jar"])
            self.assertIn("Cadence-1-Lab.jar", kit.read("SHA256SUMS").decode())
            self.assertIn("Run and watch", kit.read("Cadence-1.txt").decode())
            self.assertIn("Try it yourself", kit.read("Cadence-1.txt").decode())
            self.assertIn("Fence line", kit.read("Cadence-1.txt").decode())


if __name__ == "__main__":
    unittest.main()
