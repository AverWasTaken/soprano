"""Build the offline comparison from verified game runs and matching simulator summaries."""

import argparse
import base64
import csv
import gzip
import json
from pathlib import Path

if __package__:
    from .compare import checked_comparison
    from .recording import title
    from .reference.benchmark import read
    from .reference import approaches as starts, jumping
else:
    from compare import checked_comparison
    from recording import title
    from reference.benchmark import read
    from reference import approaches as starts, jumping


HERE = Path(__file__).resolve().parent
MODELS = {"Distilled": "distilled", "Full": "full", "Baseline": "base", "Direct": "direct"}
SETS = {"reserve-caves": "Reserve caves", "landing-challenge": "Challenges", "landing-test": "Standard",
        "landing-caves": "Original caves", "landing-audit": "Stair audit"}
ACTORS = ("Distilled", "Medium", "Full", "Takeoff", "Takeoff-Full", "Baseline", "Direct")
BENCHMARKS = {"reserve": ("Reserve caves", "cave_reserve"), "hard": ("Challenges", "challenge_test"),
              "std": ("Standard", "test"), "runway": ("Speed & stops", "runway_test")}


def model_name(raw):
    return raw.title().replace("_", "-")


def simulator(folder, destination):
    """Recompute a single four-way intersection from the original per-lane logs."""
    rows = []
    for name, title in SETS.items():
        group = name.split("-")[0]
        paths = {model: folder / group / f"{prefix}-{name}.tsv" for model, prefix in MODELS.items()}
        for row in checked_comparison(paths):
            if row["course"] == "ALL":
                rows.append(dict(group=title, **row))
    with destination.open("x", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=rows[0], delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def seven_way(folder, destination):
    """Use a new intersection of individual finishes across all seven actors."""
    rows = []
    versions = set()
    for suffix, (group, split) in BENCHMARKS.items():
        paths = {name: folder / f"{name}-{suffix}.tsv" for name in ACTORS}
        for row in checked_comparison(paths):
            if row["split"] != split:
                raise ValueError(f"Wrong evaluation split for {group}")
            versions.add(row["simulator_sha256"])
            if row["course"] == "ALL":
                rows.append(dict(group=group, **row))
    if len(versions) != 1:
        raise ValueError("Re-evaluate every group with one simulator")
    with destination.open("x", newline="") as stream:
        # Runway-only timing fields can be blank. Finish each row with the two hashes.
        fields = list(dict.fromkeys(key for row in rows for key in row))
        fields.sort(key=lambda field: field.endswith("_sha256"))
        writer = csv.DictWriter(stream, fieldnames=fields, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def measures(row, fields):
    return {key: float(row[key]) if row[key] != "" else None for key in fields.split()}


def model_finishes(modes, pairs):
    """Compare models on the same finishes, including jumps stock cannot path to."""
    by_group = {}
    for (preset, group, course, model), pair in pairs.items():
        for name in ("all", group):
            races = by_group.setdefault((preset, name), {})
            runners = races.setdefault(course, {})
            if model in runners:
                raise ValueError(f"Duplicate course {course} for {model}")
            runners[model] = pair["on"]
    for preset, groups in modes.items():
        if preset == "sim":
            continue  # Summed from the per-lane logs in checked_comparison.
        for group, actors in groups.items():
            races = by_group.get((preset, group), {})
            if any(set(runners) != actors.keys() for runners in races.values()):
                raise ValueError(f"Different courses in {preset} {group}")
            common = [r for r in races.values() if all(t["result"] == "success" for t in r.values())]
            timed = [r for r in common if all(t["travel_ticks"] is not None for t in r.values())]
            clocked = [r for r in common if all(t["elapsed_ms"] is not None for t in r.values())]
            for model, pair in actors.items():
                on = pair["on"]
                if on["attempts"] != len(races) or on["success"] != sum(
                        r[model]["result"] == "success" for r in races.values()):
                    raise ValueError(f"Course totals disagree for {preset} {group} {model}")
                record = {}
                for other in actors:
                    deltas = [r[other]["ticks"] - r[model]["ticks"] for r in common]
                    record[other] = dict(faster=sum(d > 0 for d in deltas), ties=deltas.count(0),
                                         slower=sum(d < 0 for d in deltas))
                on["shared"] = dict(common=len(common), common_ticks=sum(r[model]["ticks"] for r in common),
                                    timed=len(timed), travel_ticks=sum(r[model]["travel_ticks"] for r in timed),
                                    clocked=len(clocked), record=record,
                                    elapsed_ms=round(sum(r[model]["elapsed_ms"] for r in clocked), 3))


def records(game, matched, inline, *, runways=None, interactions=None, landings=None, field=None, risers=None):
    runs = read(game / "runs.tsv")
    jar = runs[0]["jar_sha256"]
    models = {}
    for r in runs:
        name = model_name(r["model"])
        actor = (r["model_sha256"], int(r["parameters"]))
        if r["jar_sha256"] != jar or models.setdefault(name, actor) != actor:
            raise ValueError("Different game jars or inconsistent model files")
    data = {"inline": inline, "sizes": {k: v[1] for k,v in models.items()},
            "jar": jar, "weights": {k: v[0] for k,v in models.items()}, "modes": {}, "courses": []}
    pairs = {}
    for row in read(game / "summary.tsv"):
        mode, group, model = row["preset"], row["group"], model_name(row["model"])
        if model not in models:
            raise ValueError("Missing game model")
        values = measures(row, "attempts success common common_ticks clocked elapsed_ms timed travel_ticks "
                               "stalls falls damage no_path miss lava timeouts overshoots replans jumps decisions "
                               "actor_p95 control_p95 control_over50 cadence_actions cadence_exit_actions "
                               "faster ties slower median_saved_pct cadence_sprint_jumps cadence_vetoes")
        entry = data["modes"].setdefault(mode, {}).setdefault(group, {}).setdefault(model, {})
        if row["mode"] in entry:
            raise ValueError("Duplicate results")
        entry[row["mode"]] = values
    if matched:
        for row in read(matched):
            model, group = row["model"], row["group"]
            if model not in models or row["actor_sha256"] != models[model][0]:
                raise ValueError(f"Simulator used different {model} weights")
            entry = data["modes"].setdefault("sim", {}).setdefault(group, {})
            if model in entry:
                raise ValueError("Duplicate simulator results")
            fields = "attempts success common common_ticks falls timeouts off_course overshoot_gt_half jumps stalls"
            if row.get("common_checkpoint_ticks"):
                fields += " common_checkpoint_ticks common_remaining_ticks"
            entry[model] = {"on": measures(row, fields)}
    for mode, groups in data["modes"].items():
        for actors in groups.values():
            if actors.keys() != models.keys():
                raise ValueError("Different models between groups")
            for pair in actors.values():
                if pair.keys() != ({"on"} if mode == "sim" else {"on", "off"}):
                    raise ValueError("Missing measured control")
            if len({(a["attempts"],a["common"]) for pair in actors.values() for a in pair.values()}) != 1:
                raise ValueError("Timing rows must use the same set of successful courses")
    for row in read(game / "courses.tsv"):
        mode, group, name, model = row["preset"], row["group"], row["course"], model_name(row["model"])
        key = mode, group, name, model
        pair = pairs.setdefault(key, dict(preset=mode, group=group, name=name, label=title(name), model=model))
        if row["mode"] in pair:
            raise ValueError("Duplicate trial")
        gap = row.get("ticks_since_cadence")
        pair[row["mode"]] = dict(result=row["result"], last=row.get("cadence_last_action"),
                                  since=int(gap) if gap else None, **measures(
            row, "ticks travel_ticks elapsed_ms cadence_actions cadence_resumes jumps replans shortcut_blocks "
                 "cadence_sprint_jumps cadence_offset_max cadence_vetoes"))
        if "active" in row:
            pair[row["mode"]].update(measures(row, "active direct flight recovery unowned unknown "
                                                   "contacts climb_contacts clean_ascents ascents"))
        if "down_steps" in row:
            pair[row["mode"]].update(measures(row, "down_steps step_jumps held_sprints"))
    if any("off" not in p or "on" not in p for p in pairs.values()):
        raise ValueError("Missing trial")
    model_finishes(data["modes"], pairs)
    if not inline:
        data["courses"] = list(pairs.values())
    for key, folder in (("runways", runways), ("interactions", interactions), ("landings", landings),
                        ("field", field), ("risers", risers)):
        if not folder:
            continue
        # These stress tests had their own selection rules. Never fold them
        # into either main preset's completion or speed figures.
        separate = records(folder, None, inline)
        if any(data[k] != separate[k] for k in ("jar", "sizes", "weights")):
            raise ValueError(f"Different jar or models in {key}")
        if set(separate["modes"]) != {"normal"} or key in data["modes"]:
            raise ValueError(f"Expected a distinct normal-mode group for {key}")
        groups = separate["modes"]["normal"]
        data["modes"][key] = groups if key == "field" or key == "landings" and "turns" in groups else {"all": groups["all"]}
        data["courses"].extend(dict(c, preset=key) for c in separate["courses"])
    return data


def galleries(directory, physics=False):
    """Accept only pages produced with this viewer, including its escaped JSON block."""
    start, end = (HERE / "viewer.html").read_bytes().split(b'id="bundle">null</script>')
    fragment = (HERE / "galleries.html").read_text()
    for name in (("Minecraft", "Simulator", "Physics") if physics else ("Minecraft", "Simulator")):
        content = (directory / f"{name}.html").read_bytes()
        if (not content.startswith(start + b'id="bundle">[{') or not content.endswith(b']</script>' + end)
                or content.find(b'<', len(start)) != len(content) - len(end) - len(b'</script>')):
            raise ValueError(f"Rebuild {name}.html with the current viewer")
        encoded = base64.b64encode(gzip.compress(content, compresslevel=6, mtime=0)).decode("ascii")
        fragment = fragment.replace(f"@{name}@", encoded)
    return fragment.replace("@Physics@", "")


def jump_checks(folder):
    """Keep independent starts separate from timed course finishes."""
    raw = starts.read(folder)
    previous = starts.read(folder / "bend")
    rows = list(starts.summarize(raw, previous))
    if read(folder / "paired.tsv") != [{k: str(v) for k, v in row.items()} for row in rows]:
        raise ValueError("Regenerate the matched takeoffs from the player recordings")
    digest = (folder / "model.sha256").read_text().split()[0]
    if len(digest) != 64 or set(digest) - set("0123456789abcdef"):
        raise ValueError("Missing takeoff model checksum")
    result = {"actor": digest, "groups": [r for r in rows if r["kit"] != "all"]}
    setup = folder / "setup"
    if setup.is_dir():
        after = list(starts.assisted(starts.read(setup), {k: v for k, v in raw.items() if k[0] == "covered"}))
        if read(setup / "paired.tsv") != [{k: str(v) for k, v in row.items()} for row in after]:
            raise ValueError("Regenerate the covered stair comparison from the player recordings")
        walking = (setup / "walking.sha256").read_text().split()[0]
        if len(walking) != 64 or set(walking) - set("0123456789abcdef"):
            raise ValueError("Missing walking model checksum")
        result.update(walking=walking, setup=[r for r in after if r["kit"] != "all"])
    return result


def render(game, matched, output, inline=False, *, runways=None, interactions=None, landings=None, field=None,
           risers=None, embed=None, physics=False, approaches=None, settings=None):
    if output.suffix.lower() != ".html" or output.exists():
        raise ValueError("Choose a new HTML output")
    data = records(game, matched, inline, runways=runways, interactions=interactions, landings=landings,
                   field=field, risers=risers)
    data["physics"] = physics
    if settings:
        data["jumping"] = jumping.report(settings, data["jar"], data["weights"]["Distilled"], inline)
        for name, item in data["jumping"].get("courses", {}).items():
            item["label"] = title(name)
    if approaches is not None and not inline:
        data["approaches"] = jump_checks(approaches)
    if physics:
        reference = (embed or output.parent) / "Physics.html"
        if inline or not reference.is_file() or b'"source":"reference"' not in reference.read_bytes():
            raise ValueError("Include the verified Physics.html gallery with the complete results")
    template = (HERE / "report.html").read_text()
    marker = 'id="scores">null</script>'
    if marker not in template:
        raise ValueError("Invalid report template")
    if embed:
        if inline:
            raise ValueError("Use --embed with the complete results page")
        template = template.replace("</body>", galleries(embed, physics) + "\n</body>")
    payload = json.dumps(data, allow_nan=False, separators=(",", ":")).replace("<", r"\u003c")
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("x") as stream:
        stream.write(template.replace(marker, 'id="scores">' + payload + '</script>'))
    print(output.resolve())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--game", type=Path, default=HERE / "results/minecraft")
    parser.add_argument("--matched", type=Path, help="Simulator comparison table. Defaults to seven.tsv for the current models")
    parser.add_argument("--runways", type=Path, help="Add a separate comparison of high-speed stops")
    parser.add_argument("--interactions", type=Path, help="Add a separate comparison of handoffs and changing blocks")
    parser.add_argument("--landings", type=Path, help="Add a separate comparison for ice and slime regressions")
    parser.add_argument("--risers", type=Path, help="Retest the two early failures on a cave staircase")
    parser.add_argument("--approaches", type=Path, help="Include verified starts under different roofs and effects")
    parser.add_argument("--field", type=Path, help="Add real climbs, outdoor routes, detours and parkour")
    parser.add_argument("--settings", type=Path, help="Results root with paired sprint jumping controls")
    parser.add_argument("--embed", type=Path, help="Include replay pages from this folder for single-file playback")
    parser.add_argument("--physics", action="store_true", help="Include Physics.html alongside the game and training replays")
    recount = parser.add_mutually_exclusive_group()
    recount.add_argument("--recount", type=Path, help="Recompute the original four-actor --matched table")
    recount.add_argument("--recount-seven", type=Path, help="Recompute --matched from all seven actors' lane reports")
    parser.add_argument("--inline", action="store_true", help="Render the comparison alone without gallery links")
    parser.add_argument("--out", type=Path)
    args = parser.parse_args()
    if not args.matched:
        args.matched = HERE / "results/simulator" / ("matched.tsv" if args.recount else "seven.tsv")
    if args.recount:
        simulator(args.recount, args.matched)
    if args.recount_seven:
        seven_way(args.recount_seven, args.matched)
    if args.out:
        render(args.game, args.matched, args.out, args.inline, runways=args.runways,
               interactions=args.interactions, landings=args.landings, field=args.field, risers=args.risers,
               embed=args.embed, physics=args.physics, approaches=args.approaches, settings=args.settings)
    if not args.out and not args.recount and not args.recount_seven:
        parser.error("Provide --out, --recount or --recount-seven")


if __name__ == "__main__":
    main()
