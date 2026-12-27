use std::collections::HashMap;
use std::fs;
use std::io::{self, Read};
use std::path::{Path, PathBuf};
use std::time::SystemTime;

use serde_json::Value;

use crate::error::{Code, Error, Result};
use crate::version;

// soprano kept baritone's mod id so other mods still find it, which also means fabric won't load both
const MOD_ID: &str = "baritone";
const BACKUPS_KEPT: usize = 2;

#[derive(Clone, Debug, PartialEq)]
pub struct Jar {
    pub path: PathBuf,
    pub id: String,
    pub name: String,
    pub version: String,
    // any one of these has to match. empty means the mod doesn't say
    pub minecraft: Vec<String>,
    pub bundles_via: bool,
}

impl Jar {
    pub fn is_ours(&self) -> bool {
        self.id == MOD_ID
    }

    pub fn is_soprano(&self) -> bool {
        self.is_ours() && self.name == "Soprano"
    }

    pub fn unoptimized(&self) -> bool {
        self.file().contains("-unoptimized-")
    }

    pub fn file(&self) -> String {
        self.path.file_name().unwrap_or_default().to_string_lossy().into_owned()
    }

    pub fn accepts(&self, minecraft: &str) -> bool {
        let Some(mc) = version::minecraft(minecraft) else { return true };
        self.minecraft.is_empty() || self.minecraft.iter().any(|p| version::accepts(p, &mc).unwrap_or(true))
    }
}

pub fn read_jar(path: &Path) -> Option<Jar> {
    let mut zip = zip::ZipArchive::new(io::BufReader::new(fs::File::open(path).ok()?)).ok()?;
    let mut text = String::new();
    // nobody's fabric.mod.json is a megabyte unless they're up to something
    zip.by_name("fabric.mod.json").ok()?.take(1 << 20).read_to_string(&mut text).ok()?;
    // plenty of mods have raw newlines in their description. fabric's parser shrugs, serde doesn't
    let text: String = text.chars().map(|c| if c.is_control() { ' ' } else { c }).collect();
    let json: Value = serde_json::from_str(text.trim_start_matches('\u{feff}')).ok()?;
    let str = |k: &str| json[k].as_str().unwrap_or_default().to_owned();
    let minecraft = match &json["depends"]["minecraft"] {
        Value::String(s) => vec![s.clone()],
        Value::Array(a) => a.iter().filter_map(|v| v.as_str().map(str::to_owned)).collect(),
        _ => vec![],
    };
    let id = str("id");
    Some(Jar {
        path: path.to_owned(),
        name: json["name"].as_str().unwrap_or(&id).to_owned(),
        version: str("version"),
        bundles_via: !json["depends"]["viafabricplus"].is_null(),
        minecraft,
        id,
    })
}

// opening a hundred jars takes a moment and the ui asks a lot, so each file is only read again when it changed
#[derive(Default)]
pub struct Scanner {
    seen: HashMap<PathBuf, (SystemTime, u64, Option<Jar>)>,
}

impl Scanner {
    pub fn scan(&mut self, dir: &Path) -> Vec<Jar> {
        let Ok(entries) = fs::read_dir(dir) else { return vec![] };
        let mut jars = vec![];
        for path in entries.flatten().map(|e| e.path()) {
            if !path.extension().is_some_and(|e| e.eq_ignore_ascii_case("jar")) {
                continue;
            }
            let Ok(meta) = fs::metadata(&path) else { continue };
            if !meta.is_file() {
                continue;
            }
            let modified = meta.modified().unwrap_or(SystemTime::UNIX_EPOCH);
            let hit = self.seen.get(&path).filter(|s| s.0 == modified && s.1 == meta.len());
            let jar = match hit {
                Some(s) => s.2.clone(),
                None => {
                    let jar = read_jar(&path);
                    self.seen.insert(path, (modified, meta.len(), jar.clone()));
                    jar
                }
            };
            jars.extend(jar);
        }
        jars.sort_by(|a, b| a.path.cmp(&b.path));
        jars
    }
}

