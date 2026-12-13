# Cadence-1 first uphill turn experiment

This intermediate 512-wide network learned to turn toward an opening for one to eight ticks before jumping onto the next ledge. Its 1,740,544 weights include the ice and dry braking skills. Epoch 47 of 60 was selected on validation. The training set used 183,872 maps including 65,536 inside corners. The six validation sets contain 28,876 maps. The model checksum is in [model.sha256](model.sha256).

On the 8,192 validation turns, the previous network and this one had the same movement choices and safety checks. Each completed 8,120 turns. The new network's first choice worked 7,821 times, up from 850. Total checks fell from 166,588 to 8,522 and movement time fell from 110,622 to 89,808 ticks. Neither version hit a wall or fell. See [previous network](val-old-bends.tsv) and [turn network](val-combo-bends.tsv).

In Minecraft 26.4, the controller finished all 16 paired development courses and controlled all 1,185 active movement ticks. All 23 climbs were clean. The 12 inside corners saved 109 ticks versus stock. The covered staircase took 11 ticks longer. [Course breakdown](courses.tsv) and [summaries](summary.tsv) include the five wall contacts on other parts of the two caves.

Three separate client captures at seeds 43570217, 78330427 and 21994339 tested 18,432 starts. The controller took 17,984 jumps without a fall or a wall contact. It declined 19 close starts and 429 turns, all the latter under the lowest ceiling. All 524,969 ticks through landing and release matched the offline reproduction. Each compressed table contains the actual 26.4 landing checks and per-jump trajectory hashes. These captures informed further work on low ceilings and serve as development evidence. The action definitions changed after this experiment.
