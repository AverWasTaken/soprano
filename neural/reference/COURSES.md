# Cadence-1 movement benchmark on HP

Use the disposable 26.4 experiment worktree and HP's usual lab slot. The no-argument command still runs the exact physics reference. The courses mode uses the same lock, capped scope, loopback server and development client. It never gives Dev operator privileges.

```bash
neural/reference/hp.sh
neural/reference/hp.sh courses flat,slab,edge,lava,gap
neural/reference/hp.sh courses contacts
neural/reference/hp.sh courses drops
neural/reference/hp.sh courses tight
neural/reference/hp.sh courses drop3,vinegraze,vinebrush
neural/reference/hp.sh courses tracks
neural/reference/hp.sh courses caves
neural/reference/hp.sh courses modifiers
neural/reference/hp.sh courses unseen
neural/reference/hp.sh courses expedition
neural/reference/hp.sh courses changes
neural/reference/hp.sh courses landings
neural/reference/hp.sh courses turns
neural/reference/hp.sh courses icecheck
neural/reference/hp.sh courses endurance
neural/reference/hp.sh courses tasks
neural/reference/hp.sh courses risers
neural/reference/hp.sh courses downhills
CADENCE_FIRST=1 CADENCE_FAST=1 neural/reference/hp.sh courses corners
CADENCE_FIRST=1 CADENCE_FAST=1 neural/reference/hp.sh courses ravines
CADENCE_FIRST=1 CADENCE_FAST=1 neural/reference/hp.sh courses runups
CADENCE_AIR_CLICK=1 neural/reference/hp.sh courses postmix,railneo,wallrun,neoleft,postrun,slabhops
neural/reference/hp.sh courses audit7023
CADENCE_MODEL=/absolute/path/to/Cadence-1.bin CADENCE_RECORD=1 neural/reference/hp.sh courses
CADENCE_JAR=dist/soprano-api-fabric-1.3.0.jar CADENCE_RECORD=1 neural/reference/hp.sh courses
CADENCE_FIRST=1 CADENCE_FAST=1 CADENCE_JAR=dist/soprano-api-fabric-1.3.0.jar neural/reference/hp.sh courses caves
CADENCE_CHOICE=FULL CADENCE_JAR=dist/soprano-api-fabric-1.3.0.jar neural/reference/hp.sh courses caves
```

With no subset, the runner takes all 17 built tracks, 10 natural caves and 10 modifier cases in order. Each course runs once with Cadence off, then once with it on. The server resets gear and effects and teleports Dev before each attempt. The client waits for the blocks, attributes, equipment and stationary player, then sends a normal `GoalBlock` to Soprano. Both sides forbid breaking or placing blocks and can sprint except on `nosprint`.

The `contacts` group checks seven level 32-block approaches. `bankrun`
starts with the player's shoulder over water below the feet. `ledgerun`
starts 0.06 blocks from the side of a one-block-wide ledge. `wallrub`
starts 0.001 blocks clear of a parallel wall with the goal around its end.
`wallslide` holds forward and right for four ticks and through the path
request. It requires a real collision at handoff.
`graze`, `bankturn` and `edgeturn` use the same diagonal approach to
a wall, a shoreline and a drop. The on run must stay dry and keep sprint
without a collision or a tick under 0.1 blocks of horizontal travel.
The `cruise_*` columns in `courses.tsv` exclude the first block and the
last 2.5 blocks so acceleration and goal braking are allowed. Compare
actual sprint in the tick log with the controller's `CADENCE tick` requests.

The optional `drops` group runs six ordinary `cadenceMovement` off/on
pairs. Each name also works alone. `drop1`, `drop2` and `drop3` run 48
blocks straight across a single one-, two- or three-block drop at Z offset
22. `dropchain` runs 52 blocks with drops of one, two and one at offsets
12, 25 and 38. The stone floor is nine blocks wide with no gaps.

In `courses.tsv`, `drop_edge_ticks` marks when the player's centre crosses
each lip and `drop_landing_ticks` marks the first grounded tick on the
lower floor. The comma-separated counts in `approach_sprint_gaps` cover
the three blocks before each lip. `drop_sprint_gaps` covers the crossing
through touchdown, inclusive. A dash means no touchdown was observed.
`cruise_gap_ticks` lists all ticks without sprint in the cruise window.
The on run must land on each lower floor. Jumping is optional.
`cruise_min_speed` reports horizontal blocks per tick.

`vinegraze` repeats `graze` with vines on the front and side of the stone
corner. `vinebrush` runs straight beside a wall with a 12-block strip of
vines. Both runs check every vine and its attachment face before departure
and on every recorded tick. `vine_ticks` counts ticks with the player's
feet in a vine block. Zero means the player avoided the vines. For a
brush, `vine_entry_tick` marks first contact and `vine_approach_gaps`
counts cruise ticks without sprint before that contact.
`vine_peak_height` is the highest foot position in a vine above the floor,
including jumps. Compare `vine_sprint_gaps`, `cruise_contacts` and
`cruise_slow_ticks` in both modes. All six courses have a clear running
lane. The on run must reach the goal at full health with no collisions,
sprint gaps or strides under 0.1 blocks during cruise.

The [26.4 Fabric trials](../results/edges.tsv) compare the bundled model
before (`links`) and after (`edges`) the controller fix. Each build ran
each course once with Cadence off and once with it on. With Cadence on,
the old build released sprint on 35 of 803 cruise ticks. The new one
held sprint for all 727. The vine corner took 145 ticks before and 123
after. Both runs reached the goal at full health. The recorded JARs have
these SHA-256 digests.

| Build | SHA-256 |
| --- | --- |
| links | `963ed7ab33e8e09c4a37278f72af82a3e7a6f39590685e607d3b50c398090b88` |
| edges | `89de2550c6ec2e15f9526d198b55683882daa85a79bf1b22f727d36f79f0b547` |

Use `CADENCE_AIR_CLICK=1` only for the landing regression test. The
recorder presses attack on the first airborne tick of each jump and
releases it one tick later. Check `SOPRANO_COURSE_AIR_CLICK` and
`SOPRANO_COURSE_AIR_RELEASE`. On committed flights look for
`CADENCE landingBeforeInteraction`, continued flight inputs and a
grounded `CADENCE landed`. Run `python3 neural/reference/airclicks.py <run>` to check the trace.
An ordinary jump can also need forward input until landing or a crouch
on slime. Include `slime,slimegaps,glacier,glacierwide` to exercise
these cases. If releasing movement was already safe, the interaction
can proceed immediately. Keep these runs outside the timing tables.

The optional `tight` group checks the purple blocks that Soprano highlights
along the path. Run with the development client or an unobfuscated JAR
and leave Fast Mode off. Each name also works alone. Both attempts use the
ordinary planner with `cadenceMovement` off and on. Sprint is optional.

| Course | Route |
| --- | --- |
| `tightl` | Run 16 blocks down a one-block-wide lane, then turn east for 12 blocks. |
| `tightvine` | Same turn with a vine attached to the west wall in the only open corner cell, down to a flat floor. |
| `tighthead`, `tightfoot` | Same turn under a two-block ceiling. Only the head or feet meet the inside corner. |
| `tightstep` | Step up one block two cells before a mirrored turn to the west. |
| `tightdiag` | Start seven blocks west of the exit lane. Pass the end of a wall diagonally beside a one-block recess. |
| `tightpillars` | Make three detours around pillars with consecutive right-angle turns on a solid floor. |
| `purplelow`, `purplehigh` | Turn past the same inside corner under open sky with a one-block or two-block obstacle. Check that the turn stays grounded. |
| `purplerise` | Pass a one-block corner and then jump onto the higher ground four cells farther along. |

