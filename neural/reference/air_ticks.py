"""Inspect sprint losses between real takeoff and touchdown in a Survival course recording."""
import csv
from itertools import groupby
from math import hypot
from pathlib import Path
import sys


def check(rows):
    launches = air = lost = collisions = 0
    details = []
    beside = []
    launch_losses = []
    flight = []
    previous = None
    for sample in rows:
        if sample["jump"] == "true":
            launches += 1
            flight = [sample]
            if previous and previous["sprint"] == "true" and sample["sprint"] != "true":
                launch_losses.append(sample["tick"])
            # The first airborne sample is already one boosted stride past takeoff.
            if previous and previous.get("walk_into"):
                for marker in previous["walk_into"].split(";"):
                    x, _, z = map(int, marker.split(","))
                    px, pz = float(previous["x"]), float(previous["z"])
                    dx, dz = float(sample["x"]) - px, float(sample["z"]) - pz
                    # The trailing side clears the marker at .5 + .3 along the exit axis.
                    along = (px - x - .5) * (1 if dx > 0 else -1) if abs(dx) > abs(dz) else (pz - z - .5) * (1 if dz > 0 else -1)
                    if max(abs(px - x - .5), abs(pz - z - .5)) < 1.25 and along < .8:
                        beside.append(sample["tick"])
                        break
        elif flight:
            flight.append(sample)
        previous = sample
        if not flight or sample["ground"] != "true":
            continue
        first = flight[0]
        flight, samples = [], flight[:-1]
        if first["sprint"] != "true":
            continue
        air += len(samples)
        for r in samples:
            if r["sprint"] == "true":
                continue
            lost += 1
            collisions += r["horizontal"] == "true"
            if not details or details[-1][0] != first["tick"]:
                distance = hypot(float(r["goal_x"]) - float(r["x"]), float(r["goal_z"]) - float(r["z"]))
                details.append((first["tick"], r["tick"], sample["tick"], round(distance, 2),
                                r["keys"].strip() or "coast", r["horizontal"]))
    return launches, air, lost, collisions, details, beside, launch_losses


def main(directory):
    with (directory / "course-ticks.tsv").open() as source:
        data = csv.DictReader(source, delimiter="\t")
        for (course, mode), group in groupby(data, lambda row: (row["course"], row["mode"])):
            if mode != "on":
                continue
            launches, air, lost, collided, details, beside, launch_losses = check(group)
            print(f"{course:14} {launches:2} jumps {air:3} sprint-flight ticks {lost:3} off {collided:2} hit")
            if launch_losses:
                print("  sprint off on takeoff at " + ", ".join(launch_losses))
            if beside:
                print("  launched beside a highlighted block at " + ", ".join(beside))
            for start, drop, end, distance, keys, wall in details:
                print(f"  flew {start}..{end}, sprint lost at {drop}, {distance} from goal, keys {keys}, contact {wall}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
