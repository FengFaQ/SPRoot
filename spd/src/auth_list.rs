
use std::{
    collections::BTreeMap,
    fs::{self, OpenOptions},
    io::Write,
    os::unix::fs::{OpenOptionsExt, PermissionsExt},
    path::Path,
    sync::Mutex,
    time::{SystemTime, UNIX_EPOCH},
};

use anyhow::{Context, Result, bail, ensure};
use log::{error, info, warn};
use serde::{Deserialize, Serialize};

use crate::{
    defs,
    package::{self, ConfigLock},
    utils,
};

const TABLE_VERSION: u32 = 3;

const PROTECTED_UIDS: [i32; 1] = [0];

const LOG_KEEP_LINES: usize = 500;

static LOG_MUTEX: Mutex<()> = Mutex::new(());


#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum AuthState {
    Allow,
    Deny,
    Ask,
}

impl AuthState {
    pub fn as_str(self) -> &'static str {
        match self {
            AuthState::Allow => "allow",
            AuthState::Deny => "deny",
            AuthState::Ask => "ask",
        }
    }

    pub fn parse(value: &str) -> Result<Self> {
        match value.trim() {
            "allow" => Ok(AuthState::Allow),
            "deny" => Ok(AuthState::Deny),
            other => bail!("invalid auth state '{other}' (expected: allow|deny)"),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Decision {
    Allow,
    Deny,
}

impl Decision {
    pub fn as_str(self) -> &'static str {
        match self {
            Decision::Allow => "allow",
            Decision::Deny => "deny",
        }
    }
}

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct AuthEntry {
    pub uid: i32,
    #[serde(default)]
    pub package: Option<String>,
    #[serde(default)]
    pub label: Option<String>,
    #[serde(default)]
    pub app_icon_path: Option<String>,
    #[serde(default = "default_state")]
    pub state: AuthState,
    #[serde(default)]
    pub last_grant_at: Option<u64>,
    #[serde(default)]
    pub last_deny_at: Option<u64>,
    #[serde(default)]
    pub request_count: u64,
    #[serde(default)]
    pub to_uid: i32,
    #[serde(default)]
    pub sctx: String,
    #[serde(default)]
    pub exclude: bool,
}

impl AuthEntry {
    fn new(uid: i32) -> Self {
        AuthEntry {
            uid,
            package: None,
            label: None,
            app_icon_path: None,
            state: AuthState::Deny,
            last_grant_at: None,
            last_deny_at: None,
            request_count: 0,
            to_uid: 0,
            sctx: String::new(),
            // Unauthorised apps are excluded from module mounts by default.
            exclude: true,
        }
    }

    fn touch_grant(&mut self, now: u64) {
        self.last_grant_at = Some(now);
    }

    fn touch_deny(&mut self, now: u64) {
        self.last_deny_at = Some(now);
    }
}

fn default_state() -> AuthState {
    AuthState::Deny
}

#[derive(Serialize, Deserialize, Clone, Debug)]
struct AuthStore {
    #[serde(default = "table_version")]
    version: u32,
    #[serde(default)]
    entries: Vec<AuthEntry>,
}

fn table_version() -> u32 {
    TABLE_VERSION
}

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct AuthEvent {
    pub ts: u64,
    pub iso: String,
    pub uid: i32,
    #[serde(default)]
    pub package: Option<String>,
    pub event: String,
    #[serde(default)]
    pub state: Option<String>,
    #[serde(default)]
    pub decision: Option<String>,
    #[serde(default)]
    pub previous: Option<String>,
    #[serde(default)]
    pub cmd_name: Option<String>,
    #[serde(default)]
    pub cmd_args: Option<usize>,
    #[serde(default)]
    pub cmd_sha256: Option<String>,
    #[serde(default)]
    pub detail: Option<String>,
}

#[derive(Serialize, Clone, Debug)]
pub struct Change {
    pub uid: i32,
    pub state: String,
    #[serde(default)]
    pub previous: String,
    pub exclude: bool,
    #[serde(default)]
    pub previous_exclude: bool,
    #[serde(default)]
    pub package: Option<String>,
    #[serde(default)]
    pub changed: bool,
}

#[derive(Clone, Copy, Debug, Default)]
pub struct AuthStats {
    pub entries: usize,
    pub allow: usize,
    pub deny: usize,
    pub ask: usize,
    pub valid: bool,
    pub migrated_legacy: bool,
}


fn is_protected(uid: i32) -> bool {
    PROTECTED_UIDS.contains(&uid)
}

fn decide(protected: bool, table_valid: bool, state: Option<AuthState>) -> Decision {
    if protected {
        return Decision::Allow;
    }
    if !table_valid {
        return Decision::Deny;
    }
    if state == Some(AuthState::Allow) {
        Decision::Allow
    } else {
        Decision::Deny
    }
}

fn normalize_exclude_defaults(entries: &mut BTreeMap<i32, AuthEntry>) -> usize {
    let mut rewritten = 0usize;
    for entry in entries.values_mut() {
        if entry.state != AuthState::Allow && !entry.exclude {
            entry.exclude = true;
            rewritten += 1;
        }
    }
    rewritten
}

fn normalize_legacy_entries(entries: &mut BTreeMap<i32, AuthEntry>) -> usize {
    let mut rewritten = 0usize;
    for entry in entries.values_mut() {
        if entry.state == AuthState::Ask {
            entry.state = AuthState::Deny;
            rewritten += 1;
        }
    }
    rewritten
}

fn migrate_legacy(rows: &[package::PackageConfig]) -> Vec<AuthEntry> {
    let mut entries: BTreeMap<i32, AuthEntry> = BTreeMap::new();
    for row in rows {
        if row.uid < 0 || row.to_uid < 0 {
            warn!("[auth] migration skips invalid row uid={}", row.uid);
            continue;
        }
        if entries.contains_key(&row.uid) {
            warn!("[auth] migration skips duplicate uid={}", row.uid);
            continue;
        }
        let mut entry = AuthEntry::new(row.uid);
        entry.package = Some(row.pkg.clone()).filter(|pkg| !pkg.is_empty());
        entry.state = if row.allow == 1 && row.exclude == 0 {
            AuthState::Allow
        } else {
            AuthState::Deny
        };
        entry.to_uid = row.to_uid;
        entry.sctx = row.sctx.clone();
        entry.exclude = row.exclude == 1;
        entries.insert(row.uid, entry);
    }
    entries.into_values().collect()
}

fn sanitize_command(cmd: &str) -> (Option<String>, usize, Option<String>) {
    let trimmed = cmd.trim();
    if trimmed.is_empty() {
        return (None, 0, None);
    }
    let mut parts = trimmed.split_whitespace();
    let first = parts.next().unwrap_or_default();
    let arg_count = parts.count();
    let base = first.rsplit('/').next().unwrap_or(first);
    let name: String = base
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '+' | '-'))
        .take(48)
        .collect();
    let name = if name.is_empty() { None } else { Some(name) };
    let digest = utils::sha256_hex(trimmed.as_bytes());
    (name, arg_count, Some(digest.chars().take(16).collect()))
}

