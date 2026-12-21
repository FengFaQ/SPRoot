//! Interactive `ask` prompts (KernelSU-style "allow once / remember" consent).
//!
//! The daemon's auth socket is single-writer for the authorisation table, but
//! the prompt has to be answered by the manager in another process. This
//! module is the tiny root-only spool between the two:
//!
//! ```text
//! /data/adb/ap/auth_pending/<id>.json      pending request (0600)
//! /data/adb/ap/auth_pending/<id>.decision  manager answer (0600)
//! ```
//!
//! Security properties:
//! * directory mode 0700, files mode 0600 — only root (daemon / `apd auth`)
//!   can read or answer;
//! * IDs are validated to `[0-9a-f-]` before becoming path components;
//! * an expired request is denied (`ask_pending`), never allowed by default;
//! * `respond` only records a decision. Updating the persistent tri-state for
//!   "remember" is done by the CLI through [`crate::auth_list::set_state`],
//!   so this module stays host-testable without touching `/data/adb`.

use std::fs::{self, OpenOptions};
use std::io::Write;
use std::os::unix::fs::{DirBuilderExt, OpenOptionsExt, PermissionsExt};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use anyhow::{bail, ensure, Context, Result};
use log::warn;
use serde::{Deserialize, Serialize};

use crate::{auth_list, defs};

static NEXT_ID: AtomicU64 = AtomicU64::new(0);
const POLL_INTERVAL: Duration = Duration::from_millis(100);

/// One request waiting for a human decision. Timestamps are unix seconds.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PendingRequest {
    pub id: String,
    pub uid: i32,
    pub package: Option<String>,
    /// Display-only, control characters flattened and length-capped.
    pub command: String,
    pub created_at: u64,
    pub expires_at: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum PromptDecision {
    Allow,
    Deny,
}

impl PromptDecision {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Allow => "allow",
            Self::Deny => "deny",
        }
    }
}

#[derive(Debug, Serialize, Deserialize)]
struct DecisionFile {
    decision: PromptDecision,
    responded_at: u64,
}

fn spool_dir() -> PathBuf {
    PathBuf::from(defs::AUTH_PENDING_DIR)
}

fn now_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn now_nanos() -> u128 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0)
}

fn valid_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-')
}

fn request_path(root: &Path, id: &str) -> PathBuf {
    root.join(format!("{id}.json"))
}

fn decision_path(root: &Path, id: &str) -> PathBuf {
    root.join(format!("{id}.decision"))
}

fn ensure_spool_dir(root: &Path) -> Result<()> {
    if !root.exists() {
        let mut builder = fs::DirBuilder::new();
        builder.mode(0o700);
        builder
            .create(root)
            .with_context(|| format!("create auth spool {}", root.display()))?;
    }
    fs::set_permissions(root, fs::Permissions::from_mode(0o700))
        .with_context(|| format!("chmod 0700 {}", root.display()))?;
    Ok(())
}

fn write_new(path: &Path, bytes: &[u8], mode: u32) -> Result<()> {
    let mut file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(mode)
        .open(path)
        .with_context(|| format!("create {}", path.display()))?;
    file.write_all(bytes)?;
    file.set_permissions(fs::Permissions::from_mode(mode))?;
    file.sync_all()?;
    Ok(())
}

/// Flatten control characters and cap the display text. The command is never
/// executed from this copy; the daemon keeps the original in memory.
fn sanitize_for_prompt(cmd: &str) -> String {
    cmd.chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .take(defs::AUTH_PROMPT_MAX_COMMAND_CHARS)
        .collect()
}

fn read_request(root: &Path, id: &str) -> Result<PendingRequest> {
    ensure!(valid_id(id), "invalid pending request id");
    let path = request_path(root, id);
    let text = fs::read_to_string(&path)
        .with_context(|| format!("read pending request {id}"))?;
    let request: PendingRequest =
        serde_json::from_str(&text).with_context(|| format!("parse pending request {id}"))?;
    ensure!(request.id == id, "pending request id mismatch");
    Ok(request)
}

