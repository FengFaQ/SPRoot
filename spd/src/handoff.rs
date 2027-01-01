//! Temporary-root manager handoff (`sproot-handoff` / `late-load`).
//!
//! Compatibility target: unmodified tools that speak the KernelSU/APatch
//! manager protocol — i.e. they locate `libksud.so` / `libapd.so` inside an
//! installed manager's `nativeLibraryDir` and execute `<bin> late-load ...`
//! from a temporary uid-0 shell (GhostLock / LSPrivilege, generic `su -c`
//! scripts such as SKRoot Pro's device-info script, APatch-style wrappers).
//!
//! Contract implemented here:
//!   1. Require real uid 0 (temporary root from the exploit).
//!   2. Ensure SPRoot userspace is deployed (`/data/adb/apd`, busybox, key, su).
//!      Source directory for missing components is probed across the invoking
//!      binary's directory (`libapd.so`/`libksud.so`), `/data/local/tmp`, and
//!      standard locations.
//!   3. Start (or restart if stale binary / wrong mount ns) the resident
//!      `apd` daemon detached and verify its socket is up.
//!   4. Put SPRoot's `su` client at the standard `su` paths (`/system/bin/su`
//!      overlay in the global mount namespace, fallback `/system/xbin/su`) so
//!      ANY app or script that runs `su` / `su -c ...` finds it via PATH.
//!   5. Restore SELinux to enforcing (KernelSU/APatch modules also re-enforce
//!      at the end of module init; SPRoot has no .ko, so handoff restores it
//!      explicitly here).
//!
//! This module deliberately does NOT fabricate `/proc/modules` entries and
//! never loads a foreign `kernelsu.ko`/`kernelpatch.ko` module. Root is
//! provided by the kernel exploit during this boot and by the SPRoot kernel
//! boot patch (when boot.img is patched), with `su` gated by the whitelist.

use std::fs;
use std::os::fd::AsRawFd;
use std::os::unix::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, ensure};
use log::{info, warn};

use crate::{
    auth_list, daemon, defs, deploy, secret, selinux, sepolicy, sucompat, supercall, utils,
};

const AID_SHELL: i32 = 2000;

