"""Select dry surface routes from the saved 26.4 expedition world, using only blocks."""

import argparse
from heapq import heappop, heappush
from math import dist
from pathlib import Path

if __package__:
    from .terrain import FULL, chunk
    from .terrain_worlds import EXPEDITION_SEED, RAW, SEEDS
else:
    from terrain import FULL, chunk
    from terrain_worlds import EXPEDITION_SEED, RAW, SEEDS


# Approximate X,Z landmarks on the relief map. Snap both ends onto clear
# ground before checking connectivity. Never read a controller trace or time.
LANDMARKS = (
    ("hilltop", (348, 376), (420, 384)),
    ("downhill", (424, 404), (356, 392)),
    ("contour", (364, 408), (412, 436)),
    ("meadow", (286, 386), (348, 372)),
    ("ridgeline", (415, 307), (420, 368)),
    ("woodline", (348, 356), (288, 364)),
    ("grove", (278, 337), (320, 298)),
    ("hollow", (278, 264), (345, 281)),
    ("riverbank", (268, 288), (265, 358)),
    ("crosshill", (344, 400), (396, 360)),
)
PASSABLE = {"air", "short_grass", "tall_grass", "leaf_litter", "dandelion", "poppy",
            "lily_of_the_valley", "wildflowers", "azure_bluet", "oxeye_daisy", "cornflower"}
CARDINAL = ((1, 0), (-1, 0), (0, 1), (0, -1))
DIAGONAL = ((1, 1), (1, -1), (-1, 1), (-1, -1))


