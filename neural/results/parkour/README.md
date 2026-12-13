# Cadence-1 Flight

Flight selects the launch and air controls for one landing. Its 64 inputs
describe the player's velocity and movement attributes, effective jump
power, landing, exit direction, supporting surfaces and eight cross-sections
of the approach. The 256 outputs rank eight approaches, four takeoff
inputs and eight ways to steer in the air. The network can delay, coast,
brake or jump without a sprint impulse. A separate simulator checks the
predicted path, contact, landing and the slide to a stop with the keys up.
It rejects a bad prediction and tries the next one. At runtime the client
checks the remaining jump again after each new measurement and aim update.

[Flight Approach](approach/README.md) handles close steps, uphill tunnel
turns, low staircases and jumps starting or ending on ice. Its 3,790,336
parameters rank controls for the current ceiling and run-up. The results below
use the original general network. Subsequent checks use the same
weights with updated landing and fall checks.

## Learning

The simulator generated [264,000 maps](train.tsv) in 22 families. Examples
include glass panes, wall posts, mixed fence landings, turns, interrupted
runways, stairs, low beams and raised targets. These are original procedural
courses. The learner had no access to creator maps, game saves or the
Minecraft benchmark courses. It scored all 256 choices on each of
1,514,646 jump states. Of these, 1,511,802 had a valid label. Training
sometimes continued from a safe lower-ranked landing to expose the next
decision to small errors. See [the label generator](../../headless/baritone/pathing/neural/FlightLab.java).

Two residual networks trained independently on a RunPod A40, each for
52 passes through the usable labels. Selection maximized the fraction
of solvable [validation states](val.tsv) with a safe first choice, using
top-three coverage and regret to break ties. The larger model won and
is built into the mod alongside the walking actor. Both learned models
use the same physical checks.

| Flight model | Parameters | Selected epoch | Safe first choice on 62,914 solvable validation states | Validation maps finished |
| --- | ---: | ---: | ---: | ---: |
| [1024 wide](flight1024-selected.json) | 6,626,560 | 50 | 99.32% | [8,728 / 8,800](val-flight1024.tsv) |
| [512 wide](flight512-selected.json) | 1,740,544 | 51 | 99.21% | [8,727 / 8,800](val-flight512.tsv) |
| Fixed order | 0 | — | — | [8,624 / 8,800](val-fixed.tsv) |

The model exports matched PyTorch's top choice on all 128 samples per
model. The maximum absolute score error was 0.000023 for both
[1024](flight1024-verify.txt) and [512](flight512-verify.txt). See the
[export hashes](models.sha256) and the [larger](flight1024-progress.jsonl)
and [smaller](flight512-progress.jsonl) learning logs.

## Original independent test

Seed 9957089 supplied 1,000 new maps per family. These are closed-loop
simulator results. The model's own landing velocity starts the next jump.
The audit recomputes each remaining flight from every tick of its execution.

| Order used for trying jumps | Whole maps finished | No safe continuation | Completed jumps | Side contacts | Falls |
| --- | ---: | ---: | ---: | ---: | ---: |
| [1024 wide](test-flight1024.tsv) | 21,829 | 171 | 126,066 | 0 | 0 |
| [512 wide](test-flight512.tsv) | 21,826 | 174 | 126,063 | 0 | 0 |
| [Fixed order](test-fixed.tsv) | 21,544 | 456 | 125,013 | 0 | 0 |

A refusal counts as an unfinished map. It does not mean the map is
impossible. The fixed order tests the same actions in numeric order
without using the network. Its checks are much more numerous. Fixed
order is a simulator control, separate from stock Soprano in Minecraft.
The toughest family for the selected model was POST_SWITCH with
933 of 1,000 finishes. The individual family tables retain all failures.

## Checks after the first training run

In the same 22,000-map test with revised fall checks the
[general network](before-approach/flight1024.tsv) cleared all 1,000
POST_SWITCH routes. It completed 21,896 maps and 126,411 jumps, without
a fall or side contact. Of its 104 refusals, 100 came on the initial
approach. The [compact model](before-approach/flight512.tsv) completed
21,893 maps and the [fixed order](before-approach/fixed.tsv) completed
21,611. The general network reached [21,898](before-approach/mouse.tsv)
with a perturbed camera. These runs preceded the close-step strafe.

A separate test covers eight downhill families with 1,000 maps each,
seed 8251079. The [general model](downhill/flight1024.tsv) finished 7,999,
the [compact one](downhill/flight512.tsv) 7,997 and the
[fixed order](downhill/fixed.tsv) 7,998. With [camera
perturbations](downhill/mouse.tsv) the general model finished 7,996.
All four orders recorded zero falls and zero side contacts. Set
`-Dflight.descents=true` for this set and `-Dflight.mouse=.15` to add
up to one degree of look offset and round each turn to a 0.15° increment.
The real controller uses a copy of the active mouse processor.

## Reproduce the initial training

Use a Python environment with [the pinned packages](../../requirements.txt)
and JDK 17 or newer. The commands below assume eight available simulator
threads and CUDA with bfloat16 support. For a small local check, run
`neural/run flight check` and `python3 -B -m unittest neural.test_specialists`
after compiling the headless classes with `neural/run compile`.

```sh
python3 neural/pack.py --flight --out neural/build/flight.tar
mkdir neural/build/flight-run
cd neural/build/flight-run
tar xf ../flight.tar
sha256sum -c SHA256SUMS
lab=baritone.pathing.neural.FlightLab
java -Dflight.audit=true -cp cadence.jar "$lab" sample val 8113027 11000 8
java -Dflight.explore=true -cp cadence.jar "$lab" sample train 7344013 264000 8
for w in 1024 512; do
  python3 flight.py train --train train --val val --out "flight$w" --device cuda \
    --width "$w" --blocks 3 --batch 4096 --lr 0.00065 --epochs 52 --seconds 1800 --bf16
  python3 flight.py verify "flight$w/best.bin" val "flight$w/reference.txt"
  java -cp cadence.jar "$lab" verify "flight$w/best.bin" "flight$w/reference.txt"
  java -cp cadence.jar "$lab" eval "flight$w/best.bin" 8113027 8800 6
  java -Dflight.audit=true -cp cadence.jar "$lab" eval "flight$w/best.bin" 9957089 22000 8
done
java -Dflight.audit=true -cp cadence.jar "$lab" eval fixed 9957089 22000 8
```

A CPU run can omit `--device cuda --bf16`. A restart can use `--resume`
with the same data, width, depth and schedule. GPU arithmetic can differ
between machines. Exact reference measurements above use the archived
exports. Inference in the mod uses ordinary Java float operations.
