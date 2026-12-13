# First ice model

This experiment preceded the braking turns. It trained only on
slippery approaches and landings, including jump chains. The validation
runs use the earlier set of controls. The model is kept as a control
for the comparison with [the first braking turns](../backstep/README.md).

## Training and selection

[Training](train.tsv) used 44,800 generated maps across 14 families and
131,176 jump decisions. The simulator tried all 256 inputs at each state.
131,122 states had at least one safe action. In chains the actual landing
velocity became the next approach. During training the generator sometimes
chose a safe alternative to expose the model to more of those states.

The 384-wide network has two residual blocks and 714,880 parameters.
It trained locally for [52 epochs](progress.jsonl).
[Epoch 44](selected.json) had a safe first choice on 97.66% of 8,202
solvable states on the validation trajectories. At least one of its top
three choices worked on 99.84%. The [Java check](verify.txt) matched
the first choice from PyTorch on all 128 sampled observations. Maximum
absolute score difference was 0.0000134. The [SHA-256](model.sha256)
identifies this archived model. The current mod uses
[Flight Approach](../README.md).

Here each policy executes its own decisions. Later decisions can see
different positions and speeds. A refusal counts as an incomplete map.
All three orders test the same physical constraints.

| Validation order | Finished out of 2,800 | First choice safe | Checks on finished jumps | Falls | Side contacts |
| --- | ---: | ---: | ---: | ---: | ---: |
| [Flight Ice](glide-val.tsv) | 2,798 | 8,013 / 8,202 | 8,448 | 0 | 0 |
| [General Flight](base-val.tsv) | 2,798 | 6,055 / 8,202 | 17,802 | 0 | 0 |
| [Fixed order](fixed-val.tsv) | 2,795 | 16 / 8,199 | 79,593 | 0 | 0 |
