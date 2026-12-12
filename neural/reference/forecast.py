"""Compare live guard predictions against the next connected Minecraft player tick."""

import argparse
import csv
import hashlib
import math
from pathlib import Path
import re

if __package__:
    from .benchmark import write
    from .courses import takeoff
else:
    from benchmark import write
    from courses import takeoff


FIELDS = ("player_tick x y z vx vy vz ground sprint forward left jump_key sneak yaw jump "
          "base_speed sprint_before sprint_key").split()


def forecasts(path):
    predictions, applied = {}, {}
    course = mode = None
    with (path / "gradle.log").open(errors="replace") as log:
        for line in log:
            event = re.search(r"SOPRANO_COURSE_(BEGIN|END) course=(\w+) mode=(\w+)", line)
            if event:
                course, mode = (event[2], event[3]) if event[1] == "BEGIN" else (None, None)
            if "CADENCE_FORECAST " in line:
                sample = dict(zip(FIELDS, line.split("CADENCE_FORECAST ")[1].split(), strict=True))
                key = course, int(sample["player_tick"])+1
                if mode != "on" or key in predictions:
                    raise ValueError(f"Unexpected forecast {key}")
                predictions[key] = sample
            action = re.search(r"CADENCE tick=\d+ action=(\S+) .* playerTick=(\d+)", line)
            if action:
                key = course, int(action[2])+1
                if mode != "on" or key in applied:
                    raise ValueError(f"Unexpected action {key}")
                applied[key] = action[1]
    if not predictions or predictions.keys() != applied.keys():
        raise ValueError("Expected exactly one forecast per applied action")
    return {k: v | {"action": applied[k]} for k,v in predictions.items()}


def projections(path):
    """Read exactly what the renderer received, grouped by the tick before movement."""
    course = None
    curves = {}
    with (path/"gradle.log").open(errors="replace") as log:
        for line in log:
            event = re.search(r"SOPRANO_COURSE_(BEGIN|END) course=(\w+) mode=(\w+)", line)
            if event:
                course = event[2] if event[1] == "BEGIN" and event[3] == "on" else None
            if "CADENCE_PROJECTION " in line:
                tick, *coords = line.split("CADENCE_PROJECTION ")[1].split()
                key = (course, int(tick))
                if not course or key in curves:
                    raise ValueError(f"Unexpected preview {key}")
                coords = list(map(float, coords))
                if len(coords)%3 or not all(map(math.isfinite, coords)):
                    raise ValueError(f"Invalid preview {key}")
                curves[key] = list(zip(coords[::3], coords[1::3], coords[2::3]))
    return curves


def preview_summary(path, actions):
    curves = projections(path)
    if not curves:  # Existing captures predate the overlay.
        return []
    with (path/"course-ticks.tsv").open() as ticks:
        actual = {(r["course"], int(r["player_tick"])): tuple(float(r[k]) for k in "xyz")
                  for r in csv.DictReader(ticks, delimiter="\t") if r["mode"] == "on"}
    expected = {(r["course"], int(r["player_tick"])-1): r["action"] for r in actions}
    if curves.keys() != expected.keys():
        raise ValueError("Missing displayed movement samples")
    result = []
    for group in ("all", "flight", "ground"):
        subset = {k: curve for k, curve in curves.items()
                  if group == "all" or (expected[k] in ("FLIGHT","NEO")) == (group == "flight")}
        if not subset:
            continue
        for horizon in (1, 4, 8, 12, 16, 20, 24):
            observed = 0
            errors = []
            for (course, tick), points in subset.items():
                measured = actual.get((course, tick+horizon))
                if measured is None:
                    continue
                observed += 1
                if len(points) > horizon:
                    errors.append(math.dist(measured, points[horizon]))
            if not observed:
                continue
            errors.sort()
            def q(p):
                return errors[math.ceil(len(errors)*p)-1] if errors else None
            result.append(dict(group=group, horizon=horizon, observed=observed, projected=len(errors),
                               within_quarter=sum(e <= 0.25 for e in errors), p50=q(.50), p90=q(.90), maximum=q(1)))
    return result