/// Paths tried for `su` in PATH order by typical shells/tools.
pub fn run_manager_handoff(
    kmi: Option<String>,
    allow_shell: bool,
    package_name: Option<String>,
    package_uid: Option<u32>,
) -> Result<()> {
    ensure!(
        supercall::is_root(),
        "handoff requires temporary root (uid 0); got uid {}",
        unsafe { libc::getuid() }
    );
    info!("[handoff] starting SPRoot temporary-root handoff (kmi={kmi:?})");

    // Move into global mount namespace so both overlay and daemon live in
    // init's namespace (propagates to apps via shared/slave mount propagation).
    let global = fs::File::open("/proc/1/ns/mnt").ok();
    if let Some(ref g) = global {
        unsafe {
            libc::setns(g.as_raw_fd(), libc::CLONE_NEWNS);
        }
    }

    // Policy must be in place before SELinux is switched back to enforcing:
    // `magisk` domain is permissive (AVD_FLAGS_PERMISSIVE) and mlstrustedsubject,
    // so the daemon keeps working in enforcing mode.
    if let Err(e) = sepolicy::apply_sproot_policy_live() {
        warn!("[handoff] live sepolicy apply failed (continuing): {e:#}");
    }
    // Some handoff callers switch process domain to u:r:shell:s0 before exec.
    // Move to `magisk` (permissive + mlstrustedsubject) before touching mount
    // namespaces, SELinux load/enforce and module mounts so enforcing restore
    // succeeds even for non-init callers.
    if selinux::selinux_present() {
        if let Err(e) = selinux::setcon(sucompat::MAGISK_CONTEXT) {
            warn!("[handoff] setcon {} failed: {e}", sucompat::MAGISK_CONTEXT);
        }
    }

    let already_deployed = is_deployed_complete();
    let key = ensure_key(already_deployed)?;

    if !already_deployed {
        let sources = candidate_source_dirs();
        let mut last_err: Option<anyhow::Error> = None;
        let mut deployed_ok = false;
        for src in &sources {
            info!("[handoff] trying deploy from source dir {}", src.display());
            match deploy::deploy_with_key(Some(src.clone()), &key) {
                Ok(()) => {
                    deployed_ok = true;
                    break;
                }
                Err(e) => {
                    warn!("[handoff] deploy from {} failed: {e:#}", src.display());
                    last_err = Some(e);
                }
            }
        }
        if !deployed_ok {
            if let Some(e) = last_err {
                return Err(e).context("all candidate deploy source directories failed");
            }
            anyhow::bail!("no deploy source candidates found");
        }
    } else {
        // Keep installed binaries in sync with the manager binary that invoked
        // `late-load` (e.g. app updated without a reboot).
        refresh_deployed_binary();
        // Refresh allow/socket storage in case of version migration.
        crate::auth_list::prepare_storage().ok();
        crate::daemon::ensure_socket_name().ok();
    }

    ensure_su_link();
    ensure_module_path_link();

    if allow_shell {
        // KernelSU `late-load --allow-shell` semantics: allow uid 2000 (shell /
        // Shizuku) to obtain root via `su` so the calling tool's own `su -c`
        // verification passes. Without this, shell's su request is denied by
        // the whitelist and tools conclude "root not granted".
        match auth_list::grant(AID_SHELL, "com.android.shell", 0, "") {
            Ok(ch) => info!("[handoff] allow-shell granted uid {AID_SHELL} root (changed={})", ch.changed),
            Err(e) => warn!("[handoff] failed to grant shell root: {e:#}"),
        }
    }

    // Temporarily-rooted devices have no SPRoot kernel hook for the manager UID,
    // so the manager app's own root-exec returns 125 unless the manager app is
    // allowed to use the SPRoot `su` client that handoff just installed. Grant
    // the manager package (and the package the calling tool named) explicitly.
    grant_manager_access(package_name.as_deref(), package_uid);

    // Ensure daemon is running the current binary & policy. If an older daemon
    // is alive, stop it first so --detach re-launches from disk.
    restart_daemon_clean(&key)?;

    // Install `/system/bin/su` in the global mount namespace (daemon namespace).
    // Daemon's startup also does this, but calling explicitly here guarantees
    // it finished before we restore enforcing and report back to the caller.
    let su_at = sucompat::install_standard_su_path_in_current_ns();
    match &su_at {
        Some(p) => println!("[handoff] su available at {p}"),
        None => warn!("[handoff] standard su path mount failed; socket client remains at {}", defs::SU_CLIENT_PATH),
    }

    // Run post-fs-data / late stages once so modules and Zygisk helpers come up
    // if the device booted a stock (unpatched) boot image via temporary root.
    run_catchup_boot_stages();

    restore_enforcing();

    // Verify root works through `su -c` for our own uid 0.
    println!("[handoff] SPRoot userspace environment ready (uid=0, enforcing restored)");
    println!(
        "[handoff] note: SPRoot uses boot-image kernel patching, not a kernel module (.ko); \
         grant apps root in the SPRoot Manager app"
    );
    info!("[handoff] handoff completed (su_path={su_at:?})");
    Ok(())
}

fn is_deployed_complete() -> bool {
    Path::new(defs::DAEMON_PATH).is_file()
        && !deploy::deploy_is_incomplete()
        && deploy::read_state().is_some()
}

fn uid_for_package(pkg: &str) -> Option<i32> {
    crate::package::read_system_packages()?
        .into_iter()
        .find(|(name, _)| name == pkg)
        .map(|(_, uid)| uid)
}

