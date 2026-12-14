"""Bundle paired Minecraft course recordings and the optional learning curve."""

import argparse
import csv
from itertools import groupby
import json
import math
from pathlib import Path
import re
import tempfile

if __package__:
    from .reference.tick_metrics import descents, flights, has_contacts
    from .view import bundle
else:
    from reference.tick_metrics import descents, flights, has_contacts
    from view import bundle


TITLES = {
    "boots": "Soul Speed III", "slab": "Lower slab", "lava": "Lava gate", "icestop": "Ice stop",
    "longgap": "Three-block gap", "chain": "Sprint chain", "handoff": "Disable in flight",
    "speed": "Speed II", "slowness": "Slowness I", "boost": "Jump Boost II", "float": "Slow Falling",
    "nosprint": "No sprint", "soulsand": "Soul sand", "depth": "Depth Strider III",
    "stairturn": "Stair turn", "stairsummit": "Stair summit", "longstone": "Long stone run",
    "longfloat": "Stone with Slow Falling", "longpack": "Packed ice", "longblue": "Blue ice",
    "longfrost": "Ordinary ice", "blueboost": "Blue ice with Speed II", "bluefloat": "Blue ice with Slow Falling",
    "blueroof": "Low ceiling over blue ice", "freezing": "Stone to blue ice", "melting": "Packed ice to stone",
    "icebend": "Ice bridge turns", "iceedge": "Ice edge", "endurance": "Endurance turns",
    "slimegaps": "Two slime landings", "glacier": "Narrow ice return", "glacierwide": "Wide ice return",
    "turnleft": "Blue ice return west", "turnright": "Blue ice return east", "turnpack": "Short packed ice return",
    "turnspeed": "Ice turn with Speed II", "turnboost": "Ice turn with Jump Boost II", "turnlow": "Low ice return",
    "barrier": "New wall", "sinkhole": "Collapsing floor", "surge": "Speed boost before ice",
    "slowzone": "Slowness in a tunnel", "sprintlock": "Sprint disabled mid-jump",
    "pausegap": "Pause over gap", "cancelgap": "Cancel over gap",
    "stepnear": "Step from rest", "stepodd": "Short run up", "stepfar": "Long run up",
    "fourup": "Four steep steps", "eightup": "Eight steep steps", "doubledeep": "Two-block treads",
    "tripledeep": "Three-block treads", "stephook": "Climb around a corner", "stepdiag": "Diagonal climb",
    "riseleft": "Open diagonal rise left", "riseright": "Open diagonal rise right",
    "stepspeed": "Climbing with Speed II", "stepwalk": "Climbing without sprint", "steproof": "Low stairwell",
    "bendleft": "Climb left", "bendright": "Climb right", "bendroof": "Low ceiling at the turn",
    "bendwalk": "Turn without sprint", "bendspeed": "Fast entry", "bendboost": "Jump Boost under a roof",
    "bendslow": "Slowness at the turn", "bendfirst": "Step around the first corner",
    "shelfleft": "Left shelf", "shelfright": "Right shelf", "shelfspeed": "Fast shelf",
    "shelfwalk": "Shelf without sprint",
    "loneledge": "Long run after a step",
    "earlydrop": "Step at the start",
    "terraces": "Long terraces",
    "descenders": "Uneven terraces",
    "dropspeed": "Speed II descent",
    "droplift": "Jump Boost II descent",
    "dropcross": "Diagonal hillside",
    "droptight": "Deep staircase",
    "droproof": "Under a low roof",
    "dropstop": "Goal below the edge",
    "dropwalk": "Downhill without sprint",
    "dropturn": "Turn at the bottom",
    "deepearly": "Two-block drop at the start",
    "deeprun": "Two-block drop at speed",
    "deeppair": "Two long drops in sequence",
    "deepstop": "Two-block drop onto a short ledge",
    "beamshort": "Beam at the start", "beamspeed": "Low roof with Speed II",
    "beamslow": "Low roof with Slowness", "beamwalk": "Low roof without sprint",
    "beamlift": "Jump Boost I · short treads", "beamrun": "Jump Boost I · long run-up",
    "beamhigh": "Jump Boost II · low stairs", "beamwide": "Jump Boost I · deep treads",
    "hillpass": "Pass on the right", "hillleft": "Pass on the left", "hillcrest": "Over the hill",
    "widelane": "Wide ridges", "postrun": "Fence tops", "longpost": "Long fence jumps",
    "wallrun": "Wall tops", "panerun": "Glass panes", "postsnake": "Fence zigzag",
    "panehook": "Glass corner", "postmix": "Mixed posts", "postfinish": "Finish on a fence",
    "skyhook": "High turn", "crosshill": "Across the hillside", "riverbank": "River bank",
    "eastbank": "East bank", "westbank": "West bank", "earlybank": "Early climb", "latebank": "Late climb",
    "causeway": "Double bank", "longturn": "Offset bank", "treegap": "Tree canopy", "tornfield": "Missing ground",
    "steprail": "Climbing fence rails", "glassclimb": "Glass staircase", "pinwheel": "Pinwheel climb",
    "skyzig": "Offset sky jumps", "archtops": "Arch tops", "slabhops": "Slab hops", "crown": "Rising crown",
    "crossbars": "Crossbars", "leftwing": "Left turn", "stagger": "Staggered landings",
    "hairpin": "Hairpin turn", "hilltop": "Hilltop", "woodline": "Woodland edge",
    "ridgeline": "Ridgeline", "crosscut": "Crosscut", "outcrop": "Rock outcrop",
    "dirtroad": "Village path", "pavers": "Stepping stones", "farmrow": "Farmland",
    "carpets": "Carpet strips", "loft": "Low carpeted loft", "flurry": "Light snow",
    "drifts": "Two snow layers", "footpath": "Village to snow", "curb": "Step up from a path",
    "sawrail": "Sawtooth rails", "glassdrop": "Descending panes", "wallback": "Wall switchback",
    "slabridge": "Slab ridge", "mixeddrop": "Mixed landings", "quarterturn": "Quarter turn", "looprail": "Fence loop",
    "highrail": "Boosted fence run", "highglass": "Boosted panes",
    "neoleft": "Left around a wall", "neoright": "Right around a wall", "neodouble": "Double neo",
    "needle": "Standing neo", "needlepair": "Standing double neo", "crossneo": "East wall",
    "reversed": "West wall", "neospeed": "Speed II neo", "neoslow": "Slowness neo",
    "neosnake": "Alternating wall jumps", "backtoback": "Back-to-back neos", "railneo": "Fence to wall to pane",
    "highbank": "Three-level bank", "westspur": "West spur", "twopeaks": "Twin peaks",
    "saddle": "Saddle", "wash": "Dry stream bed", "gully": "Gully and climb",
    "bluff": "Broken shoulder", "orchard": "Orchard",
    "rightgrade": "Right past the step", "leftgrade": "Left around the bank",
    "twinrise": "Two high terraces", "treeline": "Uphill through trees",
    "highpass": "High pass", "downbank": "Down past the ridge",
    "downcut": "Two drops", "lowpass": "Dry channel and descent",
}


