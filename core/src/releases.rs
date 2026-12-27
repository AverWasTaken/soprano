use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::version::{self, ModVersion};

const TAG_PREFIX: &str = "soprano-v";
// builds for these stay up but nothing new comes. see AGENTS.md in the mod repo
const RETIRED: &[&str] = &["26.3"];

// the bits of GET /repos/AverWasTaken/soprano/releases we care about
#[derive(Clone, Debug, Deserialize, Serialize)]
struct Raw {
    tag_name: String,
    name: Option<String>,
    #[serde(default)]
    draft: bool,
    #[serde(default)]
    prerelease: bool,
    body: Option<String>,
    html_url: String,
    published_at: Option<String>,
    #[serde(default)]
    assets: Vec<RawAsset>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
struct RawAsset {
    name: String,
    size: u64,
    digest: Option<String>,
    browser_download_url: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Asset {
    pub name: String,
    pub size: u64,
    pub sha256: String,
    pub url: String,
}

// the launcher's own releases sit in the same list
const LAUNCHER_PREFIX: &str = "launcher-v";

// what this launcher's own download is called. the linux one says which cpu, so a build someone made for their arm
// laptop never swaps itself for one that can't start
pub fn launcher_file() -> String {
    if cfg!(target_os = "linux") {
        format!("SopranoLauncher-linux-{}", std::env::consts::ARCH)
    } else {
        "SopranoLauncher.exe".to_owned()
    }
}

#[derive(Clone, Debug)]
pub struct LauncherBuild {
    pub version: String,
    pub asset: Asset,
}

fn installable(assets: &[RawAsset], name: &str) -> Option<Asset> {
    let a = assets.iter().find(|a| a.name == name)?;
    // no checksum, no install
    let sha256 = a.digest.as_deref()?.strip_prefix("sha256:")?.to_ascii_lowercase();
    let ok = sha256.len() == 64 && sha256.bytes().all(|b| b.is_ascii_hexdigit()) && a.size > 0;
    ok.then(|| Asset { name: name.to_owned(), size: a.size, sha256, url: a.browser_download_url.clone() })
}

// the newest launcher that's newer than the one running, if any
pub fn launcher_update(json: &str, running: &str) -> Option<LauncherBuild> {
    let plain = |s: &str| ModVersion::parse(s).filter(|v| v.nightly.is_none() && !v.any_version);
    let mut best: Option<(ModVersion, LauncherBuild)> = None;
    let running = plain(running)?;
    for raw in serde_json::from_str::<Vec<serde_json::Value>>(json).ok()? {
        let Ok(raw) = serde_json::from_value::<Raw>(raw) else { continue };
        let Some(name) = raw.tag_name.strip_prefix(LAUNCHER_PREFIX).filter(|_| !raw.draft && !raw.prerelease) else { continue };
        let Some(version) = plain(name) else { continue };
        if !version.newer_than(best.as_ref().map_or(&running, |b| &b.0)) {
            continue;
        }
        if let Some(asset) = installable(&raw.assets, &launcher_file()) {
            best = Some((version, LauncherBuild { version: name.to_owned(), asset }));
        }
    }
    best.map(|b| b.1)
}

#[derive(Clone, Debug)]
pub struct Build {
    pub raw_version: String,
    pub version: ModVersion,
    pub notes: String,
    pub url: String,
    pub published_at: String,
    api: Asset,
    unoptimized: Option<Asset>,
}

impl Build {
    // someone who installed the readable jar for bug reports keeps getting that one
    pub fn asset(&self, unoptimized: bool) -> &Asset {
        self.unoptimized.as_ref().filter(|_| unoptimized).unwrap_or(&self.api)
    }
}

#[derive(Clone, Debug)]
pub struct Line {
    pub id: String,
    pub minecraft: String,
    pub any_version: bool,
    pub retired: bool,
    pub builds: Vec<Build>,
}

impl Line {
    fn newest(&self, nightly: bool) -> Option<&Build> {
        let mut best: Option<&Build> = None;
        for b in self.builds.iter().filter(|b| b.version.nightly.is_some() == nightly) {
            if best.is_none_or(|x| b.version.newer_than(&x.version)) {
                best = Some(b);
            }
        }
        best
    }

    pub fn stable(&self) -> Option<&Build> {
        self.newest(false)
    }

    // once 1.3.0 is out, 1.3.0-nightly.18 is just the older buggier one and nobody should be offered that
    pub fn nightly(&self) -> Option<&Build> {
        self.newest(true).filter(|n| self.stable().is_none_or(|s| n.version.newer_than(&s.version)))
    }