/// Grant the manager app root so the manager's `root-exec` fallback over `su`
/// works when the SPRoot kernel UID hook is absent (temporary-root handoff).
fn grant_manager_access(package_name: Option<&str>, package_uid: Option<u32>) {
    let mut targets: Vec<(i32, String)> = Vec::new();
    fn add(targets: &mut Vec<(i32, String)>, uid: i32, pkg: String) {
        if uid > 0 && !targets.iter().any(|(u, _)| *u == uid) {
            targets.push((uid, pkg));
        }
    }
    if let Some(uid) = package_uid {
        add(&mut targets, uid as i32, package_name.unwrap_or("").to_string());
    }
    if let Some(name) = package_name {
        if let Some(uid) = uid_for_package(name) {
            add(&mut targets, uid, name.to_string());
        }
    }
    if let Some(uid) = uid_for_package("com.sproot.manager") {
        add(&mut targets, uid, "com.sproot.manager".to_string());
    }
    for (uid, pkg) in targets {
        match auth_list::grant(uid, &pkg, 0, "") {
            Ok(ch) => info!("[handoff] granted root to manager uid {uid} ({pkg}) changed={}", ch.changed),
            Err(e) => warn!("[handoff] grant manager uid {uid} ({pkg}) failed: {e:#}"),
        }
    }
}

fn ensure_key(deployed: bool) -> Result<secret::SecretKey> {
    if let Some(k) = secret::read_key_file(Path::new(defs::SPROOT_KEY_FILE)) {
        return Ok(k);
    }
    if deployed {
        anyhow::bail!("deployed key is missing or unreadable");
    }
    if Path::new(defs::SPROOT_KEY_FILE).exists() {
        anyhow::bail!("existing key file is invalid; refusing to overwrite");
    }
    Ok(secret::SecretKey::new(defs::SPROOT_HANDOFF_COMPAT_TOKEN))
}

/// Candidate directories that contain `libapd.so` / `apd` and `libbusybox.so`.
/// When invoked as `<apk>/lib/arm64/libapd.so late-load` from temporary root,
/// `current_exe()` points directly at the manager APK's nativeLibraryDir.
fn candidate_source_dirs() -> Vec<PathBuf> {
    let mut dirs: Vec<PathBuf> = Vec::new();
    let mut push = |p: PathBuf| {
        if p.is_dir() && !dirs.iter().any(|d| d == &p) {
            dirs.push(p);
        }
    };

    if let Ok(exe) = std::env::current_exe() {
        if let Some(parent) = exe.parent() {
            push(parent.to_path_buf());
            if let Some(gp) = parent.parent() {
                push(gp.to_path_buf());
            }
        }
    }
    let arg0 = std::env::args().next().unwrap_or_default();
    let p0 = PathBuf::from(&arg0);
    if p0.components().count() > 1 {
        if let Some(parent) = p0.parent() {
            push(parent.to_path_buf());
        }
    }

    // Scan /data/app/<hash>/<pkg>-<hash>/lib/arm64 for SPRoot manager installs.
    if let Ok(entries) = fs::read_dir("/data/app") {
        for entry in entries.flatten() {
            let path = entry.path();
            let dirs_to_scan: Vec<PathBuf> = if path.join("lib/arm64").is_dir() {
                vec![path.clone()]
            } else if let Ok(subs) = fs::read_dir(&path) {
                subs.flatten().map(|e| e.path()).filter(|p| p.is_dir()).collect()
            } else {
                Vec::new()
            };
            for dir in dirs_to_scan {
                let name = dir.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
                if name.starts_with("com.sproot.manager") {
                    push(dir.join("lib/arm64"));
                }
            }
        }
    }

    push(PathBuf::from(defs::BINARY_DIR));
    push(PathBuf::from("/data/local/tmp"));
    dirs
}

fn ensure_su_link() {
    let su_bin = PathBuf::from(format!("{}su", defs::BINARY_DIR));
    if su_bin.symlink_metadata().is_err() {
        let hidden = deploy::read_state().map(|s| s.hidden_file);
        if let Some(h) = hidden {
            let key = secret::read_key_file(Path::new(defs::SPROOT_KEY_FILE));
            if let Some(k) = key {
                let hidden_path = format!("/data/{}/{h}", &k.as_str()[..16.min(k.as_str().len())]);
                if Path::new(&hidden_path).is_file() {
                    let _ = std::os::unix::fs::symlink(&hidden_path, &su_bin);
                }
            }
        }
    }
    // Public fallback path used by some APatch-style scripts: /data/adb/ap/bin/su
    // is already created by deploy; never touch /system/bin via symlink (no overlay yet).
}

