use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};

use serde_json::{Value, json};
use sha2::{Digest, Sha256};

use super::*;
use crate::mods::tests::{jar_bytes, soprano};
use crate::net::Fetched;
use crate::releases::{Asset, launcher_file, tests::release};

#[derive(Default)]
struct Fake {
    jars: Mutex<BTreeMap<String, Vec<u8>>>,
    list: Mutex<Vec<Value>>,
    offline: AtomicBool,
    downloads: AtomicUsize,
    opened: AtomicUsize,
    launcher_running: AtomicBool,
}

#[derive(Clone)]
struct World(Arc<Fake>);

impl World {
    fn publish(&self, version: &str, title: &str, minecraft: &str) {
        let jar = soprano(version, minecraft);
        let sha: String = Sha256::digest(&jar).iter().map(|b| format!("{b:02x}")).collect();
        self.0.list.lock().unwrap().push(release(version, title, &sha, jar.len() as u64));
        self.0.jars.lock().unwrap().insert(format!("soprano-api-fabric-{version}.jar"), jar);
    }
}

impl Net for World {
    fn get(&self, url: &str, _: Option<&str>) -> Result<Fetched> {
        if self.0.offline.load(Ordering::SeqCst) {
            return Err(Error::new(Code::Network, "plane"));
        }
        let body = |v: Value| Ok(Fetched::Body { text: v.to_string(), etag: None });
        if url == net::RELEASES {
            return body(json!(*self.0.list.lock().unwrap()));
        }
        let rest = url.strip_prefix("https://meta.fabricmc.net/v2/versions/loader/").unwrap();
        match rest.split('/').collect::<Vec<_>>()[..] {
            [_] => body(json!([{ "loader": { "version": "0.21.0-beta", "stable": false } }, { "loader": { "version": "0.20.1", "stable": true } }])),
            [mc, l, ..] => body(json!({ "id": format!("fabric-loader-{l}-{mc}"), "inheritsFrom": mc })),
            _ => unreachable!(),
        }
    }

    fn download(&self, asset: &Asset, dest: &Path, progress: &dyn Fn(u64)) -> Result<()> {
        if self.0.offline.load(Ordering::SeqCst) {
            return Err(Error::new(Code::Network, "plane"));
        }
        self.0.downloads.fetch_add(1, Ordering::SeqCst);
        progress(asset.size);
        fs::write(dest, &self.0.jars.lock().unwrap()[&asset.name]).unwrap();
        Ok(())
    }
}

impl Host for World {
    fn launcher_running(&self) -> bool {
        self.0.launcher_running.load(Ordering::SeqCst)
    }

    fn close_launcher(&self) -> Result<()> {
        self.0.launcher_running.store(false, Ordering::SeqCst);
        Ok(())
    }

    fn open_minecraft(&self) -> Result<()> {
        self.0.opened.fetch_add(1, Ordering::SeqCst);
        Ok(())
    }
}

fn program(text: &str) -> Vec<u8> {
    [selfupdate::MAGIC, text.as_bytes()].concat()
}

struct Setup {
    dir: tempfile::TempDir,
    world: World,
}

