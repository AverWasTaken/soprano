"""Read active inputs and climb contacts from the connected player's tick samples."""

if __package__:
    from .courses import takeoff
else:
    from courses import takeoff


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
        elif action in ("FLIGHT","NEO"):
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
