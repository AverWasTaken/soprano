"""Build anonymous full-block/air cave masks and short dry routes from the generated HP lab worlds."""

import argparse
import gzip
import heapq
import io
from pathlib import Path
import random
import struct
import zlib

import numpy as np

if __package__:
    from .terrain_worlds import RAW, ROOT, SEEDS
else:
    from terrain_worlds import RAW, ROOT, SEEDS

WIDTH, HEIGHT = 192, 128
KINDS = ("open", "tight", "up", "down")
FULL = {"stone", "gravel", "dirt", "grass_block", "granite", "diorite", "andesite",
        "deepslate", "tuff", "clay", "moss_block", "calcite", "dripstone_block",
        "smooth_basalt", "bedrock", "sandstone", "sand", "amethyst_block",
        "budding_amethyst", "raw_iron_block", "raw_copper_block", "sculk"}


def material(entry):
    if isinstance(entry, dict):
        entry = entry.get("id", entry.get("", ""))
    tag = entry.removeprefix("minecraft:")
    if tag in ("air", "cave_air"):
        return 0
    return 1 if tag in FULL or tag.endswith("_ore") else 2


def chunk(region, cx, cz):
    """Read the normal zlib chunks produced by this local 26.4 server."""
    index = 4 * (cx + 32 * cz)
    start = int.from_bytes(region[index:index+3], "big") * 4096
    if not start or region[start+4] != 2:
        raise ValueError(f"Missing generated chunk {cx} {cz}")
    length = int.from_bytes(region[start:start+4], "big")
    stream = io.BytesIO(zlib.decompress(region[start+5:start+4+length]))

    def number(width=4):
        return int.from_bytes(stream.read(width), "big")

    def string():
        return stream.read(number(2)).decode(errors="replace")

    def read(kind):
        if kind in (1, 2, 3, 4):
            return int.from_bytes(stream.read(1 << (kind-1)), "big", signed=True)
        if kind in (5, 6):
            stream.seek(4 if kind == 5 else 8, 1)
        elif kind in (7, 11):
            stream.seek(number() * (1 if kind == 7 else 4), 1)
        elif kind == 8:
            return string()
        elif kind == 9:
            item = number(1)
            return [read(item) for _ in range(number())]
        elif kind == 10:
            tags = {}
            while tag := number(1):
                name = string()
                tags[name] = read(tag)
            return tags
        elif kind == 12:
            return np.frombuffer(stream.read(number()*8), dtype=">u8")
        else:
            raise ValueError(f"Unexpected NBT tag {kind}")

    if number(1) != 10 or string():
        raise ValueError("Expected a root compound")
    return read(10)


