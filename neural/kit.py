"""Build a verified Cadence-1 archive with the client mod and optional offline lab."""

import argparse
import hashlib
import json
from pathlib import Path
import struct
import tempfile
import zipfile


LOCATION = "assets/soprano/cadence/Cadence-1.bin"
CHOICES = ("Full", "Distilled", "Baseline")
TAKEOFFS = ("Medium", "Takeoff", "Takeoff-Full")


def checksum(stream):
    return hashlib.file_digest(stream, "sha256").hexdigest()


def inspect_actor(path):
    with path.open("rb") as stream:
        return inspect_stream(stream, path, (3, 448, 15))


def inspect_stream(stream, path, spec):
    head = stream.read(20)
    if len(head)!=20:
        raise ValueError(f"Truncated model in {path}")
    magic, schema, inputs, width, outputs = struct.unpack(">5I", head)
    if magic == 0x534E4D32:
        head += stream.read(4)
        blocks, = struct.unpack_from(">I", head, 20)
        if not 1 <= blocks <= 4:
            raise ValueError(f"Invalid block count in {path}")
        depth = 2 * blocks
    elif magic == 0x534E4D31:
        depth = 1
    else:
        raise ValueError(f"Unknown model type in {path}")
    if (schema, inputs, outputs) != spec or not 1 <= width <= (2048 if depth == 1 else 4096):
        raise ValueError(f"Incompatible model in {path}")
    size = (inputs+1)*width + depth*width*(width+1) + (width+1)*outputs
    left = 4*size
    sha = hashlib.sha256(head)
    while left:
        chunk = stream.read(min(left, 1024*1024))
        if not chunk:
            raise ValueError(f"Truncated model in {path}")
        sha.update(chunk)
        left -= len(chunk)
    tail = stream.read(33)
    if sha.digest() != tail:
        raise ValueError(f"Model checksum mismatch in {path}")
    sha.update(tail)
    return size, sha.hexdigest()


def practice_files(world, stage):
    """Stage a fresh save. Player data, launcher files and the one-time builder stay out."""
    files = {}
    with zipfile.ZipFile(world) as arena:
        root = "Cadence-1 Parkour/"
        if (root+"level.dat" not in arena.namelist()
                or root+"datapacks/cadence/data/cadence/function/tick.mcfunction" not in arena.namelist()
                or not any(name.startswith(root+"dimensions/minecraft/overworld/region/") for name in arena.namelist())):
            raise ValueError("Expected the 26.4 Cadence practice world")
        for entry in arena.infolist():
            name = entry.filename
            parts = name.split("/")
            if (not name.startswith(root) or "\\" in name or ":" in name or set(parts) & {"", ".", ".."}
                    or parts[1] not in {"level.dat", "data", "dimensions", "datapacks"}
                    or Path(name).suffix not in {".dat", ".mca", ".mcmeta", ".json", ".mcfunction"}
                    or name.endswith("build.mcfunction")):
                raise ValueError(f"Unexpected file in the practice world {name}")
            target = Path(stage) / name
            target.parent.mkdir(parents=True, exist_ok=True)
            with arena.open(entry) as source, target.open("xb") as copy:
                while chunk := source.read(1024*1024):
                    copy.write(chunk)
            with target.open("rb") as member:
                files["saves/"+name] = (target, checksum(member))
    return files