def title(name):
    if name in TITLES:
        return TITLES[name]
    return re.sub(r"(?<=[a-z])(?=\d)", " ", name).capitalize()


CHANGES = {
    "barrier": ("Wall requested", "Wall appeared"),
    "sinkhole": ("Floor removal requested", "Floor disappeared"),
    "surge": ("Speed requested", "Speed II active"),
    "slowzone": ("Slowness requested", "Slowness III active"),
    "sprintlock": ("Sprint disabled", "Sprinting stopped"),
    "pausegap": ("Pause requested", "Landed and paused"),
    "cancelgap": ("Cancel requested", "Landed and stopped"),
}


def changing_blocks(course, boxes, ticks):
    """Recover the known starting terrain of the two scripted block edits."""
    if course not in ("barrier", "sinkhole") or not any(t.get("applied") for t in ticks):
        return
    x, y, z = (math.floor(ticks[0][k]) for k in "xyz")
    wall = course == "barrier"
    # Course.change() fills a 3 x 4 x 3 wall or clears a 3 x 1 x 4 floor.
    area = {(x+dx, y+dy, z+dz) for dx in range(-1,2) for dz in range(16, 19 if wall else 20)
            for dy in (range(4) if wall else [-1])}
    edited = [b for b in boxes if tuple(b[:3]) in area]
    if len(edited) != (len(area) if wall else 0):
        raise ValueError(f"Final {course} geometry does not match the recorded change")
    if wall:
        for b in edited:
            b.append("after")
    else:
        boxes.extend([i,j,k,i+1,j+1,k+1,"STONE","before"] for i,j,k in sorted(area))


