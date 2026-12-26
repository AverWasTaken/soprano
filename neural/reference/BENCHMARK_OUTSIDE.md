# Surface and full-block benchmarks

Both selections use the paired Java 26.4 Survival lab. Each goal runs once
with Cadence off and once on. The launcher resets equipment and effects,
then waits for Dev to settle at the start. Breaking, placing and parkour
stay disabled. Success requires the exact goal block and height, with the
executor idle and the player grounded and still for eight ticks.

## Run and record

From the experiment worktree, use the existing HP lab slot for one group
at a time. Save each run path before the next command updates `latest`.

```sh
CADENCE_RECORD=1 CADENCE_CHASE=1 neural/reference/hp.sh courses ascents
ascents=$(cat neural/build/game/latest)
CADENCE_RECORD=1 CADENCE_CHASE=1 neural/reference/hp.sh courses outside
outside=$(cat neural/build/game/latest)
```

Omit both recording flags for timing alone. Chase mode uses the rear
camera on the surface and open tracks and first person under the low roof.
The existing model, order and Fast Mode options in [COURSES.md](COURSES.md)
work unchanged. Neither group is in `all`. A run with a failed finish
returns a nonzero status. Keep the failed pair in the comparison.

Each run contains `courses.tsv`, `course-ticks.tsv` and, when recorded,
`courses.mp4`. The last two tick columns are the player's actual Minecraft
`horizontalCollision` and `minorHorizontalCollision` flags, named
`horizontal` and `minor`. To count substantial horizontal contacts, count
ticks with `horizontal=true` and `minor=false`. A wall, a tree or a step can
all set the flag. Check the footage or geometry before attributing a
contact to a missed takeoff.

## Ascents

These 12 pairs run above the default world on seed `4254578806446279791`.
The stone floor stays raised all the way to the goal. Each attempt has
260 ticks. Individual names also work, for example
`neural/reference/hp.sh courses stepodd,stepdiag,steproof`.

| Course | Geometry |
| --- | --- |
| `stepnear`, `stepodd`, `stepfar` | One full rise at row 1, 5 or 19 from the start. Row 5 puts the face 4.2 blocks ahead of the player's leading edge. |
| `fourup`, `eightup` | Four or eight consecutive full rises, beginning at row 3 or 8. |
| `doubledeep`, `tripledeep` | Five rises starting at row 7, spaced two or three blocks apart. |
| `treadrun` | Fourteen rises spaced two blocks apart. Check for forward releases and wall hits as landing errors accumulate. |
| `stephook` | Two rises, a right-angle turn, a third rise, a turn back and the last rise. |
| `stepdiag` | Four rises on a three-cell-wide diagonal. Adjacent rows overlap by two cells, leaving a normal approach to each riser. |
| `stepspeed`, `stepwalk` | The same geometry as `doubledeep`, with Speed II or sprinting disabled, respectively. |
| `steproof` | Four rises, three blocks apart, with three clear blocks above each takeoff and two above the first landing cell. |

## Outside

Use the whole `outside` group so the launcher selects the live-only
expedition seed `26040601`. The ten pairs have 600 ticks per attempt.
The staging pad and setup marker stay at Y 279. The game generates its
own terrain and the planner receives one goal. No surface blocks are
edited. There are no supplied waypoints, route hints or training exports.

The table describes a dry connection through the original saved terrain.
Distances are horizontal blocks along that connection. Soprano can take
any route, and trees can differ between world generations. To repeat a
comparison with the same starting region and fresh players, run
`neural/reference/hp.sh terrain expedition` once and set
`CADENCE_SAME_TERRAIN=1` on both runs. The lab copies only the generated
block region. Neither player receives the terrain selector's dry route.

| Course | Blocks | Rises / drops | Terrain |
| --- | ---: | ---: | --- |
| `hilltop` | 74.3 | 14 / 0 | Open uphill run |
| `downhill` | 72.6 | 1 / 16 | Long descent |
| `contour` | 67.8 | 19 / 2 | Turn around a steep hollow |
| `meadow` | 67.8 | 1 / 0 | Almost level open grass |
| `ridgeline` | 73.5 | 7 / 9 | Dip between high points |
| `woodline` | 68.0 | 0 / 2 | Rolling forest edge |
| `grove` | 61.1 | 2 / 3 | Diagonal through trees |
| `hollow` | 83.7 | 7 / 9 | Dip and climb past water and trees |
| `riverbank` | 77.2 | 6 / 9 | Wooded bank |
| `crosshill` | 68.2 | 7 / 0 | Open diagonal ascent |

## Reproduce the geometry

The selector reads the existing `terrain expedition` save. The second
command also checks a completed same-seed run against the fixed endpoints.
Both commands are read-only and use the HP lab Python environment.

```sh
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
py="$HOME/bt/neural-lab/venv/bin/python"
"$py" -B neural/reference/outside.py
"$py" -B neural/reference/outside.py --audit "$outside"
```

The selector reads full chunks with `terrain.chunk`, then checks floor,
feet, head and jump clearance against real block palettes. It excludes
liquids, trunks, low leaves, nearby lava and ground below sea level.
Map landmarks snap to supported endpoints with three air blocks above
the ground. The audit keeps these exact coordinates. It reports any
passable vegetation, including leaf litter, in those three cells. It
rejects changed floor heights, obstructions and disconnected endpoints.
A search connects
cardinal steps of at most one block and flat diagonals with both corners
clear. Each new connection shares at most 10% of its cells with earlier
ones. `canopy` counts covered cells and `bank` counts cells within three
blocks of water along either axis. Selection uses no movement samples,
completion times or model scores.