// the checksum says these are github's bytes, this says github had the right thing. a mixed up upload would
// otherwise get swapped in and crash the game
pub fn verify(path: &Path, raw_version: &str, minecraft: &str) -> Result<()> {
    let bad = |why: String| Err(Error::new(Code::BadDownload, why));
    match read_jar(path) {
        None => bad("the download isn't a fabric mod".into()),
        Some(j) if !j.is_soprano() => bad(format!("the download is {} ({})", j.name, j.id)),
        Some(j) if j.version != raw_version => bad(format!("the download says it's {}, not {raw_version}", j.version)),
        Some(j) if !j.accepts(minecraft) => bad(format!("the download is for minecraft {}", j.minecraft.join(", "))),
        Some(_) => Ok(()),
    }
}

// windows won't let go of a jar java has open: 32 is a sharing violation, 33 a lock. 5 is plain access denied,
// which is a permissions thing and not the game
fn held_open(e: &io::Error) -> bool {
    cfg!(windows) && matches!(e.raw_os_error(), Some(32 | 33))
}

// linux does let go of it, and then the game goes looking for a class in a jar that isn't there anymore. so ask who has
// it open. by inode and not by name, the flatpak sees the same file under another path
#[cfg(target_os = "linux")]
fn in_use(path: &Path) -> bool {
    use std::os::unix::fs::MetadataExt;
    let Ok(jar) = fs::metadata(path) else { return false };
    let Ok(processes) = fs::read_dir("/proc") else { return false };
    processes
        .flatten()
        .filter(|p| p.file_name().to_string_lossy().bytes().all(|b| b.is_ascii_digit()))
        // other people's processes don't let us look, and they aren't playing on our .minecraft
        .filter_map(|p| fs::read_dir(p.path().join("fd")).ok())
        .flat_map(|open| open.flatten())
        .filter_map(|fd| fs::metadata(fd.path()).ok())
        .any(|m| (m.dev(), m.ino()) == (jar.dev(), jar.ino()))
}

// renaming a file to its own name does nothing, except fail on windows while java has it open
#[cfg(not(target_os = "linux"))]
fn in_use(path: &Path) -> bool {
    fs::rename(path, path).is_err_and(|e| held_open(&e))
}

// can the jar be replaced yet. a lot cheaper than hashing 77 MB every five seconds to find out the same thing
pub fn let_go(path: &Path) -> bool {
    !in_use(path) && fs::rename(path, path).is_ok()
}

fn swap_error(path: &Path, e: io::Error) -> Error {
    if held_open(&e) { Error::new(Code::GameOpen, format!("{}: {e}", path.display())) } else { Error::file(path, e) }
}

// rename, or copy and delete when the backup lives on another drive
fn move_file(from: &Path, to: &Path) -> io::Result<()> {
    match fs::rename(from, to) {
        Ok(()) => Ok(()),
        Err(e) if held_open(&e) => Err(e),
        Err(_) => {
            fs::copy(from, to)?;
            fs::remove_file(from).inspect_err(|_| {
                let _ = fs::remove_file(to);
            })
        }
    }
}

// new jar in, every soprano or baritone that was there out to the backup folder. either all of it happens or the
// folder ends up like it was, half a swap is a game with no mod in it
pub fn swap_in(new: &Path, mods: &Path, backups: &Path) -> Result<PathBuf> {
    fs::create_dir_all(mods).map_err(|e| Error::file(mods, e))?;
    fs::create_dir_all(backups).map_err(|e| Error::file(backups, e))?;
    let name = new.file_name().unwrap_or_default();
    let dest = mods.join(name);
    // not .jar, so fabric doesn't load it if we die right here
    let staged = mods.join(format!("{}.soprano-tmp", name.to_string_lossy()));
    let copied = fs::copy(new, &staged).map_err(|e| Error::file(&staged, e));

    let mut moved: Vec<(PathBuf, PathBuf)> = vec![];
    let result = copied.and_then(|_| {
        let stamp = SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).map(|d| d.as_millis()).unwrap_or(0);
        for old in Scanner::default().scan(mods).into_iter().filter(Jar::is_ours) {
            if in_use(&old.path) {
                return Err(Error::new(Code::GameOpen, format!("{} is open", old.path.display())));
            }
            let to = backups.join(format!("{stamp}-{}", old.file()));
            move_file(&old.path, &to).map_err(|e| swap_error(&old.path, e))?;
            moved.push((old.path, to));
        }
        fs::rename(&staged, &dest).map_err(|e| swap_error(&dest, e))
    });
    if let Err(e) = result {
        for (from, to) in moved.iter().rev() {
            let _ = move_file(to, from);
        }
        let _ = fs::remove_file(&staged);
        return Err(e);
    }
    prune(backups);
    Ok(dest)
}

