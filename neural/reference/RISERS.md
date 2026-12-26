# Clearing a step at speed

A sprint jump gives a horizontal impulse in the direction the player
faces. At the foot of a step, that impulse can drive the player's feet
into the block before the jump is high enough. Moving backward without
sprinting can still be too little braking on ice. Turning for the
takeoff lets that impulse slow the player down.

The [recorded inputs](cases/baritone/pathing/neural/Trials.java) include
six 24-tick approaches for each of ice, packed ice and blue ice. The
first three start at the same position and velocity. The feet begin
0.39 blocks from the face, with 0.285 blocks per tick of incoming speed.
After the first tick, the same forward inputs run on all three attempts.

| Takeoff input | Ice, contact ticks | Packed ice | Blue ice |
| --- | ---: | ---: | ---: |
| Sprint toward the step | 2 | 2 | 2 |
| Hold back without sprint | 1 | 1 | 1 |
| Turn 180° and sprint jump, then face forward | 0 | 0 | 0 |

All nine attempts reached the upper floor. Two mirrored 150° turns
and a Speed II approach on each surface also reached the upper floor
with no side contacts. Those starts differ, so the viewer keeps them
separate. These are scripted experiments in the client. The
[learned model](../results/parkour/approach/README.md) chooses its own
takeoff and checks the flight and landing before using it.

## Adding a strafe

A separate group of 16 scripts tests stone, ice, packed ice and blue ice.
Each has two mirrored ways to brake. One turns and presses forward and
sideways on takeoff. The other jumps while holding back, then turns and
strafes in the air. All 16 reached the upper floor on the ninth tick and
retained it through tick 24 with zero horizontal collisions. The
[regression test](../test_reference.py) checks the side key, sprint state,
wall contacts, touchdown and final height.

## Watch the difference

Open the physics gallery and choose **Find a test**. Search for
**ice rise** and select **Turn on takeoff**. Step forward twice.
The orange player turns into the jump and the ghost shows the other
approach. **Swap runs** keeps the same tick. The selectors show how
many ticks the player's body pressed into a wall.

```sh
neural/run verify
python3 -B neural/view.py --physics --out neural/build/Physics.html
```

The [client capture](minecraft-26.4.tsv.gz) carries the `turns=true` and
`strafe=true` markers. Its 314 trials span 29,629 ticks. Both restored single steps and
uninterrupted trajectories matched the recorded positions and contact
flags. The largest absolute velocity error was 2.65 × 10⁻¹⁷ blocks
per tick or less. The 18 turn trials follow the earlier 28,813 ticks.
The 16 strafe trials append another 384 ticks.
Older recordings prove only the trials present in those recordings.

## Check decisions from the model

A separate test gives the movement network a fresh speed and position
at the base of a step. Stone, ice, packed ice and blue ice each have
192 starts with no effect, 192 with Speed II and 192 with Jump Boost II.
The player is already moving. The 26.4 client uses a real LocalPlayer
with scripted keys. This isolates one model decision from pathfinding,
camera rounding, server lag and new obstacles.

Each trial asks the network to rank the inputs. The simulator checks
the proposed jumps in that order. If all fail, the result is
`declined`. No jump is sent in that trial. On a takeoff the simulated
player and the game carry their own momentum until 18 ticks after the
last input. A horizontal collision, a flag mismatch, a missed touchdown
or leaving the landing fails the trial. The last position on a final
step must be within 0.32 blocks per axis of the center. Position and
velocity errors must each stay below 0.00001 for the whole run.

A second capture adds a one-block-wide uphill turn with a wall on
both sides. The upper floor has two, three or five blocks of headroom.
For all eight approach directions and turns, the test uses 32 starts
per height and condition. The six conditions are normal, Speed II,
Jump Boost I, Jump Boost II, Slowness and six food points. These 4,608
starts include sideways drift. The player turns and jumps onto the first
higher block. The original five conditions used 3,840 starts. The
new Jump Boost I trials use a separate random stream to leave every
earlier start unchanged.

The last 2,304 starts approach a covered staircase in four directions.
The landing is one, two or three blocks deep. On a deeper step, the live
controller can aim past the lip before the next rise. A short ceiling
can leave too little time for a long jump. The controller checks the
nearer landing too. The capture includes the exact aim and whether it
ends the route. When the route continues, the feet must stay within
0.465 blocks per axis of that aim throughout the 18 ticks after landing.
The floor can span more than one block.

On HP, run the [private reference harness](COURSES.md) after archiving
any previous `approaches.tsv`, `tunnels.tsv` and `covered.tsv` files
in `neural/build/game/`.
Set `CADENCE_APPROACH_SEED` to use a different sample.

```sh
CADENCE_APPROACHES=1 neural/reference/hp.sh reference
model=src/main/resources/assets/soprano/cadence/Cadence-1-Approach.bin
neural/run verify --approaches "$model" neural/build/game/{approaches,tunnels,covered}.tsv
```

The offline check rebuilds the [runways, tunnels and covered steps](cases/baritone/pathing/neural/ApproachCourse.java)
in a headless grid, verifies the initial states against their seeds and
runs every start again. It compares refusals, proposal and rank, launch
keys, landing tick and final stopping error with the capture.
Each new row also stores the SHA-256 of all the keys and measured player
states through the end of the slide. The verifier recomputes it across
every simulated tick. The digest includes position and velocity to six
decimal places and the ground, sprint and horizontal collision flags.
The earliest step recordings omit that column. A declined start has
no trajectory. Keep declines in the total when comparing versions.
The [paired summary](approaches.py) matches the terrain, conditions,
seed, lane, position and velocity before comparing the two sets of jumps.
Only jumps that landed in both sets contribute to the timing comparison.
The 314 fixed input trials remain a separate test.

### One or two steps before takeoff

A beam close to a stair can leave too little room to jump from the
current position. If every immediate jump fails, the walking and jump
networks can try an extra input or two on solid ground. The player
must stay at the same height until takeoff. The game still checks the
whole jump and the slide after landing.

Use the same seed as the covered capture. Archive any earlier
`client.tsv` and `setup.tsv` first. See the [recorded
comparisons](../results/parkour/approach/setup/README.md) to replay
all four seeds without starting Minecraft.

```sh
CADENCE_APPROACHES=setup CADENCE_APPROACH_SEED=43570217 neural/reference/hp.sh reference
base=src/main/resources/assets/soprano/cadence/Cadence-1
neural/run verify --setup "$base-Approach.bin" "$base.bin" neural/build/game/setup.tsv
```

This test repeats just the covered starts from the larger jump set. The
[analyzer](approaches.py) requires every previously accepted jump to
stay identical. A new landing can replace a previous refusal. A rejected
jump still counts in the denominator.