fn create_in(
    root: &Path,
    uid: i32,
    cmd: &str,
    ttl_secs: u64,
) -> Result<PendingRequest> {
    ensure!(uid >= 0, "uid must be >= 0 (got {uid})");
    ensure!(ttl_secs > 0, "prompt timeout must be > 0");
    ensure_spool_dir(root)?;
    let now = now_secs();
    let id = loop {
        let seq = NEXT_ID.fetch_add(1, Ordering::Relaxed);
        let id = format!("{:x}-{:x}-{:x}", now_nanos(), std::process::id(), seq);
        if !request_path(root, &id).exists() && !decision_path(root, &id).exists() {
            break id;
        }
    };
    let request = PendingRequest {
        id: id.clone(),
        uid,
        package: auth_list::package_for_uid(uid),
        command: sanitize_for_prompt(cmd),
        created_at: now,
        expires_at: now.saturating_add(ttl_secs),
    };
    let bytes = serde_json::to_vec(&request)?;
    write_new(&request_path(root, &id), &bytes, 0o600)?;
    Ok(request)
}

/// Publish a pending request for the manager (production spool directory).
pub fn create_request(uid: i32, cmd: &str) -> Result<PendingRequest> {
    create_in(
        &spool_dir(),
        uid,
        cmd,
        defs::AUTH_PROMPT_TIMEOUT_SECS,
    )
}

fn remove_in(root: &Path, id: &str) {
    if !valid_id(id) {
        return;
    }
    let _ = fs::remove_file(request_path(root, id));
    let _ = fs::remove_file(decision_path(root, id));
}

/// Remove both spool files after the daemon has consumed the answer.
pub fn remove_request(id: &str) {
    remove_in(&spool_dir(), id);
}

fn list_in(root: &Path, now: u64) -> Result<Vec<PendingRequest>> {
    let entries = match fs::read_dir(root) {
        Ok(entries) => entries,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(e) => return Err(e).with_context(|| format!("read auth spool {}", root.display())),
    };
    let mut out = Vec::new();
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(name) = name.to_str() else { continue };
        let Some(id) = name.strip_suffix(".json") else { continue };
        if !valid_id(id) {
            continue;
        }
        let Ok(text) = fs::read_to_string(entry.path()) else {
            continue;
        };
        let Ok(request) = serde_json::from_str::<PendingRequest>(&text) else {
            warn!("[auth] ignoring malformed pending request {name}");
            continue;
        };
        if request.id != id || request.expires_at <= now {
            remove_in(root, id);
            continue;
        }
        out.push(request);
    }
    out.sort_by(|a, b| {
        a.created_at
            .cmp(&b.created_at)
            .then_with(|| a.id.cmp(&b.id))
    });
    Ok(out)
}

/// Live, unexpired requests in arrival order. Expired rows are pruned.
pub fn list_pending() -> Result<Vec<PendingRequest>> {
    list_in(&spool_dir(), now_secs())
}

/// Look up a request (used by the CLI for `--remember` before answering).
pub fn get_pending(id: &str) -> Result<PendingRequest> {
    let root = spool_dir();
    let request = read_request(&root, id)?;
    if request.expires_at <= now_secs() {
        remove_in(&root, id);
        bail!("pending request {id} has expired");
    }
    Ok(request)
}

fn respond_in(
    root: &Path,
    id: &str,
    decision: PromptDecision,
    now: u64,
) -> Result<PendingRequest> {
    let request = read_request(root, id)?;
    if request.expires_at <= now {
        remove_in(root, id);
        bail!("pending request {id} has expired");
    }
    let body = serde_json::to_vec(&DecisionFile {
        decision,
        responded_at: now,
    })?;
    let tmp = root.join(format!("{id}.decision.tmp.{}", std::process::id()));
    let _ = fs::remove_file(&tmp);
    write_new(&tmp, &body, 0o600)?;
    fs::rename(&tmp, decision_path(root, id))
        .with_context(|| format!("publish decision for {id}"))?;
    Ok(request)
}

/// Answer a pending request. The decision is written atomically; the daemon
/// observes it on its next poll and runs (or refuses) the original command.
pub fn respond(id: &str, decision: PromptDecision) -> Result<PendingRequest> {
    respond_in(&spool_dir(), id, decision, now_secs())
}