In `course-ticks.tsv`, `walk_into` records the executor's actual
`toWalkInto()` set each tick as semicolon-separated world X,Y,Z triples.
This includes future turns. In `courses.tsv`, `walk_into_blocks` lists the
distinct blocks, `walk_into_ticks` counts samples with any highlight and
`walk_into_near_ticks` counts samples within two horizontal blocks of a
highlight's centre and less than two blocks from its Y level. Each course
must approach a highlight in both modes. Both `tightvine`
runs must enter the vine and keep all three west-facing blocks intact.

After the first block and until 2.5 blocks from the goal, `backward_ticks`
counts S inputs and `backward_input_ticks` lists them. The analyzer warns
on these inputs with Cadence on because braking can still leave the player
moving forward. `hard_contacts` counts non-minor horizontal collisions
and `slow_ticks` counts horizontal steps under 0.1 block. `reversal_ticks`
lists direction changes over 120 degrees between strides of at least
0.02 block no more than three ticks apart. Two such changes within six
ticks count as a flip-flop. The on run must use Cadence and finish at full
health. It fails for a flip-flop, five consecutive hard contacts, ten
consecutive slow ticks, or a stall. Staying within a quarter block
horizontally for ten ticks during travel counts as a stall, even if the
player bobs up and down.

The `corners` group recreates two reported problems on the sky platform.
`cliffturn` descends three diagonals beside a raised wall. `snowturn`,
`snowbend` and `snowlip` use one layer of snow on solid terrain. A player
alternating forward and backward can pass the usual stillness test even
when stuck. For these four courses the analyzer also flags ten ticks spent
within a quarter block after departure and before reaching the goal.

`oblique`, `mirrorup` and `wideup` jump three blocks along one axis, one
along the other and one up. `offsetchain` includes the approach jumps.
`offsetneo` adds the wall turn and runout. Keep Fast Mode on to match
the original diagonal descents. Both modes use the same terrain and
settings. The ordinary controller can report `no_path` or fall on the
parkour controls, which keeps the paired runner's exit status nonzero.
Check each mode in `courses.tsv` and the real contacts in `course-ticks.tsv`.

By default Fast Mode is off. The normal control uses Soprano's default
`sprintJumping false` except in `sprint` and `sprintlock`, which are
explicit sprint-jump drills. Cadence can choose sprint jumps on its own.
The default contrast therefore includes the cost of that setting.

To measure Soprano with sprint jumping turned on, set
`CADENCE_SPRINT_JUMPING=1`. This changes the same single setting for
both players. It preserves sprint permission, parkour, block interaction,
route goals and stopping criteria for each course. Use the same order
and starting region across the two runs.

```sh
export CADENCE_JAR="$PWD/neural/build/Soprano-Cadence-1-26.4.jar"
export CADENCE_CHOICE=DISTILLED CADENCE_FIRST=1 CADENCE_SAME_TERRAIN=1
CADENCE_SPRINT_JUMPING=0 neural/reference/hp.sh courses all
CADENCE_SPRINT_JUMPING=1 neural/reference/hp.sh courses all
```

`CADENCE_FAST=1` turns on Fast Mode for both players, including Soprano's
sprint jumps, head hitters and shortcuts. This changes more than one
setting. Use it in a separate run. `CADENCE_FIRST=1` sends Cadence first.
With it unset Soprano starts each pair.

The two players reuse the same client. Soprano can remember an expensive
or failed move for 30 seconds after cancelling the task. When an attempt
starts a second path search, the lab stages the next player and waits for
that memory to expire. Look for `SOPRANO_REPLAN_COOLDOWN` between the end
of one attempt and the start of the next. The wait is outside both timers.
On older runs, check the order and replay a suspect pair in reverse. A
timeout on a wall jump can leave the second player with a different route.

Each start marker logs `fastMode`, the raw `sprintJumping` setting,
`parkour`, `sprintPreset`, `allowSprint` and `diagonalJumps`.
Fast Mode takes effect even when the raw sprint-jumping setting reads false.
The analyser checks both players' permissions before accepting a
sprint-preset run. A sprint jump requires a Jump input, rising feet,
leaving the ground and sprint active on takeoff.

Use [jumping.py](jumping.py) to compare the same Distilled trials in
the results directories. It matches the mod, model, seed, region, course
and order for Normal and sprint jumping. The optional Fast Mode table
recomputes timing on the smaller set that also finished in Fast Mode.
A failure is always included in completion counts.

```sh
python3 -B neural/reference/jumping.py --results neural/results --out neural/build/jump-tables
```

The tracks are rebuilt above the world at Y 280. The caves use unedited underground terrain on the fixed Java 26.4 world seed `4254578806446279791`. Their endpoints were chosen by searching walkable cells in a previous server save. The paths between them come from the live planner on each attempt. No saved chunks or coordinates are used to train the model. Night vision makes the recording legible. The names are `grotto`, `ravine`, `karst`, `vein`, `deepslate`, `basin`, `crawl`, `gallery`, `switchback` and `shaft`.

The separate `unseen` group uses 16 cave routes across 12 connected areas of world seed `2641202612`. Choose that entire group so the launcher uses the correct seed. These routes are reserved for checking the selected model. They are excluded from `all`.

The `expedition` group gives Soprano eight longer cave trips in a third
world, seed `26040601`. Each trip is one goal with up to 1,200 ticks.
The selection program seeks climbs, descents, low ceilings, winding paths,
open ground, turns and repeated steps. It uses only static terrain and
allows at most 10% of each dry route's cells to overlap earlier choices.
The resulting routes have 76 to 117 points. Soprano receives just the
endpoints and can take a different path. No model trains on this world.
To reconstruct the endpoint list on HP with NumPy installed, run

```sh
neural/reference/hp.sh terrain expedition
python3 -B neural/reference/expedition.py
```

For paired model comparisons, start from the same server terrain. Reusing
a seed alone allowed tree placement and dry routes to vary. Generate each
live region once, then make a fresh copy for each game.

```sh
neural/reference/hp.sh terrain development
neural/reference/hp.sh terrain unseen
neural/reference/hp.sh terrain expedition
CADENCE_SAME_TERRAIN=1 neural/reference/hp.sh courses outside
```

Use `CADENCE_SAME_TERRAIN=1` with the complete `all`, `unseen`, `expedition`
or `outside` selection. The latter two share the expedition region.
`risers` and individual simulator revisits use their own pre-generated
test or evaluation region. This option copies only the original
`r.0.0.mca` into the new server. The client receives no route or block
data beyond normal play. It plans again on every attempt. Each run
writes a digest of the starting file in `region.sha256`. The comparison
rejects mismatched or missing digests when the same course uses different
starting terrain. Blocks can still change while the game is running.
Leave the option off to test a freshly generated world.

Use `python3 -B neural/reference/expedition.py --audit "$run"` to compare
the route selector's original floor, feet and head cells with the blocks
in a completed server save. It also checks for any remaining connection
in the same dry terrain graph. The selector excludes cells next to
liquid or unmodelled blocks. That rule can exclude a point even when
its own three blocks are unchanged. Soprano can still find a route.
The final save cannot establish the time of a change or why a player
missed the goal. All attempts stay in the results.

