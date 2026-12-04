//! Turning the state into actual blocking: hosts file, closing apps and
//! browsers without the extension, and the rules served to the extension.
//! Used by the background service, or by the app itself when no service runs.

use crate::{bridge, platform};
use chrono::NaiveDateTime;
use openblocker_core::engine::{self, ActiveBlock};
use openblocker_core::hosts;
use openblocker_core::model::{ExtensionFallback, PrivateWindows, State};
use std::collections::BTreeSet;

/// Private windows are checked: extension-only features are active and the
/// setting isn't Off, or super strict mode is in force.
pub fn private_windows_required(state: &State, active: &[ActiveBlock]) -> bool {
    engine::super_strict(state, active) || (state.settings.private_windows != PrivateWindows::Off && engine::needs_extension(state, active))
}

pub fn extension_rules(state: &State, active: &[ActiveBlock]) -> bridge::Rules {
    let (sites, _) = engine::enforced_targets(state, active);
    let allowed = engine::allowed_sites(state, active);
    let (paths, domains): (Vec<String>, Vec<String>) = sites.into_iter().partition(|s| hosts::is_path_site(s));
    // A path on a domain that is blocked anyway adds nothing.
    let blocked: BTreeSet<&str> = domains.iter().map(String::as_str).collect();
    let paths = paths.into_iter().filter(|p| !blocked.contains(hosts::site_domain(p))).collect();
    let mut lists: Vec<String> = active.iter().filter_map(|b| state.list(&b.list_id).map(|l| l.name.clone())).collect();
    lists.sort();
    lists.dedup();
    bridge::Rules {
        blocked: domains,
        blocked_paths: paths,
        allowed_paths: engine::excepted_paths(state, active).into_iter().collect(),
        allow_only: allowed.map(|a| a.into_iter().collect()),
        until: active.iter().map(|b| b.ends_at).max(),
        lists,
        youtube_channels: engine::youtube_channels(state, active).map(|c| c.into_iter().collect()),
        youtube_channel_rules: engine::youtube_channel_rules(state, active),
        youtube_subscriptions: {
            let rules = engine::youtube_channel_rules(state, active);
            !rules.is_empty() && rules.iter().all(|r| r.subscriptions)
        },
        youtube_subscriptions_needed: engine::youtube_subscriptions(state, active).0,
        youtube_subscriptions_locked: engine::youtube_subscriptions(state, active).1,
        hide_short_video_feeds: state.settings.hide_short_video_feeds,
        latest_version: bridge::extension_version(),
        private_windows_required: private_windows_required(state, active),
        // Super strict mode has no opt-out.
        private_windows_opt_out: state.settings.private_windows == PrivateWindows::Default && !engine::super_strict(state, active),
    }
}

/// A browser is closed this long after the warning.
pub const BROWSER_WARNING_MS: i64 = 60_000;
/// In super strict mode: just long enough to read the warning (and for a
/// freshly started browser's extension to check in).
pub const SUPER_STRICT_WARNING_MS: i64 = 15_000;

/// Why a browser is about to be closed.
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum CloseReason {
    /// The extension ran in it during the current block and then stopped
    /// (disabled or removed).
    Deactivated,
    /// The extension runs, but isn't allowed in private windows.
    PrivateWindows,
    /// "Close browsers without the extension" is on and it has none.
    Missing,
}

/// Something to tell the user about a browser that will be, or was, closed.
#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BrowserNotice {
    /// Friendly name, e.g. "Google Chrome".
    pub browser: String,
    /// true: it was closed now; false: it will be closed in a minute.
    pub closed: bool,
    pub reason: CloseReason,
    /// How long the warning lasts before the browser is closed.
    #[serde(default = "default_warning_ms")]
    pub warning_ms: i64,
}

fn default_warning_ms() -> i64 {
    BROWSER_WARNING_MS
}

#[derive(Default)]
pub struct Outcome {
    /// Executables closed this round.
    pub killed: Vec<String>,
    /// Browsers about to be closed, or closed, for lacking the extension.
    pub browser_notices: Vec<BrowserNotice>,
    /// Websites whose block page was shown (one entry per view).
    pub site_hits: Vec<String>,
}