def unpack(data, bits, index):
    # Minecraft pads the end of each word instead of splitting an entry across it.
    count = 64 // bits
    return (int(data[index // count]) >> (index % count * bits)) & ((1 << bits) - 1)


def block(sections, x, y, z):
    states = sections[y // 16]
    palette = states["palette"]
    bits = max(4, (len(palette) - 1).bit_length())
    index = (y % 16) * 256 + z * 16 + x
    entry = palette[0 if len(palette) == 1 else unpack(states["data"], bits, index)]
    if isinstance(entry, dict):
        entry = entry.get("id", entry.get("", ""))
    return entry.removeprefix("minecraft:")


def surface(folder):
    region = (folder / "world/dimensions/minecraft/overworld/region/r.0.0.mca").read_bytes()
    top, clear, canopy, water, lava = {}, set(), set(), set(), set()
    for cx in range(16, 28):
        for cz in range(16, 28):
            raw = chunk(region, cx, cz)
            if raw["status"] != "minecraft:full":
                raise ValueError(f"Incomplete surface chunk {cx} {cz}")
            sections = {s["Y"]: s["block_states"] for s in raw["sections"]}
            maps = raw["Heightmaps"]
            for index in range(256):
                x, z = index % 16, index // 16
                point = cx * 16 + x, cz * 16 + z
                # First free Y over the highest non-leaf obstruction. Check
                # actual blocks too, so trunks, liquids and low leaves stay out.
                y = unpack(maps["MOTION_BLOCKING_NO_LEAVES"], 9, index) - 64
                floor = block(sections, x, y - 1, z)
                if floor == "water":
                    water.add(point)
                if floor == "lava":
                    lava.add(point)
                if y < 63 or floor not in FULL:
                    continue
                space = {block(sections, x, h, z) for h in range(y, y + 3)}
                if not space <= PASSABLE:
                    continue
                top[point] = y
                if space == {"air"}:
                    clear.add(point)
                if unpack(maps["MOTION_BLOCKING"], 9, index) - 64 > y:
                    canopy.add(point)
    for x, z in lava:
        for i in range(x - 4, x + 5):
            for j in range(z - 4, z + 5):
                top.pop((i, j), None)
    return top, clear, canopy, water


def snap(anchor, top, clear):
    x, z = anchor
    choices = []
    for i in range(x - 6, x + 7):
        for j in range(z - 6, z + 7):
            p = i, j
            if p in top and p in clear and all(abs(top.get((i+dx, j+dz), 0) - top[p]) <= 1
                                                for dx, dz in CARDINAL + DIAGONAL):
                choices.append((dist(p, anchor), p))
    if not choices:
        raise ValueError(f"No clear landing by {anchor}")
    return min(choices)[1]


def route(top, start, goal):
    """Shortest dry connection. One-block steps and flat diagonals with both corners clear."""
    queue = [(0, start)]
    parent, cost = {start: None}, {start: 0}
    while queue:
        d, p = heappop(queue)
        if cost[p] != d:
            continue
        if p == goal:
            path = []
            while p is not None:
                path.append(p)
                p = parent[p]
            return path[::-1]
        x, z = p
        for dx, dz in CARDINAL + DIAGONAL:
            q = x + dx, z + dz
            if q not in top or abs(top[q] - top[p]) > 1:
                continue
            if dx and dz and not (top[p] == top[q] == top.get((x + dx, z)) == top.get((x, z + dz))):
                continue
            length = d + (14 if dx and dz else 10)
            if length < cost.get(q, 1 << 30):
                parent[q], cost[q] = p, length
                heappush(queue, (length, q))
    raise ValueError(f"No dry surface path from {start} to {goal}")


def audit_endpoints(run, endpoints, reference, live, clear):
    """Keep the original feet positions. Report non-solid plants in their clearance."""
    plants = []
    for name, (start, goal) in endpoints.items():
        for p in (start, goal):
            # surface() includes a cell in live only with full support and
            # three PASSABLE blocks. A leaf-litter layer can replace air
            # without changing collision or the player's starting height.
            if live.get(p) != reference[p]:
                raise ValueError(f"{run.name} {name} has a changed or blocked endpoint at {p}")
            if p not in clear:
                plants.append(f"{name}@{p[0]},{p[1]}")
        route(live, start, goal)
    return plants


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--audit", nargs="+", type=Path, default=[],
                     help="Check fixed endpoints and connectivity in completed same-seed runs")
    args = cli.parse_args()
    folder = RAW / "expedition" / str(EXPEDITION_SEED)
    if any(EXPEDITION_SEED in seeds for seeds in SEEDS.values()):
        raise ValueError("Use a live-only seed")
    if (folder / "ready").read_text().strip() != f"26.4 {EXPEDITION_SEED}":
        raise ValueError("Expected the saved Java 26.4 expedition world")
    top, clear, canopy, water = surface(folder)
    used, endpoints = set(), {}
    print("course start_xyz goal_xyz lowest_y direct_xz dry_xz up down canopy bank")
    for name, a, b in LANDMARKS:
        start, goal = snap(a, top, clear), snap(b, top, clear)
        path = route(top, start, goal)
        lengths = [dist(p, q) for p, q in zip(path, path[1:])]
        heights = [top[p] for p in path]
        up = sum(y > x for x, y in zip(heights, heights[1:]))
        down = sum(y < x for x, y in zip(heights, heights[1:]))
        bank = sum(any((i, j) in water for i in range(x-3, x+4) for j in range(z-3, z+4))
                   for x, z in path)
        ends = [f"{x},{top[x,z]},{z}" for x, z in (start, goal)]
        print(name, *ends, min(heights), round(dist(start, goal), 1), round(sum(lengths), 1),
              up, down, len(canopy.intersection(path)), bank)
        if not 40 <= dist(start, goal) <= 85 or sum(lengths) > 85 or 10 * len(used.intersection(path)) > len(path):
            raise ValueError(f"Check length or overlap on {name}")
        used.update(path)
        endpoints[name] = start, goal

    # Tree locations can differ between saves. Never snap the endpoints
    # again in a comparison world, even when the original site is blocked.
    for run in args.audit:
        summary = (run / "summary.md").read_text()
        if f"- seed: `{EXPEDITION_SEED}`" not in summary or "scenario passed" not in summary:
            raise ValueError(f"Expected a completed run on seed {EXPEDITION_SEED} in {run}")
        live, clear, _, _ = surface(run / "server")
        plants = audit_endpoints(run, endpoints, top, live, clear)
        print(run.name, len(endpoints), "dry connections with fixed endpoint heights",
              "passable vegetation", ",".join(plants) or "none")


if __name__ == "__main__":
    main()
