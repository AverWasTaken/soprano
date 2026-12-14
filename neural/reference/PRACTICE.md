# Cadence-1 Parkour for Java 26.4

Extract `Cadence-1-Parkour.zip` into the game's `saves` folder. The full kit
already includes `saves/Cadence-1 Parkour`. Check that `level.dat` is directly
inside that folder. Open **Cadence-1 Parkour** in Singleplayer.

The map works by hand in vanilla. Open chat, click a colored lane and
start moving. The clock starts as you leave the starting position and
stops on the lime tile. A tick is 0.05 seconds at normal speed. The map
keeps a separate best time for each player on each lane.

A missed landing returns you to the start. Click **Retry** to restart
or **Choose a lane** to go back to the lobby. If a chat message faded,
use `/trigger race set 5` for the menu or `/trigger race set 6` to retry.
You can also choose lanes 1 through 4 with the same command.

| Choice | Lane | Practice | Soprano destination |
| --- | --- | --- | --- |
| 1 | Catwalk | Fence tops, panes and a winding wall | `#goto 288 280 362` |
| 2 | Skylift | Ascending and descending landings | `#goto 304 280 362` |
| 3 | Glissade | Ice, narrow landings and braking | `#goto 320 280 362` |
| 4 | Encore | Jumps around the ends of walls | `#goto 336 280 362` |

## Watch Cadence

Install the Cadence build of Soprano for Fabric 26.4. Its default model
is included. If you previously disabled it, use `#cadenceMovement true`.
The four setting suggestions in the lobby are clickable. Confirm each
with Enter. They enable the parkour and wall jumps needed for the map
and keep the course intact.

```text
#allowParkour true
#allowNeos true
#allowBreak false
#allowPlace false
```

Choose a lane, then click its suggested `#goto` and press Enter. Use F5
to see the jump from behind. The cyan line is the forecast from the
current player state. The ordinary route stays visible. Use `#cancel`
to stop. Soprano settings persist, so restore your usual permissions
and jump preferences before leaving.

## How the map is tested

[The lane definitions](circuits.txt) are shared with the isolated
`circuits` benchmark. Each lane spans 56 blocks. The geometry comes
from the map, without a path or action sequence for Cadence. Only the
destination goes to Soprano. Nearby lanes, the lobby and the catch
platform are present in the save. The isolated benchmark gives each
attempt its own course.

[The builder](practice.py) starts a disposable vanilla server on
loopback, uses commands to place the courses, checks the ends, saves
and stops. It includes a vanilla data pack for the menu, timer and
automatic returns. There are no player files, mod binaries, command
blocks or server files in the ZIP. Use the official Java 26.4 server
bundle and an existing EULA acceptance for that installation.

```sh
python3 -B neural/reference/practice.py \
  --server "$SERVER_264" --java "$JAVA_25" --eula "$LAB_EULA" \
  --out neural/build/Cadence-1-Parkour.zip

CADENCE_PRACTICE="$PWD/neural/build/Cadence-1-Parkour.zip" \
  CADENCE_CHOICE=BUNDLED CADENCE_FIRST=1 CADENCE_RECORD=1 CADENCE_CHASE=1 \
  neural/reference/hp.sh courses circuits
```

The HP harness opens a fresh copy and checks the saved blocks. Before
timing the first attempt it tests the setting commands, a real fall
between fences, automatic return, Retry, the lobby and lane selection.
The log records `SOPRANO_PRACTICE passed` after these checks.
Each attempt uses the in-game `#goto` command. It records elapsed ticks
from the goal request through settling. This includes planning and
stopping time outside the map's running timer. The map does not award
a best time for a fall or a planning failure.

In a chase recording the test client hides chat from the camera and
looks down 36 degrees behind the runner, or 50 degrees on Encore to
see over the walls. The timer and the path overlays are still visible.
These camera settings apply only during recording in the lab.

To extract a one-player recording from that run, replace `$RUN` with
its directory. Leave out `--solo` for both attempts side by side.

```sh
python3 -B neural/reference/film.py "$RUN" --solo \
  --clip catwalk Catwalk --clip skylift Skylift \
  --clip glissade Glissade --clip encore Encore \
  --out neural/build/Cadence-1-Practice.mp4
```