/// One logged-in Windows account to enforce in: its session and what to
/// enforce there (its own state with the blocks other accounts share).
pub struct SessionTarget<'a> {
    pub session: u32,
    pub state: &'a State,
}

pub struct Enforcer {
    killer: platform::ProcessKiller,
    /// What's in the hosts file now (None = unknown, rewrite).
    applied: Option<(BTreeSet<String>, bool)>,
    pub hosts_error: Option<String>,
    retry_at: i64,
    /// Since when writing the hosts file keeps failing because another
    /// program has it open (the warning only shows if that lasts).
    hosts_busy_since: Option<i64>,
    /// When our section was last checked against the file.
    hosts_checked_at: i64,
    /// Browsers found without the extension: (session, exe) -> when they were warned.
    warned: std::collections::HashMap<(u32, String), i64>,
    /// Browsers in which the extension ran since the current blocks began.
    had_extension: BTreeSet<(u32, String)>,
    /// Whether the hosts file holds the community lists too, see
    /// [`Enforcer::community_in_hosts`].
    community_in_hosts: bool,
    /// Since when that should change (to take them out again only once
    /// every browser has been covered for a while).
    community_switch_since: Option<i64>,
    started_at: i64,
}

/// Our section of the hosts file is compared with the file this often.
const HOSTS_RECHECK_MS: i64 = 10_000;
/// Writing the hosts file may fail this long because another program has
/// it open before that's shown as a problem.
const HOSTS_BUSY_WARN_MS: i64 = 30_000;

/// After starting, the extensions get this long to check in before a browser
/// counts as uncovered, so restarting OpenBlocker doesn't rewrite a huge
/// hosts file twice.
const COMMUNITY_STARTUP_GRACE_MS: i64 = 10_000;
/// Community lists leave the hosts file once every browser has been covered
/// this long: closing and reopening a browser shouldn't rewrite it each time.
const COMMUNITY_REMOVE_AFTER_MS: i64 = 60_000;

impl Default for Enforcer {
    fn default() -> Self {
        Self::new()
    }
}

impl Enforcer {
    pub fn new() -> Self {
        Self {
            killer: platform::ProcessKiller::new(),
            applied: None,
            hosts_error: None,
            retry_at: 0,
            hosts_busy_since: None,
            hosts_checked_at: 0,
            warned: Default::default(),
            had_extension: BTreeSet::new(),
            community_in_hosts: false,
            community_switch_since: None,
            started_at: chrono::Utc::now().timestamp_millis(),
        }
    }

    /// Forget what was written, e.g. after something else touched the hosts
    /// file, so the next round rewrites it (and retries after an error now).
    pub fn invalidate(&mut self) {
        self.applied = None;
        self.retry_at = 0;
    }

    /// Should the hosts file hold the community lists? Only while a browser
    /// runs that the extension doesn't cover (not installed, switched off, or
    /// not allowed in private windows); then they go in at once. They come
    /// out again after every browser has been covered for a minute. Browsers
    /// get 30 s after starting before they count as uncovered, and only
    /// count while they have a window.
    fn community_in_hosts(&mut self, community: bool, bridge: &bridge::Bridge, now_ms: i64) -> bool {
        if !community {
            self.community_in_hosts = false;
            self.community_switch_since = None;
            return false;
        }
        if now_ms - self.started_at < COMMUNITY_STARTUP_GRACE_MS {
            return self.community_in_hosts;
        }
        // A browser running only in the background (Edge's startup boost)
        // can't open websites; it counts once it has a window. Without a
        // recent report of open windows, every browser counts.
        // Browsers are told apart per Windows account: another account's
        // Chrome isn't covered by the extension in this one's.
        let uncovered = self
            .killer
            .unprotected_browsers(|session, exe| bridge.alive(session, exe, now_ms) && !bridge.private_windows_missing(session, exe, now_ms))
            .iter()
            .any(|(session, exe, _)| bridge.browser_windows(*session, now_ms).is_none_or(|w| w.contains(exe)));
        if uncovered == self.community_in_hosts {
            self.community_switch_since = None;
        } else {
            let since = *self.community_switch_since.get_or_insert(now_ms);
            if uncovered || now_ms - since >= COMMUNITY_REMOVE_AFTER_MS {
                self.community_in_hosts = uncovered;
                self.community_switch_since = None;
            }
        }
        self.community_in_hosts
    }

