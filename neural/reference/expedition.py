"""Pick long 26.4 cave trips by geometry alone, before running any controller."""

from dataclasses import dataclass
from heapq import heappop, heappush
import math
import random

if __package__:
    from .terrain import graph, terrain
    from .terrain_worlds import EXPEDITION_SEED, RAW
else:
    from terrain import graph, terrain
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


def main():
    folder = RAW / "expedition" / str(EXPEDITION_SEED)
    if (folder / "ready").read_text().strip() != f"26.4 {EXPEDITION_SEED}":
        raise ValueError("Expected a freshly generated 26.4 world")
    print("choice start_xyz goal_xyz lowest_y points climbs descents low_heads turns straight_xz")
    for kind, trip in select(terrain(folder), EXPEDITION_SEED):
        def xyz(point):
            x, z, y = point
            return f"{256+x},{y-64},{256+z}"
        print(kind, xyz(trip.path[0]), xyz(trip.path[-1]), min(p[2] for p in trip.path)-64,
              len(trip.path), trip.climbs, trip.descents, trip.low, trip.turns, round(trip.direct, 1))


if __name__ == "__main__":
    main()