The `risers` group returns to the natural staircase in seed `26040302`
that caused two of the original cave test routes to time out. It uses
the exact start (416, −18, 330) and both goals from simulator lanes 1337
and 421. Soprano plans the routes on the spot. The live player starts
stationary, with no synthetic entry velocity, so the two game runs and
the raw simulator attempts measure different things. These are regression
cases and stay separate from the unseen game courses.

To revisit one simulated cave, append the lane number to `validation`,
`test`, `audit` or `reserve`. For example, `courses audit7023` reads
the generated lane, starts the matching world seed, equips the server
player with Speed II and requests the original destination. The client
receives the two endpoints, lowest route height, movement effect and
sprint permission. It gets no simulated route or actions. As with the
staircase, it starts at rest in the centre of the start block. On the
peaceful server a low-food lane disables sprint instead of changing
the hunger meter. These are live checks of equivalent terrain. They
cannot reproduce the simulator's exact starting momentum or planner.

The separate `endurance` course gives the planner one goal across four
long lanes joined at alternating ends. Parkour stays off. Both controllers
must handle three turns, packed and blue ice, low clearance, lower slabs
and a raised platform within 1,600 ticks. This tests how movement hands
off between successive route segments. It is excluded from `all`.

The separate `tasks` group checks whether Cadence gives control back
when the path requires work. Each route allows 460 ticks. On `mine` a
diamond pickaxe is provided and only breaking is enabled. Both stones in
a bedrock doorway must be gone at the end. On `bridge` only placing is
enabled and the player receives dirt. All five rows of the gap must
have new support. On `ladder` the destination is four blocks higher.
The original executor handles the climb. The block changes are checked
in the connected client before accepting a successful finish.

### Survival interaction courses

```bash
CADENCE_RECORD=1 neural/reference/hp.sh courses interactions
CADENCE_RECORD=1 neural/reference/hp.sh courses stepplace
CADENCE_RECORD=1 neural/reference/hp.sh courses stepshort
CADENCE_RECORD=1 neural/reference/hp.sh courses stack3,stack4,choice4,scarce4
CADENCE_RECORD=1 neural/reference/hp.sh courses staircases
CADENCE_SIDE=1 CADENCE_RECORD=1 CADENCE_JAR=/absolute/path/to/soprano.jar neural/reference/hp.sh courses staircases
CADENCE_RECORD=1 neural/reference/hp.sh courses bucket3,bucket4
CADENCE_RECORD=1 neural/reference/hp.sh courses stepbucket
CADENCE_RECORD=1 neural/reference/hp.sh courses mirrorchain
CADENCE_RECORD=1 neural/reference/hp.sh courses bucketstop
CADENCE_RECORD=1 neural/reference/hp.sh courses bucketlip
```

The first command runs `stepplace`, `bucket3`, `bucket4` and `stepbucket`. Each name also works
alone. The optional `mirrorchain` repeats the chain facing north. These
courses stay out of `all`. Only here, **off and on refer to
`cadenceInteractions`**. Both attempts use Cadence-1, the same normal
`GoalBlock`, Survival, no mining, sprint, parkour including ascents and
placement, block placement, swimming, sprint in water and water bucket
falls. Each has 600 ticks to reach the goal and settle. `CADENCE_FIRST=1`
runs the experimental attempt first.

| Course | Rise | Starting hotbar | Expected cobblestone (x, y, z) | Expected water source (x, y, z) |
| --- | --- | --- | --- | --- |
| `stepplace` | 2 | 32 cobblestone | 312, 280, 314–317 | — |
| `stepshort` | 2 | 32 cobblestone | 312, 280, 308–311 | — |
| `stack3` | 3 | 32 cobblestone | Single at Z 310–313, double at 314–316 | — |
| `stairrun` | 3 | 32 cobblestone | Single at Z 318–321, double at 322–324 | — |
| `stairmirror` | 3 | 32 cobblestone | Single at Z 331–334, double at 328–330 | — |
| `stairbend` | 3 | 1 + 31 cobblestone | Single at Z 308–311, double at 312–314 | — |
| `stairrest` | 3 | 32 cobblestone | Single at Z 308–311, double at 312–314 | — |
| `stairshort` | 3 | 32 cobblestone | 312, 280–281, 310 | — |
| `stack4` | 4 | 32 cobblestone | 312, 280–282, 317 | — |
| `stackturn` | 4 after a turn | 32 cobblestone | 312, 280–282, 317 | — |
| `choice4` | 4 | 32 cobblestone and bucket | 312, 280–282, 317 | 312, 283, 317 |
| `scarce4` | 4 | 6 cobblestone and bucket | — | 312, 283, 317 |
| `bucket3` | 3 | Water bucket | — | 312, 282, 317 |
| `bucket4` | 4 | Water bucket | — | 312, 283, 317 |
| `stepbucket` | 2 then 3 | 6 cobblestone and bucket | 312, 280, 314–317 | 312, 284, 333 |
| `mirrorchain` | 2 then 3 | 6 cobblestone and bucket | 312, 280, 335–338 | 312, 284, 319 |
| `bucketstop` | 4, interrupted | Water bucket | — | 312, 283, 323 |
| `bucketlip` | 4, finish at the lip | Water bucket | — | 312, 283, 317 |

The optional `bucketstop` sends the real `#stop` command above 1.3 blocks
of rise while sprint swimming. The player must settle at the bottom,
recover the water and restore the original hotbar slot without damage.
The ordinary run reaches the goal. These finish conditions differ, so
the lab omits the time difference. This wall is six blocks farther south
to keep failed-move memory separate from `bucket4`.

The first wall is 12 blocks ahead (six for `stepshort`, five for
`stairshort`, 20 for `stairrun` and `stairmirror`). A single step on a two-block rise
may sit one to four cells before the face. Each plateau is 33 blocks
wide with stairs 12 blocks to the side for a dry detour. The chain has
16 blocks between walls. The final goal is 10 blocks past the last lip
except in `bucketlip`, where arriving at the edge must still allow pickup.
The lab clears the arena and inventory before each start, puts cobblestone
in hotbar slot 1 and the bucket in slot 2 when needed, and selects slot 1.

The baseline may finish by any route. The experimental player must place
one cobblestone in midair, land on it and cross the lip there on step
courses. A standing placement by the ordinary ascent fails as `ground_step`.
Water courses require the highest source against the wall, an empty bucket,
a sprint swim near the source, a direct climb over the lip and the filled
bucket back with the source gone. These checks use the client's world,
inventory and movement independently of the controller's trace. Failure
reasons include `missed_step`, `missed_pour`, `missed_pickup`,
`no_sprint_swim` and `water_bypass`.

The `staircases` group starts with three running climbs. In `stack3` the
player runs from Z 306 to the wall at 318 and finishes at 328. In
`stairrun` and `stairmirror` the player approaches the wall at 326 from
306 and 346 respectively. All three runs stay on X 312. The on run must
place one block at Y 280 during the first jump, land on it, then place
both blocks of a separate column (Y 280 then 281) on distinct airborne
ticks of the second jump. Leave at least one empty cell between columns.
Land on the double and jump onto the existing plateau at feet Y 283.
Both takeoffs must follow the preceding landing by one tick.