fn now_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn iso8601(ts: u64) -> String {
    let days = (ts / 86_400) as i64;
    let rem = ts % 86_400;
    let (year, month, day) = civil_from_days(days);
    format!(
        "{year:04}-{month:02}-{day:02}T{:02}:{:02}:{:02}Z",
        rem / 3600,
        (rem % 3600) / 60,
        rem % 60
    )
}

fn civil_from_days(days: i64) -> (i64, u32, u32) {
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let year = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let month = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if month <= 2 { year + 1 } else { year }, month, day)
}


struct Loaded {
    entries: BTreeMap<i32, AuthEntry>,
    valid: bool,
    migrated: bool,
    normalized_ask_rows: usize,
    normalized_exclude_default: usize,
}

fn store_exists() -> bool {
    Path::new(defs::AUTH_LIST_FILE).is_file()
}

fn load_store() -> Loaded {
    match fs::read_to_string(defs::AUTH_LIST_FILE) {
        Ok(text) => match serde_json::from_str::<AuthStore>(&text) {
            Ok(store) => {
                let mut entries: BTreeMap<i32, AuthEntry> =
                    store.entries.into_iter().map(|e| (e.uid, e)).collect();
                let normalized_ask_rows = normalize_legacy_entries(&mut entries);
                if normalized_ask_rows > 0 {
                    warn!(
                        "[auth] whitelist migration: {normalized_ask_rows} legacy ask row(s) -> deny"
                    );
                }
                let normalized_exclude_default = if store.version < TABLE_VERSION {
                    let n = normalize_exclude_defaults(&mut entries);
                    if n > 0 {
                        info!(
                            "[auth] exclude default migration: {n} non-allow row(s) -> exclude=true"
                        );
                    }
                    n
                } else {
                    0
                };
                Loaded {
                    entries,
                    valid: true,
                    migrated: false,
                    normalized_ask_rows,
                    normalized_exclude_default,
                }
            }
            Err(e) => {
                error!(
                    "[auth] {} unreadable ({e}), denying until repaired",
                    defs::AUTH_LIST_FILE
                );
                Loaded {
                    entries: BTreeMap::new(),
                    valid: false,
                    migrated: false,
                    normalized_ask_rows: 0,
                    normalized_exclude_default: 0,
                }
            }
        },
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            let legacy = if Path::new(defs::APATCH_PACKAGE_CONFIG).exists() {
                package::read_package_config_at(defs::APATCH_PACKAGE_CONFIG)
            } else {
                package::read_package_config_at(defs::ALLOW_LIST_FILE)
            };
            if legacy.valid && !legacy.configs.is_empty() {
                let entries: Vec<AuthEntry> = migrate_legacy(&legacy.configs);
                info!(
                    "[auth] migrated {} legacy csv row(s) into {}",
                    entries.len(),
                    defs::AUTH_LIST_FILE
                );
                Loaded {
                    entries: entries.into_iter().map(|e| (e.uid, e)).collect(),
                    valid: true,
                    migrated: true,
                    normalized_ask_rows: 0,
                    normalized_exclude_default: 0,
                }
            } else if legacy.configs.is_empty() && !legacy.valid {
                warn!("[auth] legacy config unparseable; refusing to treat as valid empty table");
                Loaded {
                    entries: BTreeMap::new(),
                    valid: false,
                    migrated: false,
                    normalized_ask_rows: 0,
                    normalized_exclude_default: 0,
                }
            } else {
                Loaded {
                    entries: BTreeMap::new(),
                    valid: true,
                    migrated: false,
                    normalized_ask_rows: 0,
                    normalized_exclude_default: 0,
                }
            }
        }
        Err(e) => {
            error!(
                "[auth] {} not readable ({e}), denying until repaired",
                defs::AUTH_LIST_FILE
            );
            Loaded {
                entries: BTreeMap::new(),
                valid: false,
                migrated: false,
                normalized_ask_rows: 0,
                normalized_exclude_default: 0,
            }
        }
    }
}

