"""Match complete parkour attempts, including refusals, on either side of setup strides."""
import argparse
import csv
from pathlib import Path
import re
import sys

SUITES = ("ice", "brake", "dry", "rush", "climbs", "bends", "tunnels", "covered", "standard", "descents")
COLUMNS = ("control", "family", "starts", "before", "finished", "gained", "lost", "landings",
           "declined", "contacts", "falls")


def results(root, mode, suite):
    path = root / f"held-{mode}-{suite}.tsv"
    with path.open() as stream:
        rows = [r for r in csv.DictReader(stream, delimiter="\t") if r["kind"] == "ALL"]
    if len(rows) != 1:
        raise ValueError(f"{path} needs one total")
    totals = {k: int(v) for k, v in rows[0].items() if k != "kind"}
    missed = [int(i) for i in re.findall(r"\blane=(\d+)\b", path.with_suffix(".log").read_text())]
    starts = totals["maps"]
    if (starts <= 0 or starts != totals["finished"] + len(missed)
            or totals["unsolved"] != len(set(missed)) or len(missed) != len(set(missed))
            or any(i >= starts for i in missed)):
        raise ValueError(f"{path} needs complete logs of all declined jumps")
    return totals, set(missed)


def compare(previous, current, suites=SUITES):
    def models(root):
        return [line.split()[0] for line in (root / "actors.sha256").read_text().splitlines()]

    old, new = models(previous), models(current)
    if len(old) < 2 or len(new) != 3 or new[:2] != old[:2]:
        raise ValueError("Use the same Flight and Approach models for both runs")
    for mode in ("combo", "mouse"):
        totals = [0] * (len(COLUMNS)-2)
        for suite in suites:
            before, rejected = results(previous, mode, suite)
            now, declined = results(current, mode, suite)
            if now["maps"] != before["maps"]:
                raise ValueError(f"{mode} {suite} needs equal map counts")
            row = (now["maps"], before["finished"], now["finished"], len(rejected-declined),
                   len(declined-rejected), now["landings"], len(declined), now["contacts"], now["falls"])
            totals = [a+b for a, b in zip(totals, row)]
            yield mode, suite, *row
        yield mode, "ALL", *totals


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("previous", type=Path, help="Earlier check-approach.sh output, including logs")
    parser.add_argument("current", type=Path, help="Same check with WALKING_MODEL set")
    args = parser.parse_args()
    table = csv.writer(sys.stdout, delimiter="\t", lineterminator="\n")
    table.writerow(COLUMNS)
    table.writerows(compare(args.previous, args.current))


if __name__ == "__main__":
    main()
