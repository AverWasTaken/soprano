# First strafe model

The player may already be moving too fast to jump straight up a step.
The [Minecraft input trials](../../../../reference/RISERS.md) show what
happens when the player turns for a tick or presses a side key.
This network ranks those choices. The same physics checks apply to
every proposal, including releasing all the keys after touchdown.

## Learning

The simulator generated 93,760 training maps with 219,965 decisions.
219,522 decisions had at least one safe option among 256 input sequences.
Training retained all safe labels and their costs. The generator varied
the preceding landings, so a run did not always start the next jump
from the best position. These maps include icy platforms, short dry
steps, climbs and short runways where the feet can hit the wall.

The network has two residual blocks of width 384 and 714,880 parameters.
It trained for [52 epochs](progress.jsonl) on the CPU.
The [selected checkpoint](selected.json) came from epoch 46.
Validation used 12,492 maps and 25,289 decisions. Of the 25,233 with
a known safe option, 98.83% had a safe first choice and 99.87% had
one in the first three. [Java](verify.log) reproduced all 128
prediction checks. The weights are [identified by SHA-256](model.sha256).

This was the first strafe experiment. The [next training run](../README.md) adds a ground brake and examples with less space before the step.

See [the first ice model](../glide/README.md) and
[early braking experiments](../backstep/README.md) for the earlier attempts.
Use the map counts in the tables with the seeds in the script.
The validation and training files are separate. A map may contain
several decisions. A model that lands differently changes its own next input.

## Launch and stop

The general model handles most jumps. The client chooses Approach when
either surface is slippery, or when the player is closing on a solid
step from less than 1.75 blocks away with sprint available.
The player can spend the sprint impulse against the direction of travel,
combine that with a side key, or release sprint and jump while holding
back. The controller checks the actual rounded yaw before launch.

On an ordinary solid step with a final stop, a player moving inward can
touch down as close as 0.05 blocks to the near edge, while keeping a
0.185-block margin at the sides. The center must still stop within
0.315 blocks on each axis with the keys released. This exception
does not apply to precise parkour, fences or panes.

## In the 26.4 client

The [development capture](minecraft.tsv.gz) used 2,304 starts, seed
43570217. The client executed 2,278 jumps and the checker declined 26.
Every accepted jump cleared the wall and stayed on the block for 18
ticks after releasing the keys. 827 jumps used a strafe at takeoff.
There were 23 declines on stone, two on packed ice and one on blue
ice. Those failures motivated the next round of training. The capture
predates the extra fields for the launch input and seed.

The [live pilot](courses.tsv) ran 21 pairs on a development build.
Cadence finished all 21, with 1,618 of 1,618 active ticks under its
control. All 48 climbs were clean. The player brushed walls on
14 other ticks in Basin and Crawl. The [paired comparison](summary.tsv)
uses the 13 routes both controllers completed. Cadence took 1,313 ticks
and stock Soprano took 1,393. This pilot informed later work on climbing
and turning, including those caves.
