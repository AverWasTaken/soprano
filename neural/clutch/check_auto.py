"""Judge the packaged #autoClutch trials. Every trial gets its own verdict."""
import csv
import math
import sys
from pathlib import Path

RAISED = ("slabjump", "slabwalk", "pathjump", "pathwalk")
LEDGE = (*RAISED, "straight", "lastblock", "impulse", "jump", "fight", "force", "brake", "offset", "angle15", "angle30", "angle45", "knockback")
SAFE = ("hop", "step", "gap")
WALL = {"wallblock": 306, "ravine": 308}  # z of the only cells that touch the wall
TURN = ("turnoff", "turnjump", "turnlast")
STOCK = {"glide": ("ender_pearl", 1), "noitem": None, "pool": ("water_bucket", 1), "wateroff": ("water_bucket", 1), "water": ("water_bucket", 1), "highwater": ("water_bucket", 1),
         "ladder": ("ladder", 3), "plainladder": ("ladder", 3), "highladder": ("ladder", 3),
         "vine": ("vine", 3), "highvine": ("vine", 3), "boat": ("oak_boat", 1), "pearl": ("ender_pearl", 1)}
STOCK.update({case: ("water_bucket", 1) for case in ("grass", "path", "resume", "slab", "snow", "fence", "table", "topstair")})
STOCK.update(grassvine=("vine", 3), grassladder=("ladder", 3))
STOCK["lastblock"] = STOCK["turnlast"] = ("cobblestone", 1)
TRIALS = {*LEDGE, *SAFE, *STOCK, *WALL, *TURN, "impulseoff", "jumpoff", "toggle", "menu", "low", "fallback", "wings"}
OFF = ("impulseoff", "jumpoff", "wateroff", "turnoff")
FLOOR = 275


def require(ok, message):
    if not ok:
        raise ValueError(message)


def yes(row, field):
    return row[field] == "true"


def num(row, field):
    return float(row[field])


def stock(name):
    return STOCK[name] if name in STOCK else ("cobblestone", 8)


def held(row, item):
    """How many of the item are anywhere in the inventory."""
    total = 0
    for entry in row["items"].split(";"):
        if entry != "-":
            kind, count = entry.split(":")[1].split("*")
            total += int(count) if kind == item else 0
    return total


def placed(row):
    return [] if row["blocks"] == "-" else [cell.split("=")[1] for cell in row["blocks"].split(";")]


def common(name, rows):
    require(rows and [int(r["tick"]) for r in rows] == list(range(len(rows))), "missing tick")
    start = rows[0]
    kind = stock(name)
    extra = ";1:water_bucket*1" if name == "fallback" else ""
    if name in ("wings", "glide") and start["items"].endswith(":elytra*1"):
        extra = ";" + start["items"].split(";")[-1]
    require(start["items"] == ("-" if kind is None else "0:%s*%d" % kind) + extra and num(start, "health") == 20
            and start["slot"] == "4" and start["blocks"] == "-" and yes(start, "ground"), "wrong setup")
    if name == "resume":
        require(any(not yes(r, "idle") and r["phase"] == "launch" for r in rows), "no route at launch")
        require(math.floor(num(rows[-1], "z")) == 320 and math.floor(num(rows[-1], "x")) == 312, "did not resume goal")
    else:
        require(all(yes(r, "idle") for r in rows), "a path or goal was running")
    require(yes(start, "enabled") == (name not in OFF), "wrong autoClutch setting")
    require(yes(start, "ladderclutch") == (name != "plainladder"), "wrong allowLadderClutch setting")
    for r in rows:
        require(yes(r, "active") or r["technique"] == "NONE", "technique without a rescue")
        require(not yes(r, "active") or r["phase"] not in ("stand", "probe", "proof"), "active while standing still")


def untouched(rows, turned=False):
    """Nothing took over, spent anything or moved the view."""
    require(not any(yes(r, "active") for r in rows), "took over")
    require(all(r["items"] == rows[0]["items"] and r["blocks"] == "-" and r["water"] == "0" and r["slot"] == "4"
                for r in rows), "used an item")
    if not turned:
        require(len({(r["yaw"], r["pitch"]) for r in rows if r["phase"] not in ("probe", "proof")}) == 1, "moved the view")


