"""Require two real failed controls and stable server-confirmed saves in the loopback lab."""
import csv
import math
import sys
from pathlib import Path


# Outward motion, starting inventory, expected blocks used, expected landing relative to lip
CASES = {
    "brake": (.39, 0, 0, -5), "single": (.39, 1, 1, -5),
    "double": (.39, 2, 2, 0), "mirror": (.39, 2, 2, 0),
    "slower": (.37, 2, 2, 0), "faster": (.40, 2, 2, 0),
    "short": (.27, 2, 1, 0), "steer": (.11, 2, 0, 0), "safe": (.012, 2, 0, 0),
    "jumpbrake": (None, 0, 0, -5), "jumpone": (None, 1, 1, -5), "jumpcatch": (None, 2, 2, 0)
}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def near(a, b, tol=1e-4):
    return math.isclose(float(a), float(b), abs_tol=tol)


def check_aim(name, before, r, rest):
    """The aim was set a tick early, went out in vanilla's movement, and points at the face."""
    require(before["aimed"] == "true" and before["action"] == "2", "click without a request")
    yaw, pitch = before["aimyaw"], before["aimpitch"]
    require(near(r["yaw"], yaw) and near(r["pitch"], pitch), "view moved off the aim")
    require(near(r["sentyaw"], yaw) and near(r["sentpitch"], pitch), "aim never sent")
    require(not near(pitch, rest[1], 1), "aim looks like the resting view")
    sign, index = -1 if name == "mirror" else 1, int(before["built"])
    face = "312,279,%d,%s" % ((307 - index, "north") if sign < 0 else (306 + index, "south"))
    require(r["hit"] == face and 0 < float(r["reach"]) <= 4.5, "crosshair missed the face")
    # Trace the logged view by hand too. It should land near the middle of the outer face.
    gap = float(r["x"]) - index
    turn, drop = math.radians(float(r["yaw"])), math.radians(float(r["pitch"]))
    toward = math.cos(turn) * math.cos(drop) * -sign
    require(gap > 0 and toward > 0, "facing away from the face")
    height = float(r["y"]) + float(r["eye"]) - math.sin(drop) * gap / toward
    require(near(height, -.5, .1) and near(gap / toward, r["reach"], .01), "aim off the middle of the face")


def check(name, rows):
    speed, stock, cost, height = CASES[name]
    require(rows and [int(r["tick"]) for r in rows] == list(range(len(rows))), "missing tick")
    start = rows[0]
    if speed is None:
        require(float(start["x"]) >= .55 and float(start["y"]) > .4 and float(start["vx"]) > .2, "missed jump")
    else:
        for field, expected in (("vx", speed), ("vy", .27), ("x", .08), ("y", .50)):
            require(math.isclose(float(start[field]), expected, abs_tol=1e-5), "wrong start " + field)
    require(float(start["health"]) == 20, "starting health")
    require(int(start["available"]) == stock and start["built"] == "0", "wrong setup")
    contact = next((i for i, r in enumerate(rows) if r["ground"] == "true"), None)
    require(contact is not None and contact > 0 and len(rows) - contact >= 21, "missing landing or follow-through")
    # The view before the first aim. Every tick that isn't a click must be back here.
    rest = (start["yaw"], start["pitch"])
    back = 0 if name == "mirror" else 180
    require(abs(math.remainder(float(rest[0]) - back, 360)) < .01, "not facing back")
    clicks = []
    for i, r in enumerate(rows):
        if name == "safe":
            require(r["action"] == "0", "intervened on safe flight")
        if r["clicked"] == "true":
            require(0 < i < contact and r["accepted"] == "true", "invalid placement")
            require(not clicks or i - clicks[-1] >= 4, "click interval")
            before = rows[i - 1]
            require(int(before["built"]) == len(clicks) and int(before["available"]) == stock - len(clicks),
                    "unconfirmed support")
            check_aim(name, before, r, rest)
            clicks.append(i)
            require(int(r["built"]) == len(clicks) and int(r["available"]) == stock - len(clicks), "block not spent")
        else:
            require(r["refused"] == "-" and (i == 0 or rows[i - 1]["aimed"] == "false"),
                    "aimed without clicking: " + r["refused"])
            require(near(r["yaw"], rest[0]) and near(r["pitch"], rest[1]), "view not restored")
        if r["aimed"] == "true":
            require(r["ray"] == "true" and r["action"] == "2" and r["cooldown"] == "0", "invalid request")
        if i >= contact:
            require(r["ground"] == "true" and math.isclose(float(r["y"]), height, abs_tol=.01), "wrong floor or slip")
            require(int(r["built"]) == cost and int(r["available"]) == stock - cost, "inventory or terrain mismatch")
        if height == 0:
            require(float(r["health"]) == 20 and float(r["y"]) >= -.01, "hurt or fell through")
    require(len(clicks) == cost and rows[-1]["server"] == "true", "missing server proof")
    # Peaceful regeneration can heal a control before the stability window ends.
    low = min(float(r["health"]) for r in rows)
    if height < 0:
        require(low < 20, "control took no fall damage")
    if cost == 2:
        require(float(rows[contact]["x"]) > 1.30, "first block could support landing")
    print(f"{name:7}  aims {str([c - 1 for c in clicks]):7} clicks {str(clicks):7}  ground t={contact:2}  "
          f"x={float(rows[contact]['x']):.3f}  y={height:2}  min_hp={low}")


def main(directory):
    with (directory / "catches.tsv").open() as f:
        rows = list(csv.DictReader(f, delimiter="\t"))
    failures = []
    for name in CASES:
        try:
            check(name, [r for r in rows if r["trial"] == name])
        except ValueError as error:
            failures.append(f"{name} {error}")
    if failures:
        raise SystemExit("\n".join(failures))
    starts = [r for r in rows if r["trial"].startswith("jump") and r["tick"] == "0"]
    for field in ("x", "y", "vx", "vy"):
        values = [float(row[field]) for row in starts]
        require(max(values) - min(values) < .001, "jump control differs in " + field)


if __name__ == "__main__":
    main(Path(sys.argv[1]))