    /// One enforcement round. `hosts_state` decides the hosts file, which
    /// is one for the whole PC: the account at the screen, with the blocks
    /// other accounts share (None: leave it as it is). `sessions` are the logged-in accounts, each with
    /// what to enforce in it (its own state plus shared blocks): programs and
    /// browsers are closed per account, and each account's browsers get its
    /// own extension rules.
    pub fn run(&mut self, hosts_state: Option<&State>, sessions: &[SessionTarget], bridge: &bridge::Bridge, now_ms: i64, local: &NaiveDateTime) -> Outcome {
        if let Some(state) = hosts_state {
            self.run_hosts(state, bridge, now_ms, local);
            let blocks = engine::active_blocks(state, now_ms, local);
            bridge.set_rules(None, &extension_rules(state, &blocks));
        }
        bridge.keep_session_rules(&sessions.iter().map(|t| t.session).collect::<Vec<_>>());
        let mut out = Outcome {
            site_hits: bridge.take_site_hits(),
            ..Default::default()
        };
        let mut found = vec![];
        for target in sessions {
            self.run_session(target, bridge, now_ms, local, &mut out.killed, &mut found);
        }
        // Warn first, close a minute later: closing a browser out of the blue
        // looks like a crash.
        self.warned.retain(|key, _| found.iter().any(|(k, _, _, _)| k == key));
        for (key, name, reason, warning_ms) in found {
            match self.warned.get(&key) {
                None => {
                    self.warned.insert(key, now_ms);
                    out.browser_notices.push(BrowserNotice { browser: name, closed: false, reason, warning_ms });
                }
                Some(at) if now_ms - at >= warning_ms => {
                    if self.killer.close_browser(key.0, &key.1) {
                        out.browser_notices.push(BrowserNotice { browser: name, closed: true, reason, warning_ms });
                    }
                    self.warned.remove(&key);
                    // Closed for good reason; if it comes back without the
                    // extension, it gets a new warning.
                }
                Some(_) => {}
            }
        }
        out
    }

    fn run_hosts(&mut self, state: &State, bridge: &bridge::Bridge, now_ms: i64, local: &NaiveDateTime) {
        let blocks = engine::active_blocks(state, now_ms, local);
        let (mut sites, _) = engine::enforced_targets(state, &blocks);
        // Without the extension anywhere, features only it can enforce either
        // block the whole site (strict) or leave it open (lenient).
        let ext_features = engine::needs_extension(state, &blocks);
        let super_strict = engine::super_strict(state, &blocks);
        let strict = ext_features && bridge.connected(now_ms).is_empty() && (state.settings.extension_fallback == ExtensionFallback::Strict || super_strict);
        // Community lists (tens of thousands of domains) slow down Windows'
        // name lookups when they're in the hosts file, so it only gets the
        // hand-entered sites while the extension covers every browser.
        let mut keep = engine::manual_sites(state, &blocks);
        let community = sites.iter().any(|s| !keep.contains(s));
        if strict {
            let fallback = engine::strict_fallback_domains(state, &blocks);
            keep.extend(fallback.iter().cloned());
            sites.extend(fallback);
        } else {
            // A site with an excepted path can't be in the hosts file (that
            // would block the excepted part too); the extension blocks the rest.
            let excepted = engine::excepted_paths(state, &blocks);
            sites.retain(|s| {
                !excepted
                    .iter()
                    .any(|p| hosts::site_domain(p) == s || hosts::site_domain(p).ends_with(&format!(".{s}")))
            });
        }
        if !self.community_in_hosts(community, bridge, now_ms) {
            sites.retain(|s| keep.contains(s));
        }
        let subdomains = state.settings.block_subdomains;
        let key = (sites, subdomains);
        // Other programs keep their own sections in the hosts file too
        // (Tailscale, Docker) and rewrite it now and then: check ours every
        // few seconds, so a copy written over it is put right.
        let due = self.applied.as_ref() != Some(&key) || now_ms - self.hosts_checked_at >= HOSTS_RECHECK_MS;
        if due && now_ms >= self.retry_at {
            // Community lists usually contain their www. variants already.
            let from_sources = |d: &str| state.source_sites.values().any(|s| s.contains(d));
            match platform::apply_hosts(&key.0, subdomains, |d| !from_sources(d)) {
                Ok(changed) => {
                    if changed && state.settings.flush_dns {
                        platform::flush_dns();
                    }
                    self.applied = Some(key);
                    self.hosts_error = None;
                    self.hosts_busy_since = None;
                    self.hosts_checked_at = now_ms;
                }
                Err(platform::HostsError::Busy(e)) => {
                    // Someone else has it open: try again in a second, and
                    // only warn if it stays that way.
                    let since = *self.hosts_busy_since.get_or_insert(now_ms);
                    if now_ms - since >= HOSTS_BUSY_WARN_MS {
                        self.hosts_error = Some(e);
                    }
                    self.retry_at = now_ms + 1_000;
                }
                Err(platform::HostsError::Other(e)) => {
                    self.hosts_error = Some(e);
                    self.retry_at = now_ms + 15_000;
                }
            }
        }
    }