The run-up from 11 to 8 blocks before the wall covers the transfer from
Cadence to the staircase. Throughout that stretch and from the first
building jump until two blocks past the face, every tick must show sprint, no horizontal
collision and at least 0.18 blocks of forward movement (`lost_sprint`).
`stair_start` identifies the launch and `stair_forward` records signed
progress along the course. Compare `keys` (including the Sprint input),
`sprint` (actual sprint state), `horizontal` and
`minor` in the tick log with `stair_min_forward`, `stair_sprint_gaps`
and `stair_contacts` in the summary.

Run `neural/reference/hp.sh courses links` for four optional Survival pairs.
Each starts at X 312.5, feet Y 280, Z 306.5 and issues one `#goto` ten
blocks beyond the final face. Both runs use Cadence. Only
`cadenceInteractions` changes. Stone stairs at X 324–327 give the off
run a way around each climb.

| Course | Faces along +Z (rise) | Existing terrain | Starting kit | Cobble spent on |
| --- | --- | --- | --- | --- |
| `linkrun` | 318 (+2), 328 (+3), 335 (+2) | Flat plateaus | 32 cobble | 5 |
| `linkrock` | 318 (+2), 328 (+3), 335 (+2) | Land on stone at Z 321 and cap stone at Z 324, both Y 282 | 32 cobble | 3 |
| `linkhill` | 318 (+2), 321 (+1), 331 (+3), 338 (+2) | Full-width stone step | 32 cobble | 5 |
| `linkwater` | 318 (+2), 334 (+4), 344 (+2) | Pour at 312, 285, 333 | 6 cobble and a hotbar water bucket | 2 |

The on run must cross all three walls in the center lane without a second
search. Each new support must appear on a distinct airborne tick of the
jump that lands on it. From Z 307.25 through two blocks past the last wall,
the player must sprint, advance at least 0.18 blocks per tick and avoid
horizontal collisions. Only `linkwater` exempts Z 329 to just before 335.5
for the pour, swim and exit. It requires a sprint swim at the source,
an empty bucket followed by a full one, air in the original cell at the
finish and a final running vault.

In `course-ticks.tsv`, `link_forward` measures actual Z displacement,
`link_dry` marks checked ticks and `link_fault` retains the first failure
and tick. The summary lists placements, landing heights above spawn and
wall Z crossings with their ticks, alongside jumps, inventory use, minimum
dry speed, sprint gaps, contacts and replans. Off runs record the same
diagnostics but can finish using the side stairs.

For current crossings, existing waterfalls and a natural hill, run the
following with the absolute path of the packaged Fabric JAR in `CADENCE_JAR`.

```bash
CADENCE_SIDE=1 CADENCE_RECORD=1 neural/reference/hp.sh courses flowhop,flowskip,flowstep,streamrise,streamy,streamlip
CADENCE_CHASE=1 CADENCE_RECORD=1 neural/reference/hp.sh courses wildvault
CADENCE_CHASE=1 CADENCE_RECORD=1 neural/reference/hp.sh courses splice,riseflow
```

The first two commands compare the interactions switch with Cadence
enabled on both runs, gap parkour and general swimming off. The client
records the actual switch, sprint, swim pose, water contact and hotbar
count on every tick. The on runs require the following observations.

* `flowhop` crosses five cells of runoff dry. `flowstep` crosses the
  runoff before swimming up the waterfall. Both require an airborne
  placement, a landing on cobblestone and exactly one block spent.
* `flowskip` has an empty inventory. Cross the thin end of the stream
  in the air while sprinting without touching water.
* `streamrise`, `streamy` and `streamlip` have empty inventories and
  no place permission. Sprint-swim up eight blocks and preserve the
  existing source. The middle run uses the command `#goto 288`.
* `wildvault` uses the generated hill at X 276, Z 315 on seed 26040601.
  Jump over the short grass, place one support and land on it. Setup
  leaves the natural hill and plants intact.

The last command compares ordinary Cadence off and on. The recorder
limits each `splice` plan to 14 edges and trims path history after
16 edges. The course needs three follow-up plans. `riseflow` has three
one-block rises. Both check actual sprint, speed and collisions during
the run, excluding initial acceleration and final braking.

Run the optional Survival group with `neural/reference/hp.sh courses freerun`
or select individual names. Each starts in the center of X 312 at feet
Y 280, Z 306.5 facing +Z, with 32 cobblestone and no bucket. The straight
courses finish ten blocks beyond the face. Each stone listed below occupies
one cell at Y 280.

| Course | Wall Z | Rise | First landing | Second landing | Cobble used |
| --- | --- | --- | --- | --- | --- |
| `short8` | 314 | 3 | Single Z 307–310 | Double Z 310–312 | 3 |
| `short9` | 315 | 3 | Single Z 308–311 | Double Z 311–313 | 3 |
| `shortrock` | 314 | 3 | Stone Z 309 | Cap on stone Z 312 | 1 |
| `rock9` | 315 | 3 | Stone Z 309 | Cap on stone Z 312 | 1 |
| `vault5` | 311 | 2 | Single Z 307–309 | Plateau | 1 |
| `vault6` | 312 | 2 | Single Z 308–310 | Plateau | 1 |
| `vault7` | 313 | 2 | Single Z 309–311 | Plateau | 1 |
| `stonehop` | 318 | 3 | Stone Z 311 | Double Z 314–316 | 2 |
| `capstone` | 318 | 3 | Single Z 310–312 | Cap on stone Z 314 | 2 |
| `rockskip` | 318 | 3 | Stone Z 311 | Cap on stone Z 314 | 1 |
| `shortbend` | 314 | 3 | Single Z 307–309 | Double Z 310–312 | 3 |
| `vaultbend` | 311 | 2 | Single Z 307–309 | Plateau | 1 |

The two bends have a partition across the direct route. Approach the runway
from the side and land in the second cell of the plateau. The sprint check
ends there so the player can turn at the goal.

The on run must place each new block on a distinct airborne tick of the
jump onto that support. Leave an empty cell between supports. Jump again
on the tick after each support landing and reach the plateau without a
replan. The lab checks sprint from launch and horizontal collisions from
spawn through two blocks past the face. After 0.75 blocks of acceleration
it also checks approach sprint and the 0.18 minimum forward progress.

Run `neural/reference/hp.sh courses shelves` for five more Survival pairs.
Each starts at X 312.5, Y 280, Z 306.5 facing +Z with 32 cobblestone and
no bucket. The three-block stone face starts at Z 316 and the goal is on
the plateau at Z 326. The existing supports occupy only the center lane.

| Course | Existing blocks | First landing | Second landing | Cobble used |
| --- | --- | --- | --- | --- |
| `stump` | Two oak logs stacked at Z 313 | New block at Z 309 or 310 | Log top | 1 |
| `stump4` | Two oak logs stacked at Z 312 | New block at Z 309 | Log top | 1 |
| `shelfrun` | Stone at Z 312–315 | New block before the shelf | New cap on the shelf | 2 |
| `terrace` | Stone at Z 310–315 | Stone | New cap at Z 313 | 1 |
| `hillside` | Same terrace with a second layer at Z 313–315 | Lower ledge | Upper ledge | 0 |

Both runs use Cadence and must finish without damage. With
`cadenceInteractions` off, the player may use the side stairs. With it on,
the same sprint and immediate jump checks apply as in `freerun`. The lab
checks the original supports every tick, placements during the matching
jump, inventory cost and landings at feet Y 281, 282 and 283. The recorded
player samples determine the result even without a Cadence trace.