fn wait_in(
    root: &Path,
    id: &str,
    timeout: Duration,
) -> Option<PromptDecision> {
    if !valid_id(id) {
        return None;
    }
    let path = decision_path(root, id);
    let deadline = Instant::now() + timeout;
    loop {
        if let Ok(bytes) = fs::read(&path) {
            if let Ok(file) = serde_json::from_slice::<DecisionFile>(&bytes) {
                return Some(file.decision);
            }
        }
        let now = Instant::now();
        if now >= deadline {
            return None;
        }
        std::thread::sleep(POLL_INTERVAL.min(deadline.saturating_duration_since(now)));
    }
}

/// Block until the manager answers or `timeout` elapses. `None` must be
/// treated as denial (`ask_pending`), never as allow.
pub fn wait_for_decision(id: &str, timeout: Duration) -> Option<PromptDecision> {
    wait_in(&spool_dir(), id, timeout)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_root(tag: &str) -> PathBuf {
        let root = std::env::temp_dir().join(format!(
            "sproot-auth-pending-{tag}-{}-{}",
            std::process::id(),
            now_nanos()
        ));
        fs::create_dir_all(&root).unwrap();
        root
    }

    #[test]
    fn create_list_and_respond_allow() {
        let root = temp_root("allow");
        let now = 1_000;
        let req = create_in(&root, 10123, "id\n  -u 0", 60).unwrap();
        assert_eq!(req.uid, 10123);
        assert_eq!(req.expires_at, req.created_at + 60);
        assert_eq!(req.command, "id   -u 0");
        assert_eq!(list_in(&root, now).unwrap(), vec![req.clone()]);

        let answered = respond_in(&root, &req.id, PromptDecision::Allow, now).unwrap();
        assert_eq!(answered.uid, 10123);
        assert_eq!(
            wait_in(&root, &req.id, Duration::from_millis(500)),
            Some(PromptDecision::Allow)
        );
        remove_in(&root, &req.id);
        assert!(!request_path(&root, &req.id).exists());
        assert!(!decision_path(&root, &req.id).exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn respond_deny_is_observed() {
        let root = temp_root("deny");
        let req = create_in(&root, 10124, "su -c id", 60).unwrap();
        respond_in(&root, &req.id, PromptDecision::Deny, now_secs()).unwrap();
        assert_eq!(
            wait_in(&root, &req.id, Duration::from_millis(500)),
            Some(PromptDecision::Deny)
        );
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn expired_request_is_pruned_and_cannot_be_allowed() {
        let root = temp_root("expired");
        let req = create_in(&root, 10125, "id", 1).unwrap();
        let after_expiry = req.expires_at + 1;
        assert!(list_in(&root, after_expiry).unwrap().is_empty());
        assert!(!request_path(&root, &req.id).exists());

        let req2 = create_in(&root, 10125, "id", 1).unwrap();
        let err = respond_in(&root, &req2.id, PromptDecision::Allow, after_expiry)
            .expect_err("expired requests must never be answerable");
        assert!(err.to_string().contains("expired"));
        assert!(!decision_path(&root, &req2.id).exists());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn invalid_ids_are_rejected_before_path_use() {
        let root = temp_root("ids");
        assert!(respond_in(&root, "../auth_list", PromptDecision::Allow, 1).is_err());
        assert!(read_request(&root, "a/b").is_err());
        assert!(wait_in(&root, "../x", Duration::from_millis(1)).is_none());
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn wait_without_answer_times_out_as_none() {
        let root = temp_root("timeout");
        let req = create_in(&root, 10126, "id", 60).unwrap();
        assert_eq!(wait_in(&root, &req.id, Duration::from_millis(80)), None);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn prompt_command_is_length_capped() {
        let long = "a".repeat(defs::AUTH_PROMPT_MAX_COMMAND_CHARS + 100);
        let root = temp_root("cap");
        let req = create_in(&root, 10127, &long, 60).unwrap();
        assert_eq!(req.command.chars().count(), defs::AUTH_PROMPT_MAX_COMMAND_CHARS);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn spool_files_are_private() {
        use std::os::unix::fs::PermissionsExt;
        let root = temp_root("mode");
        let req = create_in(&root, 10128, "id", 60).unwrap();
        let dir_mode = fs::metadata(&root).unwrap().permissions().mode() & 0o777;
        let file_mode = fs::metadata(request_path(&root, &req.id))
            .unwrap()
            .permissions()
            .mode()
            & 0o777;
        assert_eq!(dir_mode, 0o700);
        assert_eq!(file_mode, 0o600);
        let _ = fs::remove_dir_all(&root);
    }
}
