# Soprano Launcher

Soprano Launcher installs and updates [Soprano](https://soprano.jusjcb.xyz) for Minecraft Java Edition on Windows 10 and 11 and on Linux. It supports Fabric only.

**[Download SopranoLauncher.exe](https://github.com/AverWasTaken/soprano/releases/latest/download/SopranoLauncher.exe)** from the [latest release](https://github.com/AverWasTaken/soprano/releases/latest). There's nothing to install or unzip.

Version 1.0.0 isn't digitally signed, so Windows SmartScreen may say **Windows protected your PC**. Only download the file from this project's GitHub releases. [Read about the warnings and how to check the file](https://github.com/AverWasTaken/soprano/releases/latest) before running it.

### Linux

Linux builds come with every release after 1.0.0. Download `SopranoLauncher-linux-x86_64` from the [latest release](https://github.com/AverWasTaken/soprano/releases/latest), put it in a folder you can write to so it can update itself, and run it.

```sh
chmod +x SopranoLauncher-linux-x86_64
./SopranoLauncher-linux-x86_64
```

You need a 64-bit Intel or AMD PC, glibc 2.35 or newer (Ubuntu 22.04, Debian 12 or later) and WebKitGTK 4.1. If the launcher doesn't start, install WebKitGTK first.

- Ubuntu and Debian: `sudo apt install libwebkit2gtk-4.1-0`
- Fedora: `sudo dnf install webkit2gtk4.1`
- Arch: `sudo pacman -S webkit2gtk-4.1`

Soprano Launcher works with the official Minecraft Launcher, installed as a package or as the [Flatpak](https://flathub.org/apps/com.mojang.Minecraft). If you have opened both, it uses the package. For Prism Launcher or the Modrinth App, [download the jars instead](https://github.com/AverWasTaken/soprano#install).

## Play with Soprano

The first time you open Soprano Launcher, a four-step tutorial walks you through setup. Click **Skip tutorial** to go straight to the main window. If you close the app partway through, the tutorial starts again next time. To see it later, open **Settings** and click **Show tutorial again**.

1. Open the official Minecraft Launcher and sign in there. Soprano Launcher never asks for your Minecraft login.
2. Close the Minecraft Launcher and open Soprano Launcher.
3. Pick how you want to play. In the tutorial, click **Next**. Click **Install** if Soprano isn't installed yet.
   - Leave **Play solo or with friends** selected for singleplayer or a server that uses the Minecraft version shown there.
   - If your server runs a different version, choose **Join a server on another version**. This installs **Any Version**. In the game, open **Multiplayer** and pick the version your server uses. You can play singleplayer with Any Version too.
   - If you need a specific older Minecraft version, open **Older versions**. Retired versions no longer get updates. Select either of the two main choices to switch back.
4. Finish the tutorial if it's open, then click **Play**. Soprano Launcher installs Fabric Loader for your version, adds a profile to the official Minecraft Launcher and opens it.
5. In the Minecraft Launcher, choose the profile shown in Soprano Launcher, such as **Soprano 26.4** or **Soprano Any Version**, and click **Play** again.

If the Minecraft Launcher is already open and Soprano needs to add its profile, click **Restart Minecraft Launcher**. Soprano closes and reopens the Minecraft Launcher for you. This can take up to 10 seconds. A running game stays open.

Once you're in a world, press **Right Shift** to open Soprano. Choose **Get** to gather items or **Go to** to walk somewhere. You can also type `#goto 1000 500` in chat to walk to those coordinates and `#stop` to stop the bot.

## Stable or Nightly

Choose a release above **What's new** in the main window. **Stable** gets more testing before release. **Nightly** gets changes earlier and may have bugs.

The highlighted choice shows what the launcher will download. If there's no stable release for your Minecraft version yet, the launcher uses Nightly. Leave **Switch to Stable automatically when it comes out** checked to move to Stable as soon as it's available. Clear it to stay on Nightly. If only Stable is available, you can choose **Use Nightly when it's available**.

To go back to an older stable release, choose **Stable**, click **Use stable release** and confirm the replacement. Soprano Launcher keeps a backup of the file it replaces.

## Updates

Soprano Launcher checks for updates when you open it and every 30 minutes while it's open. Checks stop when you close it. Click **Check for updates** to check at any time.

**Auto-update** is on by default. It updates the Soprano mod after each check and before you play. With it off, click **Update** to install a new build or **Play** to keep using your current one. If Minecraft is using the file, close the game to finish the update.

Soprano Launcher also updates itself. With **Auto-update** on, it installs launcher updates in the background. Click **Restart** to use the new version. With **Auto-update** off, click **Update and restart**. In either case, the Soprano Launcher window closes and reopens automatically. If the update fails, click **Download page** to get the new version from GitHub.

## Files on your PC

Soprano Launcher downloads Soprano from [GitHub Releases](https://github.com/AverWasTaken/soprano/releases). Before installing a file, it checks that the file's SHA-256 checksum matches the one GitHub lists.

- The first Minecraft version you set up uses `.minecraft\mods` unless that folder already contains mods for a different Minecraft version. In that case, Soprano uses `.minecraft\soprano\<version>\mods` instead. Other versions use `.minecraft\soprano\<version>\mods`. Worlds and settings stay in `.minecraft`.
- Select a version and click **Open mods folder** to see its mods. If you choose a different game folder in **Settings**, that version's profile uses everything in it, including mods, worlds and settings. Click **Reset folder** to go back to the default.
- Soprano and Baritone can't run together. Installing Soprano replaces Baritone if it's in that mods folder.
- The launcher keeps the last two jars it replaced for each version in `%LOCALAPPDATA%\xyz.jusjcb.soprano-launcher\backups`, or `~/.local/share/xyz.jusjcb.soprano-launcher/backups` on Linux.

On Linux, `.minecraft` is `~/.minecraft`, or `~/.var/app/com.mojang.Minecraft/.minecraft` for the Flatpak. The Flatpak can't see most other folders, so if you choose a different game folder, pick one inside that `.minecraft`.

## Build on Windows

Install Rust and the Microsoft C++ build tools for MSVC. From the project folder, run the core tests and build the launcher.

```powershell
cargo test
cargo build --release -p soprano-launcher
```

The executable is `target\release\SopranoLauncher.exe`. The window uses Microsoft Edge WebView2 Runtime.

## Build on Linux

Install Rust, a C compiler and the WebKitGTK 4.1 development files (`libwebkit2gtk-4.1-dev` on Ubuntu and Debian, `webkit2gtk4.1-devel` on Fedora, `webkit2gtk-4.1` on Arch).

```sh
cargo test
cargo test -p soprano-launcher
cargo build --release -p soprano-launcher
```

The program is `target/release/SopranoLauncher`. To try it without touching your real `.minecraft`, set `SOPRANO_MINECRAFT_DIR` and `SOPRANO_LAUNCHER_DATA` to other folders.

## License

LGPL-3.0
