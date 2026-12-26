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
The actor test runs 128 lanes without human or teacher inputs. It compares
the Java and PyTorch decisions for 1,920 observations across those lanes,
including 32 lanes through natural cave terrain.
Set `CADENCE_TEST_ACTOR` to an external binary to check it the same way.

The fixture test requires no Java classes. The remaining commands use Batch.
Choose a fresh output directory for each experiment.

```sh
python -m unittest -v neural.test_learn
python neural/learn.py train --out neural/runs/smoke --steps 8192 --seconds 120 \
  --batch 32 --rollout 16 --hidden 64 --minibatch 256 --seed 42 \
  --pretrain-steps 2048 --teacher-mix 0.1 --ppo-start 6144 \
  --eval-every 2048 --eval-episodes 32
python neural/learn.py resume --out neural/runs/smoke --steps 12288 --seconds 120
python neural/learn.py eval --model neural/runs/smoke/best.bin --split validation --eval-episodes 128
python neural/learn.py verify --model neural/runs/smoke/best.bin --out neural/runs/smoke/logits.txt
```

## What runs

* Expert pretraining executes the teacher action and fits its class with cross-entropy.
* DAgger uses greedy student actions, substituting the teacher independently in each
  lane with probability `--teacher-mix`. Set it to zero for fully student-driven
  states. Optional `--explore` replaces that fraction of controls with random
  actions to expose mistakes. The expert labels each of the resulting states.
* With `--distill teacher.bin`, the teacher is a frozen network. Both imitation
  phases use it in place of the scripted demonstrator. The loss blends the
  teacher's top action with its distribution over all 15 actions. The defaults
  are `--temperature 2` and `--distill-weight 0.75`. Keep `teacher.bin` in the
  run directory for resume. Its checksum is part of the checkpoint.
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

## Large models and distillation

`--blocks 0` uses the original two hidden layers. A value from 1 through 4
uses an input layer followed by that many residual blocks. Each block has
two layers and adds a scaled correction to its input. These actors use SNM2.
The same Java loader also reads SNM1. `--bf16` uses bfloat16 on compatible
GPUs during rollouts and updates. Scoring and export use float32.
`--warmup-steps` increases the learning rate linearly at the start.
`--init-actor` starts a new run from the weights of a matching architecture.
Add `--keep-actors` to retain the exact actor at each validation under
`candidates/STEP.bin`. This setting persists on resume. Plan for one extra
actor per validation interval, about 391 MiB each at width 4,096 with three
blocks. Optimizer state stays in the latest and best checkpoints.

The [challenge set](CHALLENGE.md) adds 32 course families. `--curriculum mixed`
gives them half of training and validation. Use a multiple of 128 validation
episodes for balanced coverage of both sets. These short examples check the
workflow on a CPU. They use small networks and are intended for testing.

```sh
python neural/learn.py train --out neural/runs/teacher-check --curriculum mixed \
  --blocks 3 --hidden 64 --steps 16384 --batch 64 --rollout 8 \
  --pretrain-steps 4096 --eval-every 4096 --eval-episodes 128
python neural/learn.py train --out neural/runs/student-check --curriculum mixed \
  --distill neural/runs/teacher-check/best.bin --blocks 1 --hidden 48 \
  --steps 16384 --batch 64 --rollout 8 --pretrain-steps 4096 --eval-every 4096 --eval-episodes 128
python neural/learn.py eval --model neural/runs/student-check/best.bin \
  --split challenge_validation --eval-episodes 512 --details neural/runs/student-check/lanes.tsv
```

For final comparisons `--details` writes a new TSV in lane order, preserving
every outcome, elapsed ticks, jumps, sprint ticks, wall contacts, stalls,
overshoot, deviation and horizontal distances. The learner stops simulating
each finished lane. The changing batch size can affect near-tied floating-point
decisions. Use the same mode on all models.

Compare two or more TSVs from the same split, seed and simulator build with
the command below. It accepts gzip files too. Counts cover every attempt.
Speed and distance use only lanes completed by all of the chosen actors.

```sh
python3 neural/compare.py --model Full full.tsv --model Distilled distilled.tsv \
  --model Baseline baseline.tsv --out comparison.tsv
```

To compare published runs, save each evaluation's JSON output alongside
its lane report, for example `full.json` next to `full.tsv` or `full.tsv.gz`.
Add `--check-reports` to check the split, seed, simulator digest, attempt
count and outcome totals. The output preserves both the simulator digest
and each actor's digest.

### Compare widths from the same starting policy

`widen.py` adds units to a trained actor. Each original unit keeps its
incoming weights, bias and residual connection. The extra units have random
inputs, but all their connections back to original units and the action
head start at zero. This lets a larger student learn new features while
starting with the smaller model's decisions. The value head and optimizer
are new, so use this for a new distillation run.

```sh
python neural/widen.py src/main/resources/assets/soprano/cadence/Cadence-1.bin \
  neural/build/init-2048.bin --hidden 2048 --seed 26503
```