def layout(path):
    route, boxes = [], []
    for line in path.read_text().splitlines():
        fields = line.split()
        if not fields:
            continue
        if fields[0] == 'P' and len(fields) == 4:
            route.append(list(map(float, fields[1:])))
        elif fields[0] == 'B' and len(fields) == 8:
            boxes.append([*map(float, fields[1:7]), fields[-1]])
        else:
            raise ValueError(f"Invalid scene record in {path}")
    if len(route) < 2 or not boxes:
        raise ValueError(f"Missing route or collision boxes in {path}")
    return route, boxes


def trace(run):
    # PathExecutor sets the keys before LocalPlayer ticks. The client records
    # the resulting state at the end of that same Minecraft tick.
    actions, timings, vetoes, steering = {}, {}, {}, {}
    projections = {}
    pending = None
    with (run / "gradle.log").open(errors="replace") as log:
        for line in log:
            if "CADENCE_PROJECTION " in line:
                tick, *values = line.split("CADENCE_PROJECTION ", 1)[1].split()
                if len(values) % 3 or len(values) > 3*96:
                    raise ValueError("Malformed Cadence projection")
                coords = iter(map(float, values))
                projections[int(tick)+1] = list(zip(coords, coords, coords))
                continue
            if "SOPRANO_COURSE_BEGIN " in line or "SOPRANO_COURSE_END " in line:
                pending = None
            # Uppercase names are neural proposals. Lowercase names such as
            # goal-brake and landing are alternate exits tried by the guard.
            veto = re.search(r"CADENCE veto t=\d+ action=([A-Z_]+) index=\d+ xyz=([-0-9.,]+) ", line)
            if veto:
                pending = veto[1], tuple(map(float,veto[2].split(",")))
            m = re.search(r"CADENCE tick=\d+ action=(\S+) .* playerTick=(\d+)", line)
            if m:
                tick = int(m[2])+1
                actions[tick] = m[1]
                # Free look leaves the camera facing a different direction.
                # Only use the angle of an input sent by the controller.
                turn = re.search(r" yaw=(-?[0-9]+(?:\.[0-9]+)?) ", line)
                if turn:
                    steering[tick] = float(turn[1])
            m = re.search(r"CADENCE profile actorNs=(\d+) controlNs=(\d+) playerTick=(\d+)", line)
            if m:
                # A veto may hand control back to Soprano in the same tick.
                # Keep that cost even if no neural input was applied.
                tick = int(m[3])+1
                actor, control = timings.get(tick, (0, 0))
                timings[tick] = actor + int(m[1]), control + int(m[2])
                if pending is not None:
                    vetoes[tick] = pending
                    pending = None
    return actions, timings, vetoes, steering, projections