impl Setup {
    fn new() -> Self {
        let dir = tempfile::tempdir().unwrap();
        fs::create_dir_all(dir.path().join("mc/mods")).unwrap();
        fs::write(dir.path().join("mc/launcher_profiles.json"), r#"{"profiles":{},"version":3}"#).unwrap();
        let world = World(Arc::default());
        world.publish("1.3.0-nightly.17", "Soprano v1.3.0-nightly.17 (26.4)", "~26.4");
        world.publish("1.3.0-nightly.17-anyversion", "Soprano v1.3.0-nightly.17 Any Version (base 26.4)", "26.4");
        world.publish("1.1.7", "Soprano v1.1.7 (26.3)", "~26.3");
        world.publish("1.1.8-nightly.9", "Soprano v1.1.8-nightly.9 (26.3)", "~26.3");
        Self { dir, world }
    }

    fn mc(&self, p: &str) -> PathBuf {
        self.dir.path().join("mc").join(p)
    }

    fn mod_file(&self, name: &str, bytes: Vec<u8>) {
        fs::write(self.mc("mods").join(name), bytes).unwrap();
    }

    fn launcher(&self) -> Launcher {
        let w = &self.world;
        let exe = self.dir.path().join("SopranoLauncher.exe");
        if !exe.exists() {
            fs::write(&exe, program("old")).unwrap();
        }
        Launcher::new(self.dir.path().join("data"), self.mc(""), exe, Box::new(w.clone()), Box::new(w.clone()), Box::new(|_| {}))
    }

    fn profile(&self, key: &str) -> Value {
        let v: Value = serde_json::from_slice(&fs::read(self.mc("launcher_profiles.json")).unwrap()).unwrap();
        v["profiles"][key].clone()
    }
}

fn names(dir: PathBuf) -> Vec<String> {
    let mut v: Vec<String> = fs::read_dir(dir).unwrap().flatten().map(|e| e.file_name().into_string().unwrap()).collect();
    v.sort();
    v
}

#[test]
fn first_run_to_playing() {
    let s = Setup::new();
    let l = s.launcher();
    assert!(l.state().lines.is_empty());
    l.check(true).unwrap();
    let st = l.state();
    assert_eq!(st.selected.as_deref(), Some("26.4"));
    assert_eq!(st.action, Action::Install);
    // nothing was there, so auto update has no business installing anything
    assert_eq!(s.world.0.downloads.load(Ordering::SeqCst), 0);

    l.install().unwrap();
    assert_eq!(names(s.mc("mods")), ["soprano-api-fabric-1.3.0-nightly.17.jar"]);
    assert_eq!(l.state().action, Action::None);
    assert_eq!(l.state().phase, Phase::Idle);
    l.play(false).unwrap();
    assert_eq!(s.world.0.opened.load(Ordering::SeqCst), 1);
    let p = s.profile("soprano-26.4");
    assert_eq!(p["lastVersionId"], "fabric-loader-0.20.1-26.4");
    assert!(p["javaArgs"].is_null() && p["gameDir"].is_null());
    assert!(s.mc("versions/fabric-loader-0.20.1-26.4/fabric-loader-0.20.1-26.4.json").is_file());
}

#[test]
fn updates_by_itself_and_takes_baritone_out() {
    let s = Setup::new();
    s.mod_file("soprano-old.jar", soprano("1.3.0-nightly.15", "~26.4"));
    s.mod_file("sodium.jar", jar_bytes(json!({ "id": "sodium", "name": "Sodium", "version": "1", "depends": { "minecraft": "~26.4" } })));
    let l = s.launcher();
    l.check(true).unwrap();
    assert_eq!(names(s.mc("mods")), ["sodium.jar", "soprano-api-fabric-1.3.0-nightly.17.jar"]);
    assert_eq!(l.state().mods.others, 1);
}

#[test]
fn never_touches_a_local_build_by_itself() {
    let s = Setup::new();
    s.mod_file("soprano-dev.jar", soprano("1.3.0-cadence.2-flow.25", "~26.4"));
    let l = s.launcher();
    l.check(true).unwrap();
    let st = l.state();
    assert_eq!((st.action, st.installed.unwrap().kind), (Action::Switch, Kind::Dev));
    l.play(false).unwrap();
    assert_eq!(names(s.mc("mods")), ["soprano-dev.jar"]);
    l.install().unwrap();
    assert_eq!(names(s.mc("mods")), ["soprano-api-fabric-1.3.0-nightly.17.jar"]);
}

#[test]
fn no_downgrade_when_nightlies_get_turned_off() {
    let s = Setup::new();
    s.mod_file("soprano.jar", soprano("1.1.7", "~26.3"));
    let l = s.launcher();
    l.check(true).unwrap();
    // the jar in the folder picks the line
    assert_eq!(l.state().selected.as_deref(), Some("26.3"));
    assert_eq!(l.state().action, Action::None);
    l.set_setting("nightly", true).unwrap();
    l.check(true).unwrap();
    assert_eq!(l.state().installed.unwrap().version, "1.1.8-nightly.9");
    l.set_setting("nightly", false).unwrap();
    l.check(true).unwrap();
    let st = l.state();
    assert_eq!((st.action, st.installed.unwrap().version.as_str()), (Action::Switch, "1.1.8-nightly.9"));
}

#[test]
fn other_lines_get_their_own_folder() {
    let s = Setup::new();
    s.mod_file("soprano.jar", soprano("1.1.7", "~26.3"));
    let l = s.launcher();
    l.check(true).unwrap();
    l.select_line("26.4-any").unwrap();
    assert_eq!(l.state().action, Action::Install);
    l.play(false).unwrap();
    assert_eq!(names(s.mc("mods")), ["soprano.jar"]);
    assert_eq!(names(s.mc("soprano/26.4-any/mods")), ["soprano-api-fabric-1.3.0-nightly.17-anyversion.jar"]);
    let p = s.profile("soprano-26.4-any");
    assert_eq!(p["name"], "Soprano Any Version");
    assert!(p["javaArgs"].as_str().unwrap().ends_with("-Dfabric.modsFolder=soprano/26.4-any/mods"));
    // remembered by the next start
    assert_eq!(s.launcher().state().selected.as_deref(), Some("26.4-any"));
    assert_eq!(s.launcher().state().action, Action::None);
}

#[test]
fn starts_on_the_normal_build() {
    let s = Setup::new();
    s.world.publish("1.3.0-nightly.18-anyversion", "Soprano v1.3.0-nightly.18 Any Version (base 26.4.1)", "26.4.1");
    let l = s.launcher();
    l.check(true).unwrap();
    assert_eq!(l.state().lines[0].id, "26.4.1-any");
    assert_eq!(l.state().selected.as_deref(), Some("26.4"));
}

#[test]
fn a_new_patch_line_doesnt_steal_the_mods_folder() {
    let s = Setup::new();
    s.mod_file("soprano.jar", soprano("1.3.0-nightly.17", "~26.4"));
    s.world.publish("1.3.0-nightly.18", "Soprano v1.3.0-nightly.18 (26.4.1)", "~26.4.1");
    let l = s.launcher();
    l.check(true).unwrap();
    assert_eq!(l.state().selected.as_deref(), Some("26.4"));
    assert_eq!(l.state().action, Action::None);
}

#[test]
fn stays_out_of_a_folder_full_of_old_mods() {
    let s = Setup::new();
    s.mod_file("lithium.jar", jar_bytes(json!({ "id": "lithium", "name": "Lithium", "version": "1", "depends": { "minecraft": "1.21.4" } })));
    let l = s.launcher();
    l.check(true).unwrap();
    l.install().unwrap();
    assert_eq!(names(s.mc("mods")), ["lithium.jar"]);
    assert_eq!(names(s.mc("soprano/26.4/mods")).len(), 1);
    assert_eq!(l.state().action, Action::None);
}

#[test]
fn custom_folder() {
    let s = Setup::new();
    let l = s.launcher();
    l.check(true).unwrap();
    let game = s.dir.path().join("My Pack");
    fs::create_dir_all(game.join("mods")).unwrap();
    l.set_folder(Some(game.join("mods"))).unwrap();
    assert!(l.state().mods.custom);
    l.play(false).unwrap();
    assert_eq!(names(game.join("mods")).len(), 1);
    assert_eq!(s.profile("soprano-26.4")["gameDir"], game.to_string_lossy().as_ref());
    l.set_folder(None).unwrap();
    assert_eq!(l.state().action, Action::Install);
}

#[test]
fn offline_still_plays() {
    let s = Setup::new();
    let l = s.launcher();
    l.check(true).unwrap();
    l.play(false).unwrap();
    s.world.publish("1.3.0-nightly.18", "Soprano v1.3.0-nightly.18 (26.4)", "~26.4");
    l.lock().config.auto_update = false;
    l.check(true).unwrap();
    assert_eq!(l.state().action, Action::Update);
    l.lock().config.auto_update = true;
    s.world.0.offline.store(true, Ordering::SeqCst);
    assert!(l.check(true).is_err());
    assert!(l.state().offline && l.state().error.is_none() && !l.state().lines.is_empty());
    l.play(false).unwrap();
    assert_eq!(s.world.0.opened.load(Ordering::SeqCst), 2);
    assert!(l.state().error.is_none());
}

#[test]
fn stable_and_nightly() {
    let s = Setup::new();
    let l = s.launcher();
    l.check(true).unwrap();
    // 26.4 only has nightlies, so that's what stable people get until there is one
    let has = |l: &Launcher| {
        let c = l.state().channels;
        (c.stable.map(|r| r.version), c.nightly.map(|r| r.version), l.state().target.unwrap().version)
    };
    let n17 = "1.3.0-nightly.17".to_owned();
    assert_eq!(has(&l), (None, Some(n17.clone()), n17.clone()));
    l.install().unwrap();
    // the day it comes out everyone moves to it, the nightly people too
    s.world.publish("1.3.0", "Soprano v1.3.0 (26.4)", "~26.4");
    l.set_setting("nightly", true).unwrap();
    l.check(true).unwrap();
    assert_eq!(has(&l), (Some("1.3.0".into()), None, "1.3.0".into()));
    assert_eq!(l.state().installed.unwrap().version, "1.3.0");
}

#[test]
fn tutorial_shows_until_its_done() {
    let s = Setup::new();
    assert!(s.launcher().state().settings.tutorial);
    s.launcher().set_setting("tutorial", false).unwrap();
    assert!(!s.launcher().state().settings.tutorial);
}

#[test]
fn updates_itself() {
    let s = Setup::new();
    let sha = "a".repeat(64);
    let v = "launcher-v999.0.0";
    s.world.0.list.lock().unwrap().push(json!({ "tag_name": v, "name": "Soprano Launcher", "html_url": "", "assets": [
        { "name": launcher_file(), "size": program("new").len(), "digest": format!("sha256:{sha}"), "browser_download_url": "" }] }));
    s.world.0.jars.lock().unwrap().insert(launcher_file(), program("new"));
    let exe = s.dir.path().join("SopranoLauncher.exe");
    let l = s.launcher();
    l.set_setting("autoUpdate", false).unwrap();
    l.check(true).unwrap();
    l.tick();
    assert!(!l.state().launcher_update.unwrap().ready);
    assert_eq!(fs::read(&exe).unwrap(), program("old"));
    l.set_setting("autoUpdate", true).unwrap();
    l.tick();
    l.tick();
    assert!(l.state().launcher_update.unwrap().ready);
    assert_eq!(fs::read(&exe).unwrap(), program("new"));
    assert_eq!(l.update_self().unwrap(), exe);
    assert_eq!(s.world.0.downloads.load(Ordering::SeqCst), 1);
    // the next start takes the old one out
    s.launcher();
    assert!(!s.dir.path().join("SopranoLauncher.exe.old").exists());
}

#[test]
fn nothing_starts_while_quitting() {
    let s = Setup::new();
    let l = s.launcher();
    l.check(true).unwrap();
    l.lock().phase = Phase::Installing;
    assert!(l.quitting(true).is_err());
    l.lock().phase = Phase::Idle;
    l.quitting(true).unwrap();
    assert!(l.install().is_err());
    l.quitting(false).unwrap();
    l.install().unwrap();
}

#[test]
fn waiting_never_gets_stuck() {
    let s = Setup::new();
    s.mod_file("soprano.jar", soprano("1.3.0-nightly.15", "~26.4"));
    let l = s.launcher();
    l.set_setting("autoUpdate", false).unwrap();
    l.check(true).unwrap();
    // the game closed but the internet is gone. the old build has to be playable again
    l.lock().waiting = Some("26.4".into());
    s.world.0.offline.store(true, Ordering::SeqCst);
    l.tick();
    let st = l.state();
    assert_eq!((st.waiting_for_game, st.error.unwrap().code), (false, Code::Network));
    l.lock().waiting = Some("26.4".into());
    // the in game updater got there first
    fs::remove_file(s.mc("mods/soprano.jar")).unwrap();
    s.mod_file("new.jar", soprano("1.3.0-nightly.17", "~26.4"));
    l.tick();
    assert!(!l.state().waiting_for_game);
    assert_eq!(names(s.mc("mods")), ["new.jar"]);
}

#[test]
fn play_never_replaces_a_jar_it_cant_start() {
    let s = Setup::new();
    s.mod_file("dev.jar", soprano("1.3.0-cadence.2", "~26.4.1"));
    let l = s.launcher();
    l.check(true).unwrap();
    assert!(l.state().installed.unwrap().wrong_minecraft);
    assert!(l.play(false).is_err());
    assert_eq!(names(s.mc("mods")), ["dev.jar"]);
}

#[test]
fn says_so_when_something_is_in_the_way() {
    let s = Setup::new();
    let l = s.launcher();
    l.check(true).unwrap();
    s.world.0.launcher_running.store(true, Ordering::SeqCst);
    assert_eq!(l.play(false).unwrap_err().code, Code::LauncherOpen);
    assert_eq!(l.state().error.unwrap().code, Code::LauncherOpen);
    l.play(true).unwrap();
    assert!(!s.profile("soprano-26.4").is_null());
    fs::remove_file(s.mc("launcher_profiles.json")).unwrap();
    assert_eq!(l.play(false).unwrap_err().code, Code::NoMinecraft);
    assert_eq!(l.state().phase, Phase::Idle);
}

// java opens jars without FILE_SHARE_DELETE, which is the whole reason an update can't go in while the game runs.
// linux would let us, that's why it looks for whoever has the jar open
#[cfg(any(windows, target_os = "linux"))]
#[test]
fn waits_for_the_game_to_close() {
    let s = Setup::new();
    s.mod_file("soprano-old.jar", soprano("1.3.0-nightly.15", "~26.4"));
    let mut open = fs::OpenOptions::new();
    open.read(true);
    #[cfg(windows)]
    std::os::windows::fs::OpenOptionsExt::share_mode(&mut open, 1 | 2);
    let game = open.open(s.mc("mods/soprano-old.jar")).unwrap();
    let l = s.launcher();
    l.check(true).unwrap();
    let st = l.state();
    assert!(st.waiting_for_game && st.error.is_none());
    assert_eq!(names(s.mc("mods")), ["soprano-old.jar"]);
    l.tick();
    l.check(true).unwrap();
    assert!(l.state().waiting_for_game);
    drop(game);
    l.tick();
    assert!(!l.state().waiting_for_game);
    assert_eq!(names(s.mc("mods")), ["soprano-api-fabric-1.3.0-nightly.17.jar"]);
    assert_eq!(s.world.0.downloads.load(Ordering::SeqCst), 1);
}
