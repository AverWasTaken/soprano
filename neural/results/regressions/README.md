# Revisiting difficult cave routes in Minecraft 26.4

These six routes were chosen because they had previously caused problems
in the simulator. They are diagnostic runs, separate from the main game
comparison. Each one ran once with Soprano and once with the bundled
Distilled actor enabled. Both configurations finished all six without
damage, a stall, a replan or overshooting the goal.

| Route | Stock total | Cadence total | Stock travel | Cadence travel |
| --- | ---: | ---: | ---: | ---: |
| Speed II descent, audit 7023 | 110 | 103 | 93 | 90 |
| Speed II descent, audit 18771 | 67 | 64 | 52 | 52 |
| Speed II climb, audit 4238 | 89 | 98 | 74 | 85 |
| Stair turn, test 1337 | 74 | 68 | 59 | 55 |
| Stair summit, test 421 | 85 | 78 | 73 | 65 |
| Speed II descent, validation 6759 | 88 | 86 | 75 | 73 |

All times are client ticks. Total includes initial planning and the final
settling check. Travel runs from first movement to first grounded arrival.
The [course rows](courses.tsv) include the controller's action count,
handoffs and horizontal distance. The [summary](summary.tsv) includes
all 221 timed decisions. The [run list](runs.tsv) identifies the actual
seeds, jar and weights.

The raw actors fell on audit lanes 7023 and 18771. The live guard rejected
a sprint on 7023 and returned control to Soprano. On 18771 the model
drove just two short segments, sending 15 actions. On the Speed II climb,
a wall contact interrupted the attempt and ordinary movement finished it.
The different starts, A* routes and fallback mean these game results cannot
show how the same inputs would fare without the guard.

## Repeat on the HP lab

```sh
export CADENCE_JAR=dist/soprano-api-fabric-1.3.0.jar
for course in audit7023 audit18771 audit4238 risers validation6759; do
    neural/reference/hp.sh courses "$course" || break
done
```

The [benchmark notes](../../reference/COURSES.md) describe how to preserve
the individual run directories and build the comparison.
