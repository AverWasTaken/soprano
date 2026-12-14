# First braking turns

At a close step on ice, forward and backward keys can both carry the
player's feet into the face of the block. These validation trials
measured what changed as the simulator gained different jump inputs.
All rows use the same 4,096 starts, seed 3308867. These trials guided
development. They measure which jumps the checker could find, with
fallback through the rest of the available inputs.

| Available controls | Clean jumps |
| --- | ---: |
| [Straight takeoffs](initial.tsv) | 2,493 |
| [Reverse sprint impulse](reverse.tsv) | 3,832 |
| [Reverse or oblique impulse](oblique.tsv) | 3,968 |
| [Added strafe and inward landing on solid steps](after-brake-0.tsv) | 4,096 |

With the last change a dry step can also be recovered using a short
strafe. On 16,384 dry starts with seed 8425843, the fixed action order
went from [14,434](before-dry-0.tsv) safe approaches to
[16,192](after-dry-0.tsv). The same final stop check applied in both cases.
The main [Approach model](../README.md) trains with the last set of controls.

## Retraining before the strafe change

The earlier 714,880-parameter network was trained for [52 epochs](progress.jsonl)
on [44,800 ice maps](train.tsv) and [16,384 rushed entries](train-rush.tsv).
[Epoch 49](selected.json) won on validation. The [export log](verify.log)
records top-choice agreement on all 128 Java samples. The
[model checksum](model.sha256) identifies that earlier network.

On an independent set of 8,192 rushed entries, seed 1479271, the
[first ice model](test-base-brake.tsv) and [retrained network](test-fit-brake.tsv)
both finished 7,958 times. The network change increased first-choice
success from 5,675 to 7,944 on those finishes and reduced checks from
16,579 to 7,974. [Turning noise](test-mouse-brake.tsv) left 7,956 finishes.
[Both](test-base-ice.tsv) [models](test-fit-ice.tsv) finished 14,000 of
14,000 maps on the broader ice set, seed 8098781. These results informed
the next round of input design.
