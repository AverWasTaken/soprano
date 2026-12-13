# Cadence-1 in Minecraft Java 26.4

The earlier films show the default model in the packaged Fabric jar from
`0c2929c9e`. The [attempts](courses.tsv) include the stock controls and the
SHA-256 digests of both full recordings. The lab captured its own Xvfb
window at 20 fps. It used the rear camera and hid chat for these runs.
The edits align the two starts by the recorder clock and freeze each view
after its finish. A tick at normal speed takes 50 ms.

## Races with sprint jumping enabled

[Watch all ten races](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/sprint-jumps.mp4).
The [recording data](sprint.tsv) include every attempt, total and moving
ticks, sprint jumps, side contacts and the greatest route deviation.
Soprano is on the left and Cadence-1 Distilled on the right. Both have
`sprintJumping` enabled and Fast Mode off. The player starts from rest.
The recording aligns the two starts and holds the last frame of the
first finisher until the other side finishes.

On the flat run both sprint jumped seven times and spent 95 ticks moving.
Soprano finished one tick earlier. On Wide Lane, Cadence went 12.01 blocks
from the planned route, sprint jumped 11 times to Soprano’s 13 and
finished in 169 ticks to Soprano’s 230. In the cave turn, Cadence made
eight sprint jumps. Soprano jumped once without sprinting. Cadence saved
19 ticks there. Two routes produced no path for Soprano.

We selected these examples during development. See the broader
[controlled comparison](../jumping/comparison.tsv) before drawing
conclusions about speed. The recordings below predate that control
and generally leave standard Soprano’s sprint jumping at its default.

## Earlier recordings

The red line shows the original route. Cyan shows the current forecast.
On Wide Lane, Cadence cut straight over the ridges. It moved as far as
12.01 blocks from the route. On Terraces it held sprint and jumped all
four drops. The two players finished seven of the same courses. The
bundled model took 908 ticks on those courses and stock took 1,106.
The two missing stock routes count as failures and have no time comparison.
These examples were selected during development. The main benchmark uses
separate runs without a recording camera.

| Start | Course | Stock ticks | Cadence ticks |
| --- | --- | ---: | ---: |
| 0:00.00 | Around the hill | 187 | 159 |
| 0:10.85 | Over the ridges | 255 | 169 |
| 0:25.10 | Uphill past the shoulder | 152 | 132 |
| 0:34.20 | Four terraces | 200 | 164 |
| 0:45.70 | Eight rises | 133 | 129 |
| 0:53.90 | Under a low ceiling | 91 | 86 |
| 1:00.00 | Narrow cave turn | 88 | 69 |
| 1:05.95 | Fences, walls and panes | No path | 80 |
| 1:11.50 | Around the wall | No path | 83 |

## Practice world

The second film follows Cadence through the four 56-block lanes in the
[playable save](../../reference/PRACTICE.md). The lab clock includes
planning and settling. The map clock starts when the player moves
and ends at the finish tile. The client also exercised the fall reset,
retry and lobby before the recorded attempts.

| Start | Lane | Stock result | Cadence ticks |
| --- | --- | --- | ---: |
| 0:00.00 | Catwalk | No path | 274 |
| 0:15.20 | Skylift | Fall | 296 |
| 0:31.55 | Glissade | Fall | 254 |
| 0:45.80 | Encore | Fall | 282 |

Across these four lanes Cadence supplied all 829 active movement inputs.
It made 17 clean ascents with zero side contacts. None of those inputs
came from safety recovery. All attempts here used the same starting order,
with Cadence first.

## Reproduce on HP

Use the [course harness](../../reference/COURSES.md) with the built jar
and the practice map. Run one game at a time from the worktree root.

```bash
export CADENCE_JAR="$PWD/neural/build/Soprano-Cadence-1-26.4.jar"
export CADENCE_CHOICE=BUNDLED CADENCE_CHASE=1 CADENCE_RECORD=1 CADENCE_FIRST=1
neural/reference/hp.sh courses eastbank,widelane,rightgrade,terraces,eightup,steproof,bendroof,postmix,railneo
races=$(cat neural/build/game/latest)
python3 -B neural/reference/film.py "$races" \
    --clip eastbank "Around the hill" \
    --clip widelane "A wider line across the ridges" \
    --clip rightgrade "Uphill past the shoulder" \
    --clip terraces "Sprint jumps down four terraces" \
    --clip eightup "Eight rises in a row" \
    --clip steproof "Under a low ceiling" \
    --clip bendroof "Turn and jump in a narrow cave" \
    --clip postmix "Fences, walls and panes" \
    --clip railneo "Around the wall" \
    --out races.mp4

CADENCE_PRACTICE="$PWD/neural/build/Cadence-1-Parkour.zip" neural/reference/hp.sh courses circuits
practice=$(cat neural/build/game/latest)
python3 -B neural/reference/film.py "$practice" --solo \
    --clip catwalk Catwalk --clip skylift Skylift --clip glissade Glissade --clip encore Encore \
    --out circuits.mp4
```

| Artifact | SHA-256 |
| --- | --- |
| Soprano-Cadence-1-26.4.jar | `ee36ca3e3c9d0298edd7314fe22265a7547f5db946c5fc364205b9acff15f40b` |
| Cadence-1-Parkour.zip | `74f0eb035dcf0ea7e392479ac1e82528a51b671b063581ba0cb7f19417498302` |
| Cadence-1-Races.mp4 | `c30ac5e8f36b18b7882046920eb4c69708277f7406c0d39354176b19e107e6e9` |
| Cadence-1-Circuits.mp4 | `e13cc02a26f6bae9d69e1a2810d8113f5d4c75140ca454f7eee5bbcc4793094f` |
