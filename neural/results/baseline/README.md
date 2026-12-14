# Cadence-1 baseline training record

The original 5.15M actor in commit `be9fc9253` comes from step **96,468,992**.
Its SHA-256 is
`7545c90fccb2a089850551e9df65057c9efe2e5b3c453de4e56cdf250d227375`.
It contains 5,146,639 learned parameters. The 448 observations include
player state, the next ten route edges, and a grid of 56 terrain samples.
Two fully connected layers with 2,048 units and tanh activations feed a
15-way action head. Soprano scores those actions every eligible client tick.
The value head used for reinforcement learning stays in the training checkpoint.

## Checkpoint selection

The learner validated on 1,536 episodes every 4,194,304 steps. Five snapshots
then faced the same 19,200 validation episodes each. The selected model
finished all of them with the highest mean reward and the lowest average tick
count among the perfect runs. The final snapshot at 100,663,296 steps had
seven cobweb timeouts on this larger validation set.

* [Training log](progress.jsonl) contains the original 3,072 updates and 24
  validation summaries, including throughput. Drop it into the [viewer](../../viewer.html).
* [Candidate scores](selection.tsv) contains the five larger validation runs.
* [Simulator scores](simulator.tsv) gives the selected model's validation and
  held-out test outcomes by course type.
* [Player profiles](profiles.csv) shows how the same 32-block run changes with
  player abilities and effects.
* [Minecraft 26.4 trials](minecraft.tsv) records the initial 37 paired runs
  on the optimized API mod, SHA-256
  `5e585c6f27f3c8069602d9ceb03e6779d0edaee689832b3f1dd837d01b527e8f`.
  Cadence completed 37. Stock Soprano completed 36 and missed the blue-ice
  stop. The successful pairs took 4,275 and 4,777 client ticks respectively.

The held-out split used a separate seed, new starting conditions, and
different lengths on the straightaways. It covers the same 64 course
families as training. Of 64,000 attempts, 63,999 settled in the goal and
one cavern attempt timed out. There were no falls or off-course terminations.
All 1,000 lower-slab finishes succeeded. Each attempt used greedy neural
decisions with no teacher or live safety corrections. These are simulated
attempts. No human timing data was collected.

The single timeout was test lane 41820. The route passed to the left of a
pillar, and the policy went right. The observation's extra steering margin
overlapped the wall, hiding the available forward line. After correcting
the margin, the unchanged actor succeeded in 94 ticks in a targeted rerun.
The held-out result above is from the original attempt.

## Reproduction

Training used the standalone bundle from commit `bed44677f`, with SHA-256
`58c48107eb902d1ec66cb24b0f3b41c62508cd23ce13d19b634cddbaabbb6ab7`.
Subsequent changes to reference cases and failure diagnostics change the
file hash. The second run started with new weights and used the 64-course
curriculum. The earlier 67,108,864-step experiment used 48 courses. Its
weights were excluded from selection.

The selected run used one NVIDIA L40, PyTorch 2.8.0, Java 21 and ten simulator
workers on the same machine. Full training took 968.108 seconds for
100,663,296 transitions, averaging 103,979 transitions per second with
observation transfer, updates and online validation included. CUDA setup and
the larger post-training evaluations are excluded.

Create the offline bundle with `python3 neural/pack.py`. In its extracted
directory with dependencies installed, use the following commands. The
wall-time limit protects a single invocation. Hardware and library versions
can affect exact results.

```sh
sha256sum -c SHA256SUMS
export CADENCE_SIM_THREADS=10 OPENBLAS_NUM_THREADS=1 MKL_NUM_THREADS=1 OMP_NUM_THREADS=1
python learn.py train --classpath cadence.jar --device cuda --out gpu2 \
  --steps 100663296 --batch 1024 --rollout 32 --hidden 2048 --minibatch 4096 \
  --seed 26413 --pretrain-steps 8388608 --teacher-mix 0.035 --explore 0.015 \
  --eval-every 4194304 --eval-episodes 1536 --epochs 3 --lr 0.0002 \
  --ppo-start 67108864 --ppo-anchor 0.28 --ppo-lr 0.00002 --seconds 3600
python learn.py eval --classpath cadence.jar --device cuda --model gpu2/best.bin \
  --split validation --eval-episodes 19200
python learn.py eval --classpath cadence.jar --device cuda --model gpu2/best.bin \
  --split test --eval-episodes 64000
```

In the repository, use the [learner commands](../../LEARNING.md) to check the
packaged weights on CPU. On HP, Java and PyTorch picked the same actions on
960 simulated observations and 512 random vectors. Maximum logit difference
was 0.00002289. Java rejected a corrupted copy. Median Java decision time
was 1.97 ms and p95 was 3.35 ms over 2,000 warmed-up calls on HP, excluding
terrain sampling and the landing check. The one-time load took 113 ms and
runs in the background in the client.
