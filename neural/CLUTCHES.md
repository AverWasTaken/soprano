# Training Cadence to catch an unexpected fall

This is a proposal for the 26.4 experiment. The current build still uses
the existing fall controllers. The first experiment should answer whether
the player can build a landing in time after a hit that takes them off the
planned route.

## First test in Survival

Use a full-block lip ending at X = 0, with its top at Y = 0. Positive X
points out into the gap. Keep Z centered. Reproduce an airborne departure
at X = 0.08, Y = 0.50 with velocity (+0.39, +0.27) in blocks per tick.
Measure the starting state after the hit actually arrives. Use normal reach,
two full blocks in one slot and a four-tick click interval. Steer back
toward the ledge while falling.

| Tick | Predicted X | Predicted Y | Attempt |
| --- | ---: | ---: | --- |
| 1 | 0.45 | 0.77 | Place on the exposed outer face of the ledge |
| 5 | 1.37 | 1.03 | Place against the first block's outer face |
| 9 | 1.65 | 0.05 | Keep braking |
| 10 | 1.64 | 0.00 | Land on the second block |

These are calculated positions for an ideal approach. Test the rays,
timing and placement confirmations in game. The player's half-width is
0.30. At X = 1.64 their body has passed the first block. Replay the same
hit with steering alone and with one block. Count a two-block rescue only
if both controls fail and the server confirms the two placements and a
stable landing. Include ordinary walk-offs too. Once the feet are below
the lip, a lower attachment point may be necessary.

## What to learn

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

Try blocks and steering first. Add water, ladders and vines with the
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