`CADENCE_SIDE=1` mounts a side camera in the separate packaged test
recorder for these courses. It records at 20 fps. Leave `CADENCE_CHASE`
off when using it. The production mod contains neither camera nor HUD changes.

In `stairbend`, the player starts at rest exactly ten blocks before the
wall. The first hotbar slot has one cobblestone and the second has 31.
The goal lies six blocks to the side on the very first row of the plateau.
The pathfinder chooses how far to run sideways before turning onto
the runway. Both columns must line up with the lane used at takeoff.
The sprint check ends on landing inside that first row so the player can
turn. `stairrest` has the same runway with a straight goal, a single stack
and half a block to accelerate from rest before the sprint check begins.
A second path search fails any running course with `stair_replan`.

The group ends with the short pillar fallback. `stairshort` and `stack4`
use a single column against the wall.
The on run must spend exactly two or three cobblestone respectively.
Each jump must place one block directly under the player in the same
wall-adjacent column, then land on it. The final jump must leave the
top block and land on the lip. A placement, landing or block count error
fails as `missed_stack`. Missing the final jump or landing off the lip
fails as `missed_lip`. `choice4` accepts either the full three-block
stack with the bucket unused or the waterfall with pickup and no blocks
spent. Combining the two fails as `mixed_routes`. The same course with six
blocks (`scarce4`) requires the waterfall, preserving all six blocks.

The optional `stackturn` enters the last three approach cells from the side.
For pillar and running climbs, `stack_place` logs each new block's coordinates,
`stack_ground` gives the support level (0 for the approach, −1 for no
matching support), and `stack_lip` marks a completed jump onto the lip.
Compare `jump_ticks` with `stack_place_ticks`, `stack_land_ticks` and
`stack_lip_tick` in `courses.tsv` to see the timing.

The extra columns in `course-ticks.tsv` record the setting, selected slot
(zero-based), item counts, observed block and source coordinates, support,
swimming and sprint swimming. Read `courses.tsv` for the launch tick,
first placement tick, whether the player was airborne at placement,
step landing, pour, empty bucket, pickup and sprint swim ticks, jump ticks,
cobblestone used and elapsed milliseconds. Pickup is the first sample with
the source gone and the bucket full again. All times start at the goal
request. Use `elapsed_ns` in the tick log for individual event times.

The `runways` group times high-speed approaches and accurate stops. Run
`neural/reference/hp.sh courses runways` separately from the original courses.
The first ten goals are 52 blocks ahead. `longstone`, `longpack`, `longblue`
and `longfrost` cover stone, packed ice, blue ice and ordinary ice.
`longfloat` and `bluefloat` apply Slow Falling on stone and blue ice.
`blueboost` adds Speed II. `blueroof` leaves two blocks of headroom.
`freezing` changes from stone to blue ice after 20 blocks, and `melting`
changes from packed ice to stone after 28. `icebend` has two right-angle
turns across a raised three-block-wide bridge. `iceedge` ends at the last
blue ice block above a drop. The limit is 460 ticks including planning
and settling. As with the main suite, both players have to stop at the goal.

The separate `changes` group tests recovery after the first path is active.
Keep these attempts separate from speed comparisons because the server
console introduces a variable delay. The tick log records both the request
and the first observed change. The replay shows the initial plan. On the
two block changes, the viewer reconstructs the starting floor and applies
the edit at the watched player's first observed tick. The ghost can see
the same change at a slightly different time. Select the event button to
jump between the request, the observed change and any resume command.
Other tasks such as mining and bridging show their final terrain.

* `barrier` adds a four-block wall. `sinkhole` removes a 3 × 4 rectangle of
  supporting floor. Both leave space for a detour. The analyzer requires
  the client to observe the new geometry before reaching it.
* `surge` applies Speed II before blue ice. `slowzone` applies Slowness III
  during a two-block-high tunnel run.
* `sprintlock` withdraws sprint permission during a sprint jump and checks
  that sprint stays off after the player stops sprinting.
* `pausegap` and `cancelgap` issue the real Soprano commands while the
  player's center is over a two-block gap. The player must land and stop
  on the far side. Pause requires twelve still ticks and a successful
  resume. Cancel requires an idle executor, with the old destination
  deliberately left unfinished.

| Name | Course |
| --- | --- |
| `flat` | Straight 32-block run with normal movement defaults |
| `sprint` | Same run with `sprintJumping` enabled for both sides |
| `bend` | Two right-angle turns on a raised walkway |
| `cave` | Staggered obstacles under two- and three-block ceilings |
| `steps` | One-block ascent and descent |
| `stairs` | Four south-facing stairs up to a plateau |
| `ice` | Packed ice, stone and blue ice |
| `boots` | Soul Speed III boots over soul soil |
| `slab` | Finish on a bottom slab at physical Y 279.5 and goal cell Y 280 |
| `edge` | Finish on the last block before a five-block drop |
| `lava` | Open a closed fence gate and cross a one-block lane between lava pits |
| `gap` | Two-block gap with parkour enabled for both sides |
| `icestop` | Finish on blue ice with room to overshoot |
| `longgap` | Three-block gap with parkour enabled for both sides |
| `tunnel` | One block wide and two high for 29 blocks |
| `chain` | 58-block sprint spanning multiple route windows |
| `handoff` | Switch Cadence off on the first airborne tick and finish on the original executor |
| `speed`, `slowness` | Server-issued Speed II and Slowness I on straight runs |
| `boost`, `float` | Jump Boost II and Slow Falling on an ascent and descent |
| `nosprint` | Sprinting forbidden in Soprano settings |
| `soulsand`, `slime` | A 16-block patch between two stretches of stone |
| `honey` | Avoid honey via a dry walkway on either side |
| `water`, `depth` | The same shallow pool with bare feet and Depth Strider III boots. Cadence can wade the supported channel |

Without `CADENCE_MODEL` the client uses its bundled model. An override is copied into the run as `cadence.bin`. Recording is off by default. With `CADENCE_RECORD=1`, ffmpeg captures only the Xvfb display created for this run, starting after join. It writes `courses.mp4` at 10 fps on one CPU and stops before Xvfb closes. With `CADENCE_CHASE=1` it hides chat and captures 20 fps for a clearer look at takeoff and foot placement. The film tool reads the frame rate from the capture.

Add `CADENCE_CHASE=1` to a recording to use a rear camera on the open tracks.
For built tracks this starts the camera at a 36-degree downward angle to
show the landing. The paired film labels replace the extra in-game caption.
Caves and low tunnels stay in first person. To make a side-by-side clip from
a recorded pair, run

```sh
run=$(cat neural/build/game/latest)
python3 neural/reference/film.py "$run" --clip flat "Sprint jumps" \
  --clip tunnel "Low tunnel" --out neural/build/paired.mp4
```

Each pair begins 0.3 seconds before its two goal requests. Both
views run at real speed. At the recorded finish each side freezes and
shows the outcome and tick count until the other side finishes. The
recorder clock aligns the starts to roughly one video frame. Use the
client samples for timing. The renderer needs FFmpeg with libass and x264.

### Check outdoor runs, hills and parkour

The field suite has 160 paired courses in seventeen groups. Pass one group at a
time. The same player, start and goal run twice, once with Cadence off and
once with it on. Record the entire attempt, including a missing route or
an aborted launch. None of these groups is part of the simulator training set.

