use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, ExitStatus, Stdio};
use std::thread;
use std::time::{Duration, Instant};

use soprano_launcher_core::{Code, Error, Host, Result};

const FLATPAK: &str = "com.mojang.Minecraft";
const PROFILES: &str = "launcher_profiles.json";

// it unpacks a second copy of itself into .minecraft and runs that, both have this name. so does the one in the
// flatpak. the game is java, that one never matches
const LAUNCHERS: [&str; 1] = ["minecraft-launcher"];

pub struct Linux {
    home: PathBuf,
    // the flatpak has a .minecraft of its own, so the folder and the way to open it have to go together
    flatpak: bool,
}

fn pids(names: &[&str]) -> Vec<libc::pid_t> {
    let Ok(processes) = fs::read_dir("/proc") else { return vec![] };
    processes
        .flatten()
        .filter_map(|p| {
            let pid = p.file_name().to_str()?.parse().ok()?;
            // not comm, that stops after 15 letters. and this doesn't work for zombies, which is just as well
            let exe = fs::read_link(p.path().join("exe")).ok()?;
            let name = exe.file_name()?.to_str()?;
            // the package got updated while it was running
            let name = name.strip_suffix(" (deleted)").unwrap_or(name);
            names.contains(&name).then_some(pid)
        })
        .collect()
}

fn signal(names: &[&str], signal: libc::c_int) {
    for pid in pids(names) {
        // SAFETY: just a syscall, and pids only has real process ids in it, never 0 or -1
        unsafe { libc::kill(pid, signal) };
    }
}

fn gone_within(names: &[&str], time: Duration) -> bool {
    let start = Instant::now();
    while start.elapsed() < time {
        if pids(names).is_empty() {
            return true;
        }
        thread::sleep(Duration::from_millis(200));
    }
    false
}

fn close(names: &[&str]) -> bool {
    signal(names, libc::SIGTERM);
    if gone_within(names, Duration::from_secs(6)) {
        return true;
    }
    signal(names, libc::SIGKILL);
    gone_within(names, Duration::from_secs(4))
}

fn native() -> Option<PathBuf> {
    let path = std::env::var_os("PATH").unwrap_or_default();
    let dirs: Vec<PathBuf> = std::env::split_paths(&path).collect();
    // arch wraps it in a script that works around a crash, and that's what its menu entry starts
    ["minecraft-launcher.sh", "minecraft-launcher"]
        .iter()
        .flat_map(|name| dirs.iter().map(move |d| d.join(name)))
        .chain([PathBuf::from("/opt/minecraft-launcher/minecraft-launcher")])
        .find(|p| p.is_file())
}

fn flatpak_dir(home: &Path) -> PathBuf {
    home.join(".var/app").join(FLATPAK).join(".minecraft")
}

// its folder stays behind when it gets uninstalled, so only flatpak itself knows
fn flatpak_installed() -> bool {
    let mut cmd = Command::new("flatpak");
    cmd.args(["info", FLATPAK]).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    cmd.status().is_ok_and(|s| s.success())
}

// with both installed it's the normal one, unless only the flatpak has ever been opened
fn use_flatpak(home: &Path, native: bool, flatpak: bool) -> bool {
    let opened = |dir: PathBuf| dir.join(PROFILES).is_file();
    flatpak && (!native || (opened(flatpak_dir(home)) && !opened(home.join(".minecraft"))))
}

// flatpak run starts fine and only then finds out it can't. when it works it stays around as long as the launcher does,
// or leaves happy because one was already open
fn failed_within(child: &mut Child, time: Duration) -> Option<ExitStatus> {
    let start = Instant::now();
    loop {
        if let Ok(Some(status)) = child.try_wait() {
            return Some(status).filter(|s| !s.success());
        }
        if start.elapsed() >= time {
            return None;
        }
        thread::sleep(Duration::from_millis(50));
    }
}

impl Linux {
    pub fn find() -> Self {
        let home = std::env::home_dir().unwrap_or_default();
        let flatpak = use_flatpak(&home, native().is_some(), flatpak_installed());
        Self { home, flatpak }
    }

    pub fn minecraft_dir(&self) -> PathBuf {
        if self.flatpak { flatpak_dir(&self.home) } else { self.home.join(".minecraft") }
    }
}

