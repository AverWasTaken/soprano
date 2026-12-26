---
language:
- en
tags:
- minecraft
- soprano
- navigation
- imitation-learning
- knowledge-distillation
- reinforcement-learning
- game-ai
- cpu
inference: false
---

# Cadence-1

**A movement model for Soprano on Minecraft Java 26.4.** Give Soprano a destination. Cadence reads the ground ahead, decides where to take off and steers the player through the landing. It can leave the planned line by up to 15 blocks to carry speed over a hill, cut a corner or find a better approach.

[**Get Soprano**](https://soprano.jusjcb.xyz/#download) · [Watch ten races](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/sprint-jumps.mp4) · [Choose a model](#choose-a-model) · [Installation](#installation)

## One hill, two ways across

[![Two Minecraft players racing. Stock Soprano runs around a series of ridges on the left. Cadence-1 takes a direct line over them on the right. Both can sprint jump.](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/ridge-race.webp)](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/ridge-race.mp4)

**Watch the red path on the right.** It turns left at the first ridge. The cyan arrow keeps going. Cadence took a line 12 blocks away from the plan and arrived **3.05 seconds earlier** at 20 ticks per second, with two fewer sprint jumps.

| Recorded route | Soprano | Cadence-1 Distilled | Sprint jumps, Soprano / Cadence |
|:--|--:|--:|--:|
| [Wide ridges](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/ridge-race.mp4) | 230 ticks | **169 ticks** | 13 / 11 |
| Narrow cave turn | 88 ticks | **69 ticks** | 0 / 8 |
| Eight steps up | 134 ticks | **129 ticks** | 11 / 4 |
| [Flat sprint](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/examples/flat.mp4) | **108 ticks** | 109 ticks | 7 / 7 |
| Four terraces down | **163 ticks** | 164 ticks | 11 / 11 |

These are selected runs on a real 26.4 client and server. Both players had sprint jumping enabled and Fast Mode off. The clock starts when Soprano receives the goal and ends after the player stops. On flat ground, both spent exactly 95 ticks moving to the goal. The full recording includes two courses where the original planner could not find a path. Those have no head-to-head time.

## Choose a model

**Start with Distilled.** The 26.4 mod includes it. You can play offline with no extra downloads, GPU or Python installation. All variants make decisions locally on the CPU.

| Model | Good for | Walking parameters | CPU time¹ | Weights |
|:--|:--|--:|--:|--:|
| **Distilled** · included | Everyday use, laptops and busy modpacks | 3.90M | 3.4 ms | [15 MiB](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/Cadence-1-Distilled.bin?download=true) |
| **Takeoff** | Trying different jump timing at a similar cost | 3.90M | 3.4 ms | [15 MiB](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/Cadence-1-Takeoff.bin?download=true) |
| **Medium** | Comparing a wider student on a fast desktop | 26.13M | 16.1 ms | [100 MiB](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/Cadence-1-Medium.bin?download=true) |
| **Full** | Evaluating the original teacher | 102.59M | 36.2 ms | [391 MiB](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/Cadence-1-Full.bin?download=true) |
| **Takeoff-Full** | Evaluating the teacher trained to compare takeoffs | 102.59M | 35.8 ms | [391 MiB](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/Cadence-1-Takeoff-Full.bin?download=true) |
| **Baseline** | Reproducing the earlier model’s behavior | 5.15M | 4.0 ms | [20 MiB](https://huggingface.co/SopranoMC/Cadence-1/resolve/main/Cadence-1-Baseline.bin?download=true) |

¹ 95th percentile of measured network inference on a Core i3-13100TE with 16 GiB RAM. We measured calls that ran inference across 221 real-game routes per model. All six finished every route in that set. Full saved 26 ticks in total compared with Distilled across those 221 runs. Minecraft has 50 ms for a whole tick, so either teacher can cause stutter. Try Distilled again if the game slows down.

## Installation

1. Install the **26.4 Fabric** build of [Soprano](https://soprano.jusjcb.xyz/#download) with Cadence-1, starting with **1.3.0-nightly.6**. Keep one Soprano jar in your profile’s `mods` folder.
2. To use an optional model, close Minecraft and download **one** file from the table. Create `baritone/cadence` inside that profile’s game folder. Keep the filename unchanged.
3. For example, Medium should be at `baritone/cadence/Cadence-1-Medium.bin`. Launch Minecraft and open the model picker on the title screen. You can also type `#cadenceModel medium` in game.
4. Try a normal `#goto` route. The cyan arrow shows the next predicted movement. Use `#cadenceModel bundled` to return to Distilled, `#cadencePreview false` to hide the arrow, or `#cadenceMovement false` to return to the standard executor.

[Check file hashes](https://huggingface.co/SopranoMC/Cadence-1/blob/main/SHA256SUMS) · [Machine-readable file list](https://huggingface.co/SopranoMC/Cadence-1/blob/main/models.json)

## What happens on each tick

Soprano chooses a goal and finds a route with A*. The walking model reads **448 inputs** describing the player, surrounding geometry and route. It scores **15 movement choices**. Five shared networks help with takeoff, short or slippery approaches, corners, route choice and jumps around walls. The controller simulates movement before applying the controls, checks the landing and updates its forecast from the player's actual position on the next tick.

The exported files use Soprano’s **SNM1 / SNM2** binary format. Each contains the walking network and a checksum. Soprano supplies the shared networks and the simulator. The files load directly through the Java runtime.

### How it learned

Full trained on 96 procedural course families, then on natural cave terrain. Distilled learned which actions Full preferred and the scores it assigned to other choices. Takeoff-Full compared alternative first moves in simulation. Medium and Takeoff learned from that second teacher.

The movement lab compared **29,629 client ticks** across **314** scripted trials with the simulator. A separate live check matched **9,849** predictions against the next tick in the game. The physics checks cover the recorded inputs and conditions. They do not establish perfect play or parity with human runners.

### Limits

- A* still needs a viable route. Soprano handles block placement, mining and other interactions. The controller can hand back unsupported movement, including deep swimming and travel in the Nether.
- Parkour needs `#allowParkour true`. Wall jumps also need `#allowNeos true`. Existing safety limits and server rules still apply.
- Moving entities, changing terrain and server corrections can interrupt a jump. The large models may miss a tick deadline even on a fast machine.
- The benchmarks cover specific routes. Caves, short drops and icy landings can still cause hesitation or contact with a block.

[Source and training notes](https://github.com/AverWasTaken/soprano/tree/26.4/neural) · [Report a problem](https://github.com/AverWasTaken/soprano/issues)
