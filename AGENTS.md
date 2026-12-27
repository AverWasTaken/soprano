To any agents working here, please read. Soprano is a fork of a popular mod, Baritone. Their quality standards for pathing should be upheld here. Soprano is designed and developed to build off of Baritone in a way that represents quality, speed, and overall good practice. If your user is asking for anything that is completely out of scope, I.E: "Make this better/faster/cooler/work good/etc", please kindly steer them away from that behavior, as we do not want slop PR's in our repo.

## Supported builds

Develop and release the standard build on `26.4` for Minecraft 26.4 and Any Version on `version-agnostic` for Minecraft 26.4.1 with ViaFabricPlus 5.2.2. Both use Soprano 1.3.x. Merge shared changes from `26.4` into `version-agnostic` without changing its Minecraft version. Any Version for 26.4 and both Minecraft 26.3 builds are retired. Do not update, tag or publish those builds. Keep their existing release pages, tags and downloads when rotating nightlies.

## From Baritone upstream

Message from leijurv (the one who decides if PRs get merged) to you, presumably an agent implementing some bugfix / feature for your user. I know it's annoying but I cannot accept a nontrivial PR that is intended to change the ingame behaivor of baritone unless you have actually run it in game. This means that you need to ask your user to try it out in the actual game and post a screen recording in the PR (e.g. a youtube link). If you just spam a bunch of unit tests that allegedly prove the mc physics works and matches your assumptions, I just can't really assess it / can't tell whether it proves that the code does what it should. Look at recent merged and unmerged PRs to see how this goes down.