```sh
CADENCE_RECORD=1 CADENCE_CHASE=1 neural/reference/hp.sh courses switches
python3 -B neural/reference/ownership.py "$(cat neural/build/game/latest)" --out neural/build/switches-report
```

| Group | Pairs | What to look for |
| --- | ---: | --- |
| `downhills` | 12 | Sprint down isolated steps, long and uneven terraces, a diagonal slope and a staircase. Check Speed II, Jump Boost II, low ceilings, disabled sprint, a close stop and a tight turn. |
| `beams` | 8 | Climb five or six covered steps spaced two to four blocks apart. Includes both levels of Jump Boost, Speed II, Slowness and no sprint. |
| `elbows` | 12 | Turn into a higher corridor or clear a lower shelf. Includes left and right turns, short approaches, low ceilings, effects and sprint restrictions. |
| `ascents` | 12 | Check the feet against each riser on [short approaches, stairs, diagonals and a low roof](BENCHMARK_OUTSIDE.md). |
| `outside` | 10 | Travel directly on a [generated 26.4 landscape](BENCHMARK_OUTSIDE.md) across hills and between trees. |
| `detours` | 8 | Choose a side of a hill or cross it. The wide lane gives room for a long detour. |
| `flanks` | 8 | Try both sides of banks, an interrupted causeway, a long turn and a gap between trees. |
| `foothills` | 8 | Compare terraced hills, a saddle, dry stream beds, a broken shoulder and trees. |
| `grades` | 8 | Pass a ridge, a hollow or trees and finish one to three blocks higher or one to two lower. |
| `streams` | 7 | Wade downstream or across [a flowing channel](STREAMS.md), with and without Depth Strider. |
| `parkour` | 12 | Chain jumps between fences, isolated panes and walls. Stop on a single post. |
| `ravines` | 11 | Compare jumping and walking around the same gap, try a low roof and isolated offset landings. |
| `runups` | 8 | Interrupt a setup hop, cancel in flight and check runway length, effects and parkour settings. |
| `skyline` | 12 | Mix rising posts, slabs, bars, diagonal turns and changes of surface. |
| `frost` | 8 | Jump from ice to a ledge, a fence or a pane and land on single blocks of ice. |
| `circuits` | 4 | Travel 56 blocks over combinations of fences, panes, steps, ice and wall jumps. Also available as a [practice world](PRACTICE.md). |
| `village` | 9 | Compare full blocks with paths, tilled soil, carpet and shallow snow. A changed farmland block fails `farmrow`. |
| `switches` | 10 | Come down from a high point, including a quarter turn on panes, a loop on fences and two tracks with Jump Boost II. |
| `neos` | 12 | Jump around a wall one or two columns long and turn back onto the landing. |

The parkour groups enable gap jumps on both attempts. The wall courses
also enable `allowNeos` on both sides. They include turns in all four
directions, a standing start, alternating walls, speed effects and a
sequence with a fence, wall and glass pane. See [Neo](../results/neos/README.md)
for the simulator setup. A lower post has to
be within one block of the actual takeoff height. An oak fence has half a
block more height than a pane, even with their bases at the same elevation.
A candidate still has to pass the in-game simulation before launch. The
game courses use fixed layouts. The [independent jump tests](../results/parkour/README.md)
use different procedural layouts.

Use the [ownership report](OWNERSHIP.md) to distinguish active movement
from waiting at the goal. A wall contact during descent counts in total
contacts. It does not count as scraping a riser if the feet already cleared
the landing. Keep the `course-ticks.tsv`, `gradle.log`, `scenes/`, and
`courses.tsv` from each run together for synchronized replays.

### Offset ledges

These purpose-built courses reproduce the estimated spacing of a reported
ravine. No seed, block coordinates or settings were available for the
original world. Each run supplies a goal and leaves the route to A*.
The measurements below refer to the distance between block centers.

- In `ravinegap` and `ravineleft`, the opposite lip is five blocks forward
  and one sideways. The player can walk around the gap. In `ravinelip` the
  player starts at the edge and has to back up for a running start.
- A roof blocks the direct jump on `ravinerock`. `ravineoff` forces Fast
  Mode and parkour off. Both should go around. The six isolated ledges
  include the mirror of the four-by-three jump. A controller without a
  suitable move can report `no_path` there.
- Run `runups` with `CADENCE_FAST=1`. On Cadence attempts, `lipstop` cancels
  during setup and expects a stop on the near side. `landstop` cancels
  over the gap and expects a safe landing. `lipswitch` turns Fast Mode off
  during setup. These three controls test handoff behavior, not race times.
- `runuponly` enables parkour and momentum jumps without Fast Mode.
  `brushgap` adds short grass. `shortrun` has only two blocks behind the
  start. `speedgap` starts at the lip with Speed II.
  `slowgap` gives Slowness I and a walking route longer than the
  failed-movement cache lifetime. Check for repeated approaches in the log.

To test the setting boundary, run `neural/reference/hp.sh courses ravinegap,runuponly`
without Fast Mode. Only the second course permits momentum jumps.

### Compare sprinting downhill across two builds

Run the same set with `CADENCE_FIRST=1` and `CADENCE_COMMANDS=1`, changing
only the packaged mod between the two launches. Keep Fast Mode off and
use the default bundled model. Save each run path before starting the next.

```sh
CADENCE_JAR="$old" CADENCE_FIRST=1 CADENCE_COMMANDS=1 neural/reference/hp.sh courses downhills
snapshot=$(cat neural/build/game/latest)
CADENCE_JAR="$new" CADENCE_FIRST=1 CADENCE_COMMANDS=1 neural/reference/hp.sh courses downhills
revised=$(cat neural/build/game/latest)
python3 -B neural/reference/downhills.py "$snapshot" "$revised" --out neural/build/downhills
python3 -B neural/recording.py --compare --previous "$snapshot" --out neural/build/hills.html "$revised"
```

