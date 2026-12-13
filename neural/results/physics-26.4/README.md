# Cadence-1 against the connected player in Java 26.4

The lab recorded predictions before the local player moved on a vanilla
server. Every movement input sent by Cadence had exactly one prediction
and a matching player tick. This includes actions approved by the safety
check, ongoing jumps and emergency landings. It excludes ticks with no
Cadence command. All four runs used the bundled networks from `0c2929c9e`
and the same unoptimized Fabric jar. The probe reads named classes before
obfuscation. Separate game runs measure speed in the public API jar.

The [next-tick predictions](predictions.tsv.gz) matched the client on
**9,849 of 9,849** inputs. The largest recorded position and velocity
errors were zero. Movement keys, sprint, grounded state and detected
takeoff tick agreed throughout. The free-look camera can face a different
direction from the movement input. The table retains that difference
in `yaw_error`. See the [per-course counts and game jar digest](summary.tsv).

| Sample | Courses | Inputs | Takeoffs |
| --- | ---: | ---: | ---: |
| One-block descents | 12 | 1,295 | 66 |
| Detours, narrow landings, wall jumps and ice | 25 | 2,239 | 151 |
| Built tracks, modifiers and caves | 37 | 3,630 | 214 |
| Stepped terrain, cave turns and covered stairs | 28 | 2,685 | 188 |

The instrumented player finished all 102 courses. These cases include
development tracks and a deliberate midair handoff. Success here does
not mean that the model controlled every tick or that the simulator
matches Minecraft in untested conditions. The [independent scripted
check](../../README.md#reproduce-the-checks) also compares entire
trajectories without refreshing player state at every step.

## How far ahead the cyan arrow predicts

The [preview measurements](preview.tsv) compare the points actually
sent to the renderer with the player's later position. A turn, brake
or new jump can change the plan on the next tick. Shorter projections
stop early. A horizon only counts when the recording has a later
position to compare with. The final column counts predictions within
a quarter block in three dimensions.

| Ticks ahead | Later position recorded | Forecast reached that far | Within 0.25 blocks |
| ---: | ---: | ---: | ---: |
| 1 | 9,849 | 9,849 | 9,849 |
| 4 | 9,849 | 9,506 | 8,472 |
| 8 | 9,849 | 8,767 | 6,159 |
| 12 | 9,848 | 7,770 | 4,124 |
| 16 | 9,527 | 6,547 | 2,709 |
| 20 | 9,127 | 5,422 | 1,848 |
| 24 | 8,727 | 4,599 | 1,321 |

## Repeat the test

Use the [HP client probe](../../reference/COURSES.md#check-an-input-against-the-connected-player).
Run each selection separately with these environment variables.

```sh
export CADENCE_CHOICE=BUNDLED CADENCE_COMMANDS=1 CADENCE_FIRST=1 CADENCE_FORECAST=1
export CADENCE_JAR="$PWD/dist/soprano-unoptimized-fabric-1.3.0.jar"
```

| Batch | Argument to `neural/reference/hp.sh courses` |
| --- | --- |
| slopes | `loneledge,earlydrop,terraces,descenders,dropspeed,droplift,dropcross,droptight,droproof,dropstop,dropwalk,dropturn` |
| turns | `eastbank,widelane,stepnear,fourup,eightup,stepdiag,postrun,postmix,postsnake,skyhook,slabridge,highrail,highglass,loft,curb,needle,needlepair,neosnake,backtoback,railneo,crystal,floe,bluetop,reedbed,encore` |
| core | `all` |
| climbs | `bendleft,bendright,bendroof,bendwalk,bendspeed,bendboost,bendslow,bendfirst,shelfleft,shelfright,shelfspeed,shelfwalk,rightgrade,leftgrade,twinrise,treeline,highpass,downbank,downcut,lowpass,beamshort,beamspeed,beamslow,beamwalk,beamlift,beamrun,beamhigh,beamwide` |

A failed stock attempt can make the launcher exit with status 1. Keep
the complete pairs. Check for a passed scenario in the run summary,
then compare the trace for that batch before starting the next run.

```sh
run=$(cat neural/build/game/latest)
python3 -B neural/reference/forecast.py "$run" --strict --out "$run/checked"
```

The combined files prepend a `batch` column to the three outputs for
each run. The first row of each batch summary contains the total, so
exclude rows marked `all` when summing individual courses.
