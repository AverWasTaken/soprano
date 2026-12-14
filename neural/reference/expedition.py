"""Pick long 26.4 cave trips by geometry alone, before running any controller."""

import argparse
import csv
from dataclasses import dataclass
from heapq import heappop, heappush
import math
from pathlib import Path
import random
import sys

if __package__:
    from .terrain import graph, material, terrain
    from .terrain_worlds import EXPEDITION_SEED, RAW
else:
    from terrain import graph, material, terrain
    from terrain_worlds import EXPEDITION_SEED, RAW


@dataclass(frozen=True)
class Trip:
    path: tuple
    climbs: int
    descents: int
    low: int
    turns: int
    direct: float

    def rating(self, kind):
        height = self.climbs - self.descents
        if kind == "up":
            return height
        if kind == "down":
            return -height
        if kind == "narrow":
            return self.low
        if kind == "winding":
            return len(self.path) - self.direct
        if kind == "open":
            return self.direct - self.low
        if kind == "turns":
            return self.turns
        return self.climbs + self.descents


def trips(grid, seed):
    edges = graph(grid)
    starts = sorted(edges)
    random.Random(seed).shuffle(starts)
    for start in starts[:480]:
        queue = [(0, start)]
        parent, cost = {start: None}, {start: 0}
        threshold = 880
        while queue:
            d, p = heappop(queue)
            if cost[p] != d:
                continue
            for q, step in edges.get(p, []):
                if d + step <= 1400 and d + step < cost.get(q, 1401):
                    parent[q], cost[q] = p, d + step
                    heappush(queue, (d + step, q))
            direct = math.dist(start[:2], p[:2])
            if d < threshold or not 38 <= direct <= 104:
                continue
            path = []
            while p is not None:
                path.append(p)
                p = parent[p]
            if not 72 <= len(path) <= 118:
                continue
            threshold += 85
            path.reverse()
            steps = [(x-a,z-b,y-c) for (a,b,c), (x,z,y) in zip(path,path[1:])]
            yield Trip(tuple(path), sum(h > 0 for _,_,h in steps), sum(h < 0 for _,_,h in steps),
                       sum(int(grid[x,z,y+2] != 0) for x,z,y in path),
                       sum(a[:2] != b[:2] for a,b in zip(steps, steps[1:])), direct)


def select(grid, seed):
    # Never change the choice in response to a time or a failure. Spread
    # trips across the region and limit shared cells to 10% per new trip.
    choices = list(trips(grid, seed))
    used = set()
    for kind in ("up", "down", "narrow", "winding", "open", "turns", "steps", "narrow"):
        for trip in sorted(choices, key=lambda t: t.rating(kind), reverse=True):
            if len(used.intersection(trip.path))*10 <= len(trip.path):
                used.update(trip.path)
                yield kind, trip
                break


def tagged(entry):
    """Preserve liquid identities in diagnostics, without changing the training masks."""
    name = entry.get("id", entry.get("", "")) if isinstance(entry, dict) else entry
    return {"water": 3, "lava": 4}.get(name.removeprefix("minecraft:"), material(entry))


def connected(edges, start, goal):
    todo = [start]
    seen = {start}
    while todo:
        here = todo.pop()
        if here == goal:
            return True
        for p, _ in edges.get(here, ()):
            if p not in seen:
                seen.add(p)
                todo.append(p)
    return False


def differences(trip, final, edges):
    """A final save describes the end of the run. It cannot date a liquid update."""
    names = ("air", "solid", "other", "water", "lava")
    changes = {}
    for x, z, y in trip.path:
        for h, original in ((y-1, 1), (y, 0), (y+1, 0)):
            after = final[x, z, h]
            if after != original:
                changes[x+256, h-64, z+256] = names[after]
    # The selector also rejects cells adjacent to fluids. Report those
    # separately from changes in the floor, feet and head blocks themselves.
    return dict(dry_route_after=connected(edges, trip.path[0], trip.path[-1]),
                excluded_points=sum(point not in edges for point in trip.path),
                changed_cells=len(changes), water_cells=list(changes.values()).count("water"),
                changes=" ".join(f"{x},{y},{z}={kind}" for (x, y, z), kind in changes.items()))


def audit(trips, runs):
    """Match by actual endpoints. Soprano can choose any route between them."""
    endpoints = {}
    for _, trip in trips:
        ends = tuple((x+256, y-64, z+256) for x, z, y in (trip.path[0], trip.path[-1]))
        endpoints[ends] = trip
    out = None
    for run in runs:
        summary = (run/"summary.md").read_text()
        if f"- seed: `{EXPEDITION_SEED}`" not in summary or "scenario passed" not in summary:
            raise ValueError("Expected a completed expedition in the comparison world")
        final = terrain(run/"server", tagged)
        edges = graph(final.clip(max=2))
        seen = set()
        with (run/"course-ticks.tsv").open() as stream:
            for row in csv.DictReader(stream, delimiter="\t"):
                if row["tick"] != "0" or row["mode"] != "on":
                    continue
                ends = tuple((math.floor(float(row[p+"x"])), round(float(row[p+"y"])),
                              math.floor(float(row[p+"z"]))) for p in ("", "goal_"))
                if ends not in endpoints or ends in seen:
                    raise ValueError(f"Unexpected endpoints in {run}")
                seen.add(ends)
                item = dict(run=run.name, course=row["course"], **differences(endpoints[ends], final, edges))
                if out is None:
                    out = csv.DictWriter(sys.stdout, fieldnames=item, delimiter="\t", lineterminator="\n")
                    out.writeheader()
                out.writerow(item)
        if seen != endpoints.keys():
            raise ValueError("Missing expedition routes")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--audit", type=Path, nargs="+", help="Check selected cells against completed server saves")
    args = cli.parse_args()
    folder = RAW / "expedition" / str(EXPEDITION_SEED)
    if (folder / "ready").read_text().strip() != f"26.4 {EXPEDITION_SEED}":
        raise ValueError("Expected a freshly generated 26.4 world")
    trips = list(select(terrain(folder), EXPEDITION_SEED))
    if args.audit:
        audit(trips, args.audit)
        return
    print("choice start_xyz goal_xyz lowest_y points climbs descents low_heads turns straight_xz")
    for kind, trip in trips:
        def xyz(point):
            x, z, y = point
            return f"{256+x},{y-64},{256+z}"
        print(kind, xyz(trip.path[0]), xyz(trip.path[-1]), min(p[2] for p in trip.path)-64,
              len(trip.path), trip.climbs, trip.descents, trip.low, trip.turns, round(trip.direct, 1))


if __name__ == "__main__":
    main()
