# Cadence-1 route choices

On open ground Cadence can cut across a bend, stay on a ridge, climb
a lower shoulder or swing out to either side. It compares these routes
against following the A* guide. The walking and jump networks still
choose the inputs at the player's actual position. The cyan line
shows the next few moments of motion. It can change during a run.

## Which way is faster?

The network sees 192 numbers. They describe movement speed, velocity,
jump boost, changes in height and direction and the room alongside
the player's body. The last part matters when the center of a turn
looks flat but a raised block can catch a foot.

The two hidden layers have 224 units each. The 94,307 parameters predict
travel time relative to a flat run, ticks of contact with a wall and
the probability the route will fail to finish. A contact costs 1.5 ticks.
A predicted 10% chance of failure costs another 30 ticks.
A change must improve the predicted cost by 0.75 ticks.

**The limit is 15 blocks from the original path.** Side passes extend
up to 14.35 blocks. Sampled points stay within 14.55 blocks of the
nearest original segment, leaving room to steer. The live checks also
test the projected horizontal position during takeoff, flight and
braking. They run again even after a route wins the comparison.

The local search covers continuous ground up to three blocks above or
two below the initial level, returning to that level. Each change is
at most one block. A missing column, unsafe floor, liquid or insufficient
headroom rejects the proposed pass. Jumping between crests needs a
continuous walkable floor below. Real gaps require parkour permission.
Interactions, special surfaces and other changes can end the search
early. The original guide and the endpoint remain available to Soprano.

## Measurements

The training simulator timed 531,401 traversals of 129,536 generated
fields. All proposals for one field use the same start and effects.
The scripted teacher runs each proposal to produce labels, including
unsuccessful choices. Neither the game nor the network needs access to
that teacher when choosing controls. A course identifier never enters
the network.

The [first model](../lines-flat/README.md) saw the proposed line alone.
When given the new candidate set it selected 4,960 finishes
on the [5,120 rolling validation fields](previous-hills.json).
The updated model selected 5,120 finishes. Both saw the
same proposals, starting conditions and measured outcomes. This experiment
does not describe the older mod's behavior on steep hills. That mod
could not generate all of these alternatives.

The [selected checkpoint](selected.json) comes from epoch 43
of [54 epochs](progress.jsonl). Selection minimized mean excess cost
above the best completed candidate across both validation sets, with
timing error as the tiebreaker. A timeout counts as its elapsed ticks,
contact cost and a further 300 ticks.

| Terrain | Fields | Proposals | Selected finishes | Direct finishes | Chose another line | Selected ticks | Direct ticks | Selected contacts | Direct contacts |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| [Low hills, validation](flatval.json) | 5,600 | 18,200 | 5,600 | 5,600 | 3,655 | 582,470 | 639,193 | 328 | 12,671 |
| [Rolling, validation](hillval.json) | 5,120 | 25,237 | 5,120 | 5,120 | 4,827 | 678,102 | 768,829 | 1,725 | 46,267 |
| [Low hills, test](test.json) | 11,000 | 35,750 | 11,000 | 11,000 | 6,903 | 1,167,672 | 1,274,875 | 751 | 22,995 |
| [Rolling, test](test-hills.json) | 10,240 | 50,580 | 10,240 | 10,240 | 9,674 | 1,369,902 | 1,547,970 | 3,487 | 91,827 |

On 21,240 shared test finishes the selected choices saved
10.1% of the time and
96.3% of contact ticks.
Both totals use shared finishes only. These are scripted simulator
traversals. The [Minecraft field runs](../../reference/OWNERSHIP.md) measure
the live controller with all of its decisions and checks.

The embedded weights have SHA-256 `68a6c7a8ca0e3094aefbc8959e64dde0c896b8503cd477396af7d2cf9e4ab0e1`.
Java and PyTorch were compared on 128 rows from each evaluation group.

## Reproduce

Use a new directory with Java 17 or newer and the Python dependencies
in [requirements.txt](../../requirements.txt). From the repository root run

```sh
d=neural/build/route-time
mkdir -p "$d"
neural/run lines sample "$d/train" 6308821 64000 2
neural/run lines relief "$d/rolling" 9646973 65536 2
neural/run lines sample "$d/val" 8130071 5600 2
neural/run lines relief "$d/rolling-val" 7314527 5120 2
python3 -B neural/lines.py train --train "$d/train" --val "$d/val" \
  --relief-train "$d/rolling" --relief-val "$d/rolling-val" --out "$d/net"
neural/run lines check "$d/net/best.bin"
neural/run lines sample "$d/test" 9615059 11000 2
neural/run lines relief "$d/rolling-test" 3426001 10240 2
for group in val rolling-val test rolling-test
do
    python3 -B neural/lines.py eval "$d/net/best.bin" "$d/$group" --reference "$d/$group.txt"
    neural/run lines verify "$d/net/best.bin" "$d/$group.txt"
done
```
