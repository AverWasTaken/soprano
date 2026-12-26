# Cadence-1 Distilled

This is the model inside the Fabric mod. It has 3,899,919 parameters and
occupies 15,599,732 bytes. Its SHA-256 is
`6b75218e2e57f76af315e41a58d67f9199f87257337067fd09607065cb385e83`.
The [Full model](../full/README.md) has 26.3 times as many parameters.
Both use the same 448 observations, three residual blocks and 15 action
scores. Distilled uses 768 units per layer.

## How it learned

The frozen Full actor supplied both its preferred action and the relative
scores of the alternatives. The student learned from 75% soft targets at
temperature 2 and 25% greedy labels. The first 8,388,608 steps followed
Full. After that, the student drove most of its own trajectories and
asked Full how to act from the positions it reached. This includes
recovery after exploratory inputs. No scripted action labels were used.
At 75,497,472 steps training switched to PPO with a penalty for drifting
from the pre-PPO policy.

The [training log](progress.jsonl) records 100,663,296 transitions in
1,387.006 seconds on an L40S, including periodic validation. That averages
72,576 transitions per second. Full and the student ran on the same GPU.
The standalone Java simulator ran on ten CPU workers on the same host.

## Selection

[Six candidates](selection.tsv) were each tested on the same 30,720
validation attempts before opening the test results. Three finished 30,719.
Among them the snapshot at **50,331,648** steps was fastest on common
finishes. The final PPO snapshot was faster still but fell three times.
The bundled snapshot therefore predates PPO. It differs from the
learner's automatic `best.bin`, which uses a smaller validation set.

The selected snapshot missed one natural descent with Speed II. The
uncorrected model fell on tick 17. The movement check first rejected
an action on tick 5. The lab keeps the raw trajectory so this can be
examined without an intervention hiding the mistake. The live response
depends on the actual world and Soprano's recovery.

```sh
model=src/main/resources/assets/soprano/cadence/Cadence-1.bin
neural/run replay "$model" auto neural/build/descent.json 6759 cave_validation
python3 neural/view.py neural/build/descent.json --out neural/build/descent.html
neural/run profiles "$model"
```

[Profiles](profiles.csv) record how the selected policy changes its
jump and sprint choices with the same 32-block goal.

## Reproduce the schedule

Use the [cave training bundle and Full actor](../full/README.md#reproduce-the-training-schedule)
and the same thread settings. Keep the candidate path or substitute
the identical `adapt/latest.bin` from the completed teacher run.

```sh
python retained/learn.py train --device cuda --classpath retained/cadence.jar --out student \
  --keep-actors --seconds 3000 \
  --hidden 768 --blocks 3 --bf16 --curriculum mixed_caves --batch 1024 --rollout 32 \
  --minibatch 4096 --seed 26418 --lr 0.00022 --warmup-steps 524288 --steps 100663296 \
  --pretrain-steps 8388608 --teacher-mix 0.05 --explore 0.015 --eval-every 8388608 \
  --eval-episodes 3840 --epochs 3 --ppo-start 75497472 --ppo-anchor 0.5 --ppo-lr 0.000012 \
  --temperature 2.0 --distill-weight 0.75 --distill adapt/candidates/50331648.bin
```

Use the [selection instructions](../../LEARNING.md#checkpoint-selection)
with steps `16777216 50331648 75497472 83886080 92274688 100663296`.
Only the exported actor is required for play.
