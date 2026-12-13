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


def flights(samples):
    """Yield launch, landing, rise and the ticks touching a wall below the landing lip."""
    start = None
    for i, row in enumerate(samples[1:], 1):
        if takeoff(samples[i-1], row):
            start = i
        if start is None or row["ground"] != "true":
            continue
        height = float(row["y"])
        rise = height - float(samples[start-1]["y"])
        contacts = []
        if rise > 1e-5:
            # Once feet clear the lip, rubbing the next obstacle belongs to
            # the wall count alone, even when it happens before landing.
            for j in range(start, i):
                if float(samples[j]["y"]) >= height - 1e-5:
                    break
                if samples[j].get("horizontal") == "true":
                    contacts.append(j)
        yield start, i, rise, contacts
        start = None
    if start is not None:
        yield start, None, None, []


def has_contacts(samples):
    return len(samples) > 1 and all(r.get("horizontal") in ("true", "false") for r in samples[1:])


def landings(samples):
    counts = dict.fromkeys(CONTACTS, 0)
    counts.update(ascents=0, unfinished_jumps=0, jump_dy=0.0)
    for row in samples[1:]:
        if row.get("horizontal") == "true":
            counts["contacts"] += 1
            counts["major_contacts"] += row.get("minor") == "false"
    for _, end, rise, contacts in flights(samples):
        if end is None:
            counts["unfinished_jumps"] += 1
            continue
        counts["jump_dy"] += rise
        if rise > 1e-5:
            counts["ascents"] += 1
            counts["climb_contacts"] += len(contacts)
            counts["major_climb_contacts"] += sum(samples[i].get("minor") == "false" for i in contacts)
            counts["clean_ascents"] += not contacts
    if not has_contacts(samples):
        counts.update(dict.fromkeys(CONTACTS))
    elif any(r.get("minor") not in ("true", "false") for r in samples[1:]):
        counts.update(major_contacts=None, major_climb_contacts=None)
    return counts