fn write_atomic(path: &str, tmp: &str, bytes: &[u8], mode: u32) -> Result<()> {
    if let Some(dir) = Path::new(path).parent() {
        fs::create_dir_all(dir).with_context(|| format!("create {}", dir.display()))?;
    }
    let mut file = OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(true)
        .mode(mode)
        .open(tmp)
        .with_context(|| format!("create {tmp}"))?;
    file.write_all(bytes)?;
    file.set_permissions(fs::Permissions::from_mode(mode))?;
    file.sync_all()?;
    fs::rename(tmp, path).with_context(|| format!("rename into {path}"))?;
    Ok(())
}

fn package_config_csv(entries: &BTreeMap<i32, AuthEntry>) -> String {
    fn sanitize(value: &str) -> String {
        value
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-' | ':' | '/') {
                    c
                } else {
                    '_'
                }
            })
            .collect()
    }
    let mut csv = String::with_capacity(64 + entries.len() * 48);
    csv.push_str(defs::APATCH_PACKAGE_CONFIG_HEADER);
    csv.push('\n');
    for entry in entries.values() {
        csv.push_str(&sanitize(entry.package.as_deref().unwrap_or("")));
        csv.push(',');
        csv.push(if entry.exclude { '1' } else { '0' });
        csv.push(',');
        csv.push(if entry.state == AuthState::Allow { '1' } else { '0' });
        csv.push(',');
        csv.push_str(&entry.uid.to_string());
        csv.push(',');
        csv.push_str(&entry.to_uid.to_string());
        csv.push(',');
        csv.push_str(&sanitize(&entry.sctx));
        csv.push('\n');
    }
    csv
}

fn sync_package_config(entries: &BTreeMap<i32, AuthEntry>) -> Result<()> {
    let body = package_config_csv(entries);
    write_atomic(
        defs::APATCH_PACKAGE_CONFIG,
        defs::APATCH_PACKAGE_CONFIG_TMP,
        body.as_bytes(),
        0o644,
    )
}

fn save(entries: &BTreeMap<i32, AuthEntry>) -> Result<()> {
    let store = AuthStore {
        version: TABLE_VERSION,
        entries: entries.values().cloned().collect(),
    };
    let text = serde_json::to_string_pretty(&store)?;
    write_atomic(
        defs::AUTH_LIST_FILE,
        defs::AUTH_LIST_TMP_FILE,
        text.as_bytes(),
        0o600,
    )?;
    if let Err(e) = sync_package_config(entries) {
        warn!("[auth] package_config sync failed: {e:#}");
    }
    Ok(())
}

pub(crate) fn package_for_uid(uid: i32) -> Option<String> {
    package::read_system_packages()?
        .into_iter()
        .find(|(_, candidate)| *candidate == uid)
        .map(|(pkg, _)| pkg)
}

fn reload_entries() -> Result<BTreeMap<i32, AuthEntry>> {
    let loaded = load_store();
    ensure!(
        loaded.valid,
        "auth table unreadable ({}), refusing to write",
        defs::AUTH_LIST_FILE
    );
    Ok(loaded.entries)
}


fn append_event(event: &AuthEvent) {
    let Ok(line) = serde_json::to_string(event) else {
        return;
    };
    let _guard = LOG_MUTEX.lock().unwrap_or_else(|e| e.into_inner());
    let path = Path::new(defs::AUTH_LOG_FILE);
    if let Some(dir) = path.parent() {
        let _ = fs::create_dir_all(dir);
    }
    let mut wrote = false;
    match OpenOptions::new()
        .create(true)
        .append(true)
        .mode(0o600)
        .open(path)
    {
        Ok(mut file) => {
            let _ = file.write_all(line.as_bytes());
            let _ = file.write_all(b"\n");
            wrote = true;
        }
        Err(e) => warn!("[auth] audit log append failed: {e}"),
    }
    drop(_guard);
    if wrote {
        trim_log_if_needed();
    }
}

fn record_event(
    uid: i32,
    package: Option<String>,
    event: &str,
    state: Option<AuthState>,
    decision: Option<Decision>,
    previous: Option<AuthState>,
    detail: Option<String>,
) {
    let ts = now_secs();
    append_event(&AuthEvent {
        ts,
        iso: iso8601(ts),
        uid,
        package,
        event: event.to_string(),
        state: state.map(AuthState::as_str).map(str::to_string),
        decision: decision.map(Decision::as_str).map(str::to_string),
        previous: previous.map(AuthState::as_str).map(str::to_string),
        cmd_name: None,
        cmd_args: None,
        cmd_sha256: None,
        detail,
    });
}