impl Host for Linux {
    fn launcher_running(&self) -> bool {
        !pids(&LAUNCHERS).is_empty()
    }

    fn close_launcher(&self) -> Result<()> {
        if close(&LAUNCHERS) { Ok(()) } else { Err(Error::new(Code::LauncherOpen, "it didn't want to close")) }
    }

    fn open_minecraft(&self) -> Result<()> {
        use std::os::unix::process::CommandExt;
        let mut cmd = if self.flatpak {
            let mut cmd = Command::new("flatpak");
            cmd.args(["run", FLATPAK]);
            cmd
        } else {
            Command::new(native().ok_or_else(|| Error::new(Code::NoMinecraft, "no minecraft launcher on this pc"))?)
        };
        // its own group, or ctrl+c in the terminal we were started from takes the game down too
        cmd.stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null()).process_group(0);
        let mut child = cmd.spawn().map_err(|e| Error::new(Code::NoMinecraft, e.to_string()))?;
        if self.flatpak
            && let Some(status) = failed_within(&mut child, Duration::from_secs(2))
        {
            return Err(Error::new(Code::NoMinecraft, format!("flatpak run {FLATPAK}: {status}")));
        }
        // someone has to wait for it, or it stays around as a zombie
        thread::spawn(move || child.wait());
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // stand-ins under our own names, so nobody's real launcher gets closed by cargo test
    fn start(name: &str, real: &str, args: &[&str]) -> (PathBuf, std::process::Child) {
        let dir = std::env::temp_dir().join(format!("{name}-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        fs::copy(real, dir.join(name)).unwrap();
        let child = Command::new(dir.join(name)).args(args).spawn().unwrap();
        (dir, child)
    }

    #[test]
    fn asks_nicely_first() {
        use std::os::unix::process::ExitStatusExt;
        // longer than the 15 letters the kernel keeps in comm
        let name = "soprano-test-launcher";
        let (dir, mut child) = start(name, "/usr/bin/sleep", &["60"]);
        assert_eq!(pids(&[name]), [child.id() as libc::pid_t]);
        assert!(close(&[name]));
        assert_eq!(child.wait().unwrap().signal(), Some(libc::SIGTERM));
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    #[ignore = "takes six seconds"]
    fn then_stops_what_is_left() {
        use std::os::unix::process::ExitStatusExt;
        let name = "soprano-test-stubborn";
        let (dir, mut child) = start(name, "/usr/bin/bash", &["-c", "trap '' TERM; while :; do sleep 1; done"]);
        thread::sleep(Duration::from_millis(500));
        assert!(close(&[name]));
        assert_eq!(child.wait().unwrap().signal(), Some(libc::SIGKILL));
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn notices_when_it_fails_right_away() {
        let run = |script: &str| Command::new("sh").args(["-c", script]).spawn().unwrap();
        let time = Duration::from_millis(500);
        assert_eq!(failed_within(&mut run("exit 1"), time).unwrap().code(), Some(1));
        assert!(failed_within(&mut run("exit 0"), time).is_none());
        let mut open = run("exec sleep 30");
        assert!(failed_within(&mut open, time).is_none());
        open.kill().unwrap();
        open.wait().unwrap();
    }

    #[test]
    fn picks_the_minecraft_that_gets_used() {
        let home = std::env::temp_dir().join(format!("soprano-test-home-{}", std::process::id()));
        let _ = fs::remove_dir_all(&home);
        let sandbox = flatpak_dir(&home);
        fs::create_dir_all(&sandbox).unwrap();
        fs::create_dir_all(home.join(".minecraft")).unwrap();
        // neither one opened yet
        assert!(!use_flatpak(&home, true, true) && use_flatpak(&home, false, true));
        fs::write(sandbox.join(PROFILES), "{}").unwrap();
        assert!(use_flatpak(&home, true, true));
        // the flatpak is gone and left its profile behind, the normal one is brand new
        assert!(!use_flatpak(&home, true, false) && !use_flatpak(&home, false, false));
        fs::write(home.join(".minecraft").join(PROFILES), "{}").unwrap();
        // and the other way around
        assert!(!use_flatpak(&home, true, true) && use_flatpak(&home, false, true));
        fs::remove_dir_all(home).unwrap();
    }
}