// the names start with a timestamp, so sorted is oldest first
fn prune(backups: &Path) {
    let Ok(entries) = fs::read_dir(backups) else { return };
    let mut old: Vec<PathBuf> = entries.flatten().map(|e| e.path()).filter(|p| p.is_file()).collect();
    old.sort();
    for p in old.iter().rev().skip(BACKUPS_KEPT) {
        let _ = fs::remove_file(p);
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use std::io::Write;

    pub fn jar_bytes(json: Value) -> Vec<u8> {
        let mut zip = zip::ZipWriter::new(io::Cursor::new(vec![]));
        zip.start_file("fabric.mod.json", zip::write::SimpleFileOptions::default()).unwrap();
        zip.write_all(json.to_string().as_bytes()).unwrap();
        zip.finish().unwrap().into_inner()
    }

    pub fn soprano(version: &str, minecraft: &str) -> Vec<u8> {
        jar_bytes(serde_json::json!({ "id": "baritone", "name": "Soprano", "version": version, "depends": { "minecraft": minecraft } }))
    }

    #[test]
    fn swaps_and_keeps_a_backup() {
        let t = tempfile::tempdir().unwrap();
        let (mods, backups) = (t.path().join("mods"), t.path().join("backups"));
        fs::create_dir_all(&mods).unwrap();
        let baritone = jar_bytes(serde_json::json!({ "id": "baritone", "name": "Baritone", "version": "1.15.0" }));
        fs::write(mods.join("baritone-api.jar"), &baritone).unwrap();
        fs::write(mods.join("soprano-old.jar"), soprano("1.1.7", "~26.3")).unwrap();
        let sodium = jar_bytes(serde_json::json!({ "id": "sodium", "name": "Sodium", "version": "1" }));
        fs::write(mods.join("sodium.jar"), &sodium).unwrap();
        let new = t.path().join("soprano-new.jar");
        fs::write(&new, soprano("1.3.0", "~26.4")).unwrap();

        swap_in(&new, &mods, &backups).unwrap();
        let mut left: Vec<String> = fs::read_dir(&mods).unwrap().flatten().map(|e| e.file_name().into_string().unwrap()).collect();
        left.sort();
        assert_eq!(left, ["sodium.jar", "soprano-new.jar"]);
        assert_eq!(fs::read_dir(&backups).unwrap().count(), 2);
        assert!(new.exists());
        // same file again, and again: still one jar, and backups don't pile up
        swap_in(&new, &mods, &backups).unwrap();
        swap_in(&new, &mods, &backups).unwrap();
        assert_eq!(fs::read_dir(&mods).unwrap().count(), 2);
        assert_eq!(fs::read_dir(&backups).unwrap().count(), BACKUPS_KEPT);
    }

    #[test]
    fn puts_everything_back_when_it_fails() {
        let t = tempfile::tempdir().unwrap();
        let (mods, backups) = (t.path().join("mods"), t.path().join("backups"));
        fs::create_dir_all(&mods).unwrap();
        let old = soprano("1.1.7", "~26.3");
        fs::write(mods.join("soprano-old.jar"), &old).unwrap();
        // a folder with the new jar's name makes the very last rename fail
        fs::create_dir_all(mods.join("new.jar/x")).unwrap();
        let new = t.path().join("new.jar");
        fs::write(&new, soprano("1.3.0", "~26.4")).unwrap();
        assert_eq!(swap_in(&new, &mods, &backups).unwrap_err().code, Code::File);
        assert_eq!(fs::read(mods.join("soprano-old.jar")).unwrap(), old);
        assert_eq!(fs::read_dir(&mods).unwrap().count(), 2);
    }

    #[test]
    fn verify_wants_the_right_jar() {
        let t = tempfile::tempdir().unwrap();
        let p = t.path().join("a.jar");
        fs::write(&p, soprano("1.3.0", "~26.4")).unwrap();
        assert!(verify(&p, "1.3.0", "26.4").is_ok());
        assert!(verify(&p, "1.3.1", "26.4").is_err());
        assert!(verify(&p, "1.3.0", "26.3").is_err());
        fs::write(&p, b"<html>sign in to the hotel wifi</html>").unwrap();
        assert!(verify(&p, "1.3.0", "26.4").is_err());
    }
}
