"""Build a portable Cadence-1 replay library. Requires only a JDK and Python."""

import argparse
import json
from pathlib import Path
import subprocess
import tempfile

if __package__:
    from .view import bundle
else:
    from view import bundle


ROOT = Path(__file__).resolve().parent.parent
BUNDLED = ROOT / "src/main/resources/assets/soprano/cadence/Cadence-1.bin"
TRAINING = ROOT / "neural/results/baseline/progress.jsonl"
COURSES = ("CAVE_CHICANE", "SPRINT_CHAIN", "OFFSET_ROUTE", "CAVE_ASCENT", "CAVE_DESCENT",
           "LOW_TUNNEL", "SLIME_RUN", "LONG_GAP", "BLUE_ICE_RUN", "SOUL_TRANSITION",
           "LAVA_RIM", "LOWER_SLAB", "SWITCHBACK", "GALLERY", "SPEED_CHANGE",
           "SPEED_TUNNEL", "PIT_BEND", "CAVE_SHELF")
# Lanes are local to the challenge split. Use its own validation stream so
# the gallery never needs the held-out test set.
CHALLENGES = {"FOLDED_GALLERY": 0, "LOW_ARCHES": 2, "PINCHED_RIDGE": 7, "NEEDLE_GATES": 8,
              "PILLAR_FIELD": 13, "ICE_HAIRPIN": 20, "SLIME_LANDING": 25, "BROKEN_SPAN": 31}
CAVES = {"NATURAL_OPEN": 0, "NATURAL_TUNNEL": 1, "NATURAL_ASCENT": 2, "NATURAL_DESCENT": 791}


def gallery(actors, folder):
    """Run all actors on the same inputs and share identical geometry in the viewer."""
    lab = ["java", "-Xmx1g", "-XX:ActiveProcessorCount=2", "-cp", ROOT / "neural/build/classes",
           "baritone.pathing.neural.Lab", "gallery"]
    specs = [*COURSES, *(f"{name},{lane},challenge_validation" for name, lane in CHALLENGES.items()),
             *(f"{name},{lane},cave_validation" for name, lane in CAVES.items())]
    for i, (name, path) in enumerate(actors):
        print(name, flush=True)
        subprocess.run([*lab, path.resolve(), folder / str(i), *specs], cwd=ROOT, check=True)
    files = []
    for course in (*COURSES, *CHALLENGES, *CAVES):
        output = folder / (course.lower() + ".json")
        records = []
        for i, (name, _) in enumerate(actors):
            data = json.loads((folder / str(i) / output.name).read_bytes())
            data.update(policy=name, source="simulator")
            if records and any(data[k] != records[0][k] for k in ("course", "boxes", "route", "tps")):
                raise ValueError(f"Different terrain in {course}")
            records.append(data)
        main = records[0]
        if len(records)>1:
            others = [{k: r[k] for k in ("policy", "ticks", "route", "outcome")} for r in records[1:]]
            main.update(comparison=others[0], alternatives=others[1:])
        output.write_text(json.dumps(main, allow_nan=False, separators=(",", ":")), encoding="utf-8")
        files.append(output)
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, default=BUNDLED, help="Actor .bin, defaults to the in-game actor")
    parser.add_argument("--label", default="Cadence-1", help="Name of the first actor")
    parser.add_argument("--compare", nargs=2, action="append", metavar=("LABEL", "ACTOR"), default=[],
                        help="Add a ghost model. Repeat to compare more actors")
    parser.add_argument("--metrics", type=Path, help="Optionally include a training progress.jsonl")
    parser.add_argument("--log", nargs=2, action="append", metavar=("LABEL", "FILE"), default=[],
                        help="Attach a named training log. Repeat to compare runs")
    parser.add_argument("--out", type=Path, default=ROOT / "neural/build/Cadence-1.html")
    args = parser.parse_args()
    actors = [(args.label, args.model)] + [(name, Path(path)) for name, path in args.compare]
    if len(dict(actors)) != len(actors):
        parser.error("Use a different name for each model")
    for _, path in actors:
        if not path.is_file():
            parser.error(f"No actor at {path}. Supply an exported binary.")
        if args.out.resolve() == path.resolve() or args.out.exists() and args.out.samefile(path):
            parser.error("Choose an output separate from the actor.")
    if not args.log and args.metrics is None and BUNDLED.is_file() and args.model.samefile(BUNDLED) and TRAINING.is_file():
        args.metrics = TRAINING
    if args.out.suffix.lower() != ".html":
        parser.error("Choose an .html output file")
    logs = [(args.metrics.name, args.metrics)] if args.metrics else []
    logs.extend((name, Path(path)) for name, path in args.log)
    subprocess.run([ROOT / "neural/run", "compile"], cwd=ROOT, check=True)
    with tempfile.TemporaryDirectory() as folder:
        bundle(gallery(actors, Path(folder)), logs, args.out)
    print(args.out.resolve())


if __name__ == "__main__":
    main()
