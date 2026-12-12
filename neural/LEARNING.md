# Training Cadence-1

Run from the repository root with Python 3.11 or newer, NumPy, PyTorch and the
compiled Java 17 or newer Batch server. The tested CPU package versions are in
`neural/requirements.txt`. For GPU runs use a CUDA build of PyTorch and pass
`--device cuda` to train, resume and eval. The default uses one CPU thread.
The Java classpath defaults to `neural/build/classes` relative to this script.
Override it with `--classpath`. Use `neural/run compile` before training locally.
Set `CADENCE_SIM_THREADS` to parallelize the Java lanes for large GPU batches.
The default is one. The same seed generates the same frames at any thread count.

To check the bundled actor, run `neural/run compile` followed by
`python -B -m unittest -v neural.test_actor neural.test_learn`.
The actor test runs 64 lanes without human or teacher inputs. It compares
the Java and PyTorch decisions for 960 observations across those lanes.

The fixture test requires no Java classes. The remaining commands use Batch.
Choose a fresh output directory for each experiment.

```sh
python -m unittest -v neural.test_learn
python neural/learn.py train --out neural/runs/smoke --steps 8192 --seconds 120 \
  --batch 32 --rollout 16 --hidden 64 --minibatch 256 --seed 42 \
  --pretrain-steps 2048 --teacher-mix 0.1 --ppo-start 6144 \
  --eval-every 2048 --eval-episodes 32
python neural/learn.py resume --out neural/runs/smoke --steps 12288 --seconds 120
python neural/learn.py eval --model neural/runs/smoke/best.bin --split test --eval-episodes 128
python neural/learn.py verify --model neural/runs/smoke/best.bin --out neural/runs/smoke/logits.txt
```

## What runs

* Expert pretraining executes the teacher action and fits its class with cross-entropy.
* DAgger uses greedy student actions, substituting the teacher independently in each
  lane with probability `--teacher-mix`. Set it to zero for fully student-driven
  states. Optional `--explore` replaces that fraction of controls with random
  actions to expose mistakes. Each update still trains on the expert labels.
* Optional PPO starts at `--ppo-start` total transitions. It samples the policy
  without a teacher and trains a shared value head. Every terminal code cuts off
  both bootstrapping and advantage accumulation across the reset. Set `--ppo-lr`
  for a lower learning rate and `--ppo-anchor` for a KL penalty relative to a
  frozen copy of the actor at the start of PPO. The copy is checkpointed.
* `--steps` is the cumulative target, rounded down to a whole batch. Phase boundaries
  and `--eval-every` round up to whole batches. Each update uses at most
  `--rollout` ticks per lane. See `train --help` for all options.

Training closes its JVM before validation at each interval, phase change and
target. Validation and test use separate fixed splits and seeds, run greedy actions
without a teacher, and score the first episode of every lane. Results belong to the
course before the auto-reset. The best snapshot wins on validation success, then
fewer falls, then higher mean return. Use `eval --min-success 0.9` for an example
gate that exits with status 1 below 90%. Keep the test split for final comparisons.
Evaluations above 2,000 episodes use consecutive groups of lane IDs with the
same seed. Multiples of 64 give each course equal representation.

Evaluation also records up to 32 failing lane IDs under `failures`. Replay
one with `neural/run replay "$model" auto neural/build/miss.json 123 test`.
Use the recorded lane number and split, and the same weights and curriculum.
The runner infers the course type from the lane. An evaluation of the raw
policy excludes the live controller's safety checks and recovery.

## Portable training

`python3 neural/pack.py` creates `neural/build/cadence.tar` from a clean Java
compilation and an explicit list of sources. It includes only `cadence.jar`,
`learn.py` and `SHA256SUMS`. In the unpacked directory, run `sha256sum -c SHA256SUMS`
and `java -cp cadence.jar baritone.pathing.neural.SafetyCheck`. Use
`python learn.py train --classpath cadence.jar` with the training arguments.
The default package excludes the game, recordings, client mod and credentials.

## Logs and recovery

Each run writes `progress.jsonl` and echoes the same JSON lines to stdout. Each row
has `step`, `phase`, `loss`, `sps`, `elapsed`, `env_seed` and `best_step`.
`sps` counts training transitions per wall second since launch or resume,
including simulator startup, I/O, learning and validation. Validation adds
`split`, `episodes`, `success` (fraction), `falls`, `timeouts`, `off_course`,
`return_mean`, `length_mean` (ticks) and `by_course`.

Keep the run directory together. `latest.pt` and `best.pt` contain the training
configuration, schema, model, Adam state, PyTorch CPU and active CUDA RNG states,
transition count, next training seed and best score. Their `.bin` files contain
only the actor with SHA-256. The verify command reads one such binary and writes
one line per deterministic sample, observation floats followed by PyTorch logits.

Resume loads `latest.pt` and removes progress rows newer than the checkpoint.
Each checkpoint ends the live episodes. The next segment always resets with
`(initial_seed + step) mod 2^63`. Resuming at a scheduled boundary uses the same
sequence as continuing on the same setup. Stopping between boundaries introduces
an extra reset. Changing devices or library versions can change results.

SIGINT, SIGTERM and `--seconds` request a stop after the current update or
validation tick. A partial evaluation cannot replace the best model. A run
stopped before its first validation may have only `latest.*`. The wall limit is
per invocation and assumes the simulator responds. Allow time for checkpoint
writes and use an independent cutoff for rented hardware.
