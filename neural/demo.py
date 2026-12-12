"""Build a portable Cadence-1 replay library. Requires only a JDK and Python."""

import argparse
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, default=BUNDLED, help="Actor .bin, defaults to the in-game actor")
    parser.add_argument("--metrics", type=Path, help="Optionally include a training progress.jsonl")
    parser.add_argument("--out", type=Path, default=ROOT / "neural/build/Cadence-1.html")
    args = parser.parse_args()
    if not args.model.is_file():
        parser.error(f"No actor at {args.model}. Supply --model with an exported binary.")
    if args.metrics is None and BUNDLED.is_file() and args.model.samefile(BUNDLED) and TRAINING.is_file():
        args.metrics = TRAINING
    if args.out.suffix.lower() != ".html":
        parser.error("Choose an .html output file")
    if args.out.resolve() == args.model.resolve() or args.out.exists() and args.out.samefile(args.model):
        parser.error("Choose an output separate from the actor.")

    subprocess.run([ROOT / "neural/run", "compile"], cwd=ROOT, check=True)
    lab = ["java", "-Xmx1g", "-XX:ActiveProcessorCount=2", "-cp", ROOT / "neural/build/classes",
           "baritone.pathing.neural.Lab", "replay", args.model.resolve()]
    with tempfile.TemporaryDirectory() as folder:
        replays = []
        for course in (*COURSES, *CHALLENGES, *CAVES):
            output = Path(folder) / (course.lower() + ".json")
            lane = [str(CHALLENGES[course]), "challenge_validation"] if course in CHALLENGES else []
            if course in CAVES:
                lane = [str(CAVES[course]), "cave_validation"]
            subprocess.run([*lab, course, output, *lane], cwd=ROOT, check=True)
            replays.append(output)
        bundle(replays, args.metrics, args.out)
    print(args.out.resolve())


if __name__ == "__main__":
    main()