    // what they asked for if this line has it, the other one if not. 26.4 has no stable yet and offering nothing at
    // all would be a strange way to say so
    pub fn target(&self, nightly: bool) -> Option<&Build> {
        if nightly { self.nightly().or(self.stable()) } else { self.stable().or(self.nightly()) }
    }

    // what the profile is called in the minecraft launcher. there's one living any version build, so it doesn't need
    // a number that only makes people wonder if their server has to match it
    pub fn profile_name(&self) -> String {
        match (self.any_version, self.retired) {
            (true, false) => "Soprano Any Version".to_owned(),
            (true, true) => format!("Soprano {} Any Version", self.minecraft),
            _ => format!("Soprano {}", self.minecraft),
        }
    }
}

// most people only need to answer "normal, or a server on another version". everything else is behind a button
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Role {
    Main,
    Any,
    Older,
    Retired,
}

pub fn role(lines: &[Line], line: &Line) -> Role {
    let newest = |any: bool| lines.iter().find(|l| !l.retired && l.any_version == any).map(|l| &l.id);
    match line {
        l if l.retired => Role::Retired,
        l if newest(false) == Some(&l.id) => Role::Main,
        l if newest(true) == Some(&l.id) => Role::Any,
        _ => Role::Older,
    }
}

pub fn line_id(minecraft: &str, any_version: bool) -> String {
    if any_version { format!("{minecraft}-any") } else { minecraft.to_owned() }
}

// "(26.4)" or "(base 26.4)" at the end of the title, release.yml promises to keep it there. version numbers don't
// follow minecraft's order, so the title is the only thing that says which game a build is for
fn minecraft_in_title(title: &str) -> Option<&str> {
    let open = title.rfind('(')?;
    let inside = title[open + 1..].split_once(')')?.0;
    let mc = inside.strip_prefix("base ").unwrap_or(inside);
    version::minecraft(mc).map(|_| mc)
}

pub fn parse(json: &str) -> Result<Vec<Line>, serde_json::Error> {
    // one at a time, a single odd release shouldn't take the whole list down
    let all: Vec<serde_json::Value> = serde_json::from_str(json)?;
    let mut lines: BTreeMap<String, Line> = BTreeMap::new();
    for raw in all.into_iter().filter_map(|v| serde_json::from_value::<Raw>(v).ok()) {
        if raw.draft {
            continue;
        }
        let Some(raw_version) = raw.tag_name.strip_prefix(TAG_PREFIX) else { continue };
        let Some(version) = ModVersion::parse(raw_version) else { continue };
        let Some(mc) = raw.name.as_deref().and_then(minecraft_in_title) else { continue };
        let asset = |flavor: &str| installable(&raw.assets, &format!("soprano-{flavor}-fabric-{raw_version}.jar"));
        let Some(api) = asset("api") else { continue };
        let id = line_id(mc, version.any_version);
        let build = Build {
            raw_version: raw_version.to_owned(),
            unoptimized: asset("unoptimized"),
            api,
            notes: raw.body.unwrap_or_default(),
            url: raw.html_url,
            published_at: raw.published_at.unwrap_or_default(),
            version: version.clone(),
        };
        lines
            .entry(id.clone())
            .or_insert_with(|| Line {
                id,
                minecraft: mc.to_owned(),
                any_version: version.any_version,
                retired: RETIRED.contains(&mc),
                builds: vec![],
            })
            .builds
            .push(build);
    }
    let mut lines: Vec<Line> = lines.into_values().collect();
    lines.sort_by(|a, b| {
        let key = |l: &Line| version::minecraft(&l.minecraft).unwrap_or_default();
        version::compare(&key(b), &key(a)).then(a.any_version.cmp(&b.any_version))
    });
    // there's only ever one any version build being worked on. when it moves to a new minecraft the old base is done
    for old in lines.iter_mut().filter(|l| l.any_version).skip(1) {
        old.retired = true;
    }
    Ok(lines)
}

#[cfg(test)]
pub mod tests {
    use super::*;

    pub fn release(version: &str, title: &str, sha: &str, size: u64) -> serde_json::Value {
        serde_json::json!({
            "tag_name": format!("soprano-v{version}"), "name": title, "draft": false, "body": "notes",
            "html_url": "https://github.com/AverWasTaken/soprano", "published_at": "2026-12-26T18:33:34Z",
            "assets": [{ "name": format!("soprano-api-fabric-{version}.jar"), "size": size,
                "digest": format!("sha256:{sha}"),
                "browser_download_url": format!("https://github.com/AverWasTaken/soprano/releases/download/x/{version}.jar") }]
        })
    }