def handback(rows):
    probe = [r for r in rows if r["phase"] == "probe"]
    require(len(probe) >= 6, "no handback check")
    require(all("Sneak" in r["input"] for r in probe[1:5]), "keyboard not handed back")
    require(len({(r["yaw"], r["pitch"]) for r in probe}) == 1, "view not handed back")
    require(all(r["slot"] == "4" for r in probe), "hotbar slot not restored")


def turn(rows):
    """The harness turns the player itself: straight run-up, then a steady 12 degrees a tick to -60 and not a bit more."""
    require(len({r["pitch"] for r in rows}) == 1, "moved the view")
    run = [r for r in rows if r["phase"] in ("stand", "launch")]
    require(all(num(r, "yaw") == 0 for r in run), "turned before takeoff")
    require(any("+Jump" in r["input"] and "+Sprint" in r["input"] for r in run), "not a sprint jump")
    air = [r for r in rows if r["phase"] in ("air", "rest")]
    require([num(r, "yaw") for r in air] == [max(-60, -12 * i) for i in range(len(air))], "moved the view")
    flying = [r for r in air if r["phase"] == "air" and not yes(r, "ground")]
    require(flying and all(r["input"].startswith("W") for r in flying), "let go of forward")


def wall_block(name, rows, time, rest):
    """One cobblestone on the wall, stood on, and everything given back."""
    cells = {r["blocks"] for r in rows} - {"-"}
    require(len(cells) == 1 and ";" not in min(cells) and rows[-1]["blocks"] in cells, "expected exactly one block")
    at, kind = min(cells).split("=")
    x, y, z = map(int, at.split(","))
    require(kind == "cobblestone" and z == WALL[name] and x in ((312,) if name == "wallblock" else (311, 312, 313)) and y < 296, "block is not on the wall: " + min(cells))
    require(time["techniques"] == "WALL", "techniques " + time["techniques"])
    require(int(time["first_change"]) >= int(time["first_active"]) and int(time["released"]) >= 0, "never placed or never released")
    require(held(rows[-1], "cobblestone") == 7, "placed blocks do not match the inventory")
    for r in (rest, rows[-1]):
        require(yes(r, "ground") and num(r, "y") == y + 1, "not standing on the block")
        require(abs(num(r, "x") - x - .5) < .8 and abs(num(r, "z") - z - .5) < .8, "not standing on the block")
    require((rest["yaw"], rest["pitch"], rest["slot"]) == (rows[0]["yaw"], rows[0]["pitch"], "4"), "view or slot not restored")


def check_launch(name, rows):
    if name.startswith("angle") or name == "offset":
        first = next(r for r in rows if r["phase"] == "air")
        angle = math.degrees(math.atan2(num(first, "vx"), num(first, "vz")))
        require(abs(angle - {"angle15": 15, "angle30": -30, "angle45": 45, "offset": 0}[name]) < .1, "wrong angle")
        if name == "offset":
            require(abs(num(first, "x") - 312.92) < .01, "wrong offset")
    if name.startswith("impulse") or name in ("toggle", "menu", "brake"):
        first = next(r for r in rows if r["phase"] == "air")
        slack = 1e-4 if name == "impulseoff" else .06  # A rescue may already steer on this tick
        for field, expected in (("z", 307.08), ("y", 280.50), ("vz", .11 if name == "brake" else .39), ("vy", .27)):
            require(math.isclose(num(first, field), expected, abs_tol=slack), "wrong start " + field)
    elif name in RAISED:
        run = [r for r in rows if r["phase"] == "launch"]
        base = 280.5 if name.startswith("slab") else 280.9375
        require(any(yes(r, "ground") and abs(num(r, "y")-base) < .01 for r in run), "wrong takeoff surface")
        require(max(num(r, "y") for r in rows) > base + 1.21, "no jump")
        require(any("+Sprint" in r["input"] for r in run if yes(r, "ground")) == name.endswith("jump"), "wrong run-up")
        require(not any(yes(r, "active") and yes(r, "ground") for r in run), "took over on ground")
    elif name in ("straight", "lastblock"):
        run = [r for r in rows if r["phase"] in ("launch", "air") and not yes(r, "active")]
        require(any("+Jump" in r["input"] for r in run), "no jump")
        require(any(yes(r, "active") for r in rows) and all(num(r, "yaw") == 0 for r in run), "expected straight run")
    elif name in ("jumpoff", "fight", "force", "jump"):
        run = [r for r in rows if r["phase"] == "launch"]
        require(min(num(r, "z") for r in run) < 303 and max(num(r, "vz") for r in run) > .2, "no sprint run-up")
        require(num(run[-1], "z") >= 307.55 or yes(run[-1], "active"), "missed jump")
        require(not any(yes(r, "active") and yes(r, "ground") for r in run), "took over on the ground")
    elif name == "ravine":
        run = [r for r in rows if r["phase"] == "launch"]
        require(min(num(r, "z") for r in run) < 303 and max(num(r, "vz") for r in run) > .14  # .153 sprinting, .118 walking
                and any("+Sprint" in r["input"] for r in run), "no sprint run-up")
        require(307.3 < num(run[-1], "z") < 308 and not yes(run[-1], "ground"), "did not run off the edge")
        require(max(num(r, "y") for r in rows) == 297 and not any("+Jump" in r["input"] for r in rows), "jumped")
        taken = next((i for i, r in enumerate(rows) if yes(r, "active")), len(rows))  # the keys are the rescue's from here
        require(all(r["input"] == "-" for r in rows[:taken] if r["phase"] == "air"), "kept holding forward")


