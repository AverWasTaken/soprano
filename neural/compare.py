"""Compare raw actor performance on identical simulator lanes with no scripted controls."""

import argparse
from collections import Counter
import csv
import gzip
import itertools
from pathlib import Path


def read_lanes(path):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "rt", newline="") as source:
        yield from csv.DictReader(source, delimiter="\t")


def accumulate(totals, sample, common):
    result = sample["outcome"]
    if result not in ("success", "fall", "timeout", "off_course"):
        raise ValueError(f"Unexpected outcome {result}")
    totals["attempts"] += 1
    totals[result] += 1
    for key in ("jumps", "sprint_ticks", "ticks", "collision_ticks", "stalls"):
        totals[key] += int(sample[key])
    totals["overshoot_gt_half"] += float(sample["overshoot"]) > .5
    totals["max_deviation"] = max(totals["max_deviation"], float(sample["max_deviation"]))
    if common:
        totals["common"] += 1
        totals["common_ticks"] += int(sample["ticks"])
        totals["distance"] += float(sample["travelled"])
        totals["guide"] += float(sample["route_length"])


def compare(paths):
    if len(paths) < 2:
        raise ValueError("Provide at least two distinct models")
    data = {"ALL": {name: Counter() for name in paths}}
    sources = [read_lanes(path) for path in paths.values()]
    try:
        for lane, samples in enumerate(itertools.zip_longest(*sources)):
            if None in samples:
                raise ValueError("Different lane counts")
            row = samples[0]
            course = row["course"]
            if any(int(s["lane"]) != lane or s["course"] != course
                   or s["route_length"] != row["route_length"] for s in samples):
                raise ValueError(f"Courses do not match at lane {lane}")
            if course not in data:
                data[course] = {name: Counter() for name in paths}
            common = all(s["outcome"] == "success" for s in samples)
            for name, sample in zip(paths, samples):
                for group in (data["ALL"], data[course]):
                    accumulate(group[name], sample, common)
    finally:
        for source in sources:
            source.close()
    for course, models in data.items():
        for name, t in models.items():
            n, k = t["attempts"], t["common"]
            if not n:
                raise ValueError("No attempts")
            yield dict(course=course, model=name, attempts=n, success=t["success"],
                       falls=t["fall"], timeouts=t["timeout"], off_course=t["off_course"],
                       stalls=t["stalls"], overshoot_gt_half=t["overshoot_gt_half"],
                       max_deviation=round(t["max_deviation"], 3), common=k,
                       common_ticks=t["common_ticks"],
                       mean_common_ticks=round(t["common_ticks"]/k, 4) if k else "",
                       mean_blocks_saved=round((t["guide"]-t["distance"])/k, 4) if k else "",
                       jumps=t["jumps"], sprint_ticks=t["sprint_ticks"],
                       collision_ticks=t["collision_ticks"], all_ticks=t["ticks"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", nargs=2, action="append", metavar=("LABEL", "LANES.tsv"), required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    paths = {label: Path(file) for label, file in args.model}
    if len(paths) != len(args.model):
        parser.error("Use distinct labels")
    rows = list(compare(paths))
    with args.out.open("x", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=rows[0], delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


if __name__ == "__main__":
    main()