def trial(rows, actions, timings, vetoes, steering=None, projections=None):
    rows = list(rows)
    contacts_known = has_contacts(rows)
    ticks = []
    for i, row in enumerate(rows):
        if int(row["tick"]) != i:
            raise ValueError("Missing or duplicate tick")
        tick = int(row["player_tick"])
        selected = actions.get(tick)
        keys = row["keys"] or "Coast"
        frame = {field: float(row[field]) for field in ("x","y","z","vx","vy","vz","yaw","pitch","height")}
        frame.update(ground=row["ground"] == "true", sprint=row["sprint"] == "true", action=keys)
        if row.get("deviation") not in (None, ""):
            frame["deviation"] = round(float(row["deviation"]), 4)
            if i and selected:
                frame["controlled"] = True
        if i and row.get("horizontal") == "true":
            frame["contact"] = "minor" if row.get("minor") == "true" else "wall"
        if i and row["course"] in CHANGES:
            request, applied = CHANGES[row["course"]]
            if int(row.get("change_requested") or 0) == i:
                frame["event"] = request
            if int(row.get("change_applied") or 0) == i:
                frame.update(event=applied, applied=True)
            if int(row.get("resumed") or 0) == i:
                frame["event"] = "Movement resumed"
        if row.get("result") == "damage" and row.get("health"):
            frame["event"] = f"Health fell to {float(row['health']):g}"
        if actions:
            if selected:
                frame["controller"] = "Cadence · " + selected
            elif {"W", "A", "S", "D", "Jump"}.isdisjoint(keys.split()):
                still = frame["ground"] and math.hypot(frame["vx"], frame["vz"]) < .01
                frame["controller"] = "Idle" if still else "Coasting"
            else:
                frame["controller"] = "Soprano"
        if steering and tick in steering:
            frame["steeringYaw"] = steering[tick]
        if selected and projections and len(projections.get(tick, ()))>2:
            # The first point is the previous pose and the second predicts
            # this sample. Store only what still lies ahead at 1/256 block.
            frame["preview"] = [round((q-frame[axis])*256) for point in projections[tick][2:]
                                for axis, q in zip("xyz", point)]
        if selected == "goal-align" and actions.get(tick-1) != selected:
            frame.setdefault("event", "Steering on ice")
        if tick in timings:
            actor, control = timings[tick]
            frame.update(actorMs=actor/1e6, controlMs=control/1e6)
        if ticks and tick in vetoes:
            proposed, origin = vetoes[tick]
            # Confirm the previous player position to the precision of the log.
            # A fallback attempted with no model decision has no profile marker.
            if len(origin)==3 and all(abs(ticks[-1][k]-v)<=.00051 for k,v in zip("xyz",origin)):
                applied = frame.get("controller","Soprano")
                frame.update(guard="REJECT", rejected=proposed, controller=f"Vetoed {proposed} · {applied}")
        ticks.append(frame)
    if not ticks or not row["result"]:
        raise ValueError("Incomplete course")
    goal = [float(row["goal_"+axis]) for axis in "xyz"] if "goal_x" in row else None
    if contacts_known:
        ticks[0]["contactsRecorded"] = True
    for start, end, rise, contacts in flights(rows):
        if end is not None and rise > 1e-5:
            ticks[start]["climb"] = dict(end=end, rise=round(rise, 4),
                                         contacts=len(contacts) if contacts_known else None)
    for start, end, jump, sprint_jump, held in descents(rows):
        ticks[start]["descent"] = dict(end=end, jump=jump, sprintJump=sprint_jump, held=held)
    return ticks, row["result"], goal


