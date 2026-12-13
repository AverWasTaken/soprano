# Ground surfaces in the 26.4 movement lab

The recorder appends 20 `ground-*` trials (830 ticks). The `ground=true`
header requires the original 280 trials. The later [ice rise tests](RISERS.md)
bring this total to 298 when `turns=true` is present and 314 with
`strafe=true`. A capture with only `thin=true` checks the earlier 260
and provides no evidence for these surfaces.

| Grid material | Client block | Collision height |
| --- | --- | --- |
| `DIRT_PATH` | Dirt path | 15/16 |
| `FARMLAND` | Farmland, any moisture | 15/16 |
| `CARPET` | White wool carpet | 1/16 |
| `SNOW_1` through `SNOW_8` | Snow with a fixed layer count | (layers − 1) / 8 |

The dirt path, farmland and carpet trials cross a border with stone,
jump a two-block gap and sneak to an edge. The dirt path and farmland
trials also step up 9/16 onto a bottom slab. Farmland stays fixed in the
client trial. A live server can turn it into dirt when a player lands on it.

One snow layer has no collision. Five layers allow a normal step. The
six-, seven- and eight-layer trials run into the snow before jumping.
At eight layers the support face is full, so an adjoining fence extends
an arm even though the player stands at 7/8. Powder snow is separate.
