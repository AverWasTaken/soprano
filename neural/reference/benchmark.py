"""Consolidate real 26.4 trials. Compare timings on courses completed by every controller."""

import argparse
from collections import defaultdict
import csv
import gzip
import hashlib
from itertools import groupby
import math
from pathlib import Path
import re
import statistics
import zipfile

if __package__:
    from .courses import takeoff
    from .tick_metrics import downhill_counts, landings, ownership
else:
    from courses import takeoff
    from tick_metrics import downhill_counts, landings, ownership


DEVELOPMENT = set("grotto ravine karst vein deepslate basin crawl gallery switchback shaft".split())
MODIFIERS = set("speed slowness boost float nosprint soulsand slime honey water depth".split())
UNSEEN = set("rift spine shelf fold limestone rise passage slope chute vault chimney room cleft descent scree arch".split())
EXPEDITION = set("outcrop fault squeeze horseshoe traverse crosscut undulation narrows".split())
LANDINGS = {"slimegaps", "glacier", "glacierwide"}
TURNS = set("turnleft turnright turnpack turnspeed turnboost turnlow".split())
FIELD_GROUPS = {
    "downhills": "loneledge earlydrop terraces descenders dropspeed droplift dropcross droptight droproof dropstop dropwalk dropturn",
    "beams": "beamshort beamspeed beamslow beamwalk beamlift beamrun beamhigh beamwide",
    "elbows": "bendleft bendright bendroof bendwalk bendspeed bendboost bendslow bendfirst shelfleft shelfright shelfspeed shelfwalk",
    "ascents": "stepnear stepodd stepfar fourup eightup doubledeep tripledeep stephook stepdiag riseleft riseright stepspeed stepwalk steproof",
    "outside": "hilltop downhill contour meadow ridgeline woodline grove hollow riverbank crosshill",
    "detours": "hillpass hillleft hillcrest ripple weave knolls widelane slalom",
    "flanks": "eastbank westbank earlybank latebank causeway longturn treegap tornfield",
    "streams": "rill stonyrun millrace wetboots leftflow rightflow reedbed",
    "frost": "slick frostbite iceriser iceturn coldrail crystal floe bluetop",
    "circuits": "catwalk skylift glissade encore",
    "foothills": "highbank westspur twopeaks saddle wash gully bluff orchard",
    "grades": "rightgrade leftgrade twinrise treeline highpass downbank downcut lowpass",
    "parkour": "postrun longpost wallrun panerun postsnake panehook postmix postfinish precision skyhook scissors tightrope",
    "skyline": "pillars steprail glassclimb pinwheel skyzig archtops slabhops crown crossbars leftwing stagger hairpin",
    "village": "dirtroad pavers farmrow carpets loft flurry drifts footpath curb",
    "neos": "neoleft neoright neodouble needle needlepair crossneo reversed neospeed neoslow neosnake backtoback railneo",
    "switches": "sawrail glassdrop wallback slabridge mixeddrop quarterturn crescent looprail highrail highglass",
}
FIELD = {name: group for group, names in FIELD_GROUPS.items() for name in names.split()}


def category(name):
    if name in FIELD:
        return FIELD[name]
    if name in LANDINGS:
        return "landings"
    if name in TURNS:
        return "turns"
    if name in EXPEDITION:
        return "expedition"
    if name in UNSEEN:
        return "unseen"
    if name in DEVELOPMENT:
        return "caves"
    if name in MODIFIERS:
        return "modifiers"
    return "tracks"


def read(path):
    with path.open(newline="") as stream:
        return list(csv.DictReader(stream, delimiter="\t"))