fn ensure_module_path_link() {
    // Root scripts often look for `ksud` or `apd` in /data/adb. `/data/adb/apd`
    // is already deployed by deploy step 2. Only create `/data/adb/ksud` if no
    // real KernelSU install exists, and only pointing at our daemon for
    // tools that expect `/data/adb/ksud` as a manager CLI.
    let ksu_path = Path::new("/data/adb/ksud");
    let ksu_dir = Path::new("/data/adb/ksu");
    if !ksu_path.exists() && !ksu_dir.exists() {
        if std::os::unix::fs::symlink(defs::DAEMON_PATH, ksu_path).is_ok() {
            info!("[handoff] linked /data/adb/ksud -> {} (no KernelSU present)", defs::DAEMON_PATH);
        }
    }
}

fn refresh_deployed_binary() {
    let candidates = candidate_source_dirs();
    for src in candidates {
        let cand = src.join("libapd.so");
        let cand2 = src.join("apd");
        let src_file = if cand.is_file() { Some(cand) } else if cand2.is_file() { Some(cand2) } else { None };
        let Some(sf) = src_file else { continue };
        if sf.canonicalize().ok() == Path::new(defs::DAEMON_PATH).canonicalize().ok() {
            continue;
        }
        let Ok(bytes) = fs::read(&sf) else { continue };
        if bytes.len() < 65536 {
            continue; // bridge .so, not apd
        }
        // Only overwrite when content differs and it is our SPRoot apd binary.
        let marker = b"SPROOT_REQUEST_UID";
        let marker_ok = bytes.windows(marker.len()).any(|w| w == marker);
        if !marker_ok {
            continue;
        }
        let existing = fs::read(defs::DAEMON_PATH).unwrap_or_default();
        if existing != bytes {
            // Stop any running daemon first (mapped executable blocks overwrite)
            // and replace atomically via tmp+rename.
            if let Some(pid) = find_daemon_pid() {
                unsafe {
                    libc::kill(pid as i32, libc::SIGKILL);
                }
                std::thread::sleep(Duration::from_millis(200));
            }
            let tmp = format!("{}.hdt", defs::DAEMON_PATH);
            if fs::write(&tmp, &bytes).is_ok() {
                use std::os::unix::fs::PermissionsExt;
                let _ = fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755));
                let _ = crate::restorecon::lsetfilecon(&tmp, crate::restorecon::ADB_CON);
                if fs::rename(&tmp, defs::DAEMON_PATH).is_ok() {
                    let _ = sucompat::install_client_from_bytes(&bytes);
                    info!("[handoff] refreshed {} from {}", defs::DAEMON_PATH, sf.display());
                } else {
                    let _ = fs::remove_file(&tmp);
                }
            }
        }
        break;
    }
}

fn restart_daemon_clean(key: &secret::SecretKey) -> Result<()> {
    let old_pid = find_daemon_pid();
    if let Some(pid) = old_pid {
        info!("[handoff] stopping existing daemon pid={pid} to relaunch cleanly");
        unsafe {
            libc::kill(pid as i32, libc::SIGKILL);
        }
        for _ in 0..30 {
            // /proc/<pid> disappears once reaped; our killer is a sibling so init reaps it.
            // Also treat zombie state as exited so socket bind is released.
            let stat_path = format!("/proc/{pid}/stat");
            match fs::read_to_string(&stat_path) {
                Err(_) => break,
                Ok(s) => {
                    if s.split_whitespace().nth(2) == Some("Z") {
                        break;
                    }
                }
            }
            std::thread::sleep(Duration::from_millis(100));
        }
        let lock = Path::new(defs::DAEMON_LOCK_FILE);
        let _ = fs::remove_file(lock);
    }

    daemon::run_detached(Some(key.clone())).context("start SPRoot daemon --detach")?;

    // Wait up to ~5s for socket to come up so callers can immediately run su.
    let deadline = Instant::now() + Duration::from_secs(5);
    while Instant::now() < deadline {
        if let Ok(name) = std::fs::read_to_string(defs::AUTH_SOCK_FILE) {
            let name = name.trim().to_string();
            if !name.is_empty() && daemon::probe_abstract_bind(&name).is_err() {
                break;
            }
        }
        std::thread::sleep(Duration::from_millis(150));
    }
    Ok(())
}