def build(jar, actors, output, viewers=None, lab=None, report=None, takeoffs=False, physics=None, practice=None,
          highlights=None, starter=False):
    if output.suffix != ".zip" or output.exists():
        raise ValueError("Choose a new .zip output")
    if starter and takeoffs:
        raise ValueError("The starter kit includes only the bundled models")
    names = ("Distilled",) if starter else CHOICES + (TAKEOFFS if takeoffs else ())
    models = {name: inspect_actor(actors / f"Cadence-1-{name}.bin") for name in names}
    if len({digest for _, digest in models.values()}) != len(names):
        raise ValueError("Expected a different model for each choice")
    with zipfile.ZipFile(jar) as mod:
        manifest = json.loads(mod.read("fabric.mod.json"))
        if manifest["id"] != "baritone" or manifest["depends"]["minecraft"] != "~26.4":
            raise ValueError("Expected Soprano for Minecraft 26.4")
        if any("MixinMovementLab" in f or "cadence/recorder/" in f for f in mod.namelist()):
            raise ValueError("A recorder cannot be installed as the mod")
        with mod.open(LOCATION) as embedded:
            if checksum(embedded) != models["Distilled"][1]:
                raise ValueError("Bundled weights do not match Distilled")
        helpers, signatures = {}, {}
        for role, spec in (("Flight",(42,64,256)), ("Approach",(42,64,256)),
                           ("Line",(46,192,3)), ("Corner",(44,25,128)), ("Neo",(45,32,512))):
            member = LOCATION.replace(".bin", f"-{role}.bin")
            if member not in mod.namelist():
                raise ValueError(f"Missing {role} model")
            with mod.open(member) as weights:
                helpers[role], signatures[role] = inspect_stream(weights, member, spec)
    if starter:
        install = """3. Copy the Soprano jar from mods into the profile's mods folder. Keep
   the extracted copy too. The movement lab reads the weights in that jar."""
    else:
        install = """3. Copy the mods and baritone folders from this archive into the profile's
   game folder. Keep your existing settings. The only files supplied in
   baritone/cadence are the movement models."""
    instructions = f"""Cadence-1 for Soprano · Minecraft Java 26.4
Experimental build · Fabric Loader {manifest["depends"]["fabricloader"]}

1. Close the game and use a separate 26.4 Fabric profile.
2. If the profile already has Soprano or Baritone, move its jar outside the
   mods folder. Only one copy should be installed.
{install}
4. Start the game and enter #goto with a destination. Cadence is on by
   default in this build. Use #cadenceMovement true if you turned it off.
   Use #cadenceMovement false to return to Soprano movement.

The original route leads to the goal. The cyan arrow shows Cadence's
prediction as it steers and jumps. It changes with each decision.
#cadencePreview false hides the arrow. #cadencePreview true restores it
while #renderPath is on.

The mod includes two jump models with {helpers["Flight"]:,} weights for
ordinary surfaces and {helpers["Approach"]:,} for ice, short approaches,
covered stairs and uphill turns. The route timer has
{helpers["Line"]:,} weights, the corner model has {helpers["Corner"]:,} and
the wall-jump model has {helpers["Neo"]:,}.
They work with every model below.

#cadenceModel bundled       {models["Distilled"][0]:,} parameters. Built into the mod.
"""
    if starter:
        instructions += """
The starter kit uses Distilled for walking. The full kit includes the
larger walking models and lets you switch between them in the game.
"""
    else:
        instructions += f"""#cadenceModel full          {models["Full"][0]:,} parameters. Large teacher.
#cadenceModel distilled     The same bundled weights loaded from the folder.
#cadenceModel baseline      {models["Baseline"][0]:,} parameters. Earlier model for comparison.
"""
    if takeoffs:
        instructions += f"""
The takeoff models trained on extra examples of when to sprint and jump.

#cadenceModel medium        {models["Medium"][0]:,} parameters. Larger student.
#cadenceModel takeoff       {models["Takeoff"][0]:,} parameters. Compact student.
#cadenceModel takeoff_full  {models["Takeoff-Full"][0]:,} parameters. Takeoff teacher.
"""
    if not starter:
        instructions += """
The movement keys can pause briefly while the model loads.
If a large model affects frame rate, switch to bundled. On a lower-power
computer the mod jar alone is enough to run the bundled model.
"""
    instructions += """
Cadence can choose a faster way up to 15 blocks off the original path.
For gaps and fence jumps, use #allowParkour true. For jumps around
walls, also use #allowNeos true with diagonal sprint jumps enabled.
Fast Mode enables parkour and can accept falls that cost health.
Use the separate settings above to keep Fast Mode off. Soprano still
plans the trip and handles placing, breaking, interactions, and movements
Cadence cannot check safely. Try a disposable single-player world first.
"""
    if practice:
        instructions += """
Practice in a new world

Copy the Cadence-1 Parkour folder inside saves to the profile's saves
folder. Keep any existing world with that name. Pick a new folder name
for this copy if necessary. Choose Cadence-1 Parkour in Singleplayer.
Open chat and choose a lane. Try it yourself or click the suggested
#goto command and press Enter. The timer starts when you move forward.
Land on the lime block to finish. A missed jump returns you to the start.

For Cadence, use #allowParkour true and #allowNeos true. Use
#allowBreak false and #allowPlace false for these courses. Keep diagonal
sprint jumps and bottom slabs enabled. These settings also apply to other
worlds on this profile. Use #cancel to stop the bot. Enter /trigger race
set 5 on one line to reopen the menu, or /trigger race set 6 to retry.
"""
    if viewers:
        instructions += """
Watch the runs without starting Minecraft

Extract the archive and open Watch/Simulator.html for the 3D courses
and training graphs, or Watch/Minecraft.html for real client movement.
Choose a course and a ghost to compare. Press Space to play, use the
arrow keys for individual ticks and drag to rotate the view. Both pages
work offline. The Watch folder can stay outside your game folder.
"""
    if highlights:
        if highlights.suffix != ".html" or b'id="bundle">[{' not in highlights.read_bytes():
            raise ValueError("Expected an offline highlights gallery")
        instructions += """
Start with Watch/Highlights.html for a short selection of real runs and
simulations. Sprint-labelled races turn on Soprano's sprint jumps.
On Wide ridges, choose Max from A* to find the biggest
detour. Compare the cyan line with the original path. Space plays the race.
On the ordinary Long terraces race, choose Before & after, then 1-block drops to see
how the two versions of Cadence handle each landing. Use the course list to try
the fence circuit or the covered staircase.
"""
    if physics:
        if physics.suffix.lower() != ".html" or b'"source":"reference"' not in physics.read_bytes():
            raise ValueError("Expected a verified physics replay page")
        instructions += """
Open Watch/Physics.html to inspect a movement test. Choose Find a test
and search for Ice rise to see how turning for one tick changes a jump.
Swap the two runs to compare the same instant. Try Ice stop, Depth
Strider or Lower slab for other physics checks. The position and
velocity errors compare the continuous simulation with Minecraft 26.4
at the selected tick. Some inputs deliberately make the player fall.
"""
    if report:
        if not viewers or report.suffix.lower() != ".html":
            raise ValueError("Include both replay pages with the course report")
        payload = report.read_text().partition('id="scores">')[2].partition("</script>")[0]
        results = json.loads(payload)
        with jar.open("rb") as stream:
            if "approaches" in results and results["approaches"]["actor"] != signatures["Approach"]:
                raise ValueError("Takeoff report uses a different Approach network")
            if "setup" in results.get("approaches", {}) and results["approaches"].get("walking") != models["Distilled"][1]:
                raise ValueError("Covered stair tests use different walking weights")
            if bool(results.get("physics")) != bool(physics):
                raise ValueError("Expected matching physics gallery and results links")
            if results["jar"] != checksum(stream) or results["inline"] or any(
                    results["weights"].get(name) != sha for name, (_, sha) in models.items()):
                raise ValueError("Expected matching game and model checksums in the results page")
        instructions += """
Open Watch/Results.html for completion, speed and decision times. In Jump
settings, compare Soprano with sprint jumping on and off. Choose
a course in the table to open its recorded movement. To watch the compact
student race its large teacher, choose vs Full and Distilled. This also
times jumps that every model finished even when Soprano missed them.
Direct is a comparison model trained on the scripted pilot. It is only
shown in the recordings.
"""
    if lab:
        with zipfile.ZipFile(lab) as program:
            if (b"Main-Class: baritone.pathing.neural.Explorer" not in program.read("META-INF/MANIFEST.MF")
                    or any("baritone/pathing/neural/"+name+".class" not in program.namelist()
                           for name in ("Explorer", "TimeTrial", "RoutePreview", "ParkourTrial", "LocalModel"))
                    or b'id="bundle">null</script>' not in program.read("viewer.html")
                    or any(f"terrain/{split}.scv.gz" not in program.namelist()
                           for split in ("train", "validation", "test", "audit", "reserve"))):
                raise ValueError("Expected a standalone Cadence-1 replay lab")
        instructions += """
Run a new simulation

With Java 17 or newer, double-click Cadence-1-Lab.jar in the extracted
folder. Leave it beside the mods folder. To run it from a terminal,
use java -jar Cadence-1-Lab.jar.
Choose Route for a generated course. Choose Runway to change the surface,
movement effect, length and ceiling. The preview runs from the orange
start to the green finish. Choose a player and an optional ghost,
then click Run and watch. Your browser opens the saved local
replay. The files stay in Watch/Practice. Route and Runway show the raw
network actions, including any that the live controller would reject.

Choose Parkour and start with Fence line, Normal, layout 0. Flight
reads the two jump models from the Soprano jar in the extracted mods
folder. Search checks all the jump choices. Fixed tries them in order.
All three check for a safe landing and can decline a jump. Change the
layout number to try a different set of jumps.

Try it yourself lets you drive against the selected player. Move with
W A S D and drag to aim. Forward sprints automatically. Space jumps,
Ctrl walks and Shift sneaks. Stop in the green circle. P pauses and
R restarts. After a finish or miss, Enter saves both runs in Watch/Practice
and opens them together in the 3D viewer.
Esc returns to the lab. The timer measures simulation ticks.

In Parkour, H toggles a jump forecast while you move. Follow the dots
to see where you would land if you jumped now and held those keys.
The ring marks touchdown. An X marks a predicted miss. You still
need to brake after landing.
"""
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as folder:
        tmp = Path(folder) / "client.zip"
        with jar.open("rb") as stream:
            files = {"mods/"+jar.name: (jar, checksum(stream))}
        if lab:
            with lab.open("rb") as stream:
                files["Cadence-1-Lab.jar"] = (lab, checksum(stream))
        if report:
            with report.open("rb") as stream:
                files["Watch/Results.html"] = (report, checksum(stream))
        if highlights:
            with highlights.open("rb") as stream:
                files["Watch/Highlights.html"] = (highlights, checksum(stream))
        if physics:
            with physics.open("rb") as stream:
                files["Watch/Physics.html"] = (physics, checksum(stream))
        if not starter:
            for name, (_, digest) in models.items():
                filename = f"Cadence-1-{name}.bin"
                files["baritone/cadence/"+filename] = (actors / filename, digest)
        if viewers:
            for name, page in zip(("Simulator", "Minecraft"), viewers, strict=True):
                if page.suffix != ".html" or b'id="bundle">[{' not in page.read_bytes():
                    raise ValueError(f"Expected an offline replay bundle at {page}")
                with page.open("rb") as stream:
                    files[f"Watch/{name}.html"] = (page, checksum(stream))
        if practice:
            files.update(practice_files(practice, folder))
        with zipfile.ZipFile(tmp, "x") as kit:
            for name, (src, _) in files.items():
                kit.write(src, name, compress_type=zipfile.ZIP_DEFLATED if name.startswith(("Watch/", "saves/")) else zipfile.ZIP_STORED)
            kit.writestr("Cadence-1.txt", instructions)
            kit.writestr("SHA256SUMS", "".join(f"{digest}  {name}\n" for name, (_, digest) in files.items()))
        with zipfile.ZipFile(tmp) as kit:
            for name, (_, digest) in files.items():
                with kit.open(name) as member:
                    if checksum(member) != digest:
                        raise ValueError(f"Archive did not preserve {name}")
        tmp.rename(output)
    print(f"{output} verified, {output.stat().st_size:,} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--models", type=Path, required=True, help="Directory containing the .bin files")
    parser.add_argument("--starter", action="store_true", help="Use just the networks built into the mod")
    parser.add_argument("--takeoffs", action="store_true", help="Also include Medium, Takeoff and Takeoff-Full")
    parser.add_argument("--viewers", type=Path, nargs=2, metavar=("SIMULATOR", "MINECRAFT"),
                        help="Include both self-contained replay galleries")
    parser.add_argument("--lab", type=Path, help="Include the executable desktop simulator outside mods")
    parser.add_argument("--report", type=Path, help="Include a matched comparison with links to both galleries")
    parser.add_argument("--physics", type=Path, help="Include a verified comparison with recorded player movement")
    parser.add_argument("--highlights", type=Path, help="Include a short offline selection of races")
    parser.add_argument("--practice", type=Path, help="Include the tested practice save")
    parser.add_argument("--out", type=Path, required=True)
    opts = parser.parse_args()
    build(opts.jar, opts.models, opts.out, opts.viewers, opts.lab, opts.report, opts.takeoffs, opts.physics, opts.practice,
          opts.highlights, opts.starter)
