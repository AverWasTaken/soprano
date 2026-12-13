"""Count successful, declined and failed Minecraft takeoffs, including matched starts."""

import argparse
import csv
from collections import defaultdict
from dataclasses import dataclass
import gzip
from pathlib import Path
import sys


@dataclass(frozen=True)
class Run:
    start: tuple
    result: str
    ticks: int
    first: bool
    sprint: bool
    lead: int
    preparation: int = 0
    trajectory: str = ""


def read(folder, only=None):
    """A lane ID is local to one seed, terrain, geometry and loadout."""
    runs = {}
    for file in sorted(folder.glob("*.tsv.gz")):
        with gzip.open(file, "rt", newline="") as payload:
            reader = csv.DictReader(payload, delimiter="\t")
            category = reader.fieldnames[0]
            if category not in ("surface", "tunnel", "covered") or only and category != only:
                continue
            for row in reader:
                key = (category, row[category], row["kit"], int(row["seed"]), int(row["lane"]))
                start = tuple(float(row[d]) for d in ("x", "z", "vx", "vz"))
                result = row["result"]
                if key in runs:
                    raise ValueError(f"Duplicate approach {key}")
                if result not in ("success", "failed", "declined"):
                    raise ValueError(f"Unknown outcome for {key}")
                if result == "success" and (int(row["contacts"]) or int(row["flags"]) or int(row["landed"]) < 1):
                    raise ValueError(f"Inconsistent landing for {key}")
                prep = int(row.get("setup_steps") or 0)
                lead = int(row["lead"] or 0)
                if not 0 <= prep <= min(2, lead):
                    raise ValueError(f"Unexpected preparation steps at {key}")
                runs[key] = Run(start, result, int(row["landed"] or 0), not prep and row["rank"] == "0",
                                row["sprint"] == "true", lead, prep, row.get("trajectory_sha256", ""))
    if not runs:
        raise ValueError(f"No approach data in {folder}")
    return runs


def summarize(current, previous=None):
    """Count gains and losses on identical inputs. Compare timing only after two safe landings."""
    previous = previous or {}
    lost = previous.keys() - current.keys()
    if lost:
        raise ValueError(f"Missing previous start {min(lost)}")
    by_group = defaultdict(list)
    for key, run in current.items():
        category, name, kit, _, _ = key
        before = previous.get(key)
        if before and before.start != run.start:
            raise ValueError(f"Different position or velocity at {key}")
        shape = name if category == "surface" else name.split("-")[-1]
        for group in (("all", "all", "all"), (category, "all", "all"), (category, shape, kit)):
            by_group[group].append((run, before))
    for (category, shape, kit), pairs in sorted(by_group.items()):
        success = [s for s, _ in pairs if s.result == "success"]
        matched = [(s, p) for s, p in pairs if p]
        both = [(s, p) for s, p in matched if s.result == p.result == "success"]
        yield dict(series=category, shape=shape, kit=kit, starts=len(pairs), landed=len(success),
                   declined=sum(s.result == "declined" for s, _ in pairs),
                   failed=sum(s.result == "failed" for s, _ in pairs),
                   first=sum(s.first for s in success), runup=sum(s.lead > 0 for s in success),
                   sprint_launch=sum(s.sprint for s in success), landing_ticks=sum(s.ticks for s in success),
                   matched=len(matched), both=len(both),
                   gained=sum(s.result == "success" and p.result != "success" for s, p in matched),
                   lost=sum(s.result != "success" and p.result == "success" for s, p in matched),
                   earlier_ticks=sum(p.ticks for _, p in both), current_ticks=sum(s.ticks for s, _ in both))


def assisted(raw, previous):
    """An extra stride may only replace a refusal. Replay all previously accepted starts unchanged."""
    if raw.keys() != previous.keys():
        raise ValueError("Expected the same covered starts in both captures")
    for key, run in raw.items():
        before = previous[key]
        if key[0] != "covered" or before.preparation or not (
                run == before or run.preparation and before.result == "declined" and run.result == "success"):
            raise ValueError(f"Unexpected change to the original jump at {key}")
    for row in summarize(raw, previous):
        if row["series"] == "all":
            continue
        matches = [r.preparation for (series, name, kit, _, _), r in raw.items() if r.preparation
                   and (row["kit"] == "all" or (kit == row["kit"] and name.split("-")[-1] == row["shape"]))]
        yield dict(row, one=matches.count(1), two=matches.count(2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, help="Directory of verified .tsv.gz captures")
    parser.add_argument("--previous", type=Path, help="Previous version with the same starting states")
    parser.add_argument("--setup", action="store_true", help="Compare extra ground strides on covered stairs")
    args = parser.parse_args()
    if args.setup:
        if args.previous is None:
            parser.error("--setup requires --previous with the unassisted jumps")
        rows = list(assisted(read(args.folder), read(args.previous, only="covered")))
    else:
        rows = list(summarize(read(args.folder), read(args.previous) if args.previous else None))
    out = csv.DictWriter(sys.stdout, rows[0].keys(), delimiter="\t", lineterminator="\n")
    out.writeheader()
    out.writerows(rows)


if __name__ == "__main__":
    main()
