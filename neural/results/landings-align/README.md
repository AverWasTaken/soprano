# Ice and slime retest before the slow drift correction

Minecraft 26.4 loaded the [same packaged Fabric build](runs.tsv) for all
seven models. Each run paired an attempt by Soprano alone with an attempt
using Cadence on each of [nine courses](../../reference/COURSES.md#check-difficult-landings).
The client generated a route and drove the real server player. These
nine courses have their own totals and are separate from the main comparison.

All 63 Cadence attempts finished. The seven control runs each completed
the two slime landings, missed the narrow ice goal once and fell off the
other seven turns. That leaves just one course for paired timing. On
that course Cadence took 95 to 99 ticks and stock Soprano took 193 to
195. The times below sum all nine finishes per model. The last column
includes observation, network and safety checks on the HP lab computer.

| Model | Total ticks | Jumps | Replans | Cadence inputs | Controller p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Baseline | 1,287 | 34 | 1 | 749 | 4.81 ms |
| Direct | 1,361 | 13 | 0 | 698 | 3.65 ms |
| Distilled | 1,365 | 11 | 0 | 731 | 3.55 ms |
| Full | 1,356 | 14 | 0 | 691 | 36.98 ms |
| Medium | 1,342 | 18 | 0 | 674 | 16.66 ms |
| Takeoff | 1,347 | 16 | 0 | 688 | 3.63 ms |
| Takeoff-Full | 1,353 | 16 | 0 | 682 | 36.06 ms |

The input count includes corrections. The guard rejected some model
decisions, and ordinary Soprano still drove parts of the courses.
The [per-attempt table](courses.tsv) records the handoffs. The earlier
[braking run](../landings-brake/README.md) had three falls. Arrival
velocity can vary from one run to another, so the same six starting
states were also tested with controlled inputs in the physics gallery.

The new correction ran once on Baseline's mirrored right turn. Medium
used it twice at player ticks 3139 and 3140 under the low ceiling. The
movement appears in replay ticks 121 and 122, after each input took
effect. Both leave a supported stop. The camera yaw stayed at zero
while the steering yaw changed to −122.57° and −121.73°. The player
finished 0.09 blocks from center on that run. On this revision the event
is **Steering on ice** in **Medium → Low ice return**.

There were 5,118 [timed network decisions](latency.tsv.gz). Three complete
controller calls exceeded the 50 ms tick budget, one for Full and two
for Takeoff-Full. See [summaries by group](summary.tsv) for the
breakdown. These numbers describe this build and these repeated courses.
They do not estimate a general fall rate.