def terrain(path, classify=material):
    region = (path / "world/dimensions/minecraft/overworld/region/r.0.0.mca").read_bytes()
    grid = np.full((WIDTH, WIDTH, HEIGHT), 2, dtype="u1")
    for i in range(WIDTH // 16):
        for j in range(WIDTH // 16):
            raw = chunk(region, 16+i, 16+j)
            if raw.get("status") != "minecraft:full":
                raise ValueError(f"Chunk {16+i} {16+j} not generated fully in {path}")
            for section in raw.get("sections", []):
                y = 64 + section["Y"]*16
                if not 0 <= y < HEIGHT:
                    continue
                block = section["block_states"]
                palette = np.array([classify(b) for b in block["palette"]], dtype="u1")
                if len(palette) == 1:
                    values = palette[0]
                else:
                    bits = max(4, (len(palette)-1).bit_length())
                    shifts = np.arange(64//bits, dtype="u8")*bits
                    ids = ((block["data"][:, None] >> shifts) & ((1 << bits)-1)).ravel()[:4096]
                    values = palette[ids.reshape((16, 16, 16))].transpose(2, 1, 0)
                grid[i*16:i*16+16, j*16:j*16+16, y:y+16] = values
    return grid


def graph(grid):
    """Join dry, full-height walkable cells without cutting through corners."""
    air = grid == 0
    valid = air & np.roll(air, -1, axis=2) & np.roll(grid == 1, 1, axis=2)
    # Exclude clutter, fluids and unmodelled blocks from the route's immediate
    # surroundings. Leave more distant unknowns in the mask as solid obstacles.
    risky = grid == 2
    for axis, shifts in enumerate(((-1, 1), (-1, 1), (-2, -1, 1))):
        risky = np.logical_or.reduce([risky, *(np.roll(risky, s, axis) for s in shifts)])
    valid &= ~risky
    valid[:22] = valid[-22:] = False
    valid[:, :23] = valid[:, -23:] = False
    valid[:, :, :10] = valid[:, :, 113:] = False
    points = set(map(tuple, np.argwhere(valid).tolist()))
    edges = {}
    for x, z, y in points:
        options = []
        for dx, dz in ((1,0), (-1,0), (0,1), (0,-1)):
            for dh in (0, 1, -1):
                q = x+dx, z+dz, y+dh
                if q in points and (dh == 0 or (air[x,z,y+2] if dh > 0 else air[x+dx,z+dz,y+1])):
                    options.append((q, {0: 10, 1: 16, -1: 12}[dh]))
        for dx, dz in ((1,1), (-1,1), (1,-1), (-1,-1)):
            q = x+dx, z+dz, y
            if q in points and (x+dx,z,y) in points and (x,z+dz,y) in points:
                options.append((q, 14))
        if options:
            edges[x,z,y] = options
    return edges


def routes(grid, seed, per_family):
    edges = graph(grid)
    rng = random.Random(seed)
    starts = sorted(edges)
    rng.shuffle(starts)
    chosen = [[] for _ in KINDS]
    # Multiple distinct goals per source. Dijkstra uses fixed costs here so
    # the actor can learn to beat the supplied route by taking a different line.
    for start in starts[:1600]:
        parent, cost = {start: None}, {start: 0}
        queue = [(0, start)]
        limit = rng.randint(190, 335)
        candidates = []
        while queue:
            d, p = heapq.heappop(queue)
            if cost[p] != d:
                continue
            if d >= 125 and abs(p[0]-start[0])+abs(p[1]-start[1]) >= 9:
                candidates.append(p)
            for q, extra in edges.get(p, ()):
                if d+extra <= limit and d+extra < cost.get(q, 1 << 30):
                    cost[q], parent[q] = d+extra, p
                    heapq.heappush(queue, (cost[q], q))
        counts = [0]*4
        for p in rng.sample(candidates, min(18, len(candidates))):
            path = []
            while p is not None:
                path.append(p)
                p = parent[p]
            path.reverse()
            if not 12 <= len(path) <= 33:
                continue
            y = [p[2] for p in path]
            if max(y)-min(y) > 8:
                continue
            delta = y[-1]-y[0]
            tight = sum(grid[x,z,h+2] != 0 or len(edges.get((x,z,h), ())) <= 3 for x,z,h in path)
            family = 2 if delta >= 3 else 3 if delta <= -3 else int(4*tight >= len(path))
            if len(chosen[family]) >= per_family or counts[family] >= 2:
                continue
            chosen[family].append(path)
            counts[family] += 1
        if all(len(c) >= per_family for c in chosen):
            break
    return chosen


def write_world(out, grid, paths):
    out.write(grid.tobytes())
    for group in paths:
        out.write(struct.pack(">I", len(group)))
        for path in group:
            out.write(bytes([len(path)]))
            out.write(bytes(value for point in path for value in point))


def pack(split, output, count=None, per_family=160):
    seeds = SEEDS[split][:count]
    if not seeds:
        raise ValueError("Select at least one world")
    output.parent.mkdir(exist_ok=True, parents=True)
    temp = output.with_suffix(".partial")
    totals = [0]*len(KINDS)
    with temp.open("wb") as f, gzip.GzipFile(filename="", mode="wb", fileobj=f, mtime=0, compresslevel=6) as out:
        out.write(struct.pack(">4sBB", b"SCV1", list(SEEDS).index(split), len(seeds)))
        for seed in seeds:
            folder = RAW / split / str(seed)
            if (folder / "ready").read_text().strip() != f"26.4 {seed}":
                raise ValueError("Expected a fresh lab world with the correct seed")
            grid = terrain(folder)
            chosen = routes(grid, seed, per_family)
            print(seed, dict(zip(KINDS, map(len, chosen))), flush=True)
            totals = [n+len(c) for n, c in zip(totals, chosen)]
            write_world(out, grid, chosen)
    if not min(totals):
        raise ValueError(f"Missing route family in {split}: {totals}")
    temp.replace(output)
    print(f"{sum(totals)} routes, {output.stat().st_size} compressed bytes in {output}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("split", choices=(*SEEDS, "all"))
    parser.add_argument("--out", type=Path, default=ROOT / "neural/build/terrain/masks")
    parser.add_argument("--count", type=int)
    parser.add_argument("--per-family", type=int, default=160)
    args = parser.parse_args()
    for split in SEEDS if args.split == "all" else [args.split]:
        pack(split, args.out / f"{split}.scv.gz", args.count, args.per_family)


if __name__ == "__main__":
    main()