def replays(run, selected):
    actions, timings, vetoes, steering, projections = trace(run)
    with (run / "course-ticks.tsv").open(newline="") as data:
        pairs = {}
        rows = csv.DictReader(data, delimiter="\t")
        if "keys" not in (rows.fieldnames or []):
            raise ValueError("This run predates recording player inputs")
        for (course, mode), group in groupby(rows, lambda r: (r["course"], r["mode"])):
            if not selected or course in selected:
                if not re.fullmatch("[a-z]+[0-9]*", course) or mode not in ("on", "off"):
                    raise ValueError("Invalid course identifier")
                pair = pairs.setdefault(course, {})
                if mode in pair:
                    raise ValueError(f"Duplicate attempt for {course} {mode}")
                pair[mode] = trial(group, actions, timings, vetoes, steering, projections)
    for course in selected or pairs:
        pair = pairs.get(course, {})
        if set(pair) != {"on", "off"}:
            raise ValueError(f"Missing paired attempts for {course}")
        ticks, outcome, goal = pair["on"]
        control, reference_result, other_goal = pair["off"]
        if goal != other_goal:
            raise ValueError(f"Different requested goals on {course}")
        scene = run / "scenes" / f"{course}-on.txt"
        route, boxes = layout(scene) if scene.exists() else ([], [])
        other_scene = run / "scenes" / f"{course}-off.txt"
        other_route, other_boxes = layout(other_scene) if other_scene.exists() else ([], [])
        seen = set(map(tuple, boxes))
        boxes.extend(b for b in other_boxes if tuple(b) not in seen)
        changing_blocks(course, boxes, ticks)
        # Soprano can return a partial plan when the goal is unreachable.
        # Preserve that plan and its true endpoint. The pin and distance
        # readout still refer to the goal that was actually requested.
        if goal is None:
            if not route:
                raise ValueError(f"No plan or goal on {course}")
            goal = route[-1]
        for states, plan in ((ticks,route),(control,other_route)):
            if plan and plan[-1] == goal:
                for t in states:
                    t["target"] = len(plan)-1
        yield course, {
            "version": 1, "course": course, "label": title(course), "policy": "Cadence-1",
            "tps": 20, "route": route, "goal": goal, "boxes": boxes, "ticks": ticks, "outcome": outcome,
            "comparison": {"policy": "Stock Soprano", "ticks": control,
                           "route": other_route, "outcome": reference_result},
        }


def models(run):
    """Read the actual setting used for the enabled side of each trial."""
    choices = {}
    with (run / "gradle.log").open(errors="replace") as log:
        for line in log:
            match = re.search(r"SOPRANO_COURSE_BEGIN course=(\w+) mode=on .*?model=(\w+) fastMode=(\w+)", line)
            if match:
                preset = "fast" if match[3] == "true" else "sprint" if " sprintPreset=true " in line else "normal"
                choices[match[1]] = (match[2].title().replace("_", "-"), preset)
    return choices


def combined(runs, selected, both_presets=False, previous=()):
    """Retain the actual control recorded alongside each model for every course."""
    # A full set of Minecraft runs includes hundreds of thousands of ticks,
    # each with its own 3D preview. Only keep one race in memory at a time.
    with tempfile.TemporaryDirectory() as temp:
        library = index_pairs(runs, selected, both_presets, Path(temp), previous)
        for key, file in library.items():
            with file.open() as entries:
                first = json.loads(next(entries))
                first["alternatives"] = []
                for line in entries:
                    add_racer(first, json.loads(line))
            yield key, first


def index_pairs(runs, selected, both_presets, folder, previous):
    library = {}
    seeds = {}
    earlier = {p.resolve() for p in previous}
    if earlier.intersection(p.resolve() for p in runs):
        raise ValueError("Cannot compare a run with itself")
    for run in [*runs, *previous]:
        old = run.resolve() in earlier
        choices = models(run)
        report = run / "summary.md"
        seed = re.search(r"- seed: `(-?\d+)`", report.read_text()) if report.exists() else None
        for name, data in replays(run, selected):
            if name not in choices:
                raise ValueError(f"Missing model setting for {name} in {run}")
            model, preset = choices[name]
            if seed and seeds.setdefault(name, seed[1]) != seed[1]:
                raise ValueError(f"Different world seeds on {name}")
            key = preset + "-" + name if both_presets and preset != "normal" else name
            data["policy"] = "Direct control" if model == "Direct" else "Cadence-1 " + model
            if old:
                if key not in library:
                    raise ValueError(f"No current recording for {key}")
                data["policy"] = "Earlier Cadence"
            if preset == "sprint":
                data["comparison"]["policy"] = "Soprano + sprint jumps"
                data["profile"] = "Sprint jumping"
            if preset == "fast":
                data["comparison"]["policy"] = "Soprano Fast"
                data["profile"] = "Fast Mode"
            file = library.setdefault(key, folder / f"{key}.jsonl")
            with file.open("a") as entries:
                entries.write(json.dumps(data, allow_nan=False, separators=(",", ":")) + "\n")
    return library


