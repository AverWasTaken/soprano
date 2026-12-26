"""Build a small offline training bundle from a clean Java compilation."""

import argparse
import hashlib
import io
from pathlib import Path
import subprocess
import tarfile
import tempfile
import zipfile


HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
MAIN = ROOT / "src/main/java/baritone/pathing"
SIM = ("BoxList", "CollisionProvider", "SweptCollision")
MOTION = ("Action", "Body", "CadenceModel", "Corner", "Flight", "FluidCurrent", "Frame", "Guide", "Keys", "Material",
          "LineTime", "MotionGuard", "MotionSim", "MotionWorld", "Neo", "RacingLine", "Passages", "RunUp", "StackPlan", "StairPlan", "StepPlan", "Trajectory", "WaterExit")
SERVER = ("Approach", "Batch", "Course", "CaveSet", "Challenge", "ChallengeCheck", "CornerLab", "DownhillCheck", "Episode", "FlightLab", "GridWorld", "GuardRate",
          "GapCheck", "InferenceCheck", "Lab", "LaunchSearch", "LineLab", "Loadouts", "NeoLab", "Pace", "PassageCheck", "Profiles", "SafetyCheck", "Teacher")


def jar_bytes(caves=False, *, desktop=False):
    sources = [
        *(MAIN / "sim" / f"{name}.java" for name in SIM),
        *(MAIN / "neural" / f"{name}.java" for name in MOTION),
        *(HERE / "headless/baritone/pathing/neural" / f"{name}.java" for name in SERVER),
        HERE / "reference/cases/baritone/pathing/neural/Trials.java",
    ]
    if desktop:
        sources.extend(HERE / "desktop/baritone/pathing/neural" / f"{name}.java"
                       for name in ("Explorer", "LocalModel", "ParkourTrial", "RoutePreview", "TimeTrial"))
    with tempfile.TemporaryDirectory() as build:
        subprocess.run(["javac", "-J-Xmx256m", "-J-XX:ActiveProcessorCount=2",
                        "--release", "17", "-encoding", "UTF-8", "-d", build, *sources], check=True)
        jar = io.BytesIO()
        with zipfile.ZipFile(jar, "w") as z:
            if desktop:
                z.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF"),
                           "Manifest-Version: 1.0\r\nMain-Class: baritone.pathing.neural.Explorer\r\n\r\n")
                z.writestr(zipfile.ZipInfo("viewer.html"), (HERE / "viewer.html").read_bytes())
            for path in sorted(Path(build).rglob("*.class")):
                name = path.relative_to(build).as_posix()
                if not name.startswith(("baritone/pathing/neural/", "baritone/pathing/sim/")):
                    raise ValueError(f"Unexpected package in training bundle: {name}")
                content = path.read_bytes()
                if b"net/minecraft/" in content:
                    raise ValueError(f"Game dependency in headless class: {name}")
                z.writestr(zipfile.ZipInfo(name), content)
            if caves or desktop:
                for split in ("train", "validation", "test", "audit", "reserve"):
                    name = f"terrain/{split}.scv.gz"
                    content = (HERE / name).read_bytes()
                    z.writestr(zipfile.ZipInfo(name), content)
    return jar.getvalue()


def build_bundle(output, caves=False, flight=False):
    # Keep the transfer allowlist short. In particular it contains no checkout,
    # client, world, game artifacts, reference recordings or credentials.
    contents = {"cadence.jar": jar_bytes(caves), "learn.py": (HERE / "learn.py").read_bytes()}
    if flight:
        contents["flight.py"] = (HERE / "flight.py").read_bytes()
    checksum = "".join(f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in contents.items())
    contents["SHA256SUMS"] = checksum.encode()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tarfile.open(output, "w") as bundle:
        for name, data in contents.items():
            member = tarfile.TarInfo(name)
            member.size = len(data)
            member.mode = 0o644
            bundle.addfile(member, io.BytesIO(data))
    print(checksum, end="")
    print(f"{hashlib.sha256(output.read_bytes()).hexdigest()}  {output}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--caves", action="store_true", help="Include the stripped terrain masks for the cave curricula")
    parser.add_argument("--flight", action="store_true", help="Also include the jump-policy trainer")
    parser.add_argument("--desktop", action="store_true", help="Build an executable offline replay lab with all course sets")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    if args.desktop:
        output = args.out or HERE / "build/Cadence-1-Lab.jar"
        if output.suffix != ".jar":
            parser.error("Use a .jar output file for the desktop lab")
        output.parent.mkdir(parents=True, exist_ok=True)
        data = jar_bytes(desktop=True)
        output.write_bytes(data)
        print(f"{hashlib.sha256(data).hexdigest()}  {output}")
    else:
        output = args.out or HERE / "build/cadence.tar"
        if output.suffix != ".tar":
            parser.error("Use a .tar output file")
        build_bundle(output, args.caves, args.flight)
