# Cadence 1.5 movement checks

These are local Fabric 26.4 experiments. The movement JAR uses the existing
12 bundled models. The [clutch experiment](../../CLUTCHES.md) runs in a
separate test client and has its own weights.

## Reading the paired runs

The comparison uses the enabled trial from each of two packaged builds.
The prior build was called Cadence 3 during development. Both trials use
the same course, camera start and inventory. Course lengths include the
approach, goal braking and settling. Each row represents one run.

* `cruise_ticks` counts samples from one block past the start to 2.5 blocks
  before the goal along the course. `no_sprint` and `contact_ticks` count
  ticks in that interval with sprint off or a horizontal collision.
* `landings` counts airborne-to-ground transitions in the same interval,
  including run-up hops. `no_sprint_landings` counts those where the player
  landed without sprint.
* `view_changed` counts end-of-tick yaw or pitch differences over 0.01
  degrees relative to the starting camera across the entire attempt.
  The camera is sampled with free look on. Clicks can still turn the view
  briefly inside a tick.

Cadence checks the landing surface and the distance needed to stop before
carrying sprint. It still brakes for a short landing or a goal. A wall
climb with a bucket or a vertical stack can still involve contact and
time without sprint. These courses don't measure performance on every
possible layout or server.

## Reproduce

In the disposable lab checkout, set `CADENCE_JAR` to the absolute path
of each JAR and use `CADENCE_RECORD=1 CADENCE_LINE=0`. Run the Survival
courses under the normal lab lock. The full list for the new build was

```sh
neural/reference/hp.sh courses bucketdrop,bucketdrift,stairrun,gapcarry,stepdiag,brusharc,brushback,bucket3,gapup,gapbrake,tightvine,bridge,stepplace,stack4,streamrise,nosprint
```

The [paired metrics](comparison.tsv) include courses common to the two
recordings. SHA-256 of the tested JARs

* Prior build `a2bd0220f00ffa2072a9e0b53cd1b5511a14bed5d6cdf032a4f321994f651a5f`
* Cadence 1.5 `8927842595935155046b9ecc5c73e4fc72e004dc2e2dc39540b4cd4128451b34`
