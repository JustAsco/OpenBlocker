//! Local HTTP bridge between OpenBlocker and its browser extension.
//!
//! The extension polls `GET http://127.0.0.1:47613/v1/rules` every couple of
//! seconds. Each request doubles as a heartbeat (so we know in which browsers
//! the extension runs) and reports the active tab for usage limits. The
//! bridge is served by the background service when it's installed, otherwise
//! by the app itself.
//!
//! Hardening (see [`crate::http::trusted`]):
//! * listens on 127.0.0.1 only and checks the `Host` header;
//! * sends no CORS headers, so web pages can't read the rules;
//! * requires an `X-OpenBlocker` header, which pages can't add without a
//!   CORS preflight that we never approve, so they can't fake heartbeats;
//! * on Windows the calling browser is identified from the TCP connection's
//!   owning process instead of trusting what the caller says.

use crate::{http, platform};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeSet, HashMap};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

pub const PORT: u16 = 47613;
/// A browser counts as protected if its extension checked in this recently.
pub const HEARTBEAT_TIMEOUT_MS: i64 = 45_000;
/// A browser is only closed for a missing extension after this much silence:
/// browsers may suspend the extension's background script or delay its
/// wake-up alarm for a while, and closing someone's browser by mistake is
/// far worse than a short gap.
pub const CLOSE_AFTER_SILENCE_MS: i64 = 120_000;
/// The reported active tab is trusted for usage limits this long.
pub const ACTIVE_TAB_TIMEOUT_MS: i64 = 6_000;

/// Browsers whose processes can be closed when they run without the extension.
pub const BROWSERS: &[(&str, &str)] = &[
    ("chrome.exe", "Google Chrome"),
    ("msedge.exe", "Microsoft Edge"),
    ("firefox.exe", "Firefox"),
    ("brave.exe", "Brave"),
    ("opera.exe", "Opera"),
    ("vivaldi.exe", "Vivaldi"),
    ("chromium.exe", "Chromium"),
    ("librewolf.exe", "LibreWolf"),
    ("waterfox.exe", "Waterfox"),
    ("floorp.exe", "Floorp"),
    ("zen.exe", "Zen"),
    ("arc.exe", "Arc"),
];

pub fn browser_name(exe: &str) -> Option<&'static str> {
    BROWSERS.iter().find(|(e, _)| e.eq_ignore_ascii_case(exe)).map(|(_, n)| *n)
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BrowserSeen {
    pub exe: String,
    /// Windows session (account) the browser runs in; [`UNKNOWN_SESSION`]
    /// when the connection couldn't be traced.
    #[serde(default)]
    pub session: u32,
    pub name: String,
    pub last_seen: i64,
    pub extension_version: String,
    /// URL of the active tab while the browser window has focus and the user
    /// isn't idle (reported by the extension; used for usage limits).
    #[serde(default)]
    pub active_url: Option<String>,
    /// The active tab is in a private/incognito window: it counts for usage
    /// limits, but the statistics don't record the website.
    #[serde(default)]
    pub active_private: bool,
    /// Whether the extension may run in private/incognito windows (None =
    /// an older extension that doesn't say).
    #[serde(default)]
    pub incognito: Option<bool>,
    /// YouTube subscriptions the extension could read while they're needed:
    /// the number of channels, or -1 when the browser isn't signed in to
    /// YouTube or the page couldn't be read (None = not needed or unknown).
    #[serde(default)]
    pub youtube_subscriptions: Option<i64>,
}

/// What the extension should enforce right now.
#[derive(Clone, Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Rules {
    /// Domains to block (subdomains included).
    pub blocked: Vec<String>,
    /// Parts of websites to block, e.g. `youtube.com/shorts` (the path and
    /// everything below it, on the domain and its subdomains). A separate
    /// field so older extension versions simply ignore it.
    pub blocked_paths: Vec<String>,
    /// Parts of blocked sites that stay reachable (list exceptions such as
    /// `reddit.com/r/rust`). They win over `blocked` and `blocked_paths`.
    pub allowed_paths: Vec<String>,
    /// When set, *only* these domains may be opened.
    pub allow_only: Option<Vec<String>>,
    /// Latest end of the active blocks, so a stale rule set can expire if the
    /// app disappears.
    pub until: Option<i64>,
    /// Names of the active lists, shown on the block page.
    pub lists: Vec<String>,
    /// When set, YouTube videos may only play from these channels
    /// (`@handle`, `UC…` id, `c/name` or `user/name`): the ones every
    /// restricting list allows. Kept for older extensions and the block page.
    pub youtube_channels: Option<Vec<String>>,
    /// The exact rule: one entry per restricting list; a channel plays only
    /// if every entry allows it (picked, or subscribed where allowed).
    pub youtube_channel_rules: Vec<openblocker_core::engine::ChannelRule>,
    /// While `youtube_channels` is set: channels the user is subscribed to
    /// may play too (only when every restricting list allows that; kept for
    /// older extensions).
    pub youtube_subscriptions: bool,
    /// Some restricting list counts subscriptions, so the extension reads them.
    pub youtube_subscriptions_needed: bool,
    /// Subscriptions are allowed by a locked block: refreshing them may drop
    /// channels but never add new ones.
    pub youtube_subscriptions_locked: bool,
    /// Hide Shorts/Reels shelves in feeds while their pages are blocked.
    pub hide_short_video_feeds: bool,
    /// Version of the extension that ships with this app. An older extension
    /// reloads itself (an unpacked one then picks up the updated files).
    pub latest_version: &'static str,
    /// Browsers whose extension isn't allowed in private windows get closed
    /// after a warning; the extension explains how to allow it.
    pub private_windows_required: bool,
    /// The user may choose to not include private windows instead.
    pub private_windows_opt_out: bool,
}