fn trim_log_if_needed() {
    let path = Path::new(defs::AUTH_LOG_FILE);
    let Ok(meta) = fs::metadata(path) else {
        return;
    };
    if meta.len() <= defs::AUTH_LOG_MAX_BYTES {
        return;
    }
    let _guard = LOG_MUTEX.lock().unwrap_or_else(|e| e.into_inner());
    let Ok(text) = fs::read_to_string(path) else {
        return;
    };
    let lines: Vec<&str> = text.lines().filter(|line| !line.trim().is_empty()).collect();
    let start = lines.len().saturating_sub(LOG_KEEP_LINES);
    let mut trimmed = String::new();
    for line in &lines[start..] {
        trimmed.push_str(line);
        trimmed.push('\n');
    }
    match write_atomic(
        defs::AUTH_LOG_FILE,
        defs::AUTH_LOG_TMP_FILE,
        trimmed.as_bytes(),
        0o600,
    ) {
        Ok(()) => info!(
            "[auth] log trimmed: {} kept of {} event(s)",
            lines.len() - start,
            lines.len()
        ),
        Err(e) => warn!("[auth] log trim failed: {e:#}"),
    }
}


pub fn authorize(request_uid: Option<i32>) -> Decision {
    match request_uid {
        Some(uid) => {
            if is_protected(uid) {
                return Decision::Allow;
            }
            let loaded = load_store();
            if !loaded.valid {
                return Decision::Deny;
            }
            decide(false, true, loaded.entries.get(&uid).map(|e| e.state))
        }
        None => {
            if crate::supercall::is_root() {
                Decision::Allow
            } else {
                Decision::Deny
            }
        }
    }
}

pub fn record_request(uid: i32, decision: Decision, cmd: Option<&str>) {
    let package = package_for_uid(uid);
    let ts = now_secs();
    {
        static LAST_RECORD_BY_UID: std::sync::Mutex<Option<std::collections::HashMap<i32, u64>>> =
            std::sync::Mutex::new(None);
        let mut guard = LAST_RECORD_BY_UID.lock().unwrap_or_else(|e| e.into_inner());
        let map = guard.get_or_insert_with(std::collections::HashMap::new);
        if let Some(last) = map.get(&uid) {
            if ts.saturating_sub(*last) < 1 {
                return;
            }
        }
        map.insert(uid, ts);
    }
    if decision != Decision::Allow {
        static LAST_DENY_BY_UID: std::sync::Mutex<Option<std::collections::HashMap<i32, u64>>> =
            std::sync::Mutex::new(None);
        let mut guard = LAST_DENY_BY_UID.lock().unwrap_or_else(|e| e.into_inner());
        let map = guard.get_or_insert_with(std::collections::HashMap::new);
        if let Some(last) = map.get(&uid) {
            if ts.saturating_sub(*last) < 1 {
                return;
            }
        }
        map.insert(uid, ts);
    }

    if !is_protected(uid) {
        let _lock = ConfigLock::acquire();
        let loaded = load_store();
        if loaded.valid {
            let mut entries = loaded.entries;
            if decision != Decision::Allow && !entries.contains_key(&uid) {
                drop(entries);
                static LAST_UNKNOWN_DENY: std::sync::Mutex<Option<(i32, u64)>> = std::sync::Mutex::new(None);
                {
                    let mut last = LAST_UNKNOWN_DENY.lock().unwrap_or_else(|e| e.into_inner());
                    if let Some((last_uid, last_ts)) = *last {
                        if last_uid == uid && ts.saturating_sub(last_ts) < 1 {
                            return;
                        }
                    }
                    *last = Some((uid, ts));
                }
                append_request_event(uid, package, decision, ts, cmd);
                return;
            }
            let entry = entries.entry(uid).or_insert_with(|| {
                let mut fresh = AuthEntry::new(uid);
                fresh.package = package.clone();
                fresh
            });
            if entry.package.is_none() {
                entry.package = package.clone();
            }
            entry.request_count = entry.request_count.saturating_add(1);
            match decision {
                Decision::Allow => entry.touch_grant(ts),
                Decision::Deny => entry.touch_deny(ts),
            }
            if let Err(e) = save(&entries) {
                error!("[auth] request bookkeeping failed: {e:#}");
            }
        } else {
            warn!("[auth] table unreadable, request not counted (uid {uid})");
        }
    }

    append_request_event(uid, package, decision, ts, cmd);
}

fn append_request_event(uid: i32, package: Option<String>, decision: Decision, ts: u64, cmd: Option<&str>) {
    let (cmd_name, cmd_args, cmd_sha256) = match cmd {
        Some(command) => sanitize_command(command),
        None => (None, 0, None),
    };
    append_event(&AuthEvent {
        ts,
        iso: iso8601(ts),
        uid,
        package,
        event: "request".to_string(),
        state: None,
        decision: Some(decision.as_str().to_string()),
        previous: None,
        cmd_name,
        cmd_args: Some(cmd_args),
        cmd_sha256,
        detail: None,
    });
}


pub fn list() -> Result<Vec<AuthEntry>> {
    let loaded = load_store();
    ensure!(
        loaded.valid,
        "auth table unreadable ({})",
        defs::AUTH_LIST_FILE
    );
    let packages = package::read_system_packages();
    let mut entries: Vec<AuthEntry> = loaded.entries.into_values().collect();
    for entry in &mut entries {
        if entry.package.is_none()
            && let Some(packages) = packages.as_ref()
            && let Some((pkg, _)) = packages.iter().find(|(_, uid)| *uid == entry.uid)
        {
            entry.package = Some(pkg.clone());
        }
    }
    entries.sort_by_key(|entry| entry.uid);
    Ok(entries)
}