def wall_time(samples):
    """Measure elapsed play independent of tick count and time spent in inference."""
    result = dict(elapsed_ms=None, p95_tick_ms=None, max_tick_ms=None, ticks_over_75ms=None)
    if "elapsed_ns" not in samples[0]:
        return result
    times = [int(r["elapsed_ns"]) for r in samples]
    intervals = sorted(b-a for a, b in zip(times, times[1:]))
    if times[0] != 0 or not intervals or intervals[0] < 0:
        raise ValueError("Invalid client clock in trial")
    return dict(elapsed_ms=round(times[-1]/1e6, 3),
                p95_tick_ms=round(intervals[math.ceil(.95*len(intervals))-1]/1e6, 3),
                max_tick_ms=round(intervals[-1]/1e6, 3),
                ticks_over_75ms=sum(d > 75_000_000 for d in intervals))


def geometry(scene, samples):
    """Measure the horizontal shortcut, charging for any distance left to the goal centre."""
    points = [(float(r["x"]), float(r["z"])) for r in samples]
    length = sum(math.dist(a, b) for a, b in zip(points, points[1:]))
    result = dict(horizontal_blocks=round(length, 3), plan_blocks=None, shortcut_blocks=None)
    if not scene.exists():
        return result
    route = []
    with scene.open() as file:
        for line in file:
            if line.startswith("P "):
                _, x, _, z = line.split()
                route.append((float(x), float(z)))
    goal = (float(samples[0]["goal_x"]), float(samples[0]["goal_z"]))
    if len(route) >= 2 and route[-1] == goal and math.dist(points[0], route[0]) <= .05:
        plan = sum(math.dist(a, b) for a, b in zip(route, route[1:]))
        result["plan_blocks"] = round(plan, 3)
        if samples[-1]["result"] == "success" and samples[0]["course"] != "cancelgap":
            saved = plan - length - math.dist(points[0], route[0]) - math.dist(points[-1], goal)
            result["shortcut_blocks"] = round(saved, 3)
    return result


def write(path, rows):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "xt", newline="") as stream:
        out = csv.DictWriter(stream, fieldnames=rows[0].keys(), delimiter="\t", lineterminator="\n")
        out.writeheader()
        out.writerows(rows)


def actions(lines):
    """Join each command to the end of the next LocalPlayer tick, including landing controls."""
    current = None
    applied, vetoes = defaultdict(dict), defaultdict(int)
    for line in lines:
        begin = re.search(r'SOPRANO_COURSE_BEGIN course=(\w+) mode=(off|on)\b', line)
        if begin:
            current = begin.groups()
        elif 'SOPRANO_COURSE_END ' in line:
            current = None
        elif current and 'CADENCE tick=' in line:
            m = re.search(r'CADENCE tick=\d+ action=(\S+) .* playerTick=(\d+)', line)
            if not m or int(m[2])+1 in applied[current]:
                raise ValueError(f'Invalid command in {current}')
            applied[current][int(m[2])+1] = m[1]
        elif current and re.search(r'CADENCE veto t=\d+ action=[A-Z_]+ ', line):
            # Exclude alternate exits tried by the guard after a rejected input.
            vetoes[current] += 1
    return applied, vetoes


def movement(samples, controls):
    issued = [row for row in samples[1:] if int(row["player_tick"]) in controls]
    if len(issued) != len(controls):
        raise ValueError("No recorded player tick for a Cadence action")
    offsets = [float(row["deviation"]) for row in issued if row["deviation"]]
    jumps = [b for a,b in zip(samples,samples[1:]) if takeoff(a,b)]
    sprint = [r for r in jumps if r["sprint"] == "true"]
    last = int(issued[-1]["player_tick"]) if issued else None
    return dict(jumps=len(jumps), sprint_jumps=len(sprint),
                cadence_sprint_jumps=sum(int(r["player_tick"]) in controls for r in sprint),
                cadence_offset_max=round(max(offsets),3) if offsets else None,
                cadence_offset_over_one=sum(d>1 for d in offsets),
                cadence_last_action=controls.get(last),
                ticks_since_cadence=int(samples[-1]["player_tick"])-last if issued else None,
                cadence_exit_actions=sum(action.islower() for action in controls.values()))


