"""Compare the bundled policy across two builds on the same 26.4 descents."""

import argparse
import hashlib
from itertools import groupby
import math
from pathlib import Path
from zipfile import ZipFile

if __package__:
    from . import benchmark, ownership, tick_metrics
else:
    import benchmark
    import ownership
    import tick_metrics


COURSES = benchmark.FIELD_GROUPS["downhills"].split()
FIELDS = ("ticks", "travel_ticks", "settle_ticks", "stalls", "falls", "replans", "overshoots",
          "sprint_ticks", *tick_metrics.INPUTS, "contacts", *tick_metrics.DESCENTS)


def distance(a, b):
    return round(math.hypot(float(b["x"])-float(a["x"]), float(b["z"])-float(a["z"])), 4)


def fingerprint(folder):
    # Verify the other jump and route networks as well as the walking actor.
    weights = {}
    with ZipFile(folder / "soprano-under-test.jar") as jar:
        for name in sorted(jar.namelist()):
            if name.startswith("assets/soprano/cadence/") and name.endswith(".bin"):
                with jar.open(name) as stream:
                    weights[name] = hashlib.file_digest(stream, "sha256").hexdigest()
    if not weights:
        raise ValueError("Missing policy")
    return weights


def scene_digest(folder):
    # CourseScene also records blocks close to the moving player. A different
    # line can add boxes there. Compare the shared A* route and the scene
    # within its recorded radius, independently of the player trace.
    layouts = hashlib.sha256()
    for course in COURSES:
        for mode in ("on", "off"):
            scene = (folder / "scenes" / f"{course}-{mode}.txt").read_text().splitlines()
            route = [line for line in scene if line.startswith("P ")]
            if len(route) < 2:
                raise ValueError(f"Missing A* geometry for {course}")
            cells = set()
            for line in route:
                x, y, z = map(lambda value: math.floor(float(value)), line.split()[1:])
                cells.update((i, j, k) for i in range(x-3, x+4) for j in range(y-2, y+4)
                             for k in range(z-3, z+4))
            boxes = [line for line in scene if line.startswith("B ") and
                     tuple(math.floor(float(n)) for n in line.split()[1:4]) in cells]
            layouts.update(("\n".join([course, mode, *route, *sorted(boxes)])+"\n").encode())
    return layouts.hexdigest()


def events(folder, build):
    for (course, mode), series in groupby(benchmark.read(folder / "course-ticks.tsv"),
                                          lambda r: (r["course"], r["mode"])):
        if course not in COURSES:
            continue
        samples = list(series)
        for first, last, jump, sprint, held in tick_metrics.descents(samples):
            before, launch, landing = samples[first-1], samples[first], samples[last]
            yield dict(build=build, mode=mode, course=course, leave=first, land=last,
                       jump=int(jump), sprint_jump=int(sprint), held=int(held),
                       horizontal=distance(before, landing), opening_speed=distance(before, launch),
                       landing_speed=distance(samples[last-1], landing))


def compare(snapshot, revised):
    pairs, steps, totals, checks = [], [], [], []
    reference = None
    for label, folder in (("snapshot", snapshot), ("revised", revised)):
        info, attempts, latency = benchmark.run_data(folder)
        if (info["model"], info["preset"]) != ("BUNDLED", "normal"):
            raise ValueError("Expected the bundled policy in Normal Mode")
        weights, layouts = fingerprint(folder), scene_digest(folder)
        conditions = weights, layouts, info["seed"], info["first"]
        if reference is not None and reference != conditions:
            raise ValueError("Different networks, routes, seed or trial order")
        reference = conditions
        with (folder / "course-ticks.tsv").open("rb") as trace:
            checks.append(dict(build=label, run=folder.name, jar=info["jar_sha256"], scenes_sha256=layouts,
                               trace_sha256=hashlib.file_digest(trace, "sha256").hexdigest()))
        steps.extend(events(folder, label))
        for mode in ("off", "on"):
            runs = [r for r in attempts if r["mode"] == mode and r["course"] in COURSES]
            if sorted(r["course"] for r in runs) != sorted(COURSES):
                raise ValueError("Expected one trial on each downhill course per mode")
            for r in runs:
                if r["result"] != "success":
                    raise ValueError(f"Unfinished course {r['course']} in {folder}")
                pairs.append(dict(build=label, mode=mode, course=r["course"], result=r["result"],
                                  min_health=float(r["min_health"]), **{k: int(r[k]) for k in FIELDS}))
            sums = {k: sum(int(r[k]) for r in runs) for k in FIELDS}
            times = [row for row in latency if row["course"] in COURSES and mode == "on"]
            totals.append(dict(build=label, mode=mode, attempts=len(runs),
                               min_health=min(float(r["min_health"]) for r in runs),
                               **sums, **ownership.timing(times)))
    return {"artifacts": checks, "pairs": pairs, "steps": steps, "totals": totals}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("revised", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    tables = compare(args.snapshot, args.revised)
    args.out.mkdir(parents=True)
    for name, rows in tables.items():
        benchmark.write(args.out / (name + ".tsv"), rows)
    for row in tables["totals"]:
        print(*(row[k] for k in ("build", "mode", "ticks", "active", "unowned", "contacts",
                                  "down_steps", "step_jumps", "held_sprints", "control_p95")))


if __name__ == "__main__":
    main()
