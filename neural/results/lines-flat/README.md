# Cadence-1 route choices on low hills

This is the original 36-input experiment at commit `85d9386f1`.
Use that revision for the commands below. The [current model](../lines/README.md)
also sees clearance along the sides of the route.

The original A* route supplies the destination and a corridor. Cadence can
keep that route, cut straight to a later point, carry a jump across a dip or
sweep around either side of a rise. In the game the cyan arrow shows the
short forecast for the chosen movement. A long curve will appear a piece at
a time as the player runs it.

The small time estimator compares several routes at the start of a clear
stretch. Its 36 inputs include length, turns, heights, run-up speed, jump
boost, the first climb and the distribution of climbs along the line.
Two 112-unit hidden layers predict time relative to a straight run and the
number of ticks touching a wall. The score adds 1.5 ticks per predicted
contact. A new route needs a lead of 0.75 ticks. The walking and Flight
networks choose the actual inputs. They can change their minds on each
landing, and a clearance check can refuse unsafe inputs at any tick.

## How far it can go

A path point never needs to be touched just because it appears in A*.
The search considers offsets up to 14.35 blocks. Candidate sampling stays
within 14.55 blocks of the original polyline, leaving room for steering.
The live safety check tests the projected player center against a 15-block
horizontal limit, including during takeoff, flight and stopping. Distances
are measured to the nearest point on a segment, including between nodes.

Search needs loaded, walkable ground and headroom. A one-block ridge or
several adjacent hills can be crossed or bypassed. A crest jump needs a
continuous, safe floor underneath. Real gaps require parkour permission.
For other terrain the same walking and jump networks can still steer away
from a suggested waypoint. A door, placement or mining task ends the
current section before the interaction.

## Training and measurement

The simulator generated 64,000 fields and timed 208,000 candidate lines.
The same starting velocity, speed modifiers and sprint permission applied
to all alternatives in a field. Each generated field has a direct route,
two side candidates and sometimes a fourth option. The training labels
came from rolling out the simulator's scripted teacher separately on each
line. The estimator learned the cost of that traversal. The game never
calls the scripted teacher.

The model has 17,026 parameters. A local CPU run trained for 64 epochs.
[Epoch 11](selected.json) minimized the mean penalty relative to the best
candidate on 5,600 separate validation fields, with time error breaking
ties. The [training log](progress.jsonl) includes all epochs.

| Data | Fields | Lines | Model choice finished | Direct finished | Chose another line | Mean absolute time error in ticks |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Validation](validation.json) | 5,600 | 18,200 | 5,594 | 5,600 | 3,584 | 3.49 |
| [Test](test.json) | 11,000 | 35,750 | 10,985 | 11,000 | 6,802 | 3.45 |

On the 10,985 test fields where both choices finished, the selected lines took 1,168,315 ticks, versus 1,272,613 for the direct control. They produced 1,118 wall-contact ticks versus 22,946. The model picked a candidate within one point of the best measured score on 89.79% of all test fields. Each unfinished choice added a 300-point penalty.

The embedded model has SHA-256 `a2fd6261ff5ac1912c94024dcd9c1845affde9af3842102311ce41055444df07`. The Java export check compared both outputs for 128 samples against PyTorch.

These figures measure the estimator on the scripted teacher's traversals.
The separate Minecraft tests measure the complete controller, including
the walking and jump networks. A prediction can be wrong even when the
route is physically safe.

## Reproduction

Use a fresh output directory, Java 17 or newer and the Python packages in
[requirements.txt](../../requirements.txt). From the repository root run

```sh
d=neural/build/line-experiment
mkdir -p "$d"
neural/run lines sample "$d/train" 6308821 64000 2
neural/run lines sample "$d/val" 8130071 5600 2
python3 -B neural/lines.py train --train "$d/train" --val "$d/val" \
  --out "$d/run" --epochs 64 --width 112
python3 -B neural/lines.py eval "$d/run/best.bin" "$d/val" --reference "$d/reference.txt"
neural/run lines verify "$d/run/best.bin" "$d/reference.txt"
neural/run lines check "$d/run/best.bin"
neural/run lines sample "$d/test" 9615059 11000 2
python3 -B neural/lines.py eval "$d/run/best.bin" "$d/test"
```
