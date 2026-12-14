# Challenge courses

The challenge set adds 32 dry movement problems. It uses the same observations,
keys, collision rules, rewards and success criteria as the original set. The
course ID travels in the batch metadata and never enters the player's inputs.

| Split | Course IDs | Selection in Batch | Evaluation seed |
| --- | --- | --- | --- |
| `train` | 0–63 | Random | |
| `challenge_train` | 64–95 | Random | |
| `mixed` | 0–95 | Choose a set with equal probability, then a random family | |
| `validation` | 0–63 | Lane modulo 64 | 372091 |
| `challenge_validation` | 64–95 | 64 plus lane modulo 32 | 372091 |
| `test` | 0–63 | Lane modulo 64 | 842653 |
| `challenge_test` | 64–95 | 64 plus lane modulo 32 | 842653 |

Each split has its own random stream. The distance from start to finish along
the Z axis is 22, 25, 28 or 31 blocks in challenge training. Validation adds
one block and test adds two. The suggested route can be longer through turns.
Use multiples of 32 episodes for an even challenge evaluation. Reserve the test
sets for final comparisons.

## What varies

- **64–71** combine diagonal cave passages with uneven grades, low arches,
  half steps, stairs, slippery slopes, Soul Speed and exposed ridges.
- **72–79** alternate gate locations and depths. Some gaps in the walls are
  one block wide. Others have honey, ice, raised thresholds or a trench.
  A pillar can leave a better route on the other side.
- **80–87** use four turns on different terrain. Walls, rocks, bare drops and
  open space change where cutting across a turn saves time. The ice finish
  ends at an exposed edge.
- **88–95** pair jumps with changes in surface, clearance, landing height
  or alignment. Recovery starts in a shallow ditch or partway through a fall
  into it. Later misses on this course also leave room to jump back out.

The starts vary in position, sideways motion, approach speed and loadout.
The guide shows a supported route. Diagonals have space on both sides, and
long edges indicate running jumps. A route can be physically clear even when
the teacher fails to follow it.

## Reproduce a validation run

From the worktree root, these commands run the teacher in the standalone lab.
Replace `teacher` with an exported actor path to evaluate that actor.

```sh
neural/run eval teacher 20 challenge_validation
neural/run replay teacher auto neural/build/lane65.json 65 challenge_validation
neural/run guard teacher 5 challenge_validation
```

The evaluation count is per family. Its first failure lane can be passed
directly to `replay`. The optional final number overrides the seed in both
commands. Use the same seed and split when replaying a run.

```sh
neural/run eval teacher 20 challenge_validation all 280409
neural/run replay teacher auto neural/build/alternate.json 65 challenge_validation 280409
```

For reproducible per-family reports, Lab always enumerates the selected set.
For example, challenge lane 65 selects ID 65 in round three. Lab can inspect
training layouts this way too. Batch samples fresh random families on training
resets, so a training lane alone cannot identify a particular training episode.

`python3 -B -m unittest neural.test_environment` after `neural/run compile`
checks the stream, lane mapping, replay and route geometry. The geometry pass
checks support, headroom, diagonal shoulders and takeoffs independently of the
teacher. It does not simulate a successful solution to every layout.
