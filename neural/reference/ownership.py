"""Measure active input ownership, raised landings and latency in paired HP courses."""

import argparse
from collections import Counter, defaultdict
import csv
from itertools import groupby
from pathlib import Path
import sys

if __package__:
    from . import benchmark
    from .courses import takeoff
else:
    import benchmark
    from courses import takeoff


GROUPS = {
    **benchmark.FIELD_GROUPS,
    "changes": "barrier sinkhole surge slowzone sprintlock pausegap cancelgap",
    "tasks": "mine bridge ladder",
    "runways": "longstone longfloat longpack longblue longfrost blueboost bluefloat blueroof freezing melting icebend iceedge",
    "risers": "stairturn stairsummit",
    "endurance": "endurance",
}
GROUP = {course: group for group, names in GROUPS.items() for course in names.split()}
ACTIVE = {"W", "A", "S", "D", "Jump"}
INPUTS = ("active", "direct", "flight", "recovery", "unowned", "unknown")
CONTACTS = ("contacts", "major_contacts", "climb_contacts", "major_climb_contacts", "clean_ascents")


def ownership(samples, controls):
    """A command at playerTick t affects the keys recorded at t+1 (benchmark.actions)."""
    if "keys" not in samples[0]:
        return dict.fromkeys(INPUTS)
    ticks = [row.get("player_tick") for row in samples[1:]]
    if controls is not None and (not all(ticks) or len(set(ticks)) != len(ticks)
                                 or not controls.keys() <= set(map(int, ticks))):
        controls = None
    counts = dict.fromkeys(INPUTS, 0)
    for row in samples[1:]:
        if ACTIVE.isdisjoint(row["keys"].split()):
            continue
        counts["active"] += 1
        if controls is None:
            counts["unknown"] += 1
            continue
        action = controls.get(int(row["player_tick"]))
        if action is None:
            counts["unowned"] += 1
        elif action == "FLIGHT":
            counts["flight"] += 1
        elif action.isupper():
            counts["direct"] += 1
        elif action.islower():
            counts["recovery"] += 1
        else:
            counts["unknown"] += 1
    return counts


def landings(samples):
    """Keep the contacts with the next obstacle after clearing a lip out of that climb."""
    counts = dict.fromkeys(CONTACTS, 0)
    counts.update(ascents=0, unfinished_jumps=0, jump_dy=0.0)
    start = None
    for i, row in enumerate(samples[1:], 1):
        if row.get("horizontal") == "true":
            counts["contacts"] += 1
            counts["major_contacts"] += row.get("minor") == "false"
        if takeoff(samples[i-1], row):
            start = i
        if start is None or row["ground"] != "true":
            continue
        height = float(row["y"])
        dy = height - float(samples[start-1]["y"])
        counts["jump_dy"] += dy
        if dy > 1e-5:
            counts["ascents"] += 1
            clean = True
            for air in samples[start:i]:
                if float(air["y"]) >= height - 1e-5:
                    break
                if air.get("horizontal") == "true":
                    counts["climb_contacts"] += 1
                    counts["major_climb_contacts"] += air.get("minor") == "false"
                    clean = False
            counts["clean_ascents"] += clean
        start = None
    counts["unfinished_jumps"] = int(start is not None)
    if any(r.get("horizontal") not in ("true", "false") for r in samples[1:]):
        counts.update(dict.fromkeys(CONTACTS))
    elif any(r.get("minor") not in ("true", "false") for r in samples[1:]):
        counts.update(major_contacts=None, major_climb_contacts=None)
    return counts


def timing(rows):
    # A preselected FLIGHT input has controller cost but no new inference.
    actor = [r for r in rows if int(r["actor_ns"]) > 0]
    result = dict(actor_n=len(actor), actor_zero=len(rows)-len(actor), control_n=len(rows))
    for key, selected in (("actor", actor), ("control", rows)):
        result.update(benchmark.quantiles(selected, key))
        result[key+"_max"] = round(max(int(t[key+"_ns"]) for t in selected) / 1e6, 4) if selected else None
        if not selected:
            result[key+"_over50"] = None
    return result


def metrics(rows, times):
    """Pool ticks and raw timings. Leave totals blank if some attempts lack a column."""
    result = {}
    for name in (*INPUTS, *CONTACTS, "ascents", "unfinished_jumps", "jump_dy"):
        values = [r[name] for r in rows]
        result[name] = sum(values) if None not in values else None
    result["jump_dy"] = round(result["jump_dy"], 4)
    known = result["active"] is not None and not result["unknown"]
    owned = result["active"] - result["unowned"] if known else None
    result.update(owned=owned, owned_pct=round(100*owned/result["active"], 2) if known and result["active"] else None)
    paired = [r for r in rows if r["gain_ticks"] is not None]
    stock = sum(r["stock_ticks"] for r in paired)
    gain = sum(r["gain_ticks"] for r in paired)
    travel = [r["travel_gain"] for r in paired]
    result.update(paired=len(paired), paired_off_ticks=stock if paired else None,
                  paired_on_ticks=stock-gain if paired else None, gain_ticks=gain if paired else None,
                  travel_gain_ticks=sum(travel) if travel and None not in travel else None,
                  gain_pct=round(100*gain/stock, 2) if stock else None)
    return result | timing(times)