def sprint_preset(starts, rows, fast):
    """Legacy runs and the two individual sprint drills do not set the global switch."""
    if not any(" sprintPreset=true " in s for s in starts):
        return False
    settings = {}
    for line in starts:
        fields = dict(re.findall(r"\b(\w+)=(\w+)", line))
        key = fields.get("course"), fields.get("mode")
        if (key in settings or fast != "false" or fields.get("fastMode") != "false"
                or fields.get("sprintPreset") != "true" or fields.get("sprintJumping") != "true"
                or fields.get("allowSprint") not in ("false", "true") or fields.get("diagonalJumps") != "true"):
            raise ValueError(f"Invalid sprint jumping control on {key}")
        settings[key] = fields["allowSprint"], fields.get("parkour")
    if set(settings) != {(r["course"], r["mode"]) for r in rows} or any(
        settings.get((name,"on")) != settings.get((name,"off")) for name,_ in settings
    ):
        raise ValueError("Mismatched sprint or parkour permissions")
    return True


def run_data(path):
    report = (path / "summary.md").read_text()
    if "scenario passed" not in report:
        raise ValueError(f"Run failed or incomplete in {path}")
    seed = re.search(r"- seed: `(-?\d+)`", report)[1]
    mod = path / "soprano-under-test.jar"
    digest = (path / "jar.sha256").read_text().split()[0]
    with mod.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != digest:
            raise ValueError(f"Artifact checksum mismatch in {path}")
    loaded = []
    starts = []
    checked = False
    with (path / "gradle.log").open(errors="replace") as log:
        for line in log:
            if "SOPRANO_COURSE_BEGIN " in line:
                starts.append(line)
            if "CADENCE_FORECAST " in line:
                raise ValueError("Exclude instrumented physics checks from timed trials")
            if "SOPRANO_COURSE_JAR verified " in line:
                checked = True
            match = re.search(r"CADENCE loaded parameters=(\d+) choice=(\w+) loadMs=(\d+)", line)
            if match:
                loaded.append(match.groups())
    if not checked or len(loaded) != 1:
        raise ValueError(f"Expected one model and a verified mod in {path}")
    with (path / "gradle.log").open(errors="replace") as log:
        applied, vetoes = actions(log)
    params, choice, load_ms = loaded[0]
    if choice == "BUNDLED":
        with zipfile.ZipFile(mod) as jar:
            model = hashlib.sha256(jar.read("assets/soprano/cadence/Cadence-1.bin")).hexdigest()
    else:
        model, filename = (path / "model.sha256").read_text().split()
        if choice == "override":
            overrides = {"Cadence-1-Direct.bin": "DIRECT", "Cadence-1-Candidate.bin": "CANDIDATE"}
            with (path / "cadence.bin").open("rb") as stream:
                if filename not in overrides or hashlib.file_digest(stream, "sha256").hexdigest() != model:
                    raise ValueError("Unverified override actor")
            choice = overrides[filename]
        elif filename != f"Cadence-1-{choice.title().replace('_', '-')}.bin":
            raise ValueError("Wrong model file")
    latency = read(path / "latency.tsv")
    if not latency:
        raise ValueError(f"Missing latency in {path}")
    fast = latency[0]["fast_mode"]
    if fast not in ("true", "false") or any(
        (t["mode"], t["model"], t["fast_mode"]) != ("on", choice, fast) for t in latency
    ):
        raise ValueError(f"Inconsistent models, presets or stock contamination in {path}")
    rows = read(path / "courses.tsv")
    if not any(int(r["cadence_actions"]) for r in rows):
        raise ValueError(f"No Cadence actions in {path}")
    jumps = sprint_preset(starts, rows, fast)
    meta = dict(run=path.name, model=choice, preset="fast" if fast == "true" else "sprint" if jumps else "normal")
    info = dict(**meta, seed=seed, first=rows[0]["mode"], parameters=params, load_ms=load_ms,
                jar_sha256=digest, model_sha256=model)
    region = path / "region.sha256"
    info["region_sha256"] = ""
    if region.is_file():
        receipt = re.fullmatch(r"([0-9a-f]{64})  " + re.escape(seed), region.read_text().strip())
        if not receipt:
            raise ValueError(f"Changed terrain seed or invalid digest in {path}")
        info["region_sha256"] = receipt[1]
    paths = {}
    with (path / "course-ticks.tsv").open(newline="") as ticks:
        for key, group in groupby(csv.DictReader(ticks, delimiter="\t"), lambda t: (t["course"], t["mode"])):
            samples = list(group)
            paths[key] = geometry(path / "scenes" / f"{key[0]}-{key[1]}.txt", samples) | wall_time(samples)
            paths[key].update(movement(samples,applied[key]))
            paths[key].update(ownership(samples,applied[key]))
            paths[key].update(landings(samples))
            paths[key].update(downhill_counts(samples))
            paths[key]["cadence_vetoes"] = vetoes[key]
    if any(len(applied[row["course"],row["mode"]]) != int(row["cadence_actions"]) for row in rows):
        raise ValueError(f"Inconsistent Cadence action count in {path}")
    attempts = [dict(**meta, group=category(r["course"]), **r) | paths[r["course"], r["mode"]] for r in rows]
    timings = [dict(**meta, course=t["course"], player_tick=t["player_tick"],
                    actor_ns=t["actor_ns"], control_ns=t["control_ns"]) for t in latency]
    return info, attempts, timings