/// Version in `extension/manifest.json`, the extension this build ships with.
pub fn extension_version() -> &'static str {
    static V: std::sync::OnceLock<String> = std::sync::OnceLock::new();
    V.get_or_init(|| {
        serde_json::from_str::<serde_json::Value>(include_str!("../../extension/manifest.json"))
            .ok()
            .and_then(|m| m["version"].as_str().map(str::to_string))
            .unwrap_or_default()
    })
}

#[derive(Default)]
pub struct Bridge {
    seen: Mutex<HashMap<String, BrowserSeen>>,
    /// (revision, serialised rules with the revision included)
    /// Per Windows session (None: for browsers that can't be traced to one).
    rules: Mutex<RulesBySession>,
    pub error: Mutex<Option<String>>,
    /// Websites whose block page was shown, as reported by the extension,
    /// not yet picked up for the statistics.
    site_hits: Mutex<Vec<String>>,
    /// Which browsers have an open window, per session, as reported by the
    /// app running in it (the service can't see windows): when the last
    /// report came, and when each browser was last reported with a window.
    windows: Mutex<WindowReports>,
}

/// Serialised rules (revision, JSON) per Windows session.
type RulesBySession = HashMap<Option<u32>, Arc<(String, String)>>;

/// Per session: when the app last reported open windows, and when each
/// browser was last reported with one.
type WindowReports = HashMap<u32, (i64, HashMap<String, i64>)>;

/// Session of a browser whose connection couldn't be traced to a process: it
/// matches no real account, so such a browser never counts as covered.
pub const UNKNOWN_SESSION: u32 = u32::MAX;

/// A browser is identified by its account and program: the same browser in
/// another Windows account is a different one, with its own extension (or none).
fn browser_key(session: u32, exe: &str) -> String {
    format!("{session}/{}", exe.to_lowercase())
}

/// A report of open browser windows is used this long.
const WINDOWS_FRESH_MS: i64 = 5_000;

/// Parses the app's report of browsers with an open window (`chrome.exe,msedge.exe`).
/// Only known browsers are taken.
pub fn parse_browser_windows(raw: &str) -> BTreeSet<String> {
    raw.split(',').take(20).map(|e| e.trim().to_lowercase()).filter(|e| browser_name(e).is_some()).collect()
}

/// Parses the extension's block-page report: `domain*count,domain*count`.
/// Only plausible domains and counts are taken.
pub fn parse_site_hits(raw: &str) -> Vec<String> {
    let mut out = vec![];
    for item in raw.split(',').take(50) {
        let (domain, n) = item.split_once('*').unwrap_or((item, "1"));
        let Some(domain) = openblocker_core::hosts::normalize_domain(domain) else { continue };
        let n = n.parse::<usize>().unwrap_or(1).clamp(1, 100);
        out.extend(std::iter::repeat_n(domain, n));
    }
    out
}

impl Bridge {
    /// Records which browsers have an open window right now in a session.
    pub fn report_browser_windows(&self, session: u32, exes: BTreeSet<String>, now_ms: i64) {
        let mut all = self.windows.lock().unwrap();
        let w = all.entry(session).or_default();
        w.0 = now_ms;
        for exe in exes {
            w.1.insert(exe, now_ms);
        }
    }

