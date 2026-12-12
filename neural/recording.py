"""Bundle paired Minecraft course recordings and the optional learning curve."""

import argparse
import csv
from itertools import groupby
import json
from pathlib import Path
import re
import tempfile

if __package__:
    from .view import bundle
else:
    from view import bundle


def layout(path):
    route, boxes = [], []
    for line in path.read_text().splitlines():
        fields = line.split()
        if not fields:
            continue
        if fields[0] == 'P' and len(fields) == 4:
            route.append(list(map(float, fields[1:])))
        elif fields[0] == 'B' and len(fields) == 8:
            boxes.append([*map(float, fields[1:7]), fields[-1]])
        else:
            raise ValueError(f"Invalid scene record in {path}")
    if len(route) < 2 or not boxes:
        raise ValueError(f"Missing route or collision boxes in {path}")
    return route, boxes


def trace(run):
    # PathExecutor sets the keys before LocalPlayer ticks. The client records
    # the resulting state at the end of that same Minecraft tick.
    actions = {}
    with (run / "gradle.log").open(errors="replace") as log:
        for line in log:
            m = re.search(r"CADENCE tick=\d+ action=(\S+) .* playerTick=(\d+)", line)
            if m:
                actions[int(m[2])+1] = m[1]
    return actions


def trial(rows, actions):
    ticks = []
    for i, row in enumerate(rows):
        if int(row["tick"]) != i:
            raise ValueError("Missing or duplicate tick")
        selected = actions.get(int(row["player_tick"]))
        keys = row["keys"] or "Coast"
        frame = {field: float(row[field]) for field in ("x","y","z","vx","vy","vz","yaw","pitch","height")}
        frame.update(ground=row["ground"] == "true", sprint=row["sprint"] == "true", action=keys)
        if actions:
            frame["controller"] = "Cadence · " + selected if selected else "Soprano"
        ticks.append(frame)
    if not ticks or not row["result"]:
        raise ValueError("Incomplete course")
    return ticks, row["result"]


def replays(run, selected):
    actions = trace(run)
    with (run / "course-ticks.tsv").open(newline="") as data:
        pairs = {}
        rows = csv.DictReader(data, delimiter="\t")
        if "keys" not in (rows.fieldnames or []):
            raise ValueError("This run predates recording player inputs")
        for (course, mode), group in groupby(rows, lambda r: (r["course"], r["mode"])):
            if not selected or course in selected:
                if not re.fullmatch("[a-z]+", course) or mode not in ("on", "off"):
                    raise ValueError("Invalid course identifier")
                pair = pairs.setdefault(course, {})
                if mode in pair:
                    raise ValueError(f"Duplicate attempt for {course} {mode}")
                pair[mode] = trial(group, actions)
    for course in selected or pairs:
        pair = pairs.get(course, {})
        if set(pair) != {"on", "off"}:
            raise ValueError(f"Missing paired attempts for {course}")
        scene = run / "scenes" / f"{course}-on.txt"
        if not scene.exists() and not selected:
            print(f"Skipped {course} because the planner supplied no route")
            continue
        route, boxes = layout(scene)
        other_scene = run / "scenes" / f"{course}-off.txt"
        other_route, other_boxes = layout(other_scene) if other_scene.exists() else ([], [])
        seen = set(map(tuple, boxes))
        boxes.extend(b for b in other_boxes if tuple(b) not in seen)
        ticks, outcome = pair["on"]
        control, reference_result = pair["off"]
        for t in ticks:
            t["target"] = len(route)-1
        for t in control:
            t["target"] = len(other_route)-1
        yield course, {
            "version": 1, "course": course, "policy": "Cadence-1",
            "tps": 20, "route": route, "boxes": boxes, "ticks": ticks, "outcome": outcome,
            "comparison": {"policy": "Stock Soprano", "ticks": control,
                           "route": other_route, "outcome": reference_result},
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path, nargs="+", help="One or more game run directories")
    parser.add_argument("--courses", help="Comma-separated names from a single run, in display order")
    parser.add_argument("--metrics", type=Path, help="Optional progress.jsonl")
    parser.add_argument("--out", type=Path, default=Path("neural/build/Minecraft-26.4.html"))
    args = parser.parse_args()
    if args.courses and len(args.run) > 1:
        parser.error("Use --courses with just one run")
    if args.out.suffix.lower() != ".html":
        parser.error("Choose an .html output file")
    selected = args.courses.split(",") if args.courses else []
    try:
        with tempfile.TemporaryDirectory() as temp:
            records = []
            for run in args.run:
                for name, data in replays(run, selected):
                    filename = Path(temp) / f"{name}.json"
                    if filename.exists():
                        raise ValueError(f"Repeated course {name}")
                    filename.write_text(json.dumps(data, allow_nan=False, separators=(",", ":")))
                    records.append(filename)
            if not records:
                raise ValueError("No courses with recorded paths")
            bundle(records, args.metrics, args.out)
            print(f"{len(records)} course pairs in {args.out.resolve()}")
    except (OSError, ValueError, KeyError) as e:
        parser.error(str(e))


if __name__ == "__main__":
    main()