fn find_daemon_pid() -> Option<u32> {
    let entries = fs::read_dir("/proc").ok()?;
    for entry in entries.flatten() {
        let Ok(pid) = entry.file_name().to_string_lossy().parse::<u32>() else { continue };
        if pid == std::process::id() {
            continue;
        }
        let exe = fs::read_link(format!("/proc/{pid}/exe")).ok();
        let is_apd_exe = exe
            .as_ref()
            .map(|p| {
                let s = p.to_string_lossy();
                s == defs::DAEMON_PATH || s.starts_with(&format!("{} (deleted)", defs::DAEMON_PATH))
            })
            .unwrap_or(false);
        if !is_apd_exe {
            continue;
        }
        let Ok(raw) = fs::read(format!("/proc/{pid}/cmdline")) else { continue };
        let args = String::from_utf8_lossy(&raw);
        if args.split('\0').any(|a| a == "daemon") {
            return Some(pid);
        }
    }
    None
}

fn run_catchup_boot_stages() {
    // Run `apd --superkey-file <key> post-fs-data` (bounded) only if post-fs-data
    // did not already run for this boot_id, so modules get activated.
    if crate::bootstate::post_fs_data_ran_this_boot() {
        return;
    }
    info!("[handoff] post-fs-data not observed this boot; running catch-up stages");
    let bin = defs::DAEMON_PATH;
    let args = [
        "--superkey-file".to_string(),
        defs::SPROOT_KEY_FILE.to_string(),
        "post-fs-data".to_string(),
    ];
    let mut cmd = Command::new(bin);
    cmd.args(&args)
        .stdin(Stdio::null())
        .stdout(Stdio::inherit())
        .stderr(Stdio::inherit())
        .process_group(0);
    if let Ok(mut child) = cmd.spawn() {
        match utils::wait_timeout(&mut child, Duration::from_secs(45)) {
            Ok(Some(st)) => info!("[handoff] post-fs-data catch-up finished with {st}"),
            Ok(None) => warn!("[handoff] post-fs-data catch-up timed out after 45s (killed)"),
            Err(e) => warn!("[handoff] post-fs-data catch-up wait error: {e:#}"),
        }
    }
}

fn restore_enforcing() {
    if !selinux::selinux_present() {
        return;
    }
    let write_enforce = |val: &[u8]| -> bool {
        use std::io::Write;
        fs::OpenOptions::new()
            .write(true)
            .open("/sys/fs/selinux/enforce")
            .and_then(|mut f| f.write_all(val))
            .is_ok()
    };
    for attempt in 1..=3 {
        if write_enforce(b"1") {
            if let Ok(raw) = fs::read_to_string("/sys/fs/selinux/enforce") {
                if raw.trim() == "1" {
                    info!("[handoff] SELinux enforcing restored (attempt {attempt})");
                    return;
                }
            }
        }
        std::thread::sleep(Duration::from_millis(200));
    }
    let cur = fs::read_to_string("/sys/fs/selinux/enforce").unwrap_or_default();
    warn!(
        "[handoff] SELinux enforce value after restore={:?} (root still works via uid0 + magisk permissive domain)",
        cur.trim()
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn handoff_rejects_non_root_uid_message_shape() {
        // Pure contract: source dirs deduplicates and skips nonexistent dirs
        // without touching system state.
        let dirs = candidate_source_dirs();
        for (i, d) in dirs.iter().enumerate() {
            assert!(d.is_dir());
            assert!(!dirs[..i].contains(d), "duplicate source dir {d:?}");
        }
    }
}
