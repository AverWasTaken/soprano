"""Compare ordinary sprint jumping and Fast Mode on the same real Minecraft runs."""

import argparse
from collections import defaultdict
from pathlib import Path

if __package__:
    from .benchmark import read, write
else:
    from benchmark import read, write


# Keep the task and stopping drills out of travel times for ordinary routes.
SECTIONS = ("minecraft", "field", "landings", "runways", "risers", "interactions")
GROUPS = {
    "All travel courses": ("minecraft", "field"),
    "Natural terrain": ("caves", "unseen", "expedition", "outside"),
    "Core courses": ("minecraft",),
    "Caves": ("caves", "unseen", "expedition"),
    "Tracks": ("tracks",),
    "Effects and gear": ("modifiers",),
    "Field and parkour": ("field",),
    "Outdoor routes": ("outside",),
    "Hills and detours": ("detours", "flanks", "foothills", "grades"),
    "Small descents": ("downhills",),
    "One-block climbs": ("ascents",),
    "Turns and low ceilings": ("elbows", "beams"),
    "Parkour": ("parkour", "neos", "skyline", "switches", "circuits"),
    "Ice parkour": ("frost",),
    "Paths and snow": ("village",),
    "Shallow currents": ("streams",),
    "Ice and slime stops": ("landings",),
    "Runways": ("runways",),
    "Cave stairs": ("risers",),
    "Interactions": ("interactions",),
}
ORDER = ("normal", "sprint", "fast")
VALUES = ("ticks", "travel_ticks", "sprint_jumps", "sprint_ticks", "contacts", "stalls", "falls",
          "replans", "overshoots", "step_jumps", "held_sprints", "down_steps")


def collect(root):
    """Join by endpoint pair, verifying the actual jar, weights, seed and starting region."""
    ids, info, owners, rows = set(), {}, {}, []
    for folder in (*SECTIONS, "sprint", "fast-field"):
        path = root / folder
        if folder == "fast-field" and not path.exists():
            continue
        runs = {r["run"]: r for r in read(path / "runs.tsv") if r["model"] == "DISTILLED"}
        if not runs:
            raise ValueError(f"Missing Distilled runs in {path}")
        for r in read(path / "courses.tsv"):
            if r["model"] != "DISTILLED":
                continue
            name, preset = r["course"], r["preset"]
            run = runs[r["run"]]
            if preset not in ORDER or run["preset"] != preset:
                raise ValueError("Run and trial settings disagree")
            if folder in SECTIONS:
                if preset == "sprint" or (preset == "fast" and folder != "minecraft"):
                    raise ValueError(f"Unexpected control in {folder}")
                if owners.setdefault(name, folder) != folder:
                    raise ValueError(f"Duplicate course {name}")
            elif (name not in owners or (folder == "sprint" and preset != "sprint")
                  or (folder == "fast-field" and (preset != "fast" or owners[name] != "field"))):
                raise ValueError(f"Unexpected {preset} run for {folder} on {name}")
            if r["mode"] == "off" and int(r["cadence_actions"]):
                raise ValueError(f"Cadence ran in the Soprano control on {name}")
            ids.add((run["jar_sha256"], run["model_sha256"]))
            region = (run["seed"], run["region_sha256"], r["group"])
            if region != info.setdefault(name, region):
                raise ValueError(f"Different seed, starting blocks or course group for {name}")
            row = dict(section=owners[name], course=name, group=r["group"], preset=preset, mode=r["mode"],
                       run=r["run"], first=run["first"], result=r["result"])
            for field in VALUES:
                row[field] = int(r[field]) if r[field] else None
            rows.append(row)
    if len(ids) != 1:
        raise ValueError("Different jars or walking weights in jump comparison")
    return ids.pop(), rows


def pair(rows):
    groups = defaultdict(dict)
    for r in rows:
        name, preset, side = r["course"], r["preset"], r["mode"]
        if side in groups[name].setdefault(preset, {}):
            raise ValueError(f"Repeated {side} trial on {name}")
        groups[name][preset][side] = r
    for name, settings in groups.items():
        if not {"normal","sprint"} <= settings.keys():
            raise ValueError(f"Missing sprint jumping experiment for {name}")
        for race in settings.values():
            if race.keys() != {"on","off"} or race["on"]["run"] != race["off"]["run"]:
                raise ValueError(f"Unpaired attempts on {name}")
        if settings["normal"]["on"]["first"] != settings["sprint"]["on"]["first"]:
            raise ValueError(f"Different starting order in sprint comparison for {name}")
    return groups