def attempts(run, variant):
    records = benchmark.read(run / "courses.tsv")
    by_key = {(r["course"], r["mode"]): r for r in records}
    if not records or len(by_key) != len(records) or set(by_key) != {
            (r["course"], mode) for r in records for mode in ("on", "off")}:
        raise ValueError(f"Expected one completed off/on pair per course in {run}")

    log = run / "gradle.log"
    controls = None
    if log.exists():
        try:
            with log.open(errors="replace") as stream:
                controls, _ = benchmark.actions(stream)
        except ValueError as exc:
            print(f"{run}: ownership unavailable ({exc})", file=sys.stderr)

    digest = run / "jar.sha256"
    jar = digest.read_text().split()[0] if digest.exists() else ""
    latency = run / "latency.tsv"
    times = defaultdict(list)
    configs = set()
    if latency.exists():
        for t in benchmark.read(latency):
            key = t["course"], t["mode"]
            if key not in by_key or key[1] != "on":
                raise ValueError(f"Unexpected timing {key} in {run}")
            configs.add((t.get("model", ""), t.get("fast_mode", "")))
            times[key].append(t)
    if len(configs) > 1:
        raise ValueError(f"Mixed models or presets in {run}")
    model, fast = next(iter(configs), ("", ""))
    meta = dict(variant=variant or jar[:12] or "no-jar-hash", jar_sha256=jar, model=model, fast_mode=fast)
    seen = set()
    with (run / "course-ticks.tsv").open(newline="") as stream:
        ticks = csv.DictReader(stream, delimiter="\t")
        for key, group in groupby(ticks, lambda r: (r["course"], r["mode"])):
            if key not in by_key or key in seen:
                raise ValueError(f"Unexpected samples {key} in {run}")
            seen.add(key)
            course, mode = key
            samples, record = list(group), by_key[key]
            if (not record["result"] or samples[-1]["result"] != record["result"]
                    or int(record["ticks"]) != len(samples)-1
                    or any(int(r["tick"]) != i for i, r in enumerate(samples))):
                raise ValueError(f"Incomplete samples {key} in {run}")
            commands = controls.get(key, {}) if controls is not None else None
            if mode == "off" and commands:
                raise ValueError(f"Cadence acted in stock trial {course} in {run}")
            if commands is not None and str(len(commands)) != record.get("cadence_actions"):
                commands = None
            off, on = by_key[course, "off"], by_key[course, "on"]
            paired = course != "cancelgap" and off["result"] == on["result"] == "success"
            stock = int(off["ticks"])
            travel = paired and off.get("travel_ticks") and on.get("travel_ticks")
            data = dict(run=run.name, course=course, result=record["result"], ticks=len(samples)-1,
                        stock_ticks=stock, gain_ticks=stock-int(on["ticks"]) if paired else None,
                        travel_gain=int(off["travel_ticks"])-int(on["travel_ticks"]) if travel else None)
            data.update(ownership(samples, commands))
            data.update(landings(samples))
            yield meta | dict(group=GROUP.get(course, benchmark.category(course)), mode=mode), data, times[key]
    if seen != by_key.keys():
        raise ValueError(f"Missing course samples in {run}")


def assemble(runs):
    courses, summary = [], []
    buckets = defaultdict(list)
    for variant, path in runs:
        for meta, data, times in attempts(path, variant):
            courses.append(meta | {k: data[k] for k in ("run", "course", "result", "ticks")} | metrics([data], times))
            for group in (meta["group"], "all"):
                key = tuple((meta | dict(group=group)).items())
                buckets[key].append((data, times))
    for key, items in sorted(buckets.items()):
        rows = [r for r, _ in items]
        outcomes = Counter("cancelled" if r["course"] == "cancelgap" and r["result"] == "success"
                           else r["result"] for r in rows)
        results = " ".join(f"{name}={count}" for name, count in sorted(outcomes.items()))
        summary.append(dict(key) | dict(attempts=len(rows), results=results)
                       | metrics(rows, [t for _, times in items for t in times]))
    return courses, summary


def describe(summary):
    def value(v):
        return "?" if v in ("", None) else v

    for row in summary:
        if row["mode"] == "off":
            stock = row["results"]
            continue
        r = {k: value(v) for k, v in row.items()}
        if row["paired"]:
            r["gain_ticks"] = f"{row['gain_ticks']:+d}"
        yield ("{variant} {model} fast={fast_mode} {group}  off[{stock}] on[{results}]  "
               "gain={gain_ticks} ticks/{paired} pairs  "
               "owned={owned}/{active} ({owned_pct}%) direct={direct} FLIGHT={flight} recovery={recovery} "
               "unowned={unowned} unknown={unknown}  clean={clean_ascents}/{ascents} climb={climb_contacts} "
               "contacts={contacts}").format(stock=stock, **r)
        if row["group"] == "all":
            for name in ("actor", "control"):
                p = "/".join(str(r[f"{name}_p{q}"]) for q in (50, 95, 99))
                yield (f"  {name} n={r[name+'_n']} p50/95/99={p} ms  >50ms={r[name+'_over50']} "
                       f"max={r[name+'_max']} ms")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("runs", nargs="+", metavar="[LABEL=]RUN")
    parser.add_argument("--variant", help="default label for unlabelled runs")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    runs = []
    for arg in args.runs:
        label, _, path = arg.rpartition("=")
        runs.append((label or args.variant, Path(path).resolve()))
    if len({path for _, path in runs}) != len(runs):
        parser.error("Duplicate run directory")
    if any(args.out.resolve().is_relative_to(path) for _, path in runs):
        parser.error("Choose an output directory outside the input runs")
    try:
        courses, summary = assemble(runs)
        report = "\n".join(describe(summary)) + "\n"
        args.out.mkdir(parents=True, exist_ok=True)
        if any((args.out / name).exists() for name in ("courses.tsv", "summary.tsv", "summary.txt")):
            parser.error("Output already exists")
        benchmark.write(args.out / "courses.tsv", courses)
        benchmark.write(args.out / "summary.tsv", summary)
        with (args.out / "summary.txt").open("x") as out:
            out.write(report)
    except (OSError, ValueError, KeyError) as exc:
        parser.error(str(exc))
    print(report, end="")


if __name__ == "__main__":
    main()