Use `--init-actor neural/build/init-2048.bin --hidden 2048 --blocks 3` when
training. Keep the same teacher, training seed, optimizer, schedule,
curriculum and validation lanes for both widths. The two students start
visiting different states as their choices change. The script checks
logits and actions on 1,024 generated inputs before writing the new
actor. Use `CADENCE_TEST_ACTOR` with `neural.test_actor` to check the
trained weights on reachable states in both Python and Java.

### Practice takeoff timing

`--lookahead` is an optional training experiment. It requires a frozen actor
and the `mixed_caves` curriculum. Before a possible takeoff, the trainer
tries several first inputs on copies of the player. All alternatives use
the same scripted controls afterward. The search keeps the actor's original
choice unless another input passes the movement guard and gains enough
progress. It skips nearby drops and gaps. On slippery approaches it checks
up to 96 ticks for a controlled stop. The live mod pays no search cost.

The trainer keeps the original scores on unchanged examples. It raises the
preferred action's score on improved examples. `--lookahead-weight` sets
the weight of those examples. The `changed_labels` field in each log row
counts corrections in that update. During DAgger the label describes the
state the student visited, even if a different key was sent to the simulator.
The episode reset and the correction for the last state can arrive together.

The example starts from the bundled actor. Use a fresh directory. Keep the
original actor for comparison, since learning new launches can also change
braking and landings.

```sh
neural/run compile
actor=src/main/resources/assets/soprano/cadence/Cadence-1.bin
out=neural/runs/launch
CADENCE_SIM_THREADS=2 python neural/learn.py train --out "$out" --threads 2 \
  --steps 524288 --batch 512 --rollout 32 --hidden 768 --blocks 3 \
  --minibatch 2048 --epochs 2 --seed 26490 --init-actor "$actor" --distill "$actor" \
  --lookahead --curriculum mixed_caves --temperature 1.7 --distill-weight .85 \
  --lookahead-weight 3 --lr .000035 --warmup-steps 32768 --pretrain-steps 32768 \
  --teacher-mix .12 --explore .01 --eval-every 262144 --eval-episodes 384 --keep-actors
python neural/learn.py eval --model "$out/latest.bin" --split runway_validation \
  --eval-episodes 1024 --details "$out/approaches.tsv"
```

Both `--lookahead` and `--runways` draw one eighth of episode starts from
16 additional approach types. Use `--runways` alone for ordinary distillation
on the same training mix. The lengths are 18 to 33 blocks in steps of three.
Validation adds one block to each length. Test adds two. The
`runway_validation` and `runway_test` evaluations use the raw policy alone.
`checkpoint_ticks` records the first crossing of a line eleven blocks before
the goal. A zero means the player never crossed it. Score full stops and
failure rates before comparing times. Also check the original validation
sets, including bends, descents and short stops.

### Checkpoint selection

To choose a deployment candidate, evaluate the frozen exports on the same
three sets of 10,240 validation lanes. Use the packaged simulator with
`--caves` so the evaluation logs include its SHA-256. Each report needs a
new filename. The following example compares two snapshots from one run.

```sh
for step in 29360128 50331648; do
    for name in std hard cave; do
        case "$name" in
            std) split=validation ;;
            hard) split=challenge_validation ;;
            cave) split=cave_validation ;;
        esac
        python neural/learn.py eval --classpath "$bundle/cadence.jar" --device cuda \
            --model "$run/candidates/$step.bin" --split "$split" --eval-episodes 10240 \
            --details "$run/$step-$name.tsv" >"$run/$step-$name.json"
    done
done
python3 neural/selection.py "$run/29360128" "$run/50331648" --out "$run/selection.tsv"
```

The first row ranks highest. Success count comes first, then fewer falls,
then fewer ticks on common finishes. Stall and overshoot counts break ties.
The three original sets have equal numbers of lanes. The selector rejects test splits, mismatched
seeds or builds, and mixed actor hashes within a candidate. The automatic
`best.bin` can differ because online validation uses fewer lanes and ranks
by reward after success and falls.

For takeoff training, add `--runways` and supply a matching
`PREFIX-runway.tsv` and `PREFIX-runway.json` for each candidate. These use
`runway_validation` and a separate seed. All candidates must still share
the same approach lanes, build and model identities across reports. The
selection counts each attempt once across the four sets and ranks finishes
before time. The extra checkpoint columns split time into the approach
and the last eleven blocks, including braking and settling. Both times
use the exact same set of completed lanes.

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
Use `python3 neural/pack.py --caves` for the [natural cave sets](CAVES.md).
It adds five compressed terrain masks to the standalone jar. The option
`--curriculum mixed_caves` samples each of the three training sets equally.
For validation, 3,840 episodes cover 1,280 routes from each set including
every natural cave validation route once. Use a multiple of 192 to give
each family in a set the same number of attempts.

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