def summarize(rows):
    races = pair(rows)
    for group, members in GROUPS.items():
        chosen = {k:v for k,v in races.items() if v["normal"]["on"]["section"] in members
                  or (v["normal"]["on"]["section"] in ("minecraft", "field")
                      and v["normal"]["on"]["group"] in members)}
        if not chosen:
            continue
        presets = [p for p in ORDER if any(p in v for v in chosen.values())]
        if any(v.keys() != set(presets) for v in chosen.values()):
            # Fast Mode field trials are optional. Combined groups can still
            # compare the two settings tested on every course.
            if {v["normal"]["on"]["section"] for v in chosen.values()} != {"minecraft", "field"}:
                raise ValueError(f"Partial Fast Mode control in {group}")
            presets = list(ORDER[:2])
        for pool in ("jump_setting", "all_settings"):
            modes = ("normal", "sprint") if pool == "jump_setting" else presets
            if pool == "all_settings" and len(modes) == 2:
                continue
            common = [v for v in chosen.values() if all(
                r["result"] == "success" for p in modes for r in v[p].values())]
            travel = [v for v in common if all(
                r["travel_ticks"] is not None for p in modes for r in v[p].values())]
            for p in modes:
                paired = [v for v in chosen.values() if all(r["result"] == "success" for r in v[p].values())]
                result = dict(group=group, pool=pool, preset=p, attempts=len(chosen),
                              common=len(common), timed=len(travel), paired=len(paired))
                for mode in ("off","on"):
                    samples = [v[p][mode] for v in chosen.values()]
                    result[mode+"_success"] = sum(r["result"] == "success" for r in samples)
                    result[mode+"_paired_ticks"] = sum(v[p][mode]["ticks"] for v in paired)
                    for key in VALUES:
                        pool_rows = travel if key == "travel_ticks" else common
                        result[mode+"_"+key] = sum(v[p][mode][key] for v in pool_rows)
                result["saved"] = result["off_ticks"] - result["on_ticks"]
                results = [v[p] for v in common]
                result["faster"] = sum(r["on"]["ticks"] < r["off"]["ticks"] for r in results)
                result["tied"] = sum(r["on"]["ticks"] == r["off"]["ticks"] for r in results)
                # Actual jump counts describe play after the switch. Only the
                # controlled setting comparison estimates the switch's effect.
                for label, sign in (("fewer", -1), ("equal", 0), ("more", 1)):
                    subset = []
                    for r in results:
                        difference = r["on"]["sprint_jumps"] - r["off"]["sprint_jumps"]
                        if (difference > 0) - (difference < 0) == sign:
                            subset.append(r)
                    result[label + "_jumps"] = len(subset)
                    result[label + "_saved"] = sum(r["off"]["ticks"] - r["on"]["ticks"] for r in subset)
                yield result


def report(root, jar, weights, inline=False):
    ids, rows = collect(root)
    if ids != (jar, weights):
        raise ValueError("The jumping controls used a different mod or actor")
    tables = list(summarize(rows))
    if inline:
        return dict(groups=GROUPS, totals=tables)
    details = {}
    for name, pairs in pair(rows).items():
        source = pairs["normal"]["on"]
        details[name] = {p: {side: {key: r[key] for key in ("result","ticks","travel_ticks","sprint_jumps")}
                             for side,r in race.items()} for p,race in pairs.items()}
        details[name].update(section=source["section"], group=source["group"])
    return dict(groups=GROUPS, totals=tables, courses=details)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--results", type=Path, default=Path(__file__).resolve().parents[1] / "results")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    ids, attempts = collect(args.results)
    totals = list(summarize(attempts))
    args.out.mkdir(parents=True, exist_ok=True)
    write(args.out / "comparison.tsv", totals)
    write(args.out / "attempts.tsv", attempts)
    print("Jar and walking network", *ids)
    for r in totals:
        if r["group"] not in ("Core courses", "Field and parkour", "Hills and detours", "Small descents"):
            continue
        print(*(r[k] for k in ("group","pool","preset","common","off_ticks","on_ticks","saved",
                                "off_sprint_jumps","on_sprint_jumps")))
