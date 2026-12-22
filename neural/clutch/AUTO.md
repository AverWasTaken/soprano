# AutoClutch for 26.4

In Survival, run `#autoClutch true` once to enable the watcher. The setting
defaults to off. It runs while you play manually with no active task or goal.
Use `#autoClutch false` to disable it. Neither Cadence movement setting is required.

Keep rescue supplies in the hotbar. On a launch from a solid lip the watcher
predicts the sideways drift and looks for a reachable support. The trained
model chooses when to coast, steer back or extend the edge with up to two
spare full blocks. While you steer toward a side platform, the watcher checks
whether a turn can still reach it before taking over. A hit skips that delay.
Other rescues use collision and timing checks. The watcher can
pour and recover water, attach a ladder or vine, mount a boat or throw a pearl.
The last two can also use the offhand. A pearl costs health. A late boat spawn,
server lag, protected terrain or a changing trajectory can defeat a save.
If a ledge placement is refused, a later rescue can still use the landing
below. With full health the watcher normally leaves drops under eight blocks
alone. While falling beside a wall it can place one spare block underfoot,
provided the predicted landing avoids fall damage. It tries the wall once
per fall and requires a clear face in reach. A ledge catch can act earlier,
on a projected drop of five blocks or more. Low health also lowers the
intervention threshold. Equipping a usable elytra prevents the early ledge
and wall catches from taking the jump key during launch. With wings equipped,
the watcher waits until at most seven ticks before predicted impact to try
a pearl. Opening the elytra leaves flight under player control.

Movement, view, inventory shortcuts and actions belong to the rescue while
it is active. Press Escape to cancel. Release and press held movement keys again
after a save to avoid walking straight off the catch. The previous hotbar
slot and view return when the rescue ends. After catching a ledge the player
may sneak back from the edge for about a third of a second. A new movement
or jump press takes over immediately. Planned falls keep their existing
controller. The watcher stays out of menus, flight, riding and active schematic
builds. It can consume items or leave blocks in the world.

A two-block catch needs one tick to aim, then at least four ticks between
the two clicks. If the first face becomes visible too late for both clicks,
the bot keeps braking and saves the blocks. A longer `rightClickSpeed`
setting increases the time required.

## Survival trials

These check the production `#autoClutch` in an unmodified, unoptimized 26.4
jar on the disposable loopback server. The harness launches the player and
watches. It never aims, places or steers a rescue. Only `resume` starts a
goal. Both `cadenceMovement` and `cadenceInteractions` stay off.

```sh
CADENCE_JAR=/path/to/unoptimized.jar CADENCE_RECORD=1 CADENCE_SIDE=1 \
  neural/reference/hp.sh courses autoclutch
```

Use `autoclutch,advanced` for the boat, pearl and 40-block falls,
`autoclutch,all` for everything or `autoclutch,stress` to repeat the boat
catch ten times. A subset such as `autoclutch,water,ladder` also works.
Run `autoclutch,wallblock,ravine,turnjump` separately to check wall saves
and a manual jump onto an offset platform. The turn includes a control run
with the watcher disabled.
Use `autoclutch,straight,lastblock,turnjump,turnlast` to compare steering to the
platform with running straight while carrying one or more spare blocks.
Use `autoclutch,slabjump,pathjump,slabwalk,pathwalk,wings` to exercise
partial launch blocks and the elytra exception. The wings trial
deliberately leaves the elytra closed and expects fall damage without takeover.
Use `autoclutch,glide,pearl` to compare opening the elytra while carrying a
pearl with the same fall without wings.
Set `CADENCE_AUTOCLUTCH=1` on ordinary courses to run with the watcher enabled.

| Trials | Launch | Expected |
| --- | --- | --- |
| `impulseoff`, `jumpoff`, `wateroff` | setting off | hurt, nothing touched |
| `impulse` | airborne at .39 blocks/tick past the edge | 20 HP, two blocks |
| `offset`, `angle15`, `angle30`, `angle45` | off-center or diagonal launch | land back at ledge height |
| `knockback` | server deals one point of mob attack damage | no extra damage on landing |
| `wallblock`, `ravine` | floor disappears beside a wall, or sprint off a ledge toward the opposite face | land on one new block, 20 HP |
| `turnoff`, `turnjump`, `turnlast` | steer in midair onto a platform to the side | no takeover or placement, 20 HP |
| `straight`, `lastblock` | keep going past the offset platform | catch at ledge height before the spare blocks run out |
| `glide` | open the elytra six ticks into a drop with a pearl | glide onto the plateau, 20 HP, pearl kept |
| `fallback` | placement disabled after takeoff | use water below, spend no blocks |
| `brake` | smaller impulse | 20 HP, no blocks used |
| `jump` | keyboard sprint jump off the ledge | 20 HP |
| `fight`, `force` | same jump with keys or bot inputs held against it | 20 HP |
| `toggle`, `menu` | disable or open pause menu mid-rescue | stops at once |
| `pool` | existing water at the landing | no takeover |
| `hop`, `step`, `gap`, `low` | safe jump, 3-block drop, 2-block gap, 5-block drop | no takeover |
| `noitem` | 22-block drop, empty inventory | no takeover, 19 damage |
| `water`, `ladder`, `vine` | 22-block drop | 20 HP, bucket refilled |
| `grass`, `snow`, `path`, `slab` | uneven or covered landing | 20 HP, bucket refilled |
| `grassladder`, `grassvine` | wall with grass below | no fall damage |
| `topstair`, `fence` | waterloggable support | sneak before pouring, restore the bucket |
| `table` | interactive bucket target | do not click |
| `resume` | floor vanishes during a route | recover water, finish the goal |
| `plainladder` | `ladder` with `allowLadderClutch` off | 20 HP |
| `boat` | 22-block drop | 20 HP, rides the boat |
| `pearl` | 35-block drop beside a plateau 7 blocks down | at least 14.5 HP on the plateau |
| `highwater`, `highladder`, `highvine` | 40-block drop | 20 HP |

For the vertical drops the server removes the floor. The impulse tests set
position and velocity once, at launch. The knockback test uses the game's
damage command with a living attacker. After every rescue the harness
presses sneak and turns the view to check that the player has control again,
and the server confirms the final blocks, slot, inventory and position.

`autoclutch.tsv` has one row per client tick. `autoclutch-timing.tsv` has the
tick of launch, takeover, first placement, contact and release. A failed or
fatal trial doesn't stop the others. Recheck a saved run with
`python3 -I neural/clutch/check_auto.py RUN_DIRECTORY`.

## Recorded 26.4 checks

The Fabric test jar built from `99fe1ceaa` passed 54 distinct scenarios
across two Survival runs. This count includes cases where the correct
response is to stay out of the way. Both runs used the same jar.

The first run passed 52 of 53 checks. Its elytra pilot opened the wings
seven ticks into the fall and continued diving at 65 degrees until impact.
The watcher never took control. In the second run the pilot opened the
wings on tick six and leveled out, landed on the plateau at 20 HP and kept
the pearl. The second run passed all eight checks, including a new turn
with one block left. The straight jump used that last block. The turn
landed at the same spot as the manual control without spending it.

These checks cover a local Survival server. Late packets, denied clicks
and a last-second change of direction can still cost a save.