    /// Browsers reported with an open window in a session in the last few
    /// seconds, or None without a recent report from there (then every
    /// browser in it counts). A report only ever adds windows, so a made-up
    /// one can't hide a window the app saw a moment ago.
    pub fn browser_windows(&self, session: u32, now_ms: i64) -> Option<BTreeSet<String>> {
        let all = self.windows.lock().unwrap();
        let w = all.get(&session)?;
        (now_ms - w.0 < WINDOWS_FRESH_MS).then(|| w.1.iter().filter(|(_, at)| now_ms - **at < WINDOWS_FRESH_MS).map(|(e, _)| e.clone()).collect())
    }

    /// Block-page views reported since the last call.
    pub fn take_site_hits(&self) -> Vec<String> {
        std::mem::take(&mut *self.site_hits.lock().unwrap())
    }

    /// Browsers with a recent heartbeat.
    pub fn connected(&self, now_ms: i64) -> Vec<BrowserSeen> {
        let mut v: Vec<_> = self
            .seen
            .lock()
            .unwrap()
            .values()
            .filter(|b| now_ms - b.last_seen < HEARTBEAT_TIMEOUT_MS)
            .cloned()
            .collect();
        v.sort_by(|a, b| a.name.cmp(&b.name));
        v
    }

    /// The extension checked in from this browser recently enough. Browsers
    /// may suspend it or delay its wake-ups for a while, and closing someone's
    /// browser by mistake is far worse than a short gap.
    pub fn alive(&self, session: u32, exe: &str, now_ms: i64) -> bool {
        self.seen
            .lock()
            .unwrap()
            .get(&browser_key(session, exe))
            .is_some_and(|b| now_ms - b.last_seen < CLOSE_AFTER_SILENCE_MS)
    }

    /// The extension runs in this browser but isn't allowed in private windows.
    pub fn private_windows_missing(&self, session: u32, exe: &str, now_ms: i64) -> bool {
        self.seen
            .lock()
            .unwrap()
            .get(&browser_key(session, exe))
            .is_some_and(|b| now_ms - b.last_seen < CLOSE_AFTER_SILENCE_MS && b.incognito == Some(false))
    }

    /// Publishes new rules. Serialising once here keeps big community lists
    /// cheap: polls with the current revision get a tiny "unchanged" answer.
    /// Each Windows account's browsers get its own rules (`session`); None
    /// sets the rules for browsers that can't be traced to an account.
    pub fn set_rules(&self, session: Option<u32>, rules: &Rules) {
        let json = serde_json::to_string(rules).unwrap_or_else(|_| "{}".into());
        let rev = format!("{:016x}", fnv1a(json.as_bytes()));
        let mut all = self.rules.lock().unwrap();
        if all.get(&session).is_none_or(|cur| cur.0 != rev) {
            let with_rev = format!("{{\"rev\":\"{rev}\",{}", &json[1..]);
            all.insert(session, Arc::new((rev, with_rev)));
        }
    }

    /// Forgets the rules of sessions that are gone (logged out).
    pub fn keep_session_rules(&self, sessions: &[u32]) {
        self.rules.lock().unwrap().retain(|k, _| k.is_none_or(|s| sessions.contains(&s)));
    }
}

fn fnv1a(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325u64, |h, b| (h ^ *b as u64).wrapping_mul(0x100000001b3))
}

/// URL of the active tab in a browser of a session, if the report is fresh,
/// and whether it's in a private window.
pub fn active_url(browsers: &[BrowserSeen], session: u32, exe: &str, now_ms: i64) -> Option<(String, bool)> {
    browsers
        .iter()
        .find(|b| b.session == session && b.exe.eq_ignore_ascii_case(exe) && now_ms - b.last_seen < ACTIVE_TAB_TIMEOUT_MS)
        .and_then(|b| Some((b.active_url.clone()?, b.active_private)))
}

fn exe_from_hint(hint: &str) -> Option<&'static str> {
    Some(match hint {
        "chrome" => "chrome.exe",
        "edge" => "msedge.exe",
        "firefox" => "firefox.exe",
        "brave" => "brave.exe",
        "opera" => "opera.exe",
        "vivaldi" => "vivaldi.exe",
        _ => return None,
    })
}

/// Serves the bridge whenever `active()` is true, giving the port up while
/// it's false (the app hands the bridge over to the background service this
/// way). Runs forever; call from a dedicated thread.
pub fn run(bridge: Arc<Bridge>, active: impl Fn() -> bool) {
    loop {
        if !active() {
            std::thread::sleep(Duration::from_secs(1));
            continue;
        }
        match tiny_http::Server::http(("127.0.0.1", PORT)) {
            Ok(server) => {
                *bridge.error.lock().unwrap() = None;
                let stop = AtomicBool::new(false);
                while !stop.load(Ordering::Relaxed) {
                    match server.recv_timeout(Duration::from_millis(500)) {
                        Ok(Some(req)) => handle(&bridge, req),
                        Ok(None) => {}
                        Err(_) => break,
                    }
                    if !active() {
                        stop.store(true, Ordering::Relaxed);
                    }
                }
            }
            Err(e) => {
                *bridge.error.lock().unwrap() = Some(format!("Browser extension bridge unavailable (port {PORT}): {e}"));
                std::thread::sleep(Duration::from_secs(3));
            }
        }
    }
}

