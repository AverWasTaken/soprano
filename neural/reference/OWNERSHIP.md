# Real client input and climb report

Run from the worktree root with completed HP pairs. Use a fresh output
directory outside the runs. This reads the existing TSVs and Gradle trace.

```sh
r=neural/build/game/runs
python3 -B neural/reference/ownership.py --out neural/build/ownership \
  earlier="$r/20261212-193421-952c880fa" earlier="$r/20261212-200508-058409f71" \
  current="$r/20261212-201558-058409f71" current="$r/20261212-201215-058409f71"
```

`LABEL=RUN` overrides `--variant NAME`. Plain directories default to the
recorded jar hash prefix or `no-jar-hash`. Label different source builds
explicitly, even if the commit suffix matches. The report splits by label,
recorded jar hash, model and Fast Mode. It does not verify artifacts or seeds.

`courses.tsv` has one row per attempt. `summary.tsv` pools attempts by
group and overall for each mode. `summary.txt` shows both outcomes and
Cadence-on measurements. Blank fields and `?` mean unavailable or undefined.

- **Ownership** counts ticks after sample zero with W, A, S, D or Jump,
  including blocked ticks. Sneak alone and passive motion do not count.
  The command at player tick t owns the input at t+1. Owned ticks combine
  direct policy actions, committed FLIGHT inputs and lowercase recovery
  actions. An unmatched active tick is unowned. An unusable trace gives
  unknown ownership. Missing keys or zero active ticks leave the rate blank.
- **Gains** are off minus on in client ticks, positive when Cadence finishes
  sooner. Both mode rows show the same paired gain. Travel excludes planning
  and settling. Only pairs with two successful finishes count for gains.
  Requested cancellation on `cancelgap` and failures such as `no_path` stay
  in the outcomes. Compare variants on matching courses and seeds.
- **Contacts** count horizontal collision ticks. Major excludes minor flags.
  Each jump ends at first ground contact. `jump_dy` sums signed landing minus
  takeoff heights. A higher landing counts as an ascent. Climb contacts count
  only airborne ticks before first reaching that height, including takeoff.
  Clean ascents have none, even minor. This cannot identify the hit block.
  Unfinished jumps and missing collision columns give no clean-landing credit.
- **Timing** uses nearest-rank milliseconds across raw latency rows, including
  warm-up and possible JIT outliers. Actor excludes zero-cost preselected
  inputs (`actor_zero`). Control includes every timing row. Profiling and
  issued actions can differ. Over-50 counts use a strict 50 ms threshold.
