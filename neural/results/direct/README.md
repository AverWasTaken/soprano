# Same-size control for Cadence-1 Distilled

Direct learns the scripted pilot's actions. [Distilled](../student/README.md)
learns from the frozen 102.6M-parameter Full policy. This control checks
what the large teacher adds when the playable model stays the same size.

Both runs used 3,899,919 parameters, the same initial random seed, simulator,
curriculum, optimizer settings, training budget, candidate steps and
selection procedure. Different actions change the states each model visits.
One pair of training seeds cannot establish a general advantage for
distillation. The [training log](progress.jsonl) covers 100,663,296
transitions in 1,369.92 seconds on an L40S, or 73,481 transitions per second.

The [validation comparison](selection.tsv) selected the **50,331,648** step
checkpoint, the only one of six to finish all 30,720 validation attempts.
It predates PPO, like the selected Distilled checkpoint. Its actor SHA-256 is
`254a21ebc39b0bb13776c7fc01b9af815cf6f6a04cfaad02100f3e112b6175da`.
Direct is an experimental control. The mod includes Distilled.

## Reproduce the run

Use the [teacher's cave bundle and thread settings](../full/README.md#reproduce-the-training-schedule).
Omitting `--distill` selects the script. Temperature and distillation
weight then have no effect.

```sh
python retained/learn.py train --device cuda --classpath retained/cadence.jar --out direct \
  --keep-actors --seconds 3000 \
  --hidden 768 --blocks 3 --bf16 --curriculum mixed_caves --batch 1024 --rollout 32 \
  --minibatch 4096 --seed 26418 --lr 0.00022 --warmup-steps 524288 --steps 100663296 \
  --pretrain-steps 8388608 --teacher-mix 0.05 --explore 0.015 --eval-every 8388608 \
  --eval-episodes 3840 --epochs 3 --ppo-start 75497472 --ppo-anchor 0.5 --ppo-lr 0.000012 \
  --temperature 2.0 --distill-weight 0.75
```

Compare the [same six candidate steps](../../LEARNING.md#checkpoint-selection)
as for Distilled, `16777216 50331648 75497472 83886080 92274688 100663296`.
