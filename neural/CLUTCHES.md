# Training Cadence to catch an unexpected fall

The experimental 26.4 build includes the trained block-catch controller.
Use `#autoClutch true` to watch Survival play, including when no goal is set.
`#autoClutch false` disables it. Opening a menu cancels the current rescue.
See [AutoClutch](clutch/AUTO.md) for controls and the separate production
trials, and the [training report](clutch/RESULTS.md) for the simulated launches,
spending limits and known failures. The original `catches` lab below tests
the policy in isolation.

## Matched trials in Survival

Use a full-block lip ending at X = 0, with its top at Y = 0. Positive X
points out into the gap. Keep Z centered. Reproduce an airborne departure
at X = 0.08, Y = 0.50 with velocity (+0.39, +0.27) in blocks per tick.
The lab supplies an initial impulse one tick before measurement. This
represents the motion after a hit. It doesn't detect combat knockback.
Minecraft handles physics after that. The trial uses a Survival hotbar
stack and a four-tick click interval. The first prototype used a ray to
a chosen face center and restored the local view before sending a turn.
The recorded test below takes one more tick to aim. The lab predicts the
next eye position, turns to face the target and waits for a normal movement
update. It checks the player's actual crosshair, the last rotation sent by
Minecraft, reach, inventory and clearance before each click. The server
confirms the blocks and landing. The lab can still turn instantly and
doesn't measure human mouse speed or network latency.

| Tick | Observed X | Observed Y | Action |
| --- | ---: | ---: | --- |
| 0 | 0.08 | 0.50 | Request the first block and aim |
| 1 | 0.44 | 0.77 | Place against the exposed outer face of the ledge |
| 4 | 1.21 | 1.08 | Request the second block and aim |
| 5 | 1.37 | 1.03 | Place against the new block's outer face |
| 10 | 1.98 | 0.00 | Land on the second block |

With steering alone and with one block, the player fell five blocks and
lost three health points. The two-block catch left all 20 health points.
The player's half-width is 0.30, so the first block couldn't support
the recorded landing. The checker requires the server to confirm both
blocks and the player's height. It checks inventory, health and continuous
ground contact for at least 20 more ticks. Use the lowest recorded health
because Peaceful regeneration can hide damage by the end of a trial.

Three more trials use a normal sprint jump from a standing start. After
the staging teleport the harness presses forward, sprint and jump. It
neither sets the player's position nor injects velocity for these trials.
It turns the player toward the ledge after passing it by 0.55 blocks.
At handoff all three runs measured X = 0.708, Y = 1.001 and velocity
(0.262, 0.165). The model requested blocks on ticks 0 and 4. The player
placed them on ticks 1 and 5, then landed at X = 1.694
on tick 9 with 20 HP. Both controls fell to the lower floor and reached
17 HP. This isolated harness supplies the turn and a known ledge. The
`autoclutch` trials require the mod to find the face and decide when to intervene.

The [recorded tick data](results/clutch/catches.tsv) covers the two sets
of controls, both directions, faster and slower starts, a one-block catch,
a steering-only save and a safe flight. Recheck all 12 with
`python3 -I neural/clutch/check.py neural/results/clutch`.

In a disposable lab checkout, point `CADENCE_JAR` at the 26.4 test JAR,
set `CADENCE_RECORD=1 CADENCE_SIDE=1` and run `neural/reference/hp.sh courses catches`
under the normal lab lock. Each run saves its exact weights in `Catch.bin`.
Use `python3 -I neural/clutch/check.py RUN_DIRECTORY` to recheck the trace.
The test harness supplies the ledge and the direction to face. The model
chooses whether to coast, steer back, or steer back and request a block.

## Before trying it on normal paths

* Start predicting on a change in motion. The current emergency bucket
  chain waits for vertical speed below −0.7 blocks per tick. A catch at
  the original height may already be out of reach by then. Leave safe
  planned jumps and falls alone. Require a predicted miss before taking
  over and use one controller for movement, aim and clicks until release.
* Train a small policy to choose each tick's movement, item, face, hit
  position and whether to use, wait, retry or stop. Include recent motion,
  available blocks, air time, health, local geometry, click delay, last
  sent aim and pending changes to the world. Give the policy a chance to
  choose different actions when the first click fails.
* Generate examples with offline search over the existing movement
  simulator, applying accepted placements to a temporary world. Run the
  policy on new starts, label the states where it goes wrong and train
  again. Record fall distance **before** the simulator resets it on ground
  contact. Check swept contact with ladder, vine and water shapes against
  actual server outcomes.
* Keep permissions, reach, face visibility, inventory, click timing and
  cooldowns in code. Preserve free look. Keep recovery of placed water
  and release of inputs independent of the policy.

## Expansion and evaluation

Test the simulator's two-block comparison in Survival. Include the
extra aiming tick in the teacher and the live spending check before
letting this controller take over a route. With only four airborne
ticks left, a second click may be too late even though both requests
would fit. Add water, ladders and vines with the
existing controllers as baselines. A solid block can shorten the fall
without clearing fall damage. Check the actual health loss. Boats need
time to spawn and a second interaction to mount. Pearls need a safe
destination and enough health for the teleport.

Hold out whole terrain layouts and hit directions. Vary click delay,
denied placements, a second hit and missing items. Compare the learned
policy with the current bot and a small search under the same time
budget. Report survival, damage, stable landings, blocks spent, bucket
recovery, unwanted interventions on safe jumps and tick time. Keep a
recording of each new technique before enabling it for normal pathing.