    /// Programs, browsers and extension rules of one logged-in account.
    fn run_session(
        &mut self,
        target: &SessionTarget,
        bridge: &bridge::Bridge,
        now_ms: i64,
        local: &NaiveDateTime,
        killed: &mut Vec<String>,
        found: &mut Vec<((u32, String), String, CloseReason, i64)>,
    ) {
        let (session, state) = (target.session, target.state);
        let blocks = engine::active_blocks(state, now_ms, local);
        let (sites, mut apps) = engine::enforced_targets(state, &blocks);
        if state.freeze.is_some() && state.settings.freeze_blocks_task_manager {
            apps.insert("taskmgr.exe".into());
        }
        bridge.set_rules(Some(session), &extension_rules(state, &blocks));
        killed.extend(self.killer.enforce(Some(session), &apps));
        // Closing browsers: never just because the extension isn't installed
        // (unless the user opted in), only when it was switched off during a
        // block, or can't see private windows while that's required.
        let ext_features = engine::needs_extension(state, &blocks);
        let super_strict = engine::super_strict(state, &blocks);
        let websites = !sites.is_empty() || ext_features || super_strict;
        if websites {
            self.had_extension
                .extend(bridge.connected(now_ms).iter().filter(|b| b.session == session).map(|b| (b.session, b.exe.to_lowercase())));
        } else {
            self.had_extension.retain(|(s, _)| *s != session);
        }
        if !websites {
            return;
        }
        let private_required = private_windows_required(state, &blocks);
        let reason = |exe: &str| -> Option<CloseReason> {
            if bridge.alive(session, exe, now_ms) {
                (private_required && bridge.private_windows_missing(session, exe, now_ms)).then_some(CloseReason::PrivateWindows)
            } else if self.had_extension.contains(&(session, exe.to_string())) {
                Some(CloseReason::Deactivated)
            } else if state.settings.require_extension || super_strict {
                Some(CloseReason::Missing)
            } else {
                None
            }
        };
        let warning_ms = if super_strict { SUPER_STRICT_WARNING_MS } else { BROWSER_WARNING_MS };
        let uncovered = self.killer.unprotected_browsers(|s, exe| s != session || reason(exe).is_none());
        // Only browsers with an open window: one running in the background
        // (Edge's startup boost) can't open websites, and closing it just
        // makes it start again. Without a recent report of the account's
        // windows, every browser counts.
        let windows = bridge.browser_windows(session, now_ms);
        for (s, exe, name) in uncovered {
            if !windows.as_ref().is_none_or(|w| w.contains(&exe)) {
                continue;
            }
            if let Some(r) = reason(&exe) {
                found.push(((s, exe), name, r, warning_ms));
            }
        }
    }

    /// Removes our hosts section (when quitting with nothing locked).
    pub fn clear(&mut self) {
        let _ = platform::apply_hosts(&BTreeSet::new(), false, |_| true);
        self.applied = None;
    }
}
