use std::path::PathBuf;
use std::process::Command;
use std::thread;
use std::time::{Duration, Instant};

use soprano_launcher_core::{Code, Error, Host, Result};
use windows_sys::Win32::Foundation::{CloseHandle, HWND, INVALID_HANDLE_VALUE, LPARAM};
use windows_sys::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, PROCESSENTRY32W, Process32FirstW, Process32NextW, TH32CS_SNAPPROCESS,
};
use windows_sys::Win32::System::Threading::{OpenProcess, PROCESS_TERMINATE, TerminateProcess};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    EnumWindows, GetWindowThreadProcessId, IsWindowVisible, PostMessageW, WM_CLOSE,
};
use windows_sys::core::BOOL;

const STORE_PACKAGE: &str = "Microsoft.4297127D64EC6_8wekyb3d8bbwe";

pub struct Windows;

// bedrock is Minecraft.Windows.exe, that one can stay open
const LAUNCHERS: [&str; 2] = ["MinecraftLauncher.exe", "Minecraft.exe"];

fn pids(names: &[&str]) -> Vec<u32> {
    let mut pids = vec![];
    // SAFETY: plain toolhelp loop. the entry is zeroed with its size set, and the handle is checked and closed
    unsafe {
        let snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
        if snapshot == INVALID_HANDLE_VALUE {
            return pids;
        }
        let mut entry: PROCESSENTRY32W = std::mem::zeroed();
        entry.dwSize = size_of::<PROCESSENTRY32W>() as u32;
        let mut more = Process32FirstW(snapshot, &mut entry) != 0;
        while more {
            let len = entry.szExeFile.iter().position(|c| *c == 0).unwrap_or(entry.szExeFile.len());
            let name = String::from_utf16_lossy(&entry.szExeFile[..len]);
            if names.iter().any(|n| n.eq_ignore_ascii_case(&name)) {
                pids.push(entry.th32ProcessID);
            }
            more = Process32NextW(snapshot, &mut entry) != 0;
        }
        CloseHandle(snapshot);
    }
    pids
}

// same as clicking the x on every window these processes have
unsafe extern "system" fn ask_to_close(window: HWND, pids: LPARAM) -> BOOL {
    // SAFETY: pids is the Vec in close, which outlives EnumWindows
    unsafe {
        let mut pid = 0;
        GetWindowThreadProcessId(window, &mut pid);
        if (*(pids as *const Vec<u32>)).contains(&pid) && IsWindowVisible(window) != 0 {
            PostMessageW(window, WM_CLOSE, 0, 0);
        }
    }
    1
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
    let targets = pids(names);
    // SAFETY: the callback only runs during this call and only reads targets
    unsafe { EnumWindows(Some(ask_to_close), &raw const targets as LPARAM) };
    if gone_within(names, Duration::from_secs(6)) {
        return true;
    }
    // its window is shut and its helpers like to hang around. the game is its own process, this doesn't touch it
    for pid in pids(names) {
        // SAFETY: the handle is checked and closed
        unsafe {
            let process = OpenProcess(PROCESS_TERMINATE, 0, pid);
            if !process.is_null() {
                TerminateProcess(process, 0);
                CloseHandle(process);
            }
        }
    }
    gone_within(names, Duration::from_secs(4))
}

fn env(key: &str) -> PathBuf {
    std::env::var_os(key).unwrap_or_default().into()
}

impl Windows {
    pub fn find() -> Self {
        Self
    }

    pub fn minecraft_dir(&self) -> PathBuf {
        env("APPDATA").join(".minecraft")
    }
}

impl Host for Windows {
    fn launcher_running(&self) -> bool {
        !pids(&LAUNCHERS).is_empty()
    }

    fn close_launcher(&self) -> Result<()> {
        if close(&LAUNCHERS) { Ok(()) } else { Err(Error::new(Code::LauncherOpen, "it didn't want to close")) }
    }

    fn open_minecraft(&self) -> Result<()> {
        let go = |cmd: &mut Command| match cmd.spawn() {
            Ok(_) => Ok(()),
            Err(e) => Err(Error::new(Code::NoMinecraft, e.to_string())),
        };
        // the store version can't be started by path, windows wants to do that itself
        if env("LOCALAPPDATA").join("Packages").join(STORE_PACKAGE).is_dir() {
            return go(Command::new("explorer.exe").arg(format!("shell:AppsFolder\\{STORE_PACKAGE}!Minecraft")));
        }
        let exe = ["ProgramFiles(x86)", "ProgramFiles"]
            .iter()
            .map(|p| env(p).join("Minecraft Launcher").join("MinecraftLauncher.exe"))
            .find(|p| p.is_file())
            .ok_or_else(|| Error::new(Code::NoMinecraft, "no minecraft launcher on this pc"))?;
        go(&mut Command::new(exe))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // stand-ins under our own names, so nobody's real launcher gets closed by cargo test
    fn start(real: &str, name: &str, args: &[&str]) -> std::process::Child {
        let exe = std::env::temp_dir().join(name);
        std::fs::copy(env("SystemRoot").join("System32").join(real), &exe).unwrap();
        Command::new(exe).args(args).spawn().unwrap()
    }

    #[test]
    #[ignore = "needs a real desktop, opens a window"]
    fn asks_nicely_first() {
        let name = "soprano-test-window.exe";
        // charmap keeps its text in a separate file and quits without it
        let text = std::env::temp_dir().join("en-US");
        std::fs::create_dir_all(&text).unwrap();
        let mui = env("SystemRoot").join("System32").join("en-US").join("charmap.exe.mui");
        std::fs::copy(mui, text.join(format!("{name}.mui"))).unwrap();
        let mut child = start("charmap.exe", name, &[]);
        thread::sleep(Duration::from_secs(2));
        assert_eq!(pids(&[name]).len(), 1);
        let begin = Instant::now();
        assert!(close(&[name]));
        assert!(begin.elapsed() < Duration::from_secs(5), "had to be killed");
        child.wait().unwrap();
    }

    #[test]
    #[ignore = "takes six seconds"]
    fn then_stops_what_is_left() {
        let name = "soprano-test-helper.exe";
        let mut child = start("PING.EXE", name, &["-n", "60", "127.0.0.1"]);
        assert!(close(&[name]));
        assert!(!child.wait().unwrap().success() || pids(&[name]).is_empty());
    }
}
