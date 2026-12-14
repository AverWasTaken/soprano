# Clearing a stair from a cramped start

A very short run at a stair can be awkward. Jump too soon and the player
hits the beam overhead. Hold sprint and the player's feet catch the
step. Cadence can now change that approach after every immediate
takeoff has been ruled out.

The [walking model](../../../student/README.md) ranks inputs and the
[jump model](../README.md) ranks ways to launch. The simulator tries up to
six distinct walking inputs, including releasing sprint or braking. It
tests the best 128 launch options after a single stride. If that fails,
it tries the best 32 for each pair of strides. The rankings come from the
same player observation. The controller checks the player's speed, turn
and position again after each step.

The setup is only available on solid ground before a full rise. It
cannot walk off a ledge, cross a gap, or commit to a blocked landing.
Any collision during the approach rules out that sequence. A valid plan
also has to work with the actual mouse turn and leave room to stop.

## Minecraft 26.4

The four [reference captures](../../../../reference/RISERS.md) repeat
the **same 9,216 covered starts** from the earlier jump tests.
The check includes initial velocity, position and effect, then compares
the keys, contact flags, position and velocity through landing and
braking. A decline means the player stayed put. The table counts it even
if the live controller could take another approach on the next tick.

Every one of the 8,727 earlier successful jumps replayed unchanged.
The extra inputs let the player clear **331 more starts**.
All 9,058 jumps the controller took landed cleanly. It declined
158. See the [per-geometry results](paired.tsv).

| Condition | Starts | Earlier | One extra step | Two extra steps | New | Declined |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| HUNGRY | 1,536 | 1,480 | 10 | 0 | 1,490 | 46 |
| JUMP I | 1,536 | 1,217 | 221 | 31 | 1,469 | 67 |
| JUMP II | 1,536 | 1,504 | 15 | 0 | 1,519 | 17 |
| NORMAL | 1,536 | 1,521 | 2 | 0 | 1,523 | 13 |
| SLOWNESS | 1,536 | 1,525 | 0 | 0 | 1,525 | 11 |
| SPEED II | 1,536 | 1,480 | 52 | 0 | 1,532 | 4 |
| all | 9,216 | 8,727 | 300 | 31 | 9,058 | 158 |

### Full trips in the game

The [eight pairs](minecraft.tsv) include short and long treads, a low
roof, changes in speed, disabled sprint and two jump boosts. Ticks
include the whole trip. Active ticks exclude waiting and settling.
Contact counts include any horizontal collision.

| Version | Driver | Finished | Ticks | Contacts | Clean climbs | Cadence inputs / active |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Earlier | Cadence | 8 / 8 | 886 | 12 | 40 / 44 | 774 / 774 |
| Earlier | Soprano | 8 / 8 | 1,048 | 111 | 13 / 44 | — |
| With steps | Cadence | 8 / 8 | 880 | 4 | 44 / 44 | 763 / 763 |
| With steps | Soprano | 8 / 8 | 1,048 | 111 | 13 / 44 | — |

Under a low roof with Jump Boost I, the earlier controller hit four
of six risers. The snapshot cleared all six. With sprint disabled it
jumped before the first step, missed it and brushed the wall for four
ticks on the way down. It then climbed all six steps. That first jump
gained no height, so the wall touches count as contacts without counting
as a climb. One decision on the first course took 81 ms, including 7 ms
of inference. The 95th percentile was 5.30 ms.

## Repeat on independent simulator maps

The [matched results](held-paired.tsv) include every family. The table
shows families with a change and the total. Mouse trials repeat the same
maps with up to a degree of look error and yaw rounded in 0.15-degree
increments. In both runs every
previously completed map still finished. All jumps taken landed without
a wall contact or fall. A declined jump ends that simulator attempt.

| Maps | Starts | Earlier | With steps | Earlier with mouse | Steps with mouse |
| --- | ---: | ---: | ---: | ---: | ---: |
| rush | 32,768 | 32,174 | 32,197 | 32,146 | 32,170 |
| climbs | 5,000 | 4,974 | 4,982 | 4,972 | 4,981 |
| covered | 32,768 | 32,093 | 32,436 | 32,087 | 32,431 |
| standard | 22,000 | 21,968 | 21,976 | 21,968 | 21,976 |
| ALL | 208,744 | 207,163 | 207,545 | 207,080 | 207,465 |

## Reproduce

Run from the project root. The game captures include the bundled
Distilled walking network. A different walking network can change the
stride it recommends.

```sh
base=src/main/resources/assets/soprano/cadence/Cadence-1
p=neural/results/parkour/approach
sha256sum -c "$p/setup/actors.sha256"
neural/run verify --setup "$base-Approach.bin" "$base.bin" "$p"/setup/*.tsv.gz
python3 -B neural/reference/approaches.py --setup "$p/setup" --previous "$p" | cmp - "$p/setup/paired.tsv"
bash neural/check-approach.sh neural/build/check-before
WALKING_MODEL="$base.bin" bash neural/check-approach.sh neural/build/check-after
python3 -B neural/reference/strides.py neural/build/check-before neural/build/check-after | cmp - "$p/setup/held-paired.tsv"
```
