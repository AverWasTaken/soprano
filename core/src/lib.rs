// everything the launcher does, minus windows and the window. docs/ui-contract.md is the outside of this
mod error;
mod minecraft;
mod mods;
mod net;
mod releases;
mod selfupdate;
mod version;

use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

pub use error::{Code, Error, Result};
pub use net::{Net, Web, allowed};
use mods::{Jar, Scanner};
use releases::{Build, LauncherBuild, Line, Role};
use version::ModVersion;

const STALE_MS: u64 = 10 * 60 * 1000;

// the windows parts, faked in tests
pub trait Host: Send + Sync {
    fn launcher_running(&self) -> bool;
    // comes back once it's really gone, it writes its profiles on the way out
    fn close_launcher(&self) -> Result<()>;
    fn open_minecraft(&self) -> Result<()>;
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Phase {
    Checking,
    Idle,
    Downloading,
    Installing,
    Launching,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Action {
    Install,
    Update,
    Switch,
    None,
}

#[derive(Clone, Copy, Debug, Serialize)]
pub struct Progress {
    pub done: u64,
    pub total: u64,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct State {
    pub launcher_version: &'static str,
    pub phase: Phase,
    pub progress: Option<Progress>,
    pub error: Option<Error>,
    pub offline: bool,
    pub checked_at: Option<u64>,
    pub lines: Vec<LineState>,
    pub selected: Option<String>,
    pub installed: Option<Installed>,
    pub target: Option<Release>,
    pub channels: Channels,
    pub action: Action,
    pub waiting_for_game: bool,
    pub mods: ModsState,
    pub settings: Settings,
    pub minecraft_found: bool,
    pub launcher_update: Option<LauncherUpdate>,
}

#[derive(Clone, Debug, Serialize)]
pub struct LauncherUpdate {
    pub version: String,
    // already in place, only needs a restart
    pub ready: bool,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LineState {
    pub id: String,
    pub minecraft: String,
    pub any_version: bool,
    pub role: Role,
    pub profile_name: String,
    pub target: Option<Release>,
    pub installed_version: Option<String>,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Release {
    pub version: String,
    pub nightly: bool,
    pub size: u64,
    pub published_at: String,
    pub notes: String,
    pub url: String,
}

// what the selected line has. null is not out yet, or for nightly, older than the stable
#[derive(Clone, Debug, Default, Serialize)]
pub struct Channels {
    pub stable: Option<Release>,
    pub nightly: Option<Release>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Kind {
    Release,
    Dev,
    Baritone,
}

#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Installed {
    pub version: String,
    pub kind: Kind,
    pub file: String,
    pub wrong_minecraft: bool,
}

#[derive(Clone, Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModsState {
    pub path: String,
    pub custom: bool,
    pub others: usize,
    pub wrong_version: Vec<String>,
}

#[derive(Clone, Copy, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Settings {
    pub nightly: bool,
    pub auto_update: bool,
    pub tutorial: bool,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(default)]
struct Config {
    selected: Option<String>,
    nightly: bool,
    auto_update: bool,
    // on until they've been through it once
    tutorial: bool,
    // which line lives in the normal .minecraft/mods. the rest get a folder each
    main_line: Option<String>,
    // game folders the player picked, by line
    folders: BTreeMap<String, PathBuf>,
}

impl Default for Config {
    fn default() -> Self {
        Self { selected: None, nightly: false, auto_update: true, tutorial: true, main_line: None, folders: BTreeMap::new() }
    }
}

// the last release list, so the launcher still knows its lines on a plane
#[derive(Default, Deserialize, Serialize)]
struct Cache {
    etag: Option<String>,
    checked_at: u64,
    json: String,
}

struct Inner {
    config: Config,
    cache: Cache,
    lines: Vec<Line>,
    offline: bool,
    phase: Phase,
    progress: Option<Progress>,
    error: Option<Error>,
    // the line whose update sits in downloads/ until minecraft lets go of the old jar
    waiting: Option<String>,
    // a newer launcher than this one, and the version that's already sitting where our exe was
    launcher: Option<LauncherBuild>,
    swapped: Option<String>,
    // don't try the same one every five seconds when it doesn't work
    gave_up: bool,
    // about to restart into the new launcher, no new jobs
    quitting: bool,
    scanner: Scanner,
    main_jars: Vec<Jar>,
    jars: BTreeMap<String, Vec<Jar>>,
}

struct Folder {
    game_dir: Option<PathBuf>,
    mods: PathBuf,
    // set when fabric has to be told about the folder, relative to .minecraft
    arg: Option<String>,
}

pub struct Launcher {
    data: PathBuf,
    minecraft: PathBuf,
    // where we were started from. asked once, after a swap windows still says the old name
    exe: PathBuf,
    net: Box<dyn Net>,
    host: Box<dyn Host>,
    on_change: Box<dyn Fn(State) + Send + Sync>,
    inner: Mutex<Inner>,
    emitting: Mutex<()>,
    self_updating: Mutex<()>,
}

fn now_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

fn read_json<T: serde::de::DeserializeOwned + Default>(path: &Path) -> T {
    fs::read(path).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default()
}

fn kind(jar: &Jar) -> Kind {
    match ModVersion::parse(&jar.version) {
        _ if !jar.is_soprano() => Kind::Baritone,
        Some(_) => Kind::Release,
        None => Kind::Dev,
    }
}

fn is_any(jar: &Jar) -> bool {
    jar.bundles_via || jar.version.ends_with("-anyversion")
}

fn ours(jars: &[Jar]) -> Option<&Jar> {
    // soprano first if someone managed to have both
    jars.iter().find(|j| j.is_soprano()).or_else(|| jars.iter().find(|j| j.is_ours()))
}

fn wrong_version(jars: &[Jar], minecraft: &str) -> Vec<String> {
    jars.iter().filter(|j| !j.is_ours() && !j.accepts(minecraft)).map(|j| j.name.clone()).collect()
}

fn action(line: &Line, jar: Option<&Jar>, target: Option<&Build>) -> Action {
    let Some(target) = target else { return Action::None };
    let Some(jar) = jar else { return Action::Install };
    if jar.is_soprano() && jar.version == target.raw_version {
        return Action::None;
    }
    // update is the only one that ever happens by itself, so it has to be the same thing but newer. local builds,
    // baritone and jars for another minecraft version are the player's call
    let fits = jar.is_soprano() && jar.accepts(&line.minecraft) && is_any(jar) == line.any_version;
    match ModVersion::parse(&jar.version) {
        Some(v) if fits && target.version.newer_than(&v) => Action::Update,
        _ => Action::Switch,
    }
}

impl Inner {
    fn line(&self, id: &str) -> Option<&Line> {
        self.lines.iter().find(|l| l.id == id)
    }

    // whose folder .minecraft/mods is. the jar in there beats what we remember, people move files by hand
    fn main_line(&self) -> Option<&str> {
        let known = self.config.main_line.as_deref();
        let Some(jar) = ours(&self.main_jars).filter(|j| !j.minecraft.is_empty()) else { return known };
        let fits = |l: &&Line| l.any_version == is_any(jar) && jar.accepts(&l.minecraft);
        // "~26.4" fits 26.4.1 too, so a release we know by name or the folder we picked ourselves goes first
        let exact = self.lines.iter().find(|l| fits(l) && l.builds.iter().any(|b| b.raw_version == jar.version));
        exact
            .or_else(|| self.lines.iter().find(|l| fits(l) && Some(l.id.as_str()) == known))
            .or_else(|| self.lines.iter().find(fits))
            .map(|l| l.id.as_str())
            .or(known)
    }

    fn selected(&self) -> Option<&Line> {
        let id = self.config.selected.as_deref().or_else(|| self.main_line());
        // any version is the right pick for few people, and they know who they are
        let normal = || self.lines.iter().find(|l| !l.retired && !l.any_version);
        id.and_then(|id| self.line(id)).or_else(normal).or(self.lines.first())
    }

    fn folder(&self, minecraft: &Path, line: &Line) -> Folder {
        if let Some(dir) = self.config.folders.get(&line.id) {
            return Folder { game_dir: Some(dir.clone()), mods: dir.join("mods"), arg: None };
        }
        let main = match self.main_line() {
            Some(id) => id == line.id,
            // nobody has claimed it yet. fine for us, unless it's full of mods for some other version
            None => wrong_version(&self.main_jars, &line.minecraft).is_empty(),
        };
        if main {
            return Folder { game_dir: None, mods: minecraft.join("mods"), arg: None };
        }
        let arg = format!("soprano/{}/mods", line.id);
        Folder { game_dir: None, mods: minecraft.join("soprano").join(&line.id).join("mods"), arg: Some(arg) }
    }

    fn rescan(&mut self, minecraft: &Path) {
        self.main_jars = self.scanner.scan(&minecraft.join("mods"));
        let folders: Vec<(String, PathBuf)> =
            self.lines.iter().map(|l| (l.id.clone(), self.folder(minecraft, l).mods)).collect();
        self.jars = folders.into_iter().map(|(id, dir)| (id, self.scanner.scan(&dir))).collect();
    }

    // with nobody owning .minecraft/mods every line looks at it, so check the jar is really for this one
    fn jar(&self, line: &Line) -> Option<&Jar> {
        ours(self.jars.get(&line.id)?)
    }

    fn target(&self, line: &Line) -> Option<Release> {
        Some(self.release(line, line.target(self.config.nightly)?))
    }

    fn release(&self, line: &Line, b: &Build) -> Release {
        Release {
            version: b.raw_version.trim_end_matches("-anyversion").to_owned(),
            nightly: b.version.nightly.is_some(),
            size: b.asset(self.jar(line).is_some_and(Jar::unoptimized)).size,
            published_at: b.published_at.clone(),
            notes: b.notes.clone(),
            url: b.url.clone(),
        }
    }
}

impl Launcher {
    pub fn new(
        data: PathBuf,
        minecraft: PathBuf,
        exe: PathBuf,
        net: Box<dyn Net>,
        host: Box<dyn Host>,
        on_change: Box<dyn Fn(State) + Send + Sync>,
    ) -> Self {
        let cache: Cache = read_json(&data.join("releases.json"));
        selfupdate::clean_up(&exe);
        let mut inner = Inner {
            config: read_json(&data.join("config.json")),
            lines: releases::parse(&cache.json).unwrap_or_default(),
            cache,
            offline: false,
            phase: Phase::Idle,
            progress: None,
            error: None,
            waiting: None,
            launcher: None,
            swapped: None,
            gave_up: false,
            quitting: false,
            scanner: Scanner::default(),
            main_jars: vec![],
            jars: BTreeMap::new(),
        };
        inner.rescan(&minecraft);
        Self {
            data,
            minecraft,
            exe,
            net,
            host,
            on_change,
            inner: Mutex::new(inner),
            emitting: Mutex::new(()),
            self_updating: Mutex::new(()),
        }
    }

    // a panic in one command shouldn't brick every one after it
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub fn state(&self) -> State {
        let i = self.lock();
        let shown = |v: &str| v.trim_end_matches("-anyversion").to_owned();
        let lines = i
            .lines
            .iter()
            .map(|l| LineState {
                id: l.id.clone(),
                minecraft: l.minecraft.clone(),
                any_version: l.any_version,
                role: releases::role(&i.lines, l),
                profile_name: l.profile_name(),
                target: i.target(l),
                installed_version: i.jar(l).filter(|j| j.is_soprano()).map(|j| shown(&j.version)),
            })
            .collect();
        let line = i.selected();
        let jar = line.and_then(|l| i.jar(l));
        let mods = line.map(|l| {
            let jars = i.jars.get(&l.id).map(Vec::as_slice).unwrap_or_default();
            ModsState {
                path: i.folder(&self.minecraft, l).mods.to_string_lossy().into_owned(),
                custom: i.config.folders.contains_key(&l.id),
                others: jars.iter().filter(|j| !j.is_ours()).count(),
                wrong_version: wrong_version(jars, &l.minecraft),
            }
        });
        State {
            launcher_version: env!("CARGO_PKG_VERSION"),
            phase: i.phase,
            progress: i.progress,
            error: i.error.clone(),
            offline: i.offline,
            checked_at: Some(i.cache.checked_at).filter(|t| *t > 0),
            lines,
            selected: line.map(|l| l.id.clone()),
            installed: jar.map(|j| Installed {
                version: shown(&j.version),
                kind: kind(j),
                file: j.file(),
                wrong_minecraft: line.is_some_and(|l| !j.accepts(&l.minecraft)),
            }),
            target: line.and_then(|l| i.target(l)),
            channels: line.map_or(Channels::default(), |l| Channels {
                stable: l.stable().map(|b| i.release(l, b)),
                nightly: l.nightly().map(|b| i.release(l, b)),
            }),
            action: line.map_or(Action::None, |l| action(l, jar, l.target(i.config.nightly))),
            waiting_for_game: line.is_some_and(|l| i.waiting.as_deref() == Some(&l.id)),
            mods: mods.unwrap_or_default(),
            settings: Settings {
                nightly: i.config.nightly,
                auto_update: i.config.auto_update,
                tutorial: i.config.tutorial,
            },
            minecraft_found: minecraft::found(&self.minecraft),
            launcher_update: i.launcher.as_ref().map(|b| LauncherUpdate {
                version: b.version.clone(),
                ready: i.swapped.as_ref() == Some(&b.version),
            }),
        }
    }

    // takes the snapshot inside the lock, so two threads can't hand the ui an old state after a new one
    fn emit(&self) {
        let _turn = self.emitting.lock().unwrap_or_else(|e| e.into_inner());
        (self.on_change)(self.state());
    }

    fn change<T>(&self, f: impl FnOnce(&mut Inner) -> T) -> T {
        let out = f(&mut self.lock());
        self.emit();
        out
    }

    fn save_config(&self, config: &Config) -> Result<()> {
        fs::create_dir_all(&self.data).map_err(|e| Error::file(&self.data, e))?;
        minecraft::write_atomic(&self.data.join("config.json"), &serde_json::to_vec_pretty(config).unwrap_or_default())
    }

    // one job at a time. whatever happens inside, the phase goes back to idle and the error ends up on screen
    fn job(&self, phase: Phase, quiet: bool, f: impl FnOnce() -> Result<()>) -> Result<()> {
        self.change(|i| {
            if i.phase != Phase::Idle || i.quitting {
                return Err(Error::new(Code::Unknown, "busy"));
            }
            i.phase = phase;
            i.error = None;
            Ok(())
        })?;
        struct Done<'a>(&'a Launcher);
        impl Drop for Done<'_> {
            fn drop(&mut self) {
                self.0.change(|i| {
                    i.phase = Phase::Idle;
                    i.progress = None;
                    i.rescan(&self.0.minecraft);
                });
            }
        }
        let _done = Done(self);
        let result = f();
        if let (Err(e), false) = (&result, quiet) {
            self.lock().error = Some(e.clone());
        }
        result
    }

    fn refresh(&self) -> Result<()> {
        let etag = self.lock().cache.etag.clone();
        let result = self.net.get(net::RELEASES, etag.as_deref()).and_then(|f| match f {
            net::Fetched::NotModified => Ok(None),
            net::Fetched::Body { text, etag } => match releases::parse(&text) {
                Ok(lines) => Ok(Some((text, etag, lines))),
                // hotel wifi login page, mostly
                Err(e) => Err(Error::new(Code::Network, format!("github sent something weird: {e}"))),
            },
        });
        let mut i = self.lock();
        i.offline = result.is_err();
        if let Some((json, etag, lines)) = result? {
            i.lines = lines;
            i.cache.json = json;
            i.cache.etag = etag;
        }
        i.cache.checked_at = now_ms();
        i.launcher = releases::launcher_update(&i.cache.json, env!("CARGO_PKG_VERSION"));
        i.gave_up = false;
        // only a cache. if it can't be written we ask again next time
        let _ = fs::create_dir_all(&self.data);
        let _ = minecraft::write_atomic(&self.data.join("releases.json"), &serde_json::to_vec(&i.cache).unwrap_or_default());
        i.rescan(&self.minecraft);
        Ok(())
    }

    // quiet is for the checks nobody asked for. the ui still sees offline, it just doesn't get an error in its face
    pub fn check(&self, quiet: bool) -> Result<()> {
        self.job(Phase::Checking, quiet, || self.refresh())?;
        self.auto_update()
    }

    fn auto_update(&self) -> Result<()> {
        let s = self.state();
        // waiting already has its own retry in tick()
        if !s.settings.auto_update || s.action != Action::Update || s.waiting_for_game {
            return Ok(());
        }
        self.install()
    }

    pub fn install(&self) -> Result<()> {
        self.job(Phase::Downloading, false, || self.install_selected())
    }

    fn install_selected(&self) -> Result<()> {
        // only the game holding the jar puts this back. anything else that goes wrong (no internet, full disk) has to
        // hand the buttons back, or they can't even play what they have
        self.lock().waiting = None;
        let stale = now_ms().saturating_sub(self.lock().cache.checked_at) > STALE_MS;
        // nightlies get deleted when the next one is out, an old list has dead links in it
        if stale {
            let _ = self.refresh();
        }
        let (line, raw, asset, folder) = {
            let i = self.lock();
            let line = i.selected().ok_or_else(|| Error::new(Code::NoBuild, "no lines"))?.clone();
            let build = line.target(i.config.nightly).ok_or_else(|| Error::new(Code::NoBuild, line.id.clone()))?;
            let asset = build.asset(i.jar(&line).is_some_and(Jar::unoptimized)).clone();
            let raw = build.raw_version.clone();
            let folder = i.folder(&self.minecraft, &line);
            (line, raw, asset, folder)
        };
        let downloads = self.data.join("downloads");
        fs::create_dir_all(&downloads).map_err(|e| Error::file(&downloads, e))?;
        let file = downloads.join(&asset.name);
        if !net::sha256(&file).is_ok_and(|h| h == asset.sha256) {
            self.net.download(&asset, &file, &|done| {
                self.change(|i| i.progress = Some(Progress { done, total: asset.size }));
            })?;
        }
        self.change(|i| {
            i.phase = Phase::Installing;
            i.progress = None;
        });
        mods::verify(&file, &raw, &line.minecraft)?;
        match mods::swap_in(&file, &folder.mods, &self.data.join("backups").join(&line.id)) {
            Err(e) if e.code == Code::GameOpen => {
                self.lock().waiting = Some(line.id);
                return Ok(());
            }
            other => other?,
        };
        let _ = fs::remove_dir_all(&downloads);
        let mut i = self.lock();
        if folder.game_dir.is_none() && folder.arg.is_none() {
            i.config.main_line = Some(line.id);
            let config = i.config.clone();
            drop(i);
            self.save_config(&config)?;
        }
        Ok(())
    }

    // close_launcher only when the player said so, it might be in the middle of something
    pub fn play(&self, close_launcher: bool) -> Result<()> {
        self.job(Phase::Launching, false, || {
            if !minecraft::found(&self.minecraft) {
                return Err(Error::new(Code::NoMinecraft, self.minecraft.display().to_string()));
            }
            let (action, auto, empty) = {
                let i = self.lock();
                let line = i.selected().ok_or_else(|| Error::new(Code::NoBuild, "no lines"))?;
                let jar = i.jar(line);
                // a jar we can't start is still theirs, the ui asks before replacing it
                if jar.is_some_and(|j| !j.is_soprano() || !j.accepts(&line.minecraft)) {
                    return Err(Error::new(Code::Unknown, "the installed jar is for something else, switch builds first"));
                }
                (action(line, jar, line.target(i.config.nightly)), i.config.auto_update, jar.is_none())
            };
            if empty || (auto && action == Action::Update) {
                self.change(|i| i.phase = Phase::Downloading);
                let result = self.install_selected();
                // no internet is no reason not to play the build that's already there
                if empty {
                    result?;
                }
                self.change(|i| {
                    i.phase = Phase::Launching;
                    i.progress = None;
                    i.rescan(&self.minecraft);
                });
            }
            let (line, folder) = {
                let i = self.lock();
                let line = i.selected().ok_or_else(|| Error::new(Code::NoBuild, "no lines"))?.clone();
                let folder = i.folder(&self.minecraft, &line);
                (line, folder)
            };
            let profile = minecraft::Profile {
                key: format!("soprano-{}", line.id),
                name: line.profile_name(),
                version_id: minecraft::ensure_fabric(&*self.net, &self.minecraft, &line.minecraft)?,
                game_dir: folder.game_dir.as_deref(),
                mods_folder: folder.arg,
            };
            if close_launcher && self.host.launcher_running() {
                self.host.close_launcher()?;
            }
            let backups = self.data.join("backups");
            let now = minecraft::iso(now_ms());
            minecraft::write_profile(&self.minecraft, &backups, &profile, &now, self.host.launcher_running())?;
            self.host.open_minecraft()
        })
    }

    pub fn select_line(&self, id: &str) -> Result<()> {
        let config = self.change(|i| {
            if !matches!(i.phase, Phase::Idle | Phase::Checking) {
                return Err(Error::new(Code::Unknown, "busy"));
            }
            if i.line(id).is_none() {
                return Err(Error::new(Code::NoBuild, id));
            }
            i.config.selected = Some(id.to_owned());
            i.error = None;
            Ok(i.config.clone())
        })?;
        self.save_config(&config)
    }

    pub fn set_setting(&self, key: &str, value: bool) -> Result<()> {
        let config = self.change(|i| {
            match key {
                "nightly" => i.config.nightly = value,
                "autoUpdate" => i.config.auto_update = value,
                "tutorial" => i.config.tutorial = value,
                _ => return Err(Error::new(Code::Unknown, format!("no setting called {key}"))),
            }
            Ok(i.config.clone())
        })?;
        self.save_config(&config)
    }

    // None goes back to the default
    pub fn set_folder(&self, picked: Option<PathBuf>) -> Result<()> {
        let config = self.change(|i| {
            if i.phase != Phase::Idle {
                return Err(Error::new(Code::Unknown, "busy"));
            }
            let id = i.selected().ok_or_else(|| Error::new(Code::NoBuild, "no lines"))?.id.clone();
            match picked {
                // half of everyone will pick the mods folder and the other half the one it's in
                Some(p) if p.file_name().is_some_and(|n| n.eq_ignore_ascii_case("mods")) => {
                    i.config.folders.insert(id, p.parent().unwrap_or(&p).to_owned())
                }
                Some(p) => i.config.folders.insert(id, p),
                None => i.config.folders.remove(&id),
            };
            i.waiting = None;
            i.rescan(&self.minecraft);
            Ok(i.config.clone())
        })?;
        self.save_config(&config)
    }

    pub fn dismiss_error(&self) {
        self.change(|i| i.error = None);
    }

    // creates it first, explorer opens Documents when the folder isn't there and that's just confusing
    pub fn mods_dir(&self) -> Result<PathBuf> {
        let i = self.lock();
        let line = i.selected().ok_or_else(|| Error::new(Code::NoBuild, "no lines"))?;
        let dir = i.folder(&self.minecraft, line).mods;
        fs::create_dir_all(&dir).map_err(|e| Error::file(&dir, e))?;
        Ok(dir)
    }

    pub fn release_url(&self) -> Option<String> {
        self.state().target.map(|t| t.url).filter(|u| allowed(u))
    }

    // the window got focus, so they may have just been in the mods folder
    pub fn rescan(&self) {
        self.change(|i| {
            if i.phase == Phase::Idle {
                i.rescan(&self.minecraft);
            }
        });
    }

    // puts the newer launcher where this one is. the caller starts it, we just hand back where it lives
    pub fn update_self(&self) -> Result<PathBuf> {
        // the background one and the button can meet here, the second just finds it done
        let _turn = self.self_updating.lock().unwrap_or_else(|e| e.into_inner());
        let (build, swapped) = {
            let i = self.lock();
            (i.launcher.clone(), i.swapped.clone())
        };
        let build = build.ok_or_else(|| Error::new(Code::NoBuild, "no newer launcher"))?;
        if swapped.as_ref() == Some(&build.version) {
            return Ok(self.exe.clone());
        }
        let dir = self.data.join("launcher");
        fs::create_dir_all(&dir).map_err(|e| Error::file(&dir, e))?;
        let file = dir.join(&build.asset.name);
        let result = self.net.download(&build.asset, &file, &|_| {}).and_then(|()| selfupdate::swap(&file, &self.exe));
        let _ = fs::remove_dir_all(&dir);
        self.change(|i| match &result {
            Ok(()) => i.swapped = Some(build.version.clone()),
            Err(_) => i.gave_up = true,
        });
        result.map(|()| self.exe.clone())
    }

    // asks if now is a good moment to quit, and keeps it one. halfway through a swap there's no jar in the mods folder
    pub fn quitting(&self, yes: bool) -> Result<()> {
        let mut i = self.lock();
        if yes && !matches!(i.phase, Phase::Idle | Phase::Checking) {
            return Err(Error::new(Code::Unknown, "busy"));
        }
        i.quitting = yes;
        Ok(())
    }

    // every few seconds. finishes an update that was waiting for minecraft to close, and keeps ourselves up to date
    pub fn tick(&self) {
        let ourselves = {
            let i = self.lock();
            let new = i.launcher.as_ref().is_some_and(|b| i.swapped.as_ref() != Some(&b.version));
            new && i.config.auto_update && !i.gave_up && i.phase == Phase::Idle
        };
        if ourselves {
            // quiet, there's a button for it when this doesn't work
            let _ = self.update_self();
        }
        if self.lock().waiting.is_none() {
            return;
        }
        // the mod has an updater too and it's quicker than us, so look again before touching anything
        self.rescan();
        let s = self.state();
        if !s.waiting_for_game {
            return;
        }
        if s.action == Action::None {
            self.change(|i| i.waiting = None);
            return;
        }
        let jar = s.installed.map(|j| Path::new(&s.mods.path).join(j.file));
        if jar.is_none_or(|p| mods::let_go(&p)) {
            let _ = self.install();
        }
    }
}

#[cfg(test)]
mod tests;