pub fn list_json() -> Result<String> {
    Ok(serde_json::to_string_pretty(&list()?)?)
}

pub fn log_events(limit: usize) -> Result<Vec<AuthEvent>> {
    let text = match fs::read_to_string(defs::AUTH_LOG_FILE) {
        Ok(text) => text,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => String::new(),
        Err(e) => bail!("auth log unreadable ({}): {e}", defs::AUTH_LOG_FILE),
    };
    let mut events: Vec<AuthEvent> = Vec::new();
    for line in text.lines() {
        let line = line.trim();
        if line.is_empty() {
            continue;
        }
        match serde_json::from_str::<AuthEvent>(line) {
            Ok(event) => events.push(event),
            Err(e) => warn!("[auth] skipping malformed audit line: {e}"),
        }
    }
    let limit = limit.max(1);
    let start = events.len().saturating_sub(limit);
    let mut tail: Vec<AuthEvent> = events.split_off(start);
    tail.reverse();
    Ok(tail)
}

pub fn log_json(limit: usize) -> Result<String> {
    Ok(serde_json::to_string_pretty(&log_events(limit)?)?)
}

pub fn stats() -> AuthStats {
    let loaded = load_store();
    let mut stats = AuthStats {
        entries: loaded.entries.len(),
        valid: loaded.valid,
        migrated_legacy: loaded.migrated || (!store_exists() && !loaded.entries.is_empty()),
        ..AuthStats::default()
    };
    if loaded.valid {
        for entry in loaded.entries.values() {
            match entry.state {
                AuthState::Allow => stats.allow += 1,
                AuthState::Deny => stats.deny += 1,
                AuthState::Ask => stats.ask += 1,
            }
        }
    }
    stats
}


fn default_exclude_for_state(state: AuthState) -> bool {
    state != AuthState::Allow
}

fn apply_state_change(entry: &mut AuthEntry, state: Option<AuthState>, exclude: Option<bool>, now: u64) {
    if let Some(state) = state {
        entry.state = state;
        if state == AuthState::Allow {
            entry.touch_grant(now);
            // Granting root automatically cancels module exclusion.
            if exclude.is_none() {
                entry.exclude = default_exclude_for_state(state);
            }
        } else if exclude.is_none() {
            // Denying/revoking restores the default module exclusion.
            entry.exclude = default_exclude_for_state(state);
        }
    }
    if let Some(exclude) = exclude {
        entry.exclude = exclude;
    }
}

fn apply_change(uid: i32, state: Option<AuthState>, exclude: Option<bool>) -> Result<Change> {
    ensure!(uid >= 0, "uid must be >= 0 (got {uid})");
    require_any_change(state, exclude)?;
    let package = package_for_uid(uid);
    let _lock = ConfigLock::acquire();
    let mut entries = reload_entries()?;
    let now = now_secs();
    let existed = entries.contains_key(&uid);
    let entry = entries.entry(uid).or_insert_with(|| {
        let mut fresh = AuthEntry::new(uid);
        fresh.package = package.clone();
        fresh
    });
    let previous = entry.state;
    let previous_exclude = entry.exclude;
    if entry.package.is_none() {
        entry.package = package;
    }
    apply_state_change(entry, state, exclude, now);
    let new_state = entry.state;
    let new_exclude = entry.exclude;
    let package = entry.package.clone();
    save(&entries)?;
    Ok(Change {
        uid,
        state: new_state.as_str().to_string(),
        previous: previous.as_str().to_string(),
        exclude: new_exclude,
        previous_exclude,
        package,
        changed: !existed || previous != new_state || previous_exclude != new_exclude,
    })
}

fn require_any_change(state: Option<AuthState>, exclude: Option<bool>) -> Result<()> {
    ensure!(
        state.is_some() || exclude.is_some(),
        "nothing to change: pass --state <allow|deny|ask> and/or --exclude <true|false>"
    );
    Ok(())
}

pub fn set_auth(uid: i32, state: Option<AuthState>, exclude: Option<bool>) -> Result<Change> {
    let change = apply_change(uid, state, exclude)?;
    let detail = (change.previous_exclude != change.exclude)
        .then(|| format!("exclude={}", change.exclude));
    record_event(
        uid,
        change.package.clone(),
        "set_state",
        state.or_else(|| AuthState::parse(&change.state).ok()),
        None,
        AuthState::parse(&change.previous).ok(),
        detail,
    );
    info!(
        "[auth] uid {uid}: state {} -> {}, exclude {} -> {}",
        change.previous, change.state, change.previous_exclude, change.exclude
    );
    Ok(change)
}

#[allow(dead_code)]
pub fn set_state(uid: i32, state: AuthState) -> Result<Change> {
    set_auth(uid, Some(state), None)
}

