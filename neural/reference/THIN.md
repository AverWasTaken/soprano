# Thin blocks in the 26.4 movement lab

The opt-in local recorder appends 20 trials (622 ticks) to the original scripts.
The `thin=true` header tells `Verify` to require all 20. A capture without this
marker checks the original scripts only and gives no evidence for thin blocks.

| Grid material | Reference block | Collision height | Post width | Arm width |
| --- | --- | --- | --- | --- |
| `FENCE` | Oak fence | 1.5 | 4/16 | 4/16 |
| `WALL` | Cobblestone wall | 1.5 | 8/16 | 6/16 |
| `PANE` | Glass pane | 1 | 2/16 | 2/16 |

`GridWorld.put` needs only the material. The grid derives connections from
adjacent cells. An open straight wall uses the narrower arm width throughout.
The recorder places the whole layout before asking Minecraft to resolve its
connections. Each trial starts with a fresh player.

The `thin-fence-*`, `thin-wall-*` and `thin-pane-*` scripts cover straight
walks, edge sneaking, jumps between posts, sideways landings, turns and side
impacts. Two additional fence scripts exercise a half-block step onto an arm
joined to stone and a jump into the upper half of an isolated fence.
