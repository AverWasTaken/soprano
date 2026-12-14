# Cadence-1 movement measurements

These tests run the **packaged Fabric mod** on a real Minecraft Java 26.4
client connected to a vanilla server. The controller under test comes
from `0c2929c9e`. Its API jar has SHA-256
`ee36ca3e3c9d0298edd7314fe22265a7547f5db946c5fc364205b9acff15f40b`.
The nightly adds the title-screen model picker, a change to protect
landings during interactions and the intervening 26.4 fixes. The tables
below describe the recorded build. They are separate from the smoke tests
of the release artifacts.

[Watch the sprint races](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/sprint-jumps.mp4)
or open the [recording log](recordings/sprint.tsv). The races show selected
examples. The travel comparison covers 221 routes, including failures.

## Does sprint jumping explain the difference?

On the **170 routes** completed under all four conditions,
Cadence saved **13.6%** of standard Soprano’s total time with
the Normal setting and **8.8%** when both could sprint jump.
Enabling the switch closed 38.9% of the original 3,439-tick gap.

| Setting | Soprano finishes | Cadence finishes | Shared Soprano ticks | Shared Cadence ticks | Ticks saved |
| --- | ---: | ---: | ---: | ---: | ---: |
| Normal | 171/221 | 221/221 | 25,293 | 21,854 | 3,439 |
| Sprint | 171/221 | 221/221 | 23,951 | 21,849 | 2,102 |

Standard Soprano finished `neodouble` only under Normal and `reversed` only
under Sprint. In each setting it found no path on 43 routes, fell on
four, missed two goals and timed out once. The timing comparison uses
the 170 routes with four finishes.

On 97 of the shared Sprint routes, Cadence made the same number
of sprint jumps or fewer. Those runs accounted for 599 ticks of
the 2,102-tick saving. Jump count alone cannot distinguish takeoff timing,
corner cutting, braking or the line each player took.

| Sprint setting | Shared finishes | Soprano ticks | Cadence ticks | Soprano / Cadence sprint jumps |
| --- | ---: | ---: | ---: | ---: |
| Caves | 33/34 | 6,331 | 5,702 | 111 / 184 |
| Hills and detours | 32/32 | 5,172 | 4,875 | 316 / 339 |
| Outdoor routes | 9/10 | 2,445 | 2,206 | 90 / 126 |
| One-block climbs | 12/12 | 1,159 | 1,094 | 65 / 50 |
| Small descents | 12/12 | 1,509 | 1,450 | 69 / 65 |
| Turns and low ceilings | 20/20 | 2,079 | 1,818 | 76 / 74 |
| Parkour | 12/50 | 1,019 | 897 | 28 / 28 |
| Tracks | 16/17 | 1,539 | 1,455 | 71 / 103 |

Here “standard Soprano” means the same jar with `cadenceMovement false`.
This turns off Cadence’s planner extensions as well as the learned
controller. In particular, a route that requires a new jump type can
produce a path for only one side. This measures the player-visible
feature as a whole. It does not isolate the network from the guard,
planner or search.

The Normal setting leaves standard Soprano’s `sprintJumping` off except in
the explicit sprint-jump drills. Cadence can initiate its own sprint jumps.
The Sprint setting turns `sprintJumping` on for both players. Sprint
permission, parkour settings, course, starting order and stopping conditions
stay the same for each pair. A failure counts against completion and
contributes no invented time. The clock includes planning and settling.
The [per-attempt rows](jumping/attempts.tsv) also report time spent moving.

Use the `jump_setting` rows in [the comparison](jumping/comparison.tsv)
to reproduce these totals. A field group can overlap the others. The column
`common` counts routes completed by both controllers under both settings.
The counting code is in [jumping.py](../reference/jumping.py).
Fast Mode changes more than the sprint switch, so its comparisons use
a separate pool.

## Which model should I choose?

Distilled is the included model. All seven walking networks finished the
same 221 Normal routes. They share the movement simulator, five specialist
networks, Soprano’s planner and safety checks. Applying an older walking
model here keeps all those newer components active. The **Baseline** row
is a neural model. Standard Soprano is the `off` control in each pair.

| Walking model | Parameters | Total ticks | Inference p95 (ms) | Controller p95 (ms) | Controller calls over 50 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Distilled | 3,899,919 | 28,068 | 3.38 | 4.01 | 3 |
| Takeoff | 3,899,919 | 28,026 | 3.35 | 3.97 | 8 |
| Medium | 26,128,399 | 28,013 | 16.09 | 16.17 | 10 |
| Full | 102,588,431 | 28,042 | 36.25 | 35.73 | 93 |
| Takeoff Full | 102,588,431 | 28,006 | 35.80 | 35.41 | 78 |
| Baseline | 5,146,639 | 27,858 | 3.98 | 4.47 | 1 |
| Direct (training comparison only) | 3,899,919 | 28,059 | 3.47 | 4.07 | 5 |

The large Full teacher saved 26 ticks over Distilled across all 221
routes. Baseline was quickest here but made 91 horizontal contacts,
compared with 72 for Distilled. These are single paired runs per course
and model, with variation in planning time. They do not establish a
universal ranking. The [model card](../MODEL_CARD.md) describes
the six distributed choices.

The lab PC had a Core i3-13100TE and 16 GiB RAM. Inference percentiles
cover only calls that ran a network. Controller percentiles also include
ticks that checked an existing jump without new inference, so the two
columns use different populations. A full game tick lasts 50 ms at 20 TPS.
These timings exclude the rest of the client. See the compressed timing
rows for [the core](minecraft/latency.tsv.gz) and [field](field/latency.tsv.gz).

## Control, climbing and physics

On those 221 routes Distilled supplied 23,003 of 23,086 active movement
ticks. Of the 83 other ticks, 81 followed an intentional mid-route
disable. The other two were on Lava and Narrows. The player completed
420 of 422 recorded ascents without touching the step face. The exceptions
were on Outcrop and Traverse. Distilled took no damage and recorded no
falls on those runs. Different world layouts, entities, servers and
player settings can change those results.

- [Physics parity](physics-26.4/README.md) compares 9,849 next-tick
  predictions to the actual player. The separate
  [client trace](../reference/minecraft-26.4.tsv.gz) covers 314 scripts
  and 29,629 ticks.
- [One-block drops](downhills/README.md) compare old and new decisions
  on descents. [Stopping checks](landings/courses.tsv) include ice and
  slime. [Runways](runways/courses.tsv) measure jump approaches.
- [Interactions](interactions/courses.tsv) include mining, placing,
  pausing and stopping. [Cave steps](risers/courses.tsv) use natural
  terrain. The focused drills are excluded from the 221 travel routes.

## Reproduce and inspect

The [course guide](../reference/COURSES.md) describes the client,
the starting regions, measurement definitions and runner commands.
For each model, [61 core routes](minecraft/courses.tsv) ran with Normal
and Fast Mode. [160 field routes](field/courses.tsv) and 34 other
drills ran with Normal. That gives 316 pairs per model, 4,424 attempts
across seven networks before the sprint control. The
[sprint trials](sprint/courses.tsv) add 255 pairs with Distilled.
Each group includes a `runs.tsv` with its jar, model, seed, starting
order and starting-region digest where applicable.

From the checkout root, regenerate the time comparison with Python 3.11
or newer. This reads the saved measurements and needs no game launch.

```sh
python3 -B neural/reference/jumping.py --out neural/build/compare-jumps
```
