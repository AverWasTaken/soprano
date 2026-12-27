// no console window behind the launcher
#![windows_subsystem = "windows"]

#[cfg(target_os = "linux")]
mod linux;
#[cfg(windows)]
mod windows;

use std::sync::Arc;
use std::thread;
use std::time::Duration;

use soprano_launcher_core::{Code, Error, Launcher, Result, State as Snapshot, Web};
use tauri::{AppHandle, Emitter, Manager, State, WebviewWindow, WindowEvent};

#[cfg(target_os = "linux")]
use linux::Linux as Desktop;
#[cfg(windows)]
use windows::Windows as Desktop;

const DISCORD: &str = "https://discord.gg/ccjQaGSSkT";
const WEBSITE: &str = "https://soprano.jusjcb.xyz";
// always the launcher, the jars never get marked as latest
const LAUNCHER: &str = "https://github.com/AverWasTaken/soprano/releases/latest";
#[cfg(windows)]
const WEBVIEW2: &str = "https://go.microsoft.com/fwlink/p/?LinkId=2124703";
const TICK: Duration = Duration::from_secs(5);
// github allows 60 of these an hour without an account
const CHECK_EVERY: u32 = 30 * 60 / 5;

type Shared<'a> = State<'a, Arc<Launcher>>;

// tauri runs plain commands on the window's own thread, and a frozen window for 77 MB is not a look
async fn off_thread<T: Send + 'static>(l: &Shared<'_>, f: impl FnOnce(&Launcher) -> Result<T> + Send + 'static) -> Result<T> {
    let l = l.inner().clone();
    tauri::async_runtime::spawn_blocking(move || f(&l))
        .await
        .unwrap_or_else(|e| Err(Error::new(Code::Unknown, e.to_string())))
}

fn show(what: impl AsRef<std::ffi::OsStr>) -> Result<()> {
    open::that_detached(what).map_err(|e| Error::new(Code::Unknown, e.to_string()))
}

#[tauri::command]
async fn get_state(l: Shared<'_>) -> Result<Snapshot> {
    off_thread(&l, |l| Ok(l.state())).await
}

#[tauri::command]
async fn select_line(l: Shared<'_>, id: String) -> Result<()> {
    off_thread(&l, move |l| l.select_line(&id)).await
}

#[tauri::command]
async fn check(l: Shared<'_>) -> Result<()> {
    off_thread(&l, |l| l.check(false)).await
}

#[tauri::command]
async fn install(l: Shared<'_>) -> Result<()> {
    off_thread(&l, |l| l.install()).await
}

#[tauri::command]
async fn play(l: Shared<'_>, close_launcher: Option<bool>) -> Result<()> {
    off_thread(&l, move |l| l.play(close_launcher.unwrap_or(false))).await
}

#[tauri::command]
async fn open_mods(l: Shared<'_>) -> Result<()> {
    off_thread(&l, |l| show(l.mods_dir()?)).await
}

#[tauri::command]
async fn choose_folder(l: Shared<'_>, window: WebviewWindow) -> Result<()> {
    let start = l.mods_dir().ok();
    let mut dialog = rfd::AsyncFileDialog::new().set_parent(&window);
    if let Some(dir) = start {
        dialog = dialog.set_directory(dir);
    }
    let Some(picked) = dialog.pick_folder().await else { return Ok(()) };
    let path = picked.path().to_owned();
    off_thread(&l, move |l| l.set_folder(Some(path))).await
}

#[tauri::command]
async fn reset_folder(l: Shared<'_>) -> Result<()> {
    off_thread(&l, |l| l.set_folder(None)).await
}

#[tauri::command]
async fn set_setting(l: Shared<'_>, key: String, value: bool) -> Result<()> {
    off_thread(&l, move |l| l.set_setting(&key, value)).await
}

