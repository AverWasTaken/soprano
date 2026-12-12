"""Rank exported snapshots on three equally sized validation sets before opening test results."""

import argparse
import csv
import json
from pathlib import Path

if __package__:
    from .compare import compare
else:
    from compare import compare


SPLITS = {"std": "validation", "hard": "challenge_validation", "cave": "cave_validation"}


def rank(prefixes):
    if len(prefixes) < 2:
        raise ValueError("Supply at least two candidates")
    rows = {name: {"candidate": name} for name in prefixes}
    reference = None
    for tag, split in SPLITS.items():
        reports = {}
        for name, stem in prefixes.items():
            report = Path(f"{stem}-{tag}.tsv")
            summary = json.loads(report.with_suffix(".json").read_text())
            if summary["split"] != split:
                raise ValueError(f"{report} needs the {split} split")
            match = (summary["seed"], summary["simulator_sha256"], summary["episodes"])
            if reference is None:
                reference = match
            if reference != match:
                raise ValueError(f"Different seed, simulator or validation count for {report}")
            row = rows[name]
            if row.setdefault("actor_sha256", summary["actor_sha256"]) != summary["actor_sha256"]:
                raise ValueError(f"Mixed models for {name}")
            reports[name] = report
        # compare() also checks lane IDs, course names and route lengths for every candidate.
        for score in compare(reports):
            if score["course"] != "ALL":
                continue
            if score["attempts"] != reference[2]:
                raise ValueError("Incomplete validation report")
            row = rows[score["model"]]
            row[tag + "_success"] = score["success"]
            row[tag + "_ticks"] = score["mean_common_ticks"]
            for metric in ("success", "attempts", "falls", "timeouts", "off_course",
                           "common", "common_ticks", "stalls", "overshoot_gt_half"):
                row[metric] = row.get(metric, 0) + score[metric]
    # Count every failure, including an early fall. Compare speed only where all candidates finished.
    return sorted(rows.values(), key=lambda r: (-r["success"], r["falls"], r["common_ticks"],
                                               r["stalls"], r["overshoot_gt_half"], r["candidate"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("prefixes", nargs="+", type=Path, help="Prefix for -{std,hard,cave}.{json,tsv}")
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    choices = {path.name: path for path in args.prefixes}
    if len(choices) != len(args.prefixes):
        parser.error("Candidate names must be distinct")
    rows = rank(choices)
    with args.out.open("x", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=rows[0], delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print("Selected", rows[0]["candidate"], rows[0]["actor_sha256"])


if __name__ == "__main__":
    main()