def check(name, rows, time):
    require(rows, "never ran")
    require(time is not None, "never finished")
    common(name, rows)
    check_launch(name, rows)
    require(time["result"] == "settled", "ended " + time["result"])
    end = rows[-1]
    rest = next(r for r in reversed(rows) if r["phase"] == "rest")
    low = min(num(r, "health") for r in rows)
    require(yes(end, "server"), "server disagrees with the final blocks, slot, inventory or position")
    handback(rows)

    if name in ("impulseoff", "jumpoff"):
        untouched(rows)
        require(low < 20 and num(rest, "y") == FLOOR, "control was not hurt")
    elif name == "glide":
        untouched(rows, turned=True)
        airborne = [r for r in rows if r["phase"] == "air" and yes(r, "gliding")]
        require(len(airborne) >= 5 and held(end, "ender_pearl") == 1, "glide or pearl missing")
        require(int(airborne[0]["tick"]) - int(time["launched"]) == 6, "missed manual launch")
        require(low == 20 and yes(rest, "ground") and num(rest, "y") == 303, "missed glide landing")
    elif name in ("wateroff", "noitem", "wings"):
        untouched(rows)
        require(0 < low <= 2, "expected a 19 point fall")
    elif name == "low":
        untouched(rows)
        require(17 <= low < 20 and num(rest, "y") == FLOOR, "expected a small fall")
    elif name == "table":
        untouched(rows)
        require(low < 20, "did not land on the unsuitable target")
    elif name in SAFE:
        untouched(rows)
        require(low == 20 and num(rest, "y") == (277 if name == "step" else 280), "missed the safe landing")
        require(name != "gap" or num(rest, "z") > 308.7, "did not cross the gap")
    elif name in TURN:
        untouched(rows, turned=True)
        turn(rows)
        require(low == 20 and min(num(r, "y") for r in rows) >= 280 and yes(rest, "ground"), "missed the safe landing")
        for r in (rest, end):
            require(num(r, "y") == 280 and 312.7 < num(r, "x") < 315.3 and 308.7 < num(r, "z") < 311.3, "not on the 2x2")
    elif name == "pool":
        untouched(rows)
        require(low == 20 and yes(rest, "inwater"), "missed the existing water")
    elif name in ("toggle", "menu"):
        at = int(time["toggled"])
        require(at >= 0, "never took over")
        cut = rows[at]
        for r in rows[at + 1:]:
            require(not yes(r, "active") and yes(r, "enabled") == (name == "menu"), "still active after cancellation")
            require(r["items"] == cut["items"] and r["blocks"] == cut["blocks"], "kept placing after #autoClutch false")
            require(r["phase"] in ("probe", "proof") or r["input"] == "-", "keys stuck after #autoClutch false")
    else:
        require(int(time["first_active"]) >= 0, "never took over")
        used = time["techniques"].split(",")
        item, count = stock(name)
        if name == "pearl":
            require(low >= 14.5, "health %s" % low)  # vanilla charges 5 for the pearl itself
        elif name == "knockback":
            require(low == 19 and max(num(r, "vz") for r in rows) > .15, "expected only the original hit")
        else:
            require(low == 20, "health %s" % low)
        if name == "fallback":
            require("BLOCK" in used and "WATER" in used and held(end, "water_bucket") == 1, "missed fallback")
            require(end["blocks"] == "-" and end["water"] == "0" and held(end, "cobblestone") == count, "used forbidden block")
        elif name in WALL:
            wall_block(name, rows, time, rest)
        elif name in LEDGE:
            require(yes(rest, "ground") and num(rest, "y") >= 279, "fell to the lower floor")
            cells = placed(end)
            require(set(cells) <= {"cobblestone"} and len(cells) <= 2, "unexpected blocks")
            if name == "impulse":
                require(len(cells) == 2, "expected the learned two-block catch")
            if name == "brake":
                require(not cells and used == ["BRAKE"], "steering should have been enough")
            require(held(end, item) == count - len(cells), "placed blocks do not match the inventory")
            require(set(used) <= {"BLOCK", "BRAKE"} and (name != "impulse" or "BLOCK" in used), "techniques " + str(used))
            if name in ("fight", "force"):
                fought = [r for r in rows if yes(r, "conflict") and yes(r, "active")]
                require(len(fought) >= 2, "no conflicting input during the rescue")
                require(not any("D" in r["input"] for r in fought), "player keys leaked into the rescue")
        elif item == "water_bucket":
            require("WATER" in used and any(int(r["sources"]) > 0 for r in rows), "no water placed")
            if name in ("topstair", "fence"):
                require(any(yes(r, "active") and "Sneak" in r["input"] for r in rows), "no secondary-use input")
            require(held(end, item) == 1 and end["water"] == "0"
                    and (end["blocks"] == "-" or name in ("grass", "snow") and placed(end) == ["air"]), "water left behind")
        elif item in ("ladder", "vine"):
            require(item.upper() in used and any(item in placed(r) for r in rows), "no " + item + " placed")
            cells = placed(end)
            require(set(cells) <= {item, "air"} and held(end, item) + cells.count(item) == count, item + " count is off")
        elif item == "oak_boat":
            require("BOAT" in used and any(yes(r, "riding") for r in rows), "never got in the boat")
            require(held(end, item) + int(end["boats"]) == 1, "lost the boat")
        elif item == "ender_pearl":
            require("PEARL" in used and held(end, item) == 0, "no pearl thrown")
            require(yes(rest, "ground") and num(rest, "y") >= 303, "missed the plateau")
    return low, rest


