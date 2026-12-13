# Cadence-1 route choices

The original A* line supplies a direction, a destination and a way around
obstacles. Cadence can sprint straight across a bend, climb the shoulder of
a hill or leave the line for a longer run with fewer jumps. The cyan arrow
projects the current input and upcoming maneuvers, using measured momentum.

## How far can it go?

The limit is **15 blocks from the original path**. The
[route comparison](../../../src/main/java/baritone/pathing/neural/RacingLine.java)
tries side passes up to 14.35 blocks from a straight line to the endpoint.
Every proposal also checks lateral distance to the original path. Samples
must stay within 14.55 blocks. The live movement checks include the
horizontal position during takeoff, flight and braking.

The [earlier controller](../lines-return/README.md) ended its comparison
at a point on the starting level. When eight or more usable blocks
remain and no special edge intervenes, this version can continue to
a destination up to three blocks higher or two lower. It tries entering
the slope at different angles on either side. Each pass must have
support, headroom and changes in level no larger than one block.
Crossing between crests requires a walkable floor in between. A true
gap remains subject to Soprano's parkour settings.

## Minecraft 26.4

The [eight paired courses](minecraft-grades.tsv) include an isolated hill
beside an open shoulder, adjacent terraces, a line of trees and routes
down into a hollow. Each build uses Distilled. Movement counts exclude
waiting for a path and settling at the end. Ticks include the full trip.
The controls are separate launches, so small timing changes can be noise.

| Build | Driver | Finished | Ticks | Wall contact ticks | Clean climbs | Cadence / active ticks |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Earlier | Cadence | 8 / 8 | 1,219 | 0 | 8 / 8 | 1,082 / 1,082 |
| Earlier | Soprano | 8 / 8 | 1,437 | 1 | 7 / 8 | — |
| Long | Cadence | 8 / 8 | 1,235 | 0 | 8 / 8 | 1,104 / 1,104 |
| Long | Soprano | 8 / 8 | 1,437 | 1 | 7 / 8 | — |
| Both | Cadence | 8 / 8 | 1,229 | 0 | 8 / 8 | 1,098 / 1,098 |
| Both | Soprano | 8 / 8 | 1,437 | 1 | 7 / 8 | — |
| Local | Cadence | 8 / 8 | 1,229 | 1 | 8 / 8 | 1,101 / 1,101 |
| Local | Soprano | 8 / 8 | 1,438 | 1 | 7 / 8 | — |

**Both** is the version in the mod. It keeps the short pass through an
early opening as a candidate and also looks at longer alternatives. If
the first hill and the goal sit on different levels, it estimates the
time for the entire route, including the approach to the climb. On a
trip with jumping disabled it can still take a flat side path and leave
the rest of the route in place.

That version saved 208 ticks against Soprano. It took 10 more ticks than
the earlier Cadence build on these particular eight trips. All eight
climbs were clear. The local comparison matched its time with one wall
contact after a climb. The [timings](minecraft-grades.tsv) include a
62 ms controller sample starting the first route of the Both run.
The walking model took 3 ms on that tick. No other controller sample
in that run exceeded 50 ms.

### Choosing the search range

A [separate simulator test](selection.tsv) gave each strategy the same
6,144 new hills. A scripted expert followed each chosen route. All
six methods finished all 6,144. Faster and slower compare against the
Earlier build. The methods are listed in the order of the file.

| Method | Search | Ticks | Wall contact ticks |
| --- | --- | ---: | ---: |
| Guide | Original advice | 747,478 | 7,511 |
| Before | Earlier network and search | 744,129 | 6,128 |
| Level | New network, earlier search | 744,212 | 6,198 |
| Long | Compare passes to the final elevation | 727,175 | 2,252 |
| Both | Also score the short pass with the remaining climb | 726,897 | 2,223 |
| Local | Score the short pass only up to its return to the guide | 728,477 | 2,458 |