def add_racer(first, data):
    name, policy = data["course"], data["policy"]
    if any(item["policy"] == policy for item in [first, *first["alternatives"]]):
        raise ValueError(f"Duplicate {policy} run for {name}")
    start, previous = data["ticks"][0], first["ticks"][0]
    if (data.get("profile") != first.get("profile") or data["goal"] != first["goal"]
            or any(abs(start[k]-previous[k]) > .05 for k in "xyz")):
        raise ValueError(f"Different start, goal or Fast Mode setting on {name}")
    # The scene already includes both paths from one world. Don't combine
    # distinct forest layouts or caves from other freshly generated worlds.
    if set(map(tuple, first["boxes"])) != set(map(tuple, data["boxes"])):
        first.setdefault("scenes", {})[policy] = data["boxes"]
    first["alternatives"].append({k: data[k] for k in ("policy", "ticks", "route", "outcome")})
    first.setdefault("paired", {})[policy] = data["comparison"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path, nargs="+", help="One or more game run directories")
    parser.add_argument("--courses", help="Comma-separated names from a single run, in display order")
    parser.add_argument("--metrics", type=Path, help="Optional progress.jsonl")
    parser.add_argument("--log", nargs=2, action="append", metavar=("LABEL", "FILE"), default=[],
                        help="Attach a named training log. Repeat to compare runs")
    parser.add_argument("--compare", action="store_true", help="Combine different model choices on the same course")
    parser.add_argument("--previous", type=Path, action="append", default=[],
                        help="Pair an earlier build with the same course. Repeat for each earlier game run.")
    parser.add_argument("--both-presets", action="store_true",
                        help="With --compare, separate Normal, sprint jumping and Fast Mode on each course")
    parser.add_argument("--out", type=Path, default=Path("neural/build/Minecraft-26.4.html"))
    args = parser.parse_args()
    if (args.both_presets or args.previous) and not args.compare:
        parser.error("Use --both-presets and --previous only with --compare")
    if args.courses and len(args.run) > 1 and not args.compare:
        parser.error("Use --courses with one run or --compare")
    if args.out.suffix.lower() != ".html":
        parser.error("Choose an .html output file")
    selected = args.courses.split(",") if args.courses else []
    try:
        with tempfile.TemporaryDirectory() as temp:
            records = []
            scenes = (combined(args.run, selected, args.both_presets, args.previous) if args.compare else
                      (pair for run in args.run for pair in replays(run, selected)))
            for name, data in scenes:
                filename = Path(temp) / f"{name}.json"
                if filename.exists():
                    raise ValueError(f"Repeated course {name}")
                filename.write_text(json.dumps(data, allow_nan=False, separators=(",", ":")))
                records.append(filename)
            if not records:
                raise ValueError("No courses with recorded paths")
            logs = [(args.metrics.name, args.metrics)] if args.metrics else []
            bundle(records, logs + [(name, Path(path)) for name, path in args.log], args.out, lazy=len(records)>8)
            print(f"{len(records)} course pairs in {args.out.resolve()}")
    except (OSError, ValueError, KeyError) as e:
        parser.error(str(e))


if __name__ == "__main__":
    main()
