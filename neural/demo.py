"""Build a portable Cadence-1 replay library. Requires only a JDK and Python."""

import argparse
import json
from pathlib import Path
import subprocess
import tempfile

if __package__:
    from .reference.tick_metrics import flights
    from .view import bundle
else:
    from reference.tick_metrics import flights
    from view import bundle


ROOT = Path(__file__).resolve().parent.parent
BUNDLED = ROOT / "src/main/resources/assets/soprano/cadence/Cadence-1.bin"
FLIGHT = BUNDLED.with_name("Cadence-1-Flight.bin")
TRAINING = ROOT / "neural/results/student/progress.jsonl"
COURSES = ("CAVE_CHICANE", "SPRINT_CHAIN", "OFFSET_ROUTE", "CAVE_ASCENT", "CAVE_DESCENT",
           "LOW_TUNNEL", "SLIME_RUN", "LONG_GAP", "BLUE_ICE_RUN", "SOUL_TRANSITION",
           "LAVA_RIM", "LOWER_SLAB", "SWITCHBACK", "GALLERY", "SPEED_CHANGE",
           "SPEED_TUNNEL", "PIT_BEND", "CAVE_SHELF")
# Lanes are local to the challenge split. Use its own validation stream so
# the gallery never needs the held-out test set.
CHALLENGES = {"FOLDED_GALLERY": 0, "LOW_ARCHES": 2, "PINCHED_RIDGE": 7, "NEEDLE_GATES": 8,
              "PILLAR_FIELD": 13, "ICE_HAIRPIN": 20, "SLIME_LANDING": 25, "BROKEN_SPAN": 31}
CAVES = {"NATURAL_OPEN": 0, "NATURAL_TUNNEL": 1, "NATURAL_ASCENT": 2, "NATURAL_DESCENT": 791}


def parkour(folder, compact=None, start=0, seed=8113027, *, descents=False, ice=False, braking=None):
    """Show one validation map per Flight family with the same start for each player."""
    lab = ["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-cp", ROOT / "neural/build/classes",
           "baritone.pathing.neural.FlightLab", "gallery"]
    if braking not in (None, "dry", "brake", "rush", "bends", "tunnels", "covered", "setup") or sum((descents, ice, bool(braking))) > 1:
        raise ValueError("Choose one Flight family at a time")
    if descents or ice or braking:
        name = braking or ("ice" if ice else "descents")
        lab.insert(1, f"-Dflight.{'covered' if name == 'setup' else name}=true")
        folder = folder / name
        folder.mkdir()
    players = [("Flight", FLIGHT), ("Fixed order", "fixed")]
    if ice or braking:
        players.insert(0, ("Flight Approach", BUNDLED.with_name("Cadence-1-Approach.bin")))
    if braking == "setup":
        players = [("Approach + Distilled", players[0][1]), players[0]]
    if compact:
        players.append(("Flight Compact", compact.resolve()))
    if braking != "setup":
        players.append(("Simulated expert", "oracle"))
    for i, (_, actor) in enumerate(players):
        runner = list(lab)
        if braking == "setup" and i == 0:
            runner.insert(1, f"-Dflight.setup={BUNDLED}")
        subprocess.run([*runner, actor, str(seed), str(start), folder / f"jumps-{i}"], cwd=ROOT, check=True)
    titles = {"dry": "Late step · Stone", "brake": "Late step · Ice",
              "rush": "Brake before takeoff", "bends": "Uphill cave turn",
              "tunnels": "Jump Boost in a tunnel", "covered": "Covered staircase",
              "setup": "One more stride under a beam"}
    return races(folder, players, titles.get(braking))


def neos(folder):
    """Same single and double wall jumps for the learned, fixed and exhaustive policies."""
    lab = ["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-cp", ROOT / "neural/build/classes",
           "baritone.pathing.neural.NeoLab", "gallery"]
    folder = folder / "neos"
    folder.mkdir()
    players = [("Neo", BUNDLED.with_name("Cadence-1-Neo.bin")), ("Fixed order", "fixed"),
               ("Simulated expert", "oracle")]
    for i, (_, actor) in enumerate(players):
        subprocess.run([*lab, actor, "9623419", folder / f"jumps-{i}"], cwd=ROOT, check=True)
    return races(folder, players)


def jump_replay(path):
    """Mark the same takeoff and lip contacts as in the Minecraft viewer."""
    data = json.loads(path.read_bytes())
    ticks = data["ticks"]
    rows = [dict(ground=str(t["ground"]).lower(), keys=t["action"], y=t["y"],
                 horizontal="true" if t.get("contact") else "false") for t in ticks]
    for start, end, rise, contacts in flights(rows):
        if end is not None and rise > 1e-5:
            ticks[start]["climb"] = dict(end=end, rise=round(rise, 4), contacts=len(contacts))
    return data


def races(folder, players, title=None):
    files = []
    for case in sorted((folder / "jumps-0").glob("*.json"), key=lambda f: int(f.stem.split("-")[1])):
        data = jump_replay(case)
        data.update(policy=players[0][0], label=title or "Parkour · " + data["course"].replace("_", " ").capitalize())
        opponents = []
        for i, (label, _) in enumerate(players[1:], 1):
            other = jump_replay(folder / f"jumps-{i}" / case.name)
            if (any(other[k] != data[k] for k in ("course","boxes","route","seed","lane","tps"))
                    or other["ticks"][0] != data["ticks"][0]):
                raise ValueError(f"Different parkour setup in {case.name}")
            opponents.append(dict(policy=label, route=other["route"], outcome=other["outcome"], ticks=other["ticks"]))
        data.update(comparison=opponents[0], alternatives=opponents[1:])
        output = folder / case.name
        output.write_text(json.dumps(data, allow_nan=False, separators=(",", ":")), encoding="utf-8")
        files.append(output)
    if not files:
        raise ValueError("No parkour recordings")
    return files