The final [comparison](routes.json) runs the original advice, earlier
search with both networks, and the selected strategy. The first and
last trials repeat the original advice with independent progress counters.
All observations and outcomes must match. Each trial keeps its first
chosen route for the entire simulation. The live controller can reconsider
a route at a later landing.

## Training

The time network has 115,971 parameters, with 192 observations,
two hidden layers of 256 units and three outputs. It scores expected
travel time, wall contacts and the risk of getting stuck. A contact
costs 1.5 ticks and a 10% chance of failure costs 30 ticks. A new line
must lower the predicted cost by at least 0.75 ticks.

Training used 64,000 low hills, 65,536 terraced fields and 24,576
courses with an elevation change. The [selected weights](selected.json)
came from epoch 54 using 13,792 validation maps.
The same script checks Java predictions against [PyTorch](verify.log).

## Independent route comparisons

The simulator uses the same scripted movement expert to time every
alternative on a map. It gives each network the same choices, including
the new passes. The earlier weights had no training on a net change of
height. Guide columns use the original route through the same terrain.
Travel and contact totals compare only runs that both choices finish.
Regret is the mean extra cost in ticks above the best available choice
on each map. These runs isolate route ranking. The Minecraft test above
also exercises the walking and jumping networks.

| Terrain | Weights | Maps | Finished | Changed route | Paired | Ticks | Guide ticks | Contacts | Guide contacts | Regret |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Low hill | [Earlier](previous-flat-test.json) | 8,192 | 8,192 | 5,147 | 8,192 | 857,955 | 939,104 | 631 | 17,967 | 0.372 |
| Low hill | [New](current-flat-test.json) | 8,192 | 8,192 | 5,075 | 8,192 | 857,957 | 939,104 | 661 | 17,967 | 0.378 |
| Terraces | [Earlier](previous-hill-test.json) | 8,192 | 8,191 | 7,676 | 8,191 | 1,090,469 | 1,230,498 | 2,809 | 72,718 | 0.809 |
| Terraces | [New](current-hill-test.json) | 8,192 | 8,192 | 7,679 | 8,192 | 1,090,845 | 1,230,692 | 2,712 | 72,730 | 0.693 |
| Different height | [Earlier](previous-test.json) | 8,192 | 8,191 | 5,282 | 8,191 | 982,365 | 999,683 | 4,904 | 9,537 | 2.337 |
| Different height | [New](current-test.json) | 8,192 | 8,192 | 5,040 | 8,192 | 974,094 | 999,786 | 3,166 | 9,539 | 0.887 |

Across the 24,574 maps finished by both networks, the new choices
saved **8,185 ticks** and avoided **1,808 ticks of wall contact**. They also
finished the other 2 maps. Most of the gain came from crossing slopes.
The earlier weights were a little quicker on terraces and made
slightly fewer contacts on low hills.

| Terrain | Both finished | New faster | Tied | New slower | Earlier ticks | New ticks | Earlier contacts | New contacts |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| [Different height](paired-grade.json) | 8,191 | 2,683 | 4,620 | 888 | 982,365 | 973,991 | 4,904 | 3,164 |
| [Terraces](paired-hill.json) | 8,191 | 153 | 7,860 | 178 | 1,090,469 | 1,090,656 | 2,809 | 2,711 |
| [Low hill](paired-flat.json) | 8,192 | 194 | 7,815 | 183 | 857,955 | 857,957 | 631 | 661 |

## Reproduce

Run in the [training environment](../../LEARNING.md) from the project
root. Omit the final argument to skip the earlier weights. Set
`QUICK=1` to smoke test with fewer samples.

```sh
git show b113975ae:src/main/resources/assets/soprano/cadence/Cadence-1-Line.bin > neural/build/previous-line.bin
PY=python3 bash neural/train-lines.sh neural/build/route-replica neural/build/previous-line.bin
sha256sum -c neural/results/lines/model.sha256
```