def compare(actual, predicted):
    def error(names):
        value = math.dist([float(actual[k]) for k in names], [float(predicted[k]) for k in names])
        if not math.isfinite(value):
            raise ValueError("Invalid movement sample")
        return value
    keys = actual["keys"].split()
    directions = ("W" in keys)-("S" in keys), ("A" in keys)-("D" in keys)
    changed = (directions != (int(predicted["forward"]), int(predicted["left"]))
               or ("Jump" in keys) != (predicted["jump_key"] == "true")
               or ("Sneak" in keys) != (predicted["sneak"] == "true"))
    return dict(course=actual["course"], tick=actual["tick"], player_tick=actual["player_tick"],
                action=predicted["action"], position=error("xyz"), velocity=error(["vx","vy","vz"]),
                changed_keys=int(changed), yaw_error=abs(math.remainder(float(predicted["yaw"])-float(actual["yaw"]),360)),
                **{k+"_error": int(actual[k] != predicted[k]) for k in ("sprint","ground","jump")},
                keys=actual["keys"], base_speed=predicted["base_speed"], sprint_before=predicted["sprint_before"],
                sprint_key=predicted["sprint_key"], sprint=actual["sprint"], jump=actual["jump"],
                ground=actual["ground"], movement_speed=actual["movement_speed"])


def trials(path):
    pending = forecasts(path)
    before = None
    with (path / "course-ticks.tsv").open() as file:
        for row in csv.DictReader(file, delimiter="\t"):
            if row["mode"] == "on":
                sample = pending.pop((row["course"],int(row["player_tick"])), None)
                if sample:
                    if before and before["course"] == row["course"] and before["mode"] == "on":
                        row["jump"] = str(takeoff(before,row)).lower()
                        forecast = sample | {"keys": "Jump" if sample["jump_key"]=="true" else ""}
                        sample["jump"] = str(takeoff(before,forecast)).lower()
                    yield compare(row, sample)
            before = row
    if pending:
        raise ValueError(f"Missing live ticks for {len(pending)} predictions")


def summarize(rows):
    for label in ["all", *dict.fromkeys(r["course"] for r in rows)]:
        samples = [r for r in rows if label == "all" or r["course"] == label]
        stats = dict(course=label, ticks=len(samples), jumps=sum(r["jump"]=="true" for r in samples))
        for k in ("position", "velocity"):
            a = sorted(r[k] for r in samples)
            stats[k+"_max"] = a[-1]
            stats[k+"_p99"] = a[math.ceil(.99*len(a))-1]
            stats[k+"_over_1e_6"] = sum(v>1e-6 for v in a)
            stats[k+"_over_0_01"] = sum(v>.01 for v in a)
        for k in ("changed_keys","sprint_error","ground_error","jump_error"):
            stats[k] = sum(r[k] for r in samples)
        yield stats


def matches(total):
    return not any(total[k] for k in ("position_over_1e_6", "velocity_over_1e_6", "changed_keys",
                                      "sprint_error", "ground_error", "jump_error"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--strict", action="store_true", help="Exit 1 after saving mismatched movement samples")
    args = parser.parse_args()
    path = args.run
    if "scenario passed" not in (path/"summary.md").read_text():
        parser.error("Incomplete game run")
    with (path/"soprano-under-test.jar").open("rb") as jar:
        digest = hashlib.file_digest(jar,"sha256").hexdigest()
    if digest != (path/"jar.sha256").read_text().split()[0]:
        parser.error("Changed game jar")
    rows = list(trials(path))
    counts = [r | {"jar_sha256":digest, "run":path.name} for r in summarize(rows)]
    args.out.mkdir(parents=True)
    write(args.out/"predictions.tsv.gz",rows)
    write(args.out/"summary.tsv",counts)
    preview = preview_summary(path, rows)
    if preview:
        write(args.out/"preview.tsv",preview)
    print(counts[0])
    if args.strict and not matches(counts[0]):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