pub fn grant(uid: i32, pkg: &str, to_uid: i32, sctx: &str) -> Result<Change> {
    ensure!(uid >= 0, "uid must be >= 0 (got {uid})");
    ensure!(to_uid >= 0, "to_uid must be >= 0 (got {to_uid})");
    let package = package_for_uid(uid);
    let _lock = ConfigLock::acquire();
    let mut entries = reload_entries()?;
    let now = now_secs();
    let existed = entries.contains_key(&uid);
    let entry = entries.entry(uid).or_insert_with(|| {
        let mut fresh = AuthEntry::new(uid);
        fresh.package = package.clone();
        fresh
    });
    let previous = entry.state;
    let previous_exclude = entry.exclude;
    entry.state = AuthState::Allow;
    entry.exclude = false;
    if !pkg.is_empty() {
        entry.package = Some(pkg.to_string());
    } else if entry.package.is_none() {
        entry.package = package;
    }
    entry.to_uid = to_uid;
    if !sctx.is_empty() {
        entry.sctx = sctx.to_string();
    }
    entry.touch_grant(now);
    let package = entry.package.clone();
    save(&entries)?;
    record_event(
        uid,
        package.clone(),
        "grant",
        Some(AuthState::Allow),
        None,
        Some(previous),
        None,
    );
    info!("[auth] granted uid {uid}");
    Ok(Change {
        uid,
        state: AuthState::Allow.as_str().to_string(),
        previous: previous.as_str().to_string(),
        exclude: false,
        previous_exclude,
        package,
        changed: !existed || previous != AuthState::Allow || previous_exclude,
    })
}

pub fn revoke(uid: i32) -> Result<Change> {
    let change = apply_change(uid, Some(AuthState::Deny), None)?;
    record_event(
        uid,
        change.package.clone(),
        "revoke",
        Some(AuthState::Deny),
        None,
        AuthState::parse(&change.previous).ok(),
        None,
    );
    info!("[auth] revoked uid {uid}");
    Ok(change)
}

pub fn set_exclude(uid: i32, excluded: bool) -> Result<()> {
    set_auth(uid, None, Some(excluded))?;
    Ok(())
}


pub fn refresh_allow_list() {
    let _lock = ConfigLock::acquire();
    let loaded = load_store();
    if !loaded.valid {
        error!("[auth] table unreadable, refresh aborted (refusing to wipe)");
        return;
    }
    let mut entries = loaded.entries;
    let before = entries.len();
    let mut moved = 0usize;

    if let Some(packages) = package::read_system_packages() {
        let by_pkg: BTreeMap<String, i32> = packages.into_iter().collect();
        let mut pruned: BTreeMap<i32, AuthEntry> = BTreeMap::new();
        let mut dropped = 0usize;
        for (uid, mut entry) in entries {
            let package = entry.package.clone();
            match package.as_deref() {
                Some(pkg) => match by_pkg.get(pkg) {
                    Some(&new_uid) => {
                        if new_uid != uid {
                            if pruned.contains_key(&new_uid) {
                                warn!("[auth] uid collision on reinstall: {pkg} -> {new_uid}, keeping existing row");
                                continue;
                            }
                            entry.uid = new_uid;
                            moved += 1;
                            info!("[auth] uid refresh: {pkg} {uid} -> {new_uid}");
                        }
                        pruned.insert(entry.uid, entry);
                    }
                    None => {
                        dropped += 1;
                        info!("[auth] dropping uid {uid} ({pkg} uninstalled)");
                    }
                },
                None => {
                    pruned.insert(uid, entry);
                }
            }
        }
        entries = pruned;
        if dropped > 0 || moved > 0 {
            info!("[auth] refresh: dropped={dropped} moved={moved}");
        }
    } else {
        warn!("[auth] packages.list unreadable/empty, skipping prune (fail-open)");
    }

    if loaded.migrated || loaded.normalized_ask_rows > 0 || loaded.normalized_exclude_default > 0 || entries.len() != before || moved > 0 {
        if let Err(e) = save(&entries) {
            error!("[auth] refresh save failed: {e:#}");
            return;
        }
    }
    trim_log_if_needed();
    info!("[auth] refresh done: {} entrie(s)", entries.len());
}

pub fn prepare_storage() -> Result<()> {
    let _lock = ConfigLock::acquire();
    let loaded = load_store();
    if !loaded.valid {
        bail!(
            "auth table unreadable ({}); deploy must repair it",
            defs::AUTH_LIST_FILE
        );
    }
    if loaded.migrated || loaded.normalized_ask_rows > 0 || loaded.normalized_exclude_default > 0 || !store_exists() {
        save(&loaded.entries)?;
        if loaded.migrated {
            record_event(
                0,
                None,
                "migrate",
                None,
                None,
                None,
                Some(format!(
                    "legacy csv imported: {} row(s) (allow=1 && exclude=0 -> allow, others -> deny)",
                    loaded.entries.len()
                )),
            );
        }
        if loaded.normalized_ask_rows > 0 {
            record_event(
                0,
                None,
                "migrate",
                None,
                None,
                None,
                Some(format!(
                    "strict whitelist migration: {} legacy ask row(s) -> deny",
                    loaded.normalized_ask_rows
                )),
            );
        }
    }
    sync_package_config(&loaded.entries)?;
    let log = Path::new(defs::AUTH_LOG_FILE);
    if !log.exists() {
        write_atomic(defs::AUTH_LOG_FILE, defs::AUTH_LOG_TMP_FILE, b"", 0o600)?;
    }
    fs::set_permissions(log, fs::Permissions::from_mode(0o600)).ok();
    trim_log_if_needed();
    Ok(())
}


#[cfg(test)]
mod tests {
    use super::*;
    use crate::package::PackageConfig;

    fn row(pkg: &str, uid: i32, allow: i32, exclude: i32) -> PackageConfig {
        PackageConfig {
            pkg: pkg.to_string(),
            exclude,
            allow,
            uid,
            to_uid: 0,
            sctx: String::new(),
        }
    }