#[tauri::command]
async fn open_link(l: Shared<'_>, which: String) -> Result<()> {
    off_thread(&l, move |l| match which.as_str() {
        "discord" => show(DISCORD),
        "website" => show(WEBSITE),
        "launcher" => show(LAUNCHER),
        "release" => l.release_url().map_or(Ok(()), show),
        _ => Err(Error::new(Code::Unknown, format!("no link called {which}"))),
    })
    .await
}

#[tauri::command]
async fn dismiss_error(l: Shared<'_>) -> Result<()> {
    off_thread(&l, |l| {
        l.dismiss_error();
        Ok(())
    })
    .await
}

#[tauri::command]
async fn update_launcher(l: Shared<'_>, app: AppHandle) -> Result<()> {
    let exe = off_thread(&l, |l| l.update_self()).await?;
    // they may have clicked install during that download. then it's in place, and restarting can wait
    l.quitting(true)?;
    // or the new one finds us still here, brings us to the front and leaves
    tauri_plugin_single_instance::destroy(&app);
    if let Err(e) = std::process::Command::new(&exe).spawn() {
        l.quitting(false)?;
        return Err(Error::new(Code::File, e.to_string()));
    }
    app.exit(0);
    Ok(())
}

#[tauri::command]
fn win_minimize(window: WebviewWindow) {
    let _ = window.minimize();
}

#[tauri::command]
fn win_close(window: WebviewWindow) {
    let _ = window.close();
}

fn background(l: Arc<Launcher>) {
    thread::spawn(move || {
        let _ = l.check(true);
        for n in 1u32.. {
            thread::sleep(TICK);
            l.tick();
            if n % CHECK_EVERY == 0 {
                let _ = l.check(true);
            }
        }
    });
}

fn setup(app: &AppHandle) -> std::result::Result<(), Box<dyn std::error::Error>> {
    let data = match std::env::var_os("SOPRANO_LAUNCHER_DATA") {
        Some(dir) => dir.into(),
        None => app.path().app_local_data_dir()?,
    };
    let desktop = Desktop::find();
    // for trying things without going near a real .minecraft
    let minecraft = std::env::var_os("SOPRANO_MINECRAFT_DIR").map_or_else(|| desktop.minecraft_dir(), Into::into);
    let handle = app.clone();
    let emit = move |s: Snapshot| {
        let _ = handle.emit("state", s);
    };
    let launcher = Launcher::new(data, minecraft, std::env::current_exe()?, Box::new(Web::new()), Box::new(desktop), Box::new(emit));
    let launcher = Arc::new(launcher);
    app.manage(launcher.clone());
    background(launcher);
    Ok(())
}

// linux doesn't need this, without webkitgtk the program doesn't even start
#[cfg(windows)]
fn webview_missing() -> bool {
    // windows 11 ships it and windows 10 got it through updates, but someone out there runs a debloated build
    let missing = tauri::webview_version().is_err();
    if missing {
        rfd::MessageDialog::new()
            .set_level(rfd::MessageLevel::Error)
            .set_title("Soprano Launcher")
            .set_description("Soprano Launcher needs Microsoft Edge WebView2 Runtime to show its window. Click OK to open \
                 Microsoft's download page, install the runtime, then open Soprano Launcher again.")
            .show();
        let _ = open::that_detached(WEBVIEW2);
    }
    missing
}

fn main() {
    #[cfg(windows)]
    if webview_missing() {
        return;
    }
    tauri::Builder::default()
        // has to be the first plugin. two launchers swapping the same jar is not something i want to debug
        .plugin(tauri_plugin_single_instance::init(|app, _, _| {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.unminimize();
                let _ = w.set_focus();
            }
        }))
        .setup(|app| setup(app.handle()))
        .on_window_event(|window, event| {
            if let WindowEvent::Focused(true) = event
                && let Some(l) = window.try_state::<Arc<Launcher>>()
            {
                let l = l.inner().clone();
                thread::spawn(move || l.rescan());
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_state, select_line, check, install, play, open_mods, choose_folder, reset_folder, set_setting,
            open_link, dismiss_error, update_launcher, win_minimize, win_close
        ])
        .run(tauri::generate_context!())
        .expect("the window didn't open");
}