The [comparison](../results/downhills/README.md) checks both jars and requires
the same network weights, start order, seed, initial route and surrounding
collision boxes. It ignores boxes added only because a player strayed farther
from the route. Every attempt must finish to enter the comparison. The
[general results tool](#compare-packaged-builds-and-controls) also counts
failures and compares different policies within a single build.

### Check a sprint jump frame by frame

Use a packaged JAR and record actual sprint state from takeoff until the first
grounded tick. Include `tightstep` to exercise a one-block rise followed by a
turn. The `tight` courses record the same highlighted blocks the renderer uses.

```sh
CADENCE_JAR="$jar" CADENCE_SPRINT_JUMPING=1 CADENCE_AUTOCLUTCH=1 \
  neural/reference/hp.sh courses tightl,tightvine,tightstep,tightdiag,tightpillars,terraces,descenders,dropchain,gapup
python3 -I neural/reference/air_ticks.py "$(cat neural/build/game/latest)"
```

The report counts airborne ticks without sprint on jumps that began sprinting.
It shows the first interrupted tick, the remaining horizontal distance and
the movement keys. Braking near the goal can be intentional. For tight turns,
the report also lists takeoffs within 1.25 blocks of a marked block's center
on both horizontal axes before clearing its far side. This uses the last
grounded position and the dominant direction of the launch. Sprint releases
on the takeoff tick are reported separately, including deliberate short jumps.

### Sprint through a landing

Run `neural/reference/hp.sh courses carry` with a packaged JAR. Each pair
starts facing 67 degrees away from the route. `gapcarry` joins three gaps
of different widths and `gapup` lands one block higher. `brusharc` and
`brushback` pass the same three alternating walls in opposite orientations.
For these four courses the enabled run must maintain sprint with no wall
contacts between the acceleration and braking zones.

`gapbrake` ends on a single block. Running past it or leaving the goal
fails the trial. On `bucketdrop`, both modes must sprint jump off a five-block
cliff, reach water at least four blocks past the edge, recover the bucket
and finish at full health. `bucketdrift` adds a 0.26-block lateral position correction before
impact and seven ticks between clicks. It checks for an off-center wet
landing, one pour and one recovery. Both bucket trials reject replans.
All seven courses check for changes in the player's view at tick
boundaries. A camera change that starts and ends within a tick needs a
separate rendering check.

### Check difficult landings

The separate `landings` group recreates three floor layouts where some
takeoff training checkpoints fell during challenge validation. They do
not contribute to the main figures. `slimegaps` uses lane 2393 with
Jump Boost II, two gaps and a three-block slime landing after each one.
`glacier` uses the narrow turns of lanes 4727 and 8823. `glacierwide`
uses the wider, shorter approach of lane 5623. Both ice tracks end
exactly at the goal, with no floor beyond it.

The `turns` group tests six additional approaches that use the same
three-block width. Two routes mirror a 29-block return left and right.
The others try a shorter packed ice return, Speed II, Jump Boost II and
a low ceiling on the last stretch. Every finish sits at the edge.
`icecheck` runs `landings` and `turns` in the same client. The summary
reports them separately so that a repeat of the known problem can be
distinguished from the six additional cases.

The server resets each player to the center of the start block. Soprano
plans its own route. The raw validation lanes also vary starting position
and velocity. A successful game run shows how the controllers handle the
same terrain from rest. Replay the original lane in the simulator to
inspect the individual decision that led to a fall.

```sh
neural/run replay "$actor" auto neural/build/bounce.json 2393 challenge_validation
python3 neural/view.py neural/build/bounce.json --out neural/build/bounce.html
```

### Testing the distributed API mod

Set `CADENCE_JAR` to launch the built Fabric API mod and its embedded model.
Use a normal `:fabric:build` first. The runner copies the file into the
run, hashes it, replaces the development class directories with that copy
and loads the recorder as a separate test mod. The client checks the code
source of `BaritoneAPI`. The launcher checks that the file matches the original
after the run. `CADENCE_JAR` and `CADENCE_MODEL` are mutually exclusive.

To test the model selector, place the external actor under
`fabric/run/client/baritone/cadence/` with the name expected by the mod.
`CADENCE_CHOICE=FULL`, `DISTILLED`, `BASELINE`, `MEDIUM`, `TAKEOFF` or
`TAKEOFF_FULL` uses the corresponding setting. The last one reads
`Cadence-1-Takeoff-Full.bin`.
The runner checks the actor file's SHA-256 and the choice logged by Soprano.
The default is `BUNDLED`. The model starts loading on the staging pad.

The lab also accepts `CADENCE_CHOICE=DIRECT` for a same-size actor trained
from scripted actions. This uses `Cadence-1-Direct.bin` in the same folder
and passes a copy through the JVM override. The analyzer verifies the copy's
digest and requires a matching selection in the client trace. For a new
candidate, use `CADENCE_CHOICE=CANDIDATE` with `Cadence-1-Candidate.bin`.
It goes through the same verification. Both options stay outside the
in-game selector.

The test client enables `-Dsoprano.cadence.profile=true`. On builds with
profiling support, `latency.tsv` gives the raw nanoseconds per decision and
the time inside Cadence control including live observations and the safety
check. The latter includes diagnostic logging. The runner reports median,
p95 and p99 and counts calls exceeding a 50 ms tick. Neither timing includes
the asynchronous initial model load, the route planner or game rendering.
Actor time covers the walking decision and any jump, wall or corner scores
computed that tick, including those networks' input preparation. Its
percentiles exclude zero-inference ticks on committed jumps. Controller
time includes those ticks and the cost of comparing local routes. An
emergency landing after disabling Cadence can send keys without scoring
a new decision. Those inputs count in the ownership and prediction
checks even when they produce no timing row.

### Compare packaged builds and controls

Use the same packaged mod for every run in a comparison. For example, with
three models tested on identical courses, run

```sh
python3 neural/reference/benchmark.py "$baseline" "$full" "$distilled" \
  --out neural/build/comparison
```

The command expects a new output folder. Include additional run directories
for the unseen group or Fast Mode. It checks the artifact, model selections,
world seeds and matching course sets, then writes the run metadata, course
measurements, individual decision times and summaries. Each model has its
own measured stock control. `paired_ticks` covers the courses completed by
that model and its control. `common_ticks` uses only courses completed by
all models and their controls in that preset. All attempts count toward
reliability. Timing percentiles use the nearest rank across individual calls,
in milliseconds. An empty timing means no neural decision was made.
The summary separates missing the goal (`miss`), failure to find a path
(`no_path`), losing health (`damage`), falling below the course (`falls`),
lava or fire (`lava`) and exceeding the time limit (`timeouts`). A Fast Mode
drop that costs health fails even when the planner allowed the drop.

The `cadence_last_action` field gives the last input from the policy or
its safety check. `ticks_since_cadence` counts player ticks between that
input taking effect and the trial ending. Zero means the last input
coincided with the result. A blank means Soprano handled the whole trial.
Timing alone cannot identify the cause of a failure. Check the replay for
momentum carried over from a previous jump or a subsequent change of path.

The `faster`, `ties`, `slower` and `median_saved_pct` columns compare each
side with its own partner on the common courses. Positive savings mean
fewer client ticks. The recorder also measures wall time with the client's
monotonic clock. `clocked` counts common courses with a clock on every side,
`elapsed_ms` totals their durations and `ticks_over_75ms` counts intervals
longer than one and a half nominal ticks. This includes rendering and server
delays. It is separate from the inference profiler. Older recordings without
a client clock still contribute their tick counts.

For courses with an arrival on every side, `timed` gives the common count.
The time splits into waiting for the first movement (`before_motion_ticks`),
moving through first grounded arrival (`travel_ticks`) and stopping or
recovering after that (`settle_ticks`). Deliberate cancellations have no
arrival. Each row in `courses.tsv` also gives horizontal distance travelled.
For a completed route with matching start and goal, `shortcut_blocks` is
the first plan's horizontal length minus that distance, after charging
for any offset from the centres at the two ends. A positive value
means the player took a shorter line. A replan can also change this value.

The analyzer matches the control issued before movement to the player
recorded after movement. `cadence_sprint_jumps` requires a jump input, a
grounded start, a higher airborne finish and active sprint on that tick.
This catches jumps under two-block ceilings even when the player's head
has already hit the roof. `cadence_offset_max` is the largest horizontal
distance to the current plan during Cadence control, in blocks.
`cadence_offset_over_one` counts those ticks more than one block away.
`cadence_vetoes` counts rejected action proposals, excluding rejected
alternate exits. `cadence_exit_actions` counts accepted landing, braking
and fallback commands in place of the original action.

### Replay a game run

The harness always logs inputs and motion, even with video switched off.
After each trial it snapshots the collision boxes within three blocks
laterally of the initial planner route. Dynamic blocks such as the gate
appear in their final state. Turn the camera and scrub the player samples
in a standalone file with the same controls as the simulator.

```sh
run=$(cat neural/build/game/latest)
python3 neural/recording.py "$run" --out neural/build/Minecraft-26.4.html
```

To focus on a few pairs, add `--courses speed,slab,grotto`. To combine two
disjoint suites, pass both directories. Orange shows the selected attempt.
The purple dot shows the other controller at the same elapsed client tick.
Use **Swap runs** to inspect its inputs. If one attempt has already ended,
its marker stays at its last measured position. Both clocks start at the
goal request. The teal line shows the first planned route. The goal marker
is fixed even when the planner recalculates.

Select **Model time** or **Controller time** on the Movement graph for a
recorded Cadence run. They show milliseconds per client tick, including
decisions that were vetoed. If the planner handed control back and the
model made no decision, the graph goes to zero and the readout says
**No model decision**. The controller measurement includes the model,
safety check and tracing. These choices only appear for profiled runs.

In a profiled game replay, **Next flagged tick** finds a rejected model
proposal and shows which controller supplied the actual input. It requires
both a matching decision timestamp and the preceding player position.
Rejections of alternate braking or landing attempts are excluded.

To compare several model choices on the same courses, include the run
directories in one file. For example, from the repository root, with the
three paths stored in shell variables, run

```sh
python3 neural/recording.py "$distilled" "$full" "$baseline" --compare --out neural/build/compare.html
```

The two dropdowns above the scene choose the player and the ghost. The
clock and camera stay fixed when switching, up to the last available tick.
When either player is Soprano, the viewer selects its measured attempt from
the same run as the other player. Swapping the two keeps that pair. With
two neural players selected, the course table shows the Soprano time paired
with the first player.
Use matching starts, goals, world seeds and Fast Mode settings.
With `--compare --both-presets`, each Fast Mode race gets a separate
entry prefixed with **Fast**. Its ghost is Soprano with Fast Mode enabled.
Filter the course table by name to see both versions of a route together.
The diamond marks the requested goal, even when Soprano could only plan
part of the trip. The dashed line ends at the last point of the first plan.
If the requested goal is outside that plan, the goal index stays blank and
the distance readout still measures the remaining distance to the goal.

### Portable results

Save a combined game gallery as `neural/build/Watch/Minecraft.html` and a
simulator gallery as `neural/build/Watch/Simulator.html`. Build both with
the current viewer. Generate the physics gallery from the recorded client
ticks, then pack all three into an offline results page. The ice tests
under **Landings** link to controlled replays of braking and steering
from recorded velocities, including the sprint through the low tunnel.

```sh
python3 neural/view.py --physics --out neural/build/Watch/Physics.html
python3 neural/report.py --game neural/results/minecraft \
  --matched neural/results/simulator/seven.tsv \
  --runways neural/results/runways --interactions neural/results/interactions \
  --landings neural/results/landings --field neural/results/field \
  --risers neural/results/risers --approaches neural/results/parkour/approach --physics \
  --embed neural/build/Watch --out neural/build/Cadence-1-Results.html
```

Omit `--embed` and put the output beside the galleries for a smaller
page with local links. The single file uses a browser with gzip support
through `DecompressionStream`. It opens the selected race or training
gallery and releases it when returning to the results.

To compare neural models on courses that stock misses, choose another
player from **Compare with**. The viewer recomputes shared finishes across
all enabled models. Travel and wall time each require that measurement
on every side. The original paired control scores remain available.

For the desktop kit, use the smaller page as `Watch/Results.html`. Build
the Java lab with `python3 neural/pack.py --desktop`. Generate the
[practice world](PRACTICE.md) and assemble it with the checked mod,
the six selectable models and the local galleries.

```sh
python3 neural/kit.py --jar dist/soprano-api-fabric-1.3.0.jar \
  --models neural/build/models --takeoffs --lab neural/build/Cadence-1-Lab.jar \
  --viewers neural/build/Watch/Simulator.html neural/build/Watch/Minecraft.html \
  --report neural/build/Watch/Results.html --physics neural/build/Watch/Physics.html \
  --practice neural/build/Cadence-1-Parkour.zip --out neural/build/Cadence-1-26.4.zip
```

### Check the in-game commands

Use `CADENCE_COMMANDS=1` on a separate run in the disposable profile.
Before loading the model the recorder sends the chat event directly to
Soprano, checking the two movement settings and each model name in lower
case. Every event must be consumed locally and change the actual setting.
The check restores the original selection. Like manually changing a
setting, this writes the profile's settings file.

```sh
CADENCE_COMMANDS=1 CADENCE_JAR=dist/soprano-api-fabric-1.3.0.jar neural/reference/hp.sh courses flat,slab
```

### Check an input against the connected player

An optional probe records a one-tick prediction for every action Cadence
actually sends. It uses the guard's measured player, terrain and final
keys, including changes made by safety checks. The comparison joins by
course and player tick and reports differences in position, velocity,
key state, sprint, ground contact and jump timing.

```sh
CADENCE_FORECAST=1 CADENCE_JAR=dist/soprano-unoptimized-fabric-1.3.0.jar neural/reference/hp.sh courses flat,boots
python3 neural/reference/forecast.py "$(cat neural/build/game/latest)" --strict --out neural/build/forecast
```

This probe requires the unoptimized jar because it hooks internal classes
whose names change in the API jar. The extra simulation runs before the
real player moves. Its result never
feeds back into control. Keep these runs separate from timing measurements.
With `--strict`, the analyzer fails after saving results if position or
velocity differs by over one millionth of a block or block per tick, or if
the keys, sprint, ground or jump flags differ. Camera yaw may differ from
movement yaw with free look and is reported separately.
The probe checks live execution, including camera and network effects.
The [reference traces](../README.md#reproduce-the-checks) isolate the
underlying movement rules under controlled inputs.

## Results

The runner prints the paired outcomes and total client ticks. A negative difference means the Cadence run finished sooner. Compare travel and settling separately in the saved report. Each row represents one attempt.

```bash
run=$(cat neural/build/game/latest)
python3 -I neural/reference/courses.py "$run"
grep -E 'SOPRANO_COURSE_|CADENCE ' "$run/gradle.log" | head -40
```

- `course-ticks.tsv` records actual player positions, ground state, sprinting, takeoffs, water contact, speed and water efficiency attributes, goal contact and path events. Tick zero is the goal request. The `player_tick` field aligns samples with the begin, end and one-second markers in `gradle.log`. Cadence's own action counter starts over on each new segment.
- `courses.tsv` reports the first motion and grounded arrival ticks. Travel includes the first moving tick through first contact. Settling runs from contact through eight consecutive idle, grounded ticks in the goal below 0.01 blocks per tick horizontally. A stopped player outside the goal is a miss, even if the pathfinder reported arrival. Tracks allow 260 client ticks and caves allow 460.
- Overshoot measures movement past the far edge of the goal in the approach direction. A stall is at least 20 consecutive ticks moving under 0.01 blocks per tick between first motion and arrival. Falls cross 1.1 blocks below the track or the lowest expected cave floor. Losing health also fails an attempt. Deviations measure horizontal distance from the latest path segments. Replans count `CALC_STARTED` events after the first. The lava course records the first tick the gate opened.
- `summary.md` records whether the harness completed. The analyzer exits 0 for all successes, 1 for a failed movement trial and 2 for invalid data, Cadence acting during a baseline that disables it, or zero Cadence actions across the entire enabled set. A single enabled course with zero actions can reflect fallback. Check the trace before attributing that run to the model.