    #[test]
    fn migration_keeps_grants_and_denials() {
        let rows = vec![
            row("com.granted.app", 10100, 1, 0),
            row("com.revoked.app", 10101, 0, 0),
            row("com.excluded.app", 10102, 0, 1),
            row("com.granted.excluded", 10103, 1, 1),
        ];
        let migrated = migrate_legacy(&rows);
        assert_eq!(migrated.len(), 4);
        assert!(migrated.iter().all(|e| e.state != AuthState::Ask));
        let by_uid: BTreeMap<i32, AuthEntry> = migrated.into_iter().map(|e| (e.uid, e)).collect();
        assert_eq!(by_uid[&10100].state, AuthState::Allow);
        assert_eq!(by_uid[&10100].package.as_deref(), Some("com.granted.app"));
        assert_eq!(by_uid[&10101].state, AuthState::Deny);
        assert_eq!(by_uid[&10102].state, AuthState::Deny);
        assert!(by_uid[&10102].exclude);
        assert_eq!(by_uid[&10103].state, AuthState::Deny);
        assert!(by_uid[&10103].exclude);
    }

    #[test]
    fn decide_is_strict_whitelist_and_never_implicit_allow() {
        assert_eq!(decide(true, true, None), Decision::Allow);
        assert_eq!(decide(false, true, Some(AuthState::Allow)), Decision::Allow);
        assert_eq!(decide(false, true, Some(AuthState::Deny)), Decision::Deny);
        assert_eq!(decide(false, true, Some(AuthState::Ask)), Decision::Deny);
        assert_eq!(decide(false, true, None), Decision::Deny);
        assert_eq!(decide(false, false, None), Decision::Deny);
        assert_eq!(decide(false, false, Some(AuthState::Allow)), Decision::Deny);
        assert!(is_protected(0));
        assert!(!is_protected(2000));
        assert!(!is_protected(10123));
    }

    #[test]
    fn legacy_ask_rows_are_normalised_to_deny() {
        let mut entries = BTreeMap::new();
        for entry in [
            entry(10100, AuthState::Allow, false, Some("com.allowed")),
            entry(10101, AuthState::Deny, false, Some("com.denied")),
            entry(10102, AuthState::Ask, false, Some("com.legacy.ask")),
            entry(10103, AuthState::Ask, true, None),
        ] {
            entries.insert(entry.uid, entry);
        }
        assert_eq!(normalize_legacy_entries(&mut entries), 2);
        assert_eq!(entries[&10100].state, AuthState::Allow);
        assert_eq!(entries[&10101].state, AuthState::Deny);
        assert_eq!(entries[&10102].state, AuthState::Deny);
        assert_eq!(entries[&10103].state, AuthState::Deny);
        assert!(entries[&10103].exclude);
        assert_eq!(normalize_legacy_entries(&mut entries), 0);
    }

    #[test]
    fn auth_state_parse_rejects_unknown() {
        assert_eq!(AuthState::parse("allow").unwrap(), AuthState::Allow);
        assert_eq!(AuthState::parse(" deny ").unwrap(), AuthState::Deny);
        for bad in ["ask", "Allow", "grant", "allowed", "", "0", "yes"] {
            assert!(
                AuthState::parse(bad).is_err(),
                "state '{bad}' must be rejected"
            );
        }
    }

    #[test]
    fn command_digest_is_redacted() {
        let cmd = "/system/bin/sh -c 'cat /data/adb/sproot/key'";
        let (name, args, digest) = sanitize_command(cmd);
        assert_eq!(name.as_deref(), Some("sh"));
        assert_eq!(args, 3);
        let digest = digest.expect("digest");
        assert_eq!(digest.len(), 16);
        assert!(digest.chars().all(|c| c.is_ascii_hexdigit()));
        for field in [name.unwrap(), digest] {
            assert!(!field.contains("cat"));
            assert!(!field.contains("key"));
            assert!(!field.contains("/system/bin"));
        }
        let again = sanitize_command(cmd);
        assert_eq!(again.1, args);
        assert_eq!(again.2, sanitize_command(cmd).2);
        assert_ne!(
            sanitize_command("id").2,
            sanitize_command("id -u").2
        );
    }

    #[test]
    fn entry_serialisation_roundtrip() {
        let mut entry = AuthEntry::new(10123);
        entry.state = AuthState::Allow;
        entry.request_count = 3;
        entry.last_grant_at = Some(1_762_670_000);
        let json = serde_json::to_string(&entry).unwrap();
        assert!(json.contains("\"state\":\"allow\""));
        assert!(json.contains("\"package\":null"));
        assert!(json.contains("\"label\":null"));
        let back: AuthEntry = serde_json::from_str(&json).unwrap();
        assert_eq!(back.uid, 10123);
        assert_eq!(back.state, AuthState::Allow);
        assert_eq!(back.request_count, 3);
    }

    #[test]
    fn iso8601_matches_known_epochs() {
        assert_eq!(iso8601(0), "1970-01-01T00:00:00Z");
        assert_eq!(iso8601(1_700_000_000), "2023-11-14T22:13:20Z");
        assert_eq!(iso8601(1_762_670_000), "2025-11-09T06:33:20Z");
    }

