# Cadence-1 Full

This is the 102,588,431-parameter teacher. It has 448 inputs, a 4,096-unit
projection and three residual blocks. Each block has two 4,096-unit layers.
The 15 outputs score movement actions. The Java actor omits the training
value head. The selected binary is 410,353,780 bytes and has SHA-256
`909f854ffd1a4fc68ecb79f3e0f503051f6e1a25965ecf4df2f4a98ba66c0f22`.

## Training

| Stage | Training transitions | Time (s) | Transitions/s | Log |
| --- | ---: | ---: | ---: | --- |
| Initial 96 procedural families | 134,217,728 | 2,864.786 | 46,851 | [Full](progress.jsonl) |
| Add natural cave terrain | 50,331,648 | 1,355.574 | 37,129 | [Adaptation](../adapt/progress.jsonl) |

Both stages used one RunPod L40S with 48 GB VRAM. The Java 21 simulator
and PyTorch 2.8.0 CUDA learner ran together with ten simulator workers.
Elapsed time includes the periodic validation passes. It excludes instance
setup, transfers and the extra evaluations used to compare checkpoints.

The first stage learned from the scripted movement expert and then
optimized a policy reward. Its last export, SHA-256
`38640be2681ad4706e9d304539ca36ff56d3f8fe9d71b133fe5b98bbf532ef80`,
finished all 8,192 standard and all 8,192 challenge validation attempts.
On a first pass through the 1,280 natural cave validation routes it missed
nine finishes. The second stage initialized from that export and drew a
third of training episodes from [real cave geometry](../../CAVES.md).

[Checkpoint selection](../adapt/selection.tsv) compares seven second-stage
exports on 10,240 validation attempts per split. The last three finished
all 30,720. The last one needed the fewest ticks across the 30,716
lanes all seven finished. It became the frozen teacher for distillation.
The cave split repeats 1,280 layouts with varying entry conditions and
equipment. These are simulator results with no intervention by the live
safety check. The [straightaway profiles](profiles.csv) vary only the
player's loadout and sprint eligibility.

## Reproduce the training schedule

Create the first bundle from revision `8beed0e2a` with
`python3 neural/pack.py`. Its SHA-256 is
`c64eaf0971fd7acd6acd1b2e5673ce411b142e9affcb455f1e62cde16a8511c2`.
The second comes from `b1a5ea127` with `python3 neural/pack.py --caves`.
Its SHA-256 is
`e9138526369b8ec6582c7206fc50188f7b0d13b456caf16d9b68019f54e1ef0f`.
Use Java 25 to reproduce the compilation. Subsequent changes add more
physics reference cases, improve Java inference and include actor hashes
in evaluation reports. The original packages were retained to evaluate
all three actors with the same simulator.

Extract the first package into `initial/` and the second into `retained/`.
Use a fresh output directory for each stage. These commands reproduce the
training options. The time limits allow for some variation in GPU speed.
Exact learned parameters can depend on the GPU and software versions.

```sh
export CADENCE_SIM_THREADS=10 OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1
(cd initial && sha256sum -c SHA256SUMS)
(cd retained && sha256sum -c SHA256SUMS)
python initial/learn.py train --device cuda --classpath initial/cadence.jar --out full \
  --seconds 4800 \
  --hidden 4096 --blocks 3 --bf16 --curriculum mixed --batch 1024 --rollout 32 \
  --minibatch 4096 --seed 26414 --lr 0.00008 --warmup-steps 1048576 --steps 134217728 \
  --pretrain-steps 8388608 --teacher-mix 0.04 --explore 0.02 --eval-every 8388608 \
  --eval-episodes 3072 --epochs 2 --ppo-start 100663296 --ppo-lr 0.000008 --ppo-anchor 0.35

python retained/learn.py train --device cuda --classpath retained/cadence.jar --out adapt \
  --keep-actors --seconds 3000 \
  --hidden 4096 --blocks 3 --bf16 --curriculum mixed_caves --batch 1024 --rollout 32 \
  --minibatch 4096 --seed 26417 --lr 0.000025 --warmup-steps 524288 --steps 50331648 \
  --pretrain-steps 2097152 --teacher-mix 0.03 --explore 0.015 --eval-every 4194304 \
  --eval-episodes 3840 --epochs 2 --ppo-start 29360128 --ppo-anchor 0.55 --ppo-lr 0.000005 \
  --init-actor full/latest.bin
```

The published [selection procedure](../../LEARNING.md#checkpoint-selection)
uses the current learner for reporting the split, seed and actor checksum.
For exact simulator comparisons use the same packaged Java classpath across
all actors.
