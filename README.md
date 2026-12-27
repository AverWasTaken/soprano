<div align="center">

<img width="160" height="160" alt="Soprano" src="https://github.com/user-attachments/assets/38c4de7c-deb9-4d52-8d5e-261255312d73" />

# Soprano

**The Minecraft pathfinding bot [Baritone](https://github.com/cabaletta/baritone), with extra movement tech and [AltoClef](https://github.com/gaucho-matrero/altoclef) built in.**

[![Launcher release](https://img.shields.io/github/v/release/AverWasTaken/soprano?filter=launcher-v*&style=flat-square&label=launcher)](https://github.com/AverWasTaken/soprano/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/AverWasTaken/soprano/gradle_build.yml?branch=26.4&style=flat-square&label=build)](https://github.com/AverWasTaken/soprano/actions/workflows/gradle_build.yml)
[![Mod license](https://img.shields.io/badge/mod-LGPL--3.0-blue?style=flat-square)](LICENSE)
[![Standalone Soprano code license](https://img.shields.io/badge/standalone%20code-MITNC--1.0-blue?style=flat-square)](#license)

<a href="https://github.com/AverWasTaken/soprano/releases/latest/download/SopranoLauncher.exe"><img alt="Download Soprano Launcher for Windows" src="https://img.shields.io/badge/Download-Windows%20launcher-0071e3?style=for-the-badge"></a>
<a href="https://github.com/AverWasTaken/soprano/#install"><img alt="Choose a build" src="https://img.shields.io/badge/Download-Soprano-2ea44f?style=for-the-badge&logo=github&logoColor=white"></a>
<a href="https://discord.gg/ccjQaGSSkT"><img alt="Join the Discord" src="https://img.shields.io/badge/Discord-join%20the%20server-5865F2?style=for-the-badge&logo=discord&logoColor=white"></a>

[Install](#install) · [Quick start](#quick-start) · [What's new](CHANGES.md) · [Usage](USAGE.md) · [Features](FEATURES.md) · [Building](SETUP.md) · [Contributing](CONTRIBUTING.md)

</div>

<img width="1040" height="680" alt="get-dark CnjDq7rR_ZULPW5" src="https://github.com/user-attachments/assets/bd1b83fd-c8cf-470e-919e-086383108e33" />


---

> [!IMPORTANT]
> Soprano is a drop-in replacement for Baritone. Don't install both.

### Cadence 1.5 for Minecraft 26.4

[Cadence-1](https://soprano.jusjcb.xyz/models/cadence-1) controls sprints,
jumps, turns and braking. The 26.4 Fabric nightly includes Distilled and
turns it on by default. Set a goal with `#goto`. The red path shows the
planned route and the cyan arrow shows where Cadence expects to go next.

Cadence 1.5 simulates sprint jumps ahead of time on dry ground. Use `#set cadenceFlow false` to turn off the new planner. The optional `autoClutch` and `cadenceInteractions` settings are off by default.

Choose **Movement model** on the title screen to switch between installed
models. [Optional downloads and the model guide](https://huggingface.co/SopranoMC/Cadence-1)
cover the larger models. Use `#cadenceMovement false` to return to standard
Soprano movement or `#cadencePreview false` to hide the arrow.

The [movement lab](neural/README.md) includes the offline simulator,
[real-game measurements](neural/results/README.md), replays and training code.

## Install

### Easiest way on Windows

On Windows 10 or 11 with Minecraft Java Edition and the official Minecraft Launcher, [download SopranoLauncher.exe](https://github.com/AverWasTaken/soprano/releases/latest/download/SopranoLauncher.exe). There's nothing to unzip. Open it and follow the tutorial to set up Fabric, install Soprano and keep it up to date.

The launcher isn't digitally signed, so Windows SmartScreen may show a warning. [Read about the warning and check your download](https://github.com/AverWasTaken/soprano/releases/latest) before running it.

### Install the jars manually

Use the jars below on Mac or Linux, with other launchers such as Prism or Modrinth, or if you prefer to install Soprano yourself.

**Minecraft 26.3 is deprecated.** Both the standard and Any Version builds for 26.3 have stopped receiving updates. Existing downloads are [archived below](#minecraft-263-archive).

Use Minecraft **26.4** for standard Soprano or **26.4.1** for [Any Version](https://github.com/AverWasTaken/soprano/tree/version-agnostic). Both require Fabric Loader 0.20.1 or newer and Java 25. Any Version includes ViaFabricPlus 5.2.2 so you can choose an older server version on the Multiplayer screen.

**Moving Any Version from 26.4 to 26.4.1?** Set up a 26.4.1 Fabric profile, remove the old Any Version jar and install the new one. The updater can't switch Minecraft versions. [Any Version downloads for 26.4](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.3.0-nightly.17-anyversion) remain available in the archive and will no longer receive updates.

| Minecraft | Latest Soprano | Loaders | Download |
|:--|:--|:--|:--|
| 1.21.11 | 1.2.0 | Fabric, Forge, NeoForge | [Soprano v1.2.0](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.2.0) |
| 1.21.4 (2b2t) | 1.0.3 | Fabric, Forge, NeoForge | [Soprano v1.0.3](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.0.3) |

**Nightly builds** get new features and fixes first. They can be buggy and aren't confirmed stable releases.

| Minecraft | Latest nightly | Loaders | Download |
|:--|:--|:--|:--|
| 26.4 | 1.3.0-nightly.17 | Fabric | [Soprano v1.3.0-nightly.17](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.3.0-nightly.17) |
| Any Version (26.4.1) | 1.3.0-nightly.18 | Fabric | [Soprano v1.3.0-nightly.18 Any Version](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.3.0-nightly.18-anyversion) |
| 26.2 | 1.4.0-nightly.2 | Fabric | [Soprano v1.4.0-nightly.2](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.4.0-nightly.2) |

<details>
<summary><b>The version I want isn't here</b></summary>
<br>

Join our [Discord](https://discord.gg/ccjQaGSSkT) and put a request in the `version-request` channel!

</details>

1. Open the release for your Minecraft version.
2. Download the jar for your loader and drop it in your `mods` folder, replacing Baritone if you had it.
3. In game, try `#goto 1000 500`, then `#stop`.

<details>
<summary><b>Which jar do I want?</b></summary>
<br>

Most people want the `api` jar.

| Jar | What it is |
|:--|:--|
| `soprano-api-<loader>-<version>.jar` | **The one you want.** Everything outside `baritone.api` is obfuscated, so other mods can still use the API. |
| `soprano-unoptimized-fabric-<version>.jar` | Fabric only. Nothing is obfuscated. Use it when reporting a bug, the stack traces are readable. |

</details>

<details>
<summary><b>Updating</b></summary>
<br>

From 1.1.7-nightly.1 on, Soprano updates itself. A card in the top left of the title screen tells you when a new version is out. Press Update and it swaps in when you close the game. 1.1.6 and older don't have this, so the first one goes in by hand.

On a stable build you only get stable updates, on a nightly you only get newer nightlies. When you're up to date, a small button on the card switches you between nightly and stable (switching to stable needs 1.1.7 or newer to be out).

Don't want it? `#set checkForUpdates false`.

</details>

> [!NOTE]
> Build instructions for [standard Soprano (26.4)](https://github.com/AverWasTaken/soprano/tree/26.4) and [Any Version (26.4.1)](https://github.com/AverWasTaken/soprano/tree/version-agnostic) are in [SETUP.md](SETUP.md).

### Minecraft 26.3 archive

| Build | Final stable | Final nightly |
|:--|:--|:--|
| Standard | [1.1.7](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.1.7) | [1.1.8-nightly.9](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.1.8-nightly.9) |
| Any Version | [1.1.7](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.1.7-anyversion) | [1.1.8-nightly.9](https://github.com/AverWasTaken/soprano/releases/tag/soprano-v1.1.8-nightly.9-anyversion) |

## Quick start

Press **Right Shift** in a world to open Soprano. Choose **Get** for items or **Go to** to preview a route before you move. The bottom bar has **Pause**, **Resume** and **Stop**. Open **History** to see recent results and repeat a task.

To use a local coding agent, open [AI Mode](USAGE.md#ai-mode), choose **Start AI Mode** and copy the private setup prompt into Codex or Claude Code on the same PC. Keep the prompt private. It gives your agent control of Soprano for this game session.

Commands start with `#`.

```
#goto 1000 500
#mine diamond_ore
#get iron_pickaxe
#set allowNeos true
#stop
```

`#help` lists every command, and it's clickable. [USAGE.md](USAGE.md) covers commands, settings and common problems.

## Using the API

Soprano ships Baritone's API as it was, so existing integrations keep working. See [Baritone's javadocs](https://baritone.leijurv.com/) for the API, and [Settings.java](src/api/java/baritone/api/Settings.java) for the new settings.

```java
BaritoneAPI.getSettings().allowSprint.value = true;
BaritoneAPI.getSettings().allowNeos.value = true;
BaritoneAPI.getProvider().getPrimaryBaritone().getCustomGoalProcess().setGoalAndPath(new GoalXZ(10000, 20000));
```

Anything outside `baritone.api` isn't supported for outside use.

## Bugs and contributing

Found something broken? [Open an issue](https://github.com/AverWasTaken/soprano/issues) and include your `latest.log`, your Minecraft version and the output of `#modified`. Questions are welcome in the [Discord](https://discord.gg/ccjQaGSSkT).

To change code, read [CONTRIBUTING.md](CONTRIBUTING.md). Some of the work done here has been sent back to Baritone as pull requests. Bugs that also happen in plain Baritone are worth reporting [upstream](https://github.com/cabaletta/baritone/issues) too.

## Credits

Soprano is Baritone, made by [cabaletta](https://github.com/cabaletta), [leijurv](https://github.com/leijurv), Brady and all of [Baritone's contributors](https://github.com/cabaletta/baritone/graphs/contributors). Without their years of work there's nothing to fork. The pathfinder, the API, the commands and most of the movement code are theirs.

The built-in AltoClef is [AltoClef](https://github.com/gaucho-matrero/altoclef) by gaucho-matrero and Adris Jautakas, using MarvionKirito's 1.21 fork. It's MIT licensed, see [LICENSE-AltoClef](LICENSE-AltoClef).

`#branchmine` is adapted from `BranchMiningTask` in [Hackerokuz's AltoClef fork](https://github.com/Hackerokuz/altoclef/tree/LegitMineFeature) (`LegitMineFeature` branch). That fork carries the same MIT license and copyright as AltoClef, so [LICENSE-AltoClef](LICENSE-AltoClef) covers it.

## License

All original Soprano code that AverWasTaken owns and can license independently is licensed under the [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE-MITNC). This includes the [GUI prototype and its tools](gui-mock/) and the standalone Python and shell scripts in [the Cadence lab](neural/). MITNC excludes Anthropic and the other parties defined in section 2.

Baritone, modifications to Baritone and the combined mod remain under the [LGPL-3.0](LICENSE). MITNC places no additional restrictions on that code or on rights already granted under the LGPL. File-specific license notices take precedence. Third-party code and assets retain their own licenses, including [AltoClef](LICENSE-AltoClef) and [Inter](LICENSE-Inter).

## Star history

<a href="https://star-history.com/#AverWasTaken/soprano&Date">
  <img alt="Star history" src="https://api.star-history.com/svg?repos=AverWasTaken/soprano&type=Date" width="600">
</a>