fn handle(bridge: &Bridge, req: tiny_http::Request) {
    let url = req.url().to_string();
    if req.method() != &tiny_http::Method::Get || !url.starts_with("/v1/rules") || !http::trusted(&req, "X-OpenBlocker", PORT) {
        let _ = req.respond(tiny_http::Response::empty(404));
        return;
    }
    let hint = http::query_param(&url, "b").unwrap_or("");
    if let Some(raw) = http::query_param(&url, "bh") {
        let hits = parse_site_hits(&http::percent_decode(raw));
        let mut pending = bridge.site_hits.lock().unwrap();
        if pending.len() < 10_000 {
            pending.extend(hits);
        }
    }
    let version = http::query_param(&url, "v").unwrap_or("").chars().take(20).collect::<String>();
    let active_url = http::query_param(&url, "a")
        .map(http::percent_decode)
        .filter(|u| !u.is_empty() && u.len() < 4096);
    let peer_port = req.remote_addr().map(|a| a.port()).unwrap_or(0);
    // Traced through the connection: which browser, in which account. If
    // that fails, the extension's own hint names the browser, but such a
    // report can't vouch for any account.
    let unknown = if cfg!(windows) { UNKNOWN_SESSION } else { 0 };
    let found = owning_process(peer_port)
        .filter(|(e, _)| browser_name(e).is_some())
        .or_else(|| exe_from_hint(hint).map(|e| (e.to_string(), unknown)));
    let session = found.as_ref().map(|(_, s)| *s);
    if let Some((exe, session)) = found {
        let exe = exe.to_lowercase();
        let name = browser_name(&exe).unwrap_or("Browser").to_string();
        bridge.seen.lock().unwrap().insert(
            browser_key(session, &exe),
            BrowserSeen {
                exe,
                session,
                name,
                last_seen: chrono::Utc::now().timestamp_millis(),
                extension_version: version,
                active_private: active_url.is_some() && http::query_param(&url, "ap") == Some("1"),
                active_url,
                incognito: http::query_param(&url, "i").map(|v| v == "1"),
                youtube_subscriptions: http::query_param(&url, "ys").and_then(|v| v.parse::<i64>().ok()).map(|n| n.clamp(-1, 100_000)),
            },
        );
    }
    let rules = {
        let all = bridge.rules.lock().unwrap();
        all.get(&session).or_else(|| all.get(&None)).cloned().unwrap_or_default()
    };
    let body = if http::query_param(&url, "r") == Some(rules.0.as_str()) {
        format!("{{\"rev\":\"{}\",\"unchanged\":true}}", rules.0)
    } else if rules.0.is_empty() {
        serde_json::to_string(&Rules::default()).unwrap()
    } else {
        rules.1.clone()
    };
    let no_store = tiny_http::Header::from_bytes("Cache-Control", "no-store").unwrap();
    let _ = req.respond(tiny_http::Response::from_string(body).with_header(http::json_header()).with_header(no_store));
}

/// Program name and Windows session of the process on the client side of a
/// loopback connection to our port. The session tells accounts apart: each
/// logged-in Windows user has their own.
fn owning_process(client_port: u16) -> Option<(String, u32)> {
    let pid = platform::tcp_client_pid(client_port, PORT)?;
    let session = platform::session_of(pid)?;
    let mut sys = sysinfo::System::new().ok()?;
    let pid = sysinfo::Pid::from_u32(pid);
    sys.refresh_processes(sysinfo::ProcessesToUpdate::Some(&[pid]), false);
    sys.process(pid).map(|p| (p.name().to_string_lossy().to_string(), session))
}

#[cfg(test)]
mod site_hit_tests {
    use super::parse_site_hits;

    #[test]
    fn parses_block_page_reports() {
        assert_eq!(parse_site_hits("youtube.com*2,www.reddit.com"), ["youtube.com", "youtube.com", "reddit.com"]);
        // Junk is dropped, counts are capped.
        assert!(parse_site_hits("not a domain*5,,*").is_empty());
        assert_eq!(parse_site_hits("x.com*999999").len(), 100);
        assert_eq!(parse_site_hits(&"a.com,".repeat(500)).len(), 50);
    }
}