def quantiles(samples, key):
    # A committed jump replays previously chosen inputs. The controller still
    # checks the landing each tick, but did no new network inference.
    times = sorted(int(t[key+"_ns"]) for t in samples if key!="actor" or int(t["actor_ns"])>0)
    def pct(p):
        return round(times[math.ceil(len(times)*p/100)-1]/1e6, 4) if times else ""
    return {key+"_p50": pct(50), key+"_p95": pct(95), key+"_p99": pct(99),
            key+"_over50": sum(t > 50_000_000 for t in times)}


def summarize(rows, timings):
    pairs, samples = defaultdict(dict), defaultdict(list)
    for t in timings:
        samples[t["preset"], t["model"], t["course"]].append(t)
    for r in rows:
        key = r["preset"], r["model"], r["course"]
        if r["mode"] in pairs[key]:
            raise ValueError(f"Repeated attempt {key}")
        if r["mode"] == "off" and int(r["cadence_actions"]):
            raise ValueError(f"Cadence acted in a stock trial {key}")
        pairs[key][r["mode"]] = r
    for key, pair in pairs.items():
        if pair.keys() != {"on", "off"}:
            raise ValueError(f"Missing paired attempt {key}")
    if samples.keys() - pairs.keys():
        raise ValueError("Unmatched decision timings")
    for preset in sorted({k[0] for k in pairs}):
        models = sorted({m for p, m, _ in pairs if p == preset})
        names = {c for p, _, c in pairs if p == preset}
        for model in models:
            if {c for p, m, c in pairs if p == preset and m == model} != names:
                raise ValueError(f"Different routes for {preset} {model}")
        for group in ("all", "tracks", "modifiers", "caves", "unseen", "expedition", "landings", "turns", *FIELD_GROUPS):
            courses = sorted(c for c in names if group == "all" or category(c) == group)
            if not courses:
                continue
            common = [c for c in courses if all(row["result"] == "success" for m in models
                      for row in pairs[preset, m, c].values())]
            travel = [c for c in common if all(row.get("travel_ticks") not in (None, "") for m in models
                      for row in pairs[preset, m, c].values())]
            clocked = [c for c in common if all(row.get("elapsed_ms") is not None for m in models
                       for row in pairs[preset, m, c].values())]
            for model in models:
                def attempt(course, mode):
                    return pairs[preset, model, course][mode]
                def total(chosen, mode, field="ticks"):
                    return sum(int(attempt(c, mode)[field]) for c in chosen)
                matched = [c for c in courses if all(attempt(c, mode)["result"] == "success"
                                                     for mode in ("on", "off"))]
                lat = [s for c in courses for s in samples[preset, model, c]]
                for mode in ("on", "off"):
                    selected = [attempt(c, mode) for c in courses]
                    measures = lat if mode == "on" else []
                    other = "on" if mode == "off" else "off"
                    times = [(int(attempt(c, mode)["ticks"]), int(attempt(c, other)["ticks"])) for c in common]
                    counts = {k: sum(int(r[k]) for r in selected) for k in (
                        "stalls", "falls", "timeouts", "replans", "overshoots", "goal_exits",
                        "jumps", "sprint_ticks", "cadence_actions", "cadence_resumes", "cadence_yields")}
                    counts.update({k: sum(int(r[k]) for r in selected) for k in (
                        "sprint_jumps","cadence_sprint_jumps","cadence_vetoes","cadence_exit_actions",
                        "cadence_offset_over_one")})
                    counts.update({k: sum(r["result"] == k for r in selected)
                                   for k in ("damage", "no_path", "miss", "lava")})
                    counts["cadence_offset_max"] = max((r["cadence_offset_max"] for r in selected
                                                        if r["cadence_offset_max"] is not None), default=None)
                    yield dict(preset=preset, group=group, model=model, mode=mode, attempts=len(courses),
                               success=sum(r["result"] == "success" for r in selected),
                               paired=len(matched), paired_ticks=total(matched, mode), common=len(common),
                               common_ticks=total(common, mode),
                               faster=sum(a < b for a,b in times), ties=sum(a == b for a,b in times),
                               slower=sum(a > b for a,b in times),
                               median_saved_pct=round(statistics.median(100*(b-a)/b for a,b in times), 3) if times else "",
                               clocked=len(clocked),
                               elapsed_ms=round(sum(attempt(c, mode)["elapsed_ms"] for c in clocked), 3) if clocked else "",
                               ticks_over_75ms=total(clocked, mode, "ticks_over_75ms") if clocked else "",
                               timed=len(travel),
                               before_motion_ticks=total(travel, mode, "motion_tick")-len(travel),
                               travel_ticks=total(travel, mode, "travel_ticks"),
                               settle_ticks=total(travel, mode, "settle_ticks"),
                               **counts, decisions=len(measures), inferences=sum(int(t["actor_ns"])>0 for t in measures),
                               **quantiles(measures, "actor"), **quantiles(measures, "control"))


def assemble(paths):
    runs, rows, timings, actors, seeds = [], [], [], {}, {}
    for directory in paths:
        info, attempts, latency = run_data(directory)
        model, digest = info["model"], info["model_sha256"]
        if actors.setdefault(model, digest) != digest:
            raise ValueError(f"Different weights for {model}")
        if runs and info["jar_sha256"] != runs[0]["jar_sha256"]:
            raise ValueError("Use the same mod build in all runs")
        for row in attempts:
            source = info["seed"], info["region_sha256"]
            if seeds.setdefault(row["course"], source) != source:
                raise ValueError(f"Different world seeds or starting terrain for {row['course']}")
        runs.append(info)
        rows.extend(attempts)
        timings.extend(latency)
    return runs, rows, timings, list(summarize(rows, timings))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", nargs="+", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    info, attempts, timings, results = assemble(args.run)
    args.out.mkdir(parents=True)
    write(args.out / "runs.tsv", info)
    write(args.out / "courses.tsv", attempts)
    write(args.out / "latency.tsv.gz", timings)
    write(args.out / "summary.tsv", results)
    print(f"{len(info)} runs, {len(attempts)} attempts and {len(timings)} controller timings")


if __name__ == "__main__":
    main()