    fn external_parse(text: &str) -> Vec<(u8, u8, i32)> {
        text.lines()
            .filter_map(|line| {
                let parts: Vec<&str> = line.split(',').collect();
                if parts.len() < 4 {
                    return None;
                }
                let exclude = parts[1].trim().parse::<u8>().ok()?;
                let allow = parts[2].trim().parse::<u8>().ok()?;
                let uid = parts[3].trim().parse::<i32>().ok()?;
                (exclude <= 1 && allow <= 1).then_some((exclude, allow, uid))
            })
            .collect()
    }

    fn entry(uid: i32, state: AuthState, exclude: bool, pkg: Option<&str>) -> AuthEntry {
        let mut entry = AuthEntry::new(uid);
        entry.state = state;
        entry.exclude = exclude;
        entry.package = pkg.map(str::to_string);
        entry
    }

    #[test]
    fn package_config_matches_auth_table() {
        let mut entries = BTreeMap::new();
        for entry in [
            entry(10100, AuthState::Allow, false, Some("com.a")),
            entry(10101, AuthState::Deny, false, Some("com.b")),
            entry(10102, AuthState::Ask, true, None),
            entry(10103, AuthState::Allow, true, Some("com.d")),
        ] {
            entries.insert(entry.uid, entry);
        }
        let csv = package_config_csv(&entries);
        assert_eq!(
            csv.lines().next(),
            Some(defs::APATCH_PACKAGE_CONFIG_HEADER),
            "header must stay the positional APatch layout"
        );
        let parsed = external_parse(&csv);
        assert_eq!(
            parsed,
            vec![(0, 1, 10100), (0, 0, 10101), (1, 0, 10102), (1, 1, 10103)]
        );
        assert_eq!(parsed.len(), entries.len());
        for row in &entries {
            let (exclude, allow, uid) = *parsed
                .iter()
                .find(|(_, _, candidate)| *candidate == row.1.uid)
                .expect("every entry must appear in package_config");
            assert_eq!(exclude, u8::from(row.1.exclude));
            assert_eq!(allow, u8::from(row.1.state == AuthState::Allow));
            assert_eq!(uid, row.1.uid);
        }
    }

    #[test]
    fn package_config_rejects_malformed_rows_externally() {
        assert!(external_parse("pkg,exclude,allow,uid,to_uid,sctx\n\n").is_empty());
        assert!(external_parse("com.a,1,2,10100,0,\n").is_empty());
        assert!(external_parse("com.a,-1,1,10100,0,\n").is_empty());
        assert!(external_parse("com.a,1,1,abc,0,\n").is_empty());
        assert!(external_parse("com.a,1\n").is_empty());
        let mut entries = BTreeMap::new();
        entries.insert(10100, entry(10100, AuthState::Deny, true, None));
        let csv = package_config_csv(&entries);
        assert_eq!(external_parse(&csv), vec![(1, 0, 10100)]);
        let mut evil = BTreeMap::new();
        evil.insert(10101, entry(10101, AuthState::Allow, false, Some("com,a")));
        let csv = package_config_csv(&evil);
        assert_eq!(external_parse(&csv), vec![(0, 1, 10101)]);
    }

    #[test]
    fn require_any_change_rejects_empty_request() {
        assert!(require_any_change(None, None).is_err());
        assert!(require_any_change(Some(AuthState::Allow), None).is_ok());
        assert!(require_any_change(None, Some(true)).is_ok());
        assert!(require_any_change(Some(AuthState::Deny), Some(false)).is_ok());
    }

    #[test]
    fn change_serialises_exclude() {
        let change = Change {
            uid: 10100,
            state: "allow".to_string(),
            previous: "deny".to_string(),
            exclude: true,
            previous_exclude: false,
            package: None,
            changed: true,
        };
        let json = serde_json::to_string(&change).unwrap();
        assert!(json.contains("\"exclude\":true"));
        assert!(json.contains("\"previous_exclude\":false"));
        assert!(json.contains("\"state\":\"allow\""));
    }

    #[test]
    fn default_exclude_applies_to_new_and_denied_apps() {
        let fresh = AuthEntry::new(10100);
        assert_eq!(fresh.state, AuthState::Deny);
        assert!(fresh.exclude, "new/unauthorised apps are module-excluded by default");
        assert!(!default_exclude_for_state(AuthState::Allow));
        assert!(default_exclude_for_state(AuthState::Deny));
    }

    #[test]
    fn granting_cancels_exclude_and_denying_restores_it() {
        let mut entry = AuthEntry::new(10100);
        assert!(entry.exclude);
        apply_state_change(&mut entry, Some(AuthState::Allow), None, 42);
        assert_eq!(entry.state, AuthState::Allow);
        assert!(!entry.exclude, "granting root must cancel module exclusion");
        assert_eq!(entry.last_grant_at, Some(42));
        apply_state_change(&mut entry, Some(AuthState::Deny), None, 43);
        assert_eq!(entry.state, AuthState::Deny);
        assert!(entry.exclude, "revoking root must restore module exclusion");
        // Explicit exclude still overrides the default link.
        apply_state_change(&mut entry, Some(AuthState::Allow), Some(true), 44);
        assert!(entry.exclude, "explicit exclude=true must be respected");
        apply_state_change(&mut entry, None, Some(false), 45);
        assert!(!entry.exclude, "explicit exclude=false must be respected");
    }
}