    #[test]
    fn sorts_the_real_layout_into_lines() {
        let sha = "a".repeat(64);
        let r = |v: &str, t: &str| release(v, t, &sha, 5);
        let json = serde_json::json!([
            r("1.1.8-nightly.9-anyversion", "Soprano v1.1.8-nightly.9-anyversion Any Version (26.3)"),
            r("1.3.0-nightly.17-anyversion", "Soprano v1.3.0-nightly.17 Any Version (base 26.4)"),
            r("1.3.0-nightly.9", "Soprano v1.3.0-nightly.9 (26.4)"),
            r("1.3.0-nightly.17", "Soprano v1.3.0-nightly.17 (26.4)"),
            r("1.1.8-nightly.9", "Soprano v1.1.8-nightly.9 (26.3)"),
            r("1.1.7", "Soprano v1.1.7 (26.3)"),
            r("1.2.0", "Soprano v1.2.0 (1.21.11)"),
            r("9.9.9", "no minecraft version here"),
            { "surprise": true },
        ])
        .to_string();
        let lines = parse(&json).unwrap();
        let ids: Vec<&str> = lines.iter().map(|l| l.id.as_str()).collect();
        assert_eq!(ids, ["26.4", "26.4-any", "26.3", "26.3-any", "1.21.11"]);
        // no stable on 26.4, so both settings land on the nightly
        assert_eq!(lines[0].target(false).unwrap().raw_version, "1.3.0-nightly.17");
        assert_eq!(lines[2].target(false).unwrap().raw_version, "1.1.7");
        assert_eq!(lines[2].target(true).unwrap().raw_version, "1.1.8-nightly.9");
        assert!(lines[2].retired && !lines[0].retired && !lines[1].retired);
    }

    #[test]
    fn any_version_moving_on_retires_the_old_base() {
        let sha = "a".repeat(64);
        let json = serde_json::json!([
            release("1.3.0-nightly.18-anyversion", "Soprano v1.3.0-nightly.18 Any Version (base 26.4.1)", &sha, 5),
            release("1.3.0-nightly.17-anyversion", "Soprano v1.3.0-nightly.17 Any Version (base 26.4)", &sha, 5),
            release("1.3.0-nightly.17", "Soprano v1.3.0-nightly.17 (26.4)", &sha, 5),
        ]);
        let lines = parse(&json.to_string()).unwrap();
        let seen: Vec<(&str, bool)> = lines.iter().map(|l| (l.id.as_str(), l.retired)).collect();
        assert_eq!(seen, [("26.4.1-any", false), ("26.4", false), ("26.4-any", true)]);
        let roles: Vec<Role> = lines.iter().map(|l| role(&lines, l)).collect();
        assert_eq!(roles, [Role::Any, Role::Main, Role::Retired]);
        let names: Vec<String> = lines.iter().map(Line::profile_name).collect();
        assert_eq!(names, ["Soprano Any Version", "Soprano 26.4", "Soprano 26.4 Any Version"]);
    }

    #[test]
    fn finds_newer_launchers() {
        let r = |tag: &str, pre: bool| {
            serde_json::json!({ "tag_name": tag, "name": "Soprano Launcher", "prerelease": pre, "html_url": "", "assets": [
                { "name": launcher_file(), "size": 5, "digest": format!("sha256:{}", "a".repeat(64)), "browser_download_url": tag }] })
        };
        let sha = "a".repeat(64);
        let json = serde_json::json!([
            r("launcher-v1.0.1", false), r("launcher-v1.10.0", false), r("launcher-v1.9.0", false), r("launcher-v2.0.0", true),
            release("1.3.0", "Soprano v1.3.0 (26.4)", &sha, 5),
        ])
        .to_string();
        let newest = |running: &str| launcher_update(&json, running).map(|b| b.version);
        assert_eq!(newest("1.0.0").as_deref(), Some("1.10.0"));
        assert_eq!(newest("1.10.0"), None);
        // a release without a file for this system isn't an update
        let other = json.replace(&launcher_file(), "SopranoLauncher-for-something-else");
        assert!(launcher_update(&other, "1.0.0").is_none());
        // and they don't show up as a minecraft version
        assert_eq!(parse(&json).unwrap().len(), 1);
    }

    #[test]
    fn skips_builds_without_a_checksum() {
        let mut r = release("1.3.0", "Soprano v1.3.0 (26.4)", &"a".repeat(64), 5);
        r["assets"][0]["digest"] = serde_json::Value::Null;
        assert!(parse(&serde_json::json!([r]).to_string()).unwrap().is_empty());
    }
}