def gallery(actors, folder, lanes=()):
    """Run all actors on the same inputs and share identical geometry in the viewer."""
    lab = ["java", "-Xmx1g", "-XX:ActiveProcessorCount=2", "-cp", ROOT / "neural/build/classes",
           "baritone.pathing.neural.Lab", "gallery"]
    specs = [*COURSES, *(f"{name},{lane},challenge_validation" for name, lane in CHALLENGES.items()),
             *(f"{name},{lane},cave_validation" for name, lane in CAVES.items()),
             *(f"auto,{lane},{split}" for split, lane in lanes)]
    for i, (name, path) in enumerate(actors):
        print(name, flush=True)
        subprocess.run([*lab, path.resolve(), folder / str(i), *specs], cwd=ROOT, check=True)
    files = []
    extra = {f"{split}-{lane}": (split, lane) for split, lane in lanes}
    for course in (*COURSES, *CHALLENGES, *CAVES, *extra):
        output = folder / (course.lower() + ".json")
        records = []
        for i, (name, _) in enumerate(actors):
            data = json.loads((folder / str(i) / output.name).read_bytes())
            data.update(policy=name, source="simulator")
            if records and any(data[k] != records[0][k] for k in ("course", "boxes", "route", "tps")):
                raise ValueError(f"Different terrain in {course}")
            records.append(data)
        main = records[0]
        if course in extra:
            split, lane = extra[course]
            if (main["split"], main["lane"]) != (split, lane):
                raise ValueError(f"Different lane in {course}")
            main["course"] += f" · {split.removeprefix('cave_')} {lane}"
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
    parser.add_argument("--parkour", action="store_true", help="Add post, ice and wall jumps with fixed and expert comparisons")
    parser.add_argument("--flight-compact", type=Path, help="Also race the compact Flight network")
    parser.add_argument("--first-jump", type=int, default=0, help="First procedural lane of the parkour set")
    parser.add_argument("--compare", nargs=2, action="append", metavar=("LABEL", "ACTOR"), default=[],
                        help="Add a ghost model. Repeat to compare more actors")
    parser.add_argument("--metrics", type=Path, help="Optionally include a training progress.jsonl")
    parser.add_argument("--lane", nargs=2, action="append", metavar=("SPLIT", "NUMBER"), default=[],
                        help="Add a specific evaluation lane to the gallery. Repeat to add more.")
    parser.add_argument("--log", nargs=2, action="append", metavar=("LABEL", "FILE"), default=[],
                        help="Attach a named training log. Repeat to compare runs")
    parser.add_argument("--out", type=Path, default=ROOT / "neural/build/Cadence-1.html")
    args = parser.parse_args()
    if args.flight_compact and not args.parkour:
        parser.error("Use --flight-compact with --parkour")
    if not 0 <= args.first_jump <= 2**31-23:
        parser.error("Choose a nonnegative starting lane with room for all 22 jumps")
    splits = {prefix + suffix for prefix in ("", "challenge_", "cave_")
              for suffix in ("validation", "test")} | {"cave_audit", "cave_reserve"}
    lanes = []
    for split, lane in args.lane:
        if split not in splits or not lane.isdecimal() or int(lane) >= 2**31-1:
            parser.error("Choose an evaluation split and a nonnegative lane number")
        if (split, int(lane)) not in lanes:
            lanes.append((split, int(lane)))
    actors = [(args.label, args.model)] + [(name, Path(path)) for name, path in args.compare]
    if len(dict(actors)) != len(actors):
        parser.error("Use a different name for each model")
    required = [path for _, path in actors]
    if args.parkour:
        required.extend([FLIGHT, BUNDLED.with_name("Cadence-1-Approach.bin"),
                         BUNDLED.with_name("Cadence-1-Neo.bin")])
    if args.flight_compact:
        required.append(args.flight_compact)
    for path in required:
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
        replays = gallery(actors, Path(folder), lanes)
        if args.parkour:
            replays = parkour(Path(folder), args.flight_compact, args.first_jump) + replays
            downhill = parkour(Path(folder), args.flight_compact, args.first_jump, seed=4380571, descents=True)
            replays.extend(downhill)
            replays.extend(parkour(Path(folder), args.flight_compact, args.first_jump, seed=3291803, ice=True))
            # These validation starts needed more than a straight reverse impulse.
            replays.extend(parkour(Path(folder), start=16, seed=8425843, braking="dry"))
            replays.extend(parkour(Path(folder), start=0, seed=3308867, braking="brake"))
            replays.extend(parkour(Path(folder), start=7, seed=2654699, braking="rush"))
            replays.extend(parkour(Path(folder), start=0, seed=6631999, braking="bends"))
            replays.extend(parkour(Path(folder), start=10, seed=8473201, braking="tunnels"))
            replays.extend(parkour(Path(folder), start=0, seed=9132817, braking="covered"))
            replays.extend(parkour(Path(folder), start=996, seed=9132817, braking="setup"))
            replays.extend(neos(Path(folder)))
        bundle(replays, logs, args.out, lazy=True)
    print(args.out.resolve())


if __name__ == "__main__":
    main()
