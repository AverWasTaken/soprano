# Natural cave terrain

The headless simulator includes 15,360 short routes through 24 freshly generated
Java 26.4 worlds. Eight worlds supply training routes. The other 16
are reserved for evaluation. No client or server is needed to use these routes. The live
[Minecraft benchmark](reference/COURSES.md) uses three other seeds and
Soprano's actual route planner. It also has a separate mode for revisiting
troublesome simulator routes.

| Split | World seeds | Routes | Use |
| --- | --- | ---: | --- |
| `cave_train` | 26040101 through 26040108 | 5,120 | Random route, optionally mirrored |
| `cave_validation` | 26040201 and 26040202 | 1,280 | Select a checkpoint |
| `cave_test` | 26040301 and 26040302 | 1,280 | Evaluate the selected model |
| `cave_audit` | 26040401 through 26040404 | 2,560 | Check the revised route tracker on fresh terrain |
| `cave_reserve` | 26040501 through 26040508 | 5,120 | Measure the final turn and stair logic on new terrain |

Each world contributes 160 routes per family. IDs 96 through 99 are open
ground, tight passages, climbs and descents. A height change of at least
three blocks counts as a climb or descent. Other routes count as tight
when at least a quarter of their points have a low ceiling or three or
fewer exits. The network receives the same local terrain, player state and
ten upcoming edges as in the game. It never sees the world seed, route ID
or family name.

Training varies starting position, horizontal velocity, sprint permission,
hunger, Speed II, Slowness and Jump Boost II. Evaluation cycles through the
four families in lane order. Lanes 0 through 1,279 cover a two-world split
once. The four-world audit uses lanes 0 through 2,559 for one pass.
The eight-world reserve uses lanes 0 through 5,119.
Additional lanes repeat geometry with a different entry state or loadout.
The variation seeds are 372091 for validation, 842653 for test, 493127
for the audit and 632873 for the reserve.

The original models were frozen before running the test split. Two of
its tunnel routes revealed that horizontal progress could skip a stair
while the player was still below the landing. After correcting the route
tracker, those routes became regression cases. Four new worlds were then
generated to check the revised controller. One high-speed climb exposed
a related problem when airborne beside a second step. The final revision
checks the landing edge as well as its height and changes the takeoff
bearing on turning double steps. The eight reserve worlds were generated
after that change. All training options exclude the audit and reserve.

```sh
neural/run eval teacher 320 cave_validation
neural/run eval teacher 640 cave_audit
neural/run eval teacher 1280 cave_reserve
neural/run locate cave_audit 4238 7023 18771
neural/run replay teacher auto neural/build/descent.json 791 cave_validation
python3 neural/view.py neural/build/descent.json --out neural/build/descent.html
```

The first count is per family. To evaluate exported weights, replace
`teacher` with a path to the binary. For PyTorch evaluation use a total
episode count, for example `--split cave_validation --eval-episodes 1280`.
The `locate` command prints the original 26.4 world seed, start and goal
blocks, lowest route height and player loadout for each evaluation lane.
It uses the split's default variation seed. In a fresh game the planner
can choose a different route between those blocks.

## What was extracted

The generator reads 144 complete chunks per world, at X and Z 256 through
447 and Y −64 through 63. It records air, known full cubes and unknown
cells. It discards game data such as inventories, entities and textures.
It excludes wet or cluttered routes and treats nearby unmodelled blocks
as obstacles. This measures movement on dry static cave geometry. Other
courses exercise fluids, ice, slabs, stairs and special surfaces.

Dijkstra's algorithm supplies a feasible route of 12 to 33 points with up to
eight blocks of vertical range. An ascent requires room to jump and a descent
requires clearance above the lower tread. Diagonals require both shoulders
to be open and supported. Each episode loads a 40 × 45 × 16 window around
the route. Success requires a controlled stop at the actual goal. Falling
more than two blocks below the last footing counts as a fall even if there
is another gallery underneath. Finishing on unknown terrain is off course.

## Rebuild the masks on HP

The HP lab already has a 26.4 server and its launcher. The first command
takes the shared lab slot, generates each world in a separate temporary
folder over loopback, waits for saving and shuts the server down. Finished
seeds are reused. The second command needs NumPy. It writes to a scratch
directory so the checked-in data stays unchanged.

```sh
neural/reference/hp.sh terrain
python3 -B neural/reference/terrain.py all
for split in train validation test audit reserve; do
    cmp "neural/terrain/$split.scv.gz" "neural/build/terrain/masks/$split.scv.gz"
done
```

The portable bundle includes only the five normalized masks and route lists
when built with `python3 neural/pack.py --caves`. World folders and reference
client files stay on HP. `neural/run compile` makes all five masks available
to local Java and Python commands.
