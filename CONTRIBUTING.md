# Contributing

Bug reports, ideas and pull requests are all welcome.

## Branches

Target `26.4` for standard builds and `version-agnostic` for changes specific to Any Version. Both use the Minecraft 26.4 client. The `26.3` branch and the 26.3-based Any Version builds are deprecated and receive no updates.

## Building and testing

You need the JDK in `java_version` in `gradle.properties` (21 on `1.21.4`, 25 on `26.3` and `26.4`), same as [the CI workflow](.github/workflows/gradle_build.yml).

```
./gradlew build            # everything, jars end up in dist/
./gradlew test             # unit tests
./gradlew :fabric:runClient  # dev client with Soprano loaded
```

On Windows use `gradlew` instead of `./gradlew`.

## Code style

- Comments are `//` lines. They're short, lowercase, a little silly, and about the why. Don't restate the code. Numbers from profiling are great ("this was worth 15% by itself, i was not expecting that").
- No javadoc outside `src/api`. The api module is javadoc'd and built with `-Xwerror`, so a broken javadoc comment there fails the build. Everything else isn't.
- Don't touch `baritone.api` signatures lightly. Mods built on Baritone's API have to keep working.
- Commit subjects are imperative and capitalized, with no prefixes: "Speed up the A* bookkeeping", not "perf: speed up". Put the why in the body.

## License headers

For new, independently licensed Soprano code, use `SPDX-License-Identifier: LicenseRef-MITNC-1.0` in a source comment and include [LICENSE-MITNC](LICENSE-MITNC) with copies. See the [license scope](README.md#license). Keep existing third-party notices intact.

Files that came from Baritone keep their existing "This file is part of Baritone" header. New files that form part of the LGPL-covered mod use this header.

```java
/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */
```

Files that get contributed back upstream keep the Baritone header, so syncing with upstream stays clean.

## New movements

A new movement should come with a pure, unit-testable sim where that makes sense. Keep the physics (how far a jump goes, where a sprint run up lands) in plain Java that doesn't need a running game, and test it in `src/test`. It's much easier to tune a jump against a test than by watching a bot fall off things. If the movement has a setting, it should be off by default until it has had a good beating.

## Pull requests

Say what it does, why it's safe, and what you actually ran. Numbers help for performance work, along with how you measured them. Keep the line `<!-- No UwU's or OwO's allowed -->` from the template.

## Releasing

For maintainers.

1. Bump `mod_version` in `gradle.properties` and commit it on the version branch.
2. Tag the commit as `soprano-v<version>`. Minecraft 26.4 uses the 1.3.x line. Use `soprano-v1.3.0` for the standard build and `soprano-v1.3.0-anyversion` for Any Version. The 1.1.x line is retired.
3. Push the tag with `git push origin <tag>`.

The [release workflow](.github/workflows/release.yml) reads the Minecraft version and JDK from `gradle.properties` and the Soprano version from the tag. Only stable standard 26.4 builds get marked Latest. Any Version ships as a Fabric pre-release. Include the release notes in `release-notes/<version>.md`.

Don't change the release title format or the jar names. The in-game updater finds a player's release by the `(26.4)` or `(base 26.4)` at the end of the title plus the `-anyversion` tag suffix, and picks the jar by its `soprano-<api|unoptimized>-<loader>-<version>.jar` name. Change either and every installed copy stops seeing updates. A release made by hand needs the same title, and its jars have to come from a build with `-Prelease_version`, because the updater refuses a jar that doesn't carry its own version and Minecraft version.

If a release goes wrong, delete the release and the tag on GitHub, fix it, and push the tag again.

### Nightlies

A nightly is a build that's out early and allowed to be buggy. Players on a stable build only ever get stable updates, players on a nightly only get newer nightlies, and the title screen card offers a small "Switch to nightly" / "Switch to stable" button when they're up to date. Which track a player is on comes from the version of the jar they run, there is no setting.

- Use `soprano-v<next stable>-nightly.<N>`, for example `soprano-v1.3.0-nightly.1`, and `soprano-v1.3.0-nightly.1-anyversion` for the version-agnostic build. `-anyversion` always goes last, the workflow strips it off the end. N starts at 1 and counts up per stable version.
- Build nightlies from `26.4` and `version-agnostic`. Merge `26.4` into `version-agnostic` before tagging Any Version. Keep the last 26.3 releases and tags for both builds in the archive.
- No `mod_version` bump needed, the jars get their version from the tag.
- Keep one nightly per Minecraft client version and build type. When replacing a nightly, keep its tag.
- The workflow makes them pre-releases, never Latest, puts a "Nightly build. Expect bugs." line at the top of the notes. Discord announcements are posted separately by the Soprano-Helper bot, the workflow doesn't post anything.
- Players stay on their track until they press the switch button. Once the stable `1.1.7` is out, the `1.1.7` nightlies count as older than it: nightly players see "Switch to stable" (and no newer nightly), and stable players aren't offered a nightly again until `1.1.8-nightly.1`.
- "Switch to stable" only goes to stables that carry their own version (1.1.7 and up on 26.3, 1.3.0 and up on 26.4, see `OLDEST_SWITCHABLE_STABLE` in `ReleasePicker`). Older ones can't be installed by the updater.
