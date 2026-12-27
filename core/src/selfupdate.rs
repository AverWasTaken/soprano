// swapping the exe we're running from. windows won't let you overwrite a running program but renaming it is fine, so the
// old one steps aside and gets deleted by the next start. linux doesn't mind either way, so it does the same
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};

use crate::error::{Code, Error, Result};

// how a program starts here
pub const MAGIC: &[u8] = if cfg!(target_os = "linux") { b"\x7fELF" } else { b"MZ" };

fn beside(exe: &Path, what: &str) -> PathBuf {
    let name = exe.file_name().unwrap_or_default().to_string_lossy();
    exe.with_file_name(format!("{name}.{what}"))
}

pub fn clean_up(exe: &Path) {
    let _ = fs::remove_file(beside(exe, "old"));
    let _ = fs::remove_file(beside(exe, "new"));
}

pub fn swap(new: &Path, exe: &Path) -> Result<()> {
    let mut magic = [0; MAGIC.len()];
    let program = fs::File::open(new).and_then(|mut f| f.read_exact(&mut magic)).is_ok() && magic == MAGIC;
    if !program {
        return Err(Error::new(Code::BadDownload, "the new launcher isn't a program"));
    }
    let (staged, old) = (beside(exe, "new"), beside(exe, "old"));
    // a download isn't executable on linux, so it gets the permissions of the one it replaces
    let copied = fs::copy(new, &staged).and_then(|_| fs::set_permissions(&staged, fs::metadata(exe)?.permissions()));
    let done = copied.and_then(|()| {
        // when the old one won't go it's the one that's running, from an update earlier today that nobody restarted
        // for. then nothing is running at exe and it can just be replaced
        if fs::remove_file(&old).is_err() && old.exists() {
            return fs::rename(&staged, exe);
        }
        fs::rename(exe, &old)?;
        fs::rename(&staged, exe).inspect_err(|_| {
            let _ = fs::rename(&old, exe);
        })
    });
    done.map_err(|e| {
        let _ = fs::remove_file(&staged);
        Error::file(exe, e)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn swaps_and_cleans_up() {
        let t = tempfile::tempdir().unwrap();
        let (exe, new) = (t.path().join("SopranoLauncher.exe"), t.path().join("download"));
        let program = |text: &str| [MAGIC, text.as_bytes()].concat();
        fs::write(&exe, program("one")).unwrap();
        fs::write(&new, "<html>").unwrap();
        assert!(swap(&new, &exe).is_err());
        assert_eq!(fs::read(&exe).unwrap(), program("one"));
        fs::write(&new, program("two")).unwrap();
        swap(&new, &exe).unwrap();
        fs::write(&new, program("three")).unwrap();
        swap(&new, &exe).unwrap();
        assert_eq!(fs::read(&exe).unwrap(), program("three"));
        clean_up(&exe);
        assert_eq!(fs::read_dir(t.path()).unwrap().count(), 2);
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn swaps_twice_while_running() {
        use std::os::unix::fs::PermissionsExt;
        let t = tempfile::tempdir().unwrap();
        let (exe, new) = (t.path().join("SopranoLauncher"), t.path().join("download"));
        fs::copy("/usr/bin/sleep", &exe).unwrap();
        let mut running = std::process::Command::new(&exe).arg("30").spawn().unwrap();
        for _ in 0..2 {
            // the way a download lands, nobody can run this yet
            fs::write(&new, fs::read("/usr/bin/true").unwrap()).unwrap();
            fs::set_permissions(&new, fs::Permissions::from_mode(0o644)).unwrap();
            swap(&new, &exe).unwrap();
            assert_eq!(fs::metadata(&exe).unwrap().permissions().mode() & 0o111, 0o111);
        }
        assert!(running.try_wait().unwrap().is_none());
        running.kill().unwrap();
        running.wait().unwrap();
        clean_up(&exe);
        assert_eq!(fs::read_dir(t.path()).unwrap().count(), 2);
    }

    // plain files don't show any of this, windows only gets difficult about programs that are running
    #[cfg(windows)]
    #[test]
    fn swaps_twice_while_running() {
        let t = tempfile::tempdir().unwrap();
        let (exe, new) = (t.path().join("SopranoLauncher.exe"), t.path().join("download"));
        fs::copy(r"C:\Windows\System32\PING.EXE", &exe).unwrap();
        let mut running = std::process::Command::new(&exe).args(["-n", "30", "127.0.0.1"]).spawn().unwrap();
        for text in ["MZ two", "MZ three", "MZ four"] {
            fs::write(&new, text).unwrap();
            swap(&new, &exe).unwrap();
            assert_eq!(fs::read_to_string(&exe).unwrap(), text);
        }
        running.kill().unwrap();
        running.wait().unwrap();
        clean_up(&exe);
        assert_eq!(fs::read_dir(t.path()).unwrap().count(), 2);
    }
}
