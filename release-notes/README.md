One file per upcoming release, named after its full version (`1.1.4.md`). The release workflow appends it to the release body when that tag is pushed. Nightlies and anyversion builds use the whole version too: `1.1.7-nightly.1.md`, `1.1.7-nightly.1-anyversion.md`.

Keep it short and readable for players: a few bullets of what's new or fixed, each with the commit it came from.

```
### What's new and fixed

- Sprinting no longer cuts out when climbing single blocks (abc1234)
```

### Discord announcements

When both Minecraft lines ship together, keep the separate GitHub releases and announce them together. Pass both announcement files to Soprano-Helper on main-pc in one command.

```sh
node release.js nightly announcements/1.1.8-nightly.3.md announcements/1.3.0-nightly.3.md
```

Use the current filenames and `stable` for a stable release. Check the preview for one role ping, one embed and three buttons in order — **26.3**, **Any Version**, **26.4**. Add `--post` once to send it. The helper records the same message for both releases and updates `#download` once. When only one line ships, pass only its file.
