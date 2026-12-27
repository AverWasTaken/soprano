# UI contract

The UI is static files in `ui/` (no bundler, no framework, no network). Rust owns all state.
The UI draws whatever state it is given and sends commands back. It never works anything out from versions itself.

## Talking to Rust

`withGlobalTauri` is on:

- `window.__TAURI__.core.invoke(name, args)` returns a promise. It rejects with `{ code, detail }` (see Errors).
- `window.__TAURI__.event.listen('state', e => render(e.payload))` fires with a full `State` after every change.
- Call `invoke('get_state')` once at startup, after subscribing.

When `window.__TAURI__` is missing (a plain browser), `ui/mock.js` provides the same thing with fake data so every
state can be seen. Pick a scenario with `?mock=<name>`. `mock.js` never loads real data and does nothing inside Tauri.

## State

```ts
type State = {
  launcherVersion: string          // "0.1.0"
  phase: 'checking' | 'idle' | 'downloading' | 'installing' | 'launching'
  progress: { done: number, total: number } | null   // bytes, only while downloading
  error: { code: string, detail: string } | null      // last thing that failed, until dismissed or retried
  offline: boolean                 // GitHub couldn't be reached, the list below is the saved copy (may be empty)
  checkedAt: number | null         // unix ms of the last successful check

  lines: Line[]                    // newest Minecraft first. empty only on a first run without internet
  selected: string | null          // Line.id

  // everything below is about the selected line
  installed: Installed | null      // the Soprano (or Baritone) jar in this line's mods folder
  target: Release | null           // the build we would install
  channels: {                      // what the selected line has to choose from
    stable: Release | null         // null: no stable build for this Minecraft version yet
    nightly: Release | null        // null: no nightly, or it's older than the stable
  }                                // target.nightly says which one is in use. settings.nightly is only the wish: with
                                   // "stable" wished and none out yet, target is the nightly until there is one
  action: 'install'                // nothing there yet
        | 'update'                 // target is newer than installed
        | 'switch'                 // installed is a newer or different build than target (left nightlies, dev build, Baritone)
        | 'none'                   // installed is target
  waitingForGame: boolean          // an update is downloaded, but Minecraft has the jar open. installs once the game closes
  mods: {
    path: string                   // full path to this line's mods folder
    custom: boolean                // the player picked this folder
    others: number                 // other mod jars in it
    wrongVersion: string[]         // names of mods in it that don't support this Minecraft version
  }

  settings: { nightly: boolean, autoUpdate: boolean, tutorial: boolean /* show the first run tutorial */ }
  launcherUpdate: null | { version: string, ready: boolean }   // a newer Soprano Launcher. ready: already in place,
                                   // only needs a restart. with auto-update on that happens by itself in the background
  minecraftFound: boolean          // false: the official Minecraft Launcher was never run on this PC
}

type Line = {
  id: string                       // "26.4", "26.4-any"
  minecraft: string                // "26.4"
  anyVersion: boolean              // the build that can join servers on other Minecraft versions
  role: 'main'                     // the normal build for the newest Minecraft. what most people want. at most one
      | 'any'                      // the build that joins servers on other Minecraft versions. at most one
      | 'older'                    // still supported builds for older Minecraft versions
      | 'retired'                  // gets no more updates
  profileName: string              // exact profile name in the Minecraft Launcher: "Soprano 26.4", "Soprano Any Version"
  target: Release | null           // what this line would install with the current settings
  installedVersion: string | null
}

type Release = { version: string, nightly: boolean, size: number, publishedAt: string /* ISO */, notes: string /* markdown */, url: string }
type Installed = { version: string, kind: 'release' | 'dev' | 'baritone', file: string,
                   wrongMinecraft: boolean /* can't run on this line, so no Play, only switch */ }
```

## Commands

| invoke | args | does |
|:--|:--|:--|
| `get_state` | | returns `State` |
| `select_line` | `{ id }` | pick a Minecraft version |
| `check` | | look for updates now |
| `install` | | install, update or switch to `target`. Replaces the old jar, keeps a backup |
| `play` | `{ closeLauncher?: true }` | updates first if auto-update is on, sets up Fabric and the launcher profile, opens Minecraft Launcher |
| `open_mods` | | open the mods folder in Explorer or the Linux file manager |
| `choose_folder` | | folder picker for this line's game folder. Cancelling changes nothing |
| `reset_folder` | | back to the default folder |
| `set_setting` | `{ key: 'nightly' \| 'autoUpdate' \| 'tutorial', value: boolean }` | |
| `open_link` | `{ which: 'release' \| 'discord' \| 'website' \| 'launcher' }` | opens the browser. `release` is the target's page |
| `update_launcher` | | installs the new launcher if it isn't `ready` yet, then restarts the app. The window closes and opens again. Rejects when it can't, then offer `open_link launcher` to download it by hand |
| `dismiss_error` | | |
| `win_minimize`, `win_close` | | the window has no system title bar, the UI draws it. Drag areas get `data-tauri-drag-region` |

`play` works when `installed` is a `release` or `dev` build. With nothing installed, the main button is `install`.
With `action: 'update'` and auto-update off, both updating and playing the installed build are offered.
`phase` other than `idle` means a command that changes files is refused, so disable those controls.

## Errors

The UI owns the wording. `detail` is a technical line for bug reports, show it small or behind a toggle.

| code | means |
|:--|:--|
| `network` | couldn't reach GitHub or Fabric |
| `rate_limit` | GitHub limits checks per hour, try later |
| `bad_download` | file didn't match GitHub's checksum or isn't the right jar. nothing was changed |
| `game_open` | Minecraft is running and has the jar open. installs turn this into `waitingForGame`, so it rarely shows |
| `launcher_open` | Minecraft Launcher is open and has to be closed once so the Soprano profile can be added. Offer a button that calls `play` with `{ closeLauncher: true }`, it closes it for them and carries on. A running game isn't touched |
| `no_minecraft` | the official Minecraft Launcher isn't installed or was never opened |
| `no_build` | no Soprano build exists for this line |
| `file` | couldn't write to the folder (permissions, disk full) |
| `unknown` | anything else |

## What `play` does, for the wording

Soprano Launcher doesn't sign in to Minecraft and doesn't start the game itself. It adds a profile named
`profileName` to the official Minecraft Launcher and opens that. The player presses Play there.

## Folders, for the wording

Worlds and settings stay in the normal `.minecraft`. Each Minecraft version can have its own mods folder, so mods
for one version don't break another. A folder the player picks is different: it becomes the whole game folder for that
version, worlds and settings included.
