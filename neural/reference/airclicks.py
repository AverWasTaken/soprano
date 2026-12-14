"""Check one-tick interactions at takeoff with the packaged movement controller."""
import argparse
import csv
from collections import Counter
from pathlib import Path
import re


def evaluate(lines, attempts):
    """The recorder presses at playerTick t, between the inputs for t-1 and t."""
    decisions, presses, releases, protected = {}, {}, {}, set()
    for text in lines:
        line = text.partition("[STDOUT]: ")[2] or text
        if "playerTick=" not in line:
            continue
        if line.startswith("CADENCE tick="):
            row = dict(re.findall(r"(\w+)=(\S+)", line))
            decisions[int(row["playerTick"])] = row
        elif line.startswith("CADENCE landingBeforeInteraction "):
            protected.add(int(re.search(r"playerTick=(\d+)", line)[1]))
        elif line.startswith(("SOPRANO_COURSE_AIR_CLICK ", "SOPRANO_COURSE_AIR_RELEASE ")):
            row = dict(re.findall(r"(\w+)=(\S+)", line))
            if row["mode"] != "on":
                raise ValueError("Unexpected click in the control")
            at = int(row["playerTick"])
            events = presses if "_CLICK " in line else releases
            if at in events:
                raise ValueError("Duplicate click event")
            events[at] = row["course"]
    if not presses or {t+1: name for t, name in presses.items()} != releases:
        raise ValueError("Expected attack presses, each released exactly one tick later")
    if not protected.issubset(presses):
        raise ValueError("Unrelated interaction in the takeoff test")

    counts = Counter()
    errors = []
    for tick, course in presses.items():
        launch = decisions.get(tick-1, {})
        action = launch.get("action")
        if action in ("NEO", "FLIGHT", "CORNER"):
            kind = action
        elif launch.get("exit") in ("CARRY", "CUSHION"):
            kind = launch["exit"]
        else:
            counts["other"] += 1
            continue
        counts[kind] += 1
        if tick not in protected or tick not in decisions:
            errors.append(f"{course} at {tick} lost {kind} controls")
    if sum(counts.values()) == counts["other"]:
        raise ValueError("No jump required a protected landing")
    names = set()
    for row in attempts:
        if row["mode"] == "off":
            if int(row["cadence_actions"]):
                raise ValueError("Unexpected Cadence input in the control")
            continue
        names.add(row["course"])
        if row["result"] != "success" or int(row["falls"]) or float(row["min_health"]) < 20:
            errors.append(row["course"]+" "+row["result"])
    if names != set(presses.values()):
        raise ValueError("Each tested course must include an airborne interaction")
    return counts, errors


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("run", type=Path)
    path = cli.parse_args().run
    if "scenario passed" not in (path / "summary.md").read_text():
        cli.error("Incomplete run")
    with (path / "gradle.log").open(errors="replace") as log, (path / "courses.tsv").open() as file:
        counts, errors = evaluate(log, csv.DictReader(file, delimiter="\t"))
    print(sum(counts.values()), "one-tick presses", dict(counts))
    for error in errors:
        print(error)
    if errors:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