def after(time, field):
    tick = int(time[field])
    return "-" if tick < 0 else "+%d" % (tick - int(time["launched"]))


def main(directory):
    def table(name):
        with (directory / name).open() as f:
            return list(csv.DictReader(f, delimiter="\t"))

    trials = (directory / "autoclutch-trials.txt").read_text().split()
    require(trials and set(trials) <= TRIALS | {f"boat-{i}" for i in range(2, 11)}, "no known trials")
    require(len(set(trials)) == len(trials), "trial id repeated")
    rows, times = table("autoclutch.tsv"), {r["trial"]: r for r in table("autoclutch-timing.tsv")}
    failed = set()
    print("ticks are counted from leaving the ground")
    for name in trials:
        time = times.get(name)
        try:
            low, rest = check(name.split("-")[0], [r for r in rows if r["trial"] == name], time)
            require(name not in ("turnjump", "turnlast") or "turnoff" in trials[:trials.index(name)] and "turnoff" not in failed,
                    "no passing turnoff control")
            verdict = "min_hp=%g y=%.2f z=%.2f" % (low, num(rest, "y"), num(rest, "z"))
        except ValueError as error:
            failed.add(name)
            verdict = "FAILED " + str(error)
        clock = "" if time is None else "active %s change %s contact %s release %s  %s  " % (
            *(after(time, f) for f in ("first_active", "first_change", "contact", "released")), time["techniques"])
        print(f"{name:11} {clock}{verdict}")
    if failed:
        raise SystemExit(f"{len(failed)} of {len(trials)} trials failed")
    print(f"all {len(trials)} trials passed")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
