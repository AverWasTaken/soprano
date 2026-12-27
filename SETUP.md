# Installation

Download the jar for your Minecraft version and loader from the [releases page](https://github.com/AverWasTaken/soprano/releases) and put it in your `mods` folder. Remove Baritone first because it shares classes with Soprano. Install only one Soprano jar.

Standard Soprano requires Minecraft **26.4**. Any Version requires Minecraft **26.4.1**. Both use Fabric Loader 0.20.1 or newer and Java 25. Any Version includes ViaFabricPlus 5.2.2. Choose the server version on the Multiplayer screen.

If you're moving Any Version from 26.4, set up a 26.4.1 Fabric profile, remove the old jar and install the new one. The in-game updater can't switch Minecraft versions. Any Version for 26.4 and both builds for 26.3 are archived and receive no updates.

To build from source, use `26.4` for standard Soprano or `version-agnostic` for Any Version.

Once it's installed, see [the usage page](USAGE.md).

## Which jar

Every release has three flavors:

- **api**: only the code outside `baritone.api` is obfuscated. This is the one most people want, and the one to use if another mod has a Baritone integration.
- **standalone**: everything is obfuscated. Other mods can't use the API, but you get a bit of extra performance.
- **unoptimized**: nothing is obfuscated. Use it when you're reporting a bug, so the stack traces are readable.

And each flavor comes for:

- **Fabric / Forge / NeoForge**: loads as a normal mod with that loader. The Fabric build may or may not work on Quilt.
- **No loader** (`tweaker`): loads as a launchwrapper tweaker against vanilla Minecraft using a custom `version.json`. You probably don't want this one.

The jars are named `soprano-<flavor>-<loader>-<version>.jar`. Mod ids and the `baritone` settings folder keep their old names on purpose, so mods and configs that expect Baritone don't notice the swap.

# Building it yourself

Clone the repo, and check out the branch for the Minecraft version you want (one branch per version).

## Java

You need the right Java version for the Minecraft version you're building. [Download Java here](https://adoptium.net/) and check what you're using with `java -version`. Minecraft 26.4.1, 26.4 and 26.3 require Java 25. Minecraft 1.21.4 requires Java 21. `java_version` in `gradle.properties` on a branch says which Java that branch wants.

## Command line

On Windows use `gradlew`, on Mac and Linux use `./gradlew`.

`./gradlew build` builds everything, and the finished jars end up in the `dist` directory at the root of the repo, along with `checksums.txt`. There are also mapping files in `dist` if you need to read an obfuscated stack trace.

To start a dev client with Soprano loaded, use `./gradlew :fabric:runClient`. Tests are `./gradlew test`.

## IntelliJ

- Open the project in IntelliJ as a Gradle project
- Refresh the Gradle project (or, to be safe, just restart IntelliJ)

## GitHub Actions

Pushes and pull requests run [the CI workflow](.github/workflows/gradle_build.yml) and upload the jars as a build artifact. If you fork the repo and enable actions, you can push a commit to your fork and have GitHub build it for you.
