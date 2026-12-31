
use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};

use anyhow::Result;
use log::warn;
use serde::Serialize;

use crate::{auth_list, daemon, defs, deploy, secret, selinux};

#[derive(Serialize)]
struct Check {
    name: &'static str,
    ok: bool,
    critical: bool,
    status: &'static str,
    detail: String,
}

impl Check {
    fn new(name: &'static str, ok: bool, critical: bool, detail: String) -> Self {
        Check {
            name,
            ok,
            critical,
            status: if ok { "ok" } else { "fail" },
            detail,
        }
    }

    fn unknown(name: &'static str, detail: String) -> Self {
        Check {
            name,
            ok: false,
            critical: false,
            status: "unknown",
            detail,
        }
    }

    fn pending(name: &'static str, detail: &str) -> Self {
        Check {
            name,
            ok: true,
            critical: false,
            status: "pending",
            detail: format!("not deployed yet ({detail})"),
        }
    }
}

fn mode_of(path: &Path) -> Option<u32> {
    fs::metadata(path).ok().map(|m| m.permissions().mode() & 0o777)
}

fn zygiskd_pid() -> Option<u32> {
    for entry in fs::read_dir("/proc").ok()?.flatten() {
        let Some(pid) = entry
            .file_name()
            .to_str()
            .and_then(|name| name.parse::<u32>().ok())
        else {
            continue;
        };
        let Ok(raw) = fs::read(format!("/proc/{pid}/cmdline")) else {
            continue;
        };
        if raw.is_empty() {
            continue;
        }
        let cmdline = String::from_utf8_lossy(&raw);
        let argv0 = cmdline.split('\0').next().unwrap_or("");
        let base = argv0.rsplit('/').next().unwrap_or(argv0);
        if base.contains("zygiskd") {
            return Some(pid);
        }
    }
    None
}

fn parse_module_prop_version(text: &str) -> Option<String> {
    text.lines().find_map(|line| {
        line.trim()
            .strip_prefix("version=")
            .map(|value| value.trim().to_string())
            .filter(|value| !value.is_empty())
    })
}

fn zygisk_module_prop() -> Option<(String, String)> {
    let mut candidates: Vec<PathBuf> = fs::read_dir(defs::MODULE_DIR)
        .ok()?
        .flatten()
        .filter(|entry| {
            entry
                .file_name()
                .to_string_lossy()
                .to_ascii_lowercase()
                .contains("zygisk")
        })
        .map(|entry| entry.path().join("module.prop"))
        .collect();
    candidates.sort();
    for prop in candidates {
        if let Ok(text) = fs::read_to_string(&prop)
            && let Some(version) = parse_module_prop_version(&text)
        {
            return Some((prop.display().to_string(), version));
        }
    }
    None
}

fn superkey_abi_verdict(mode: u32, len: usize, nul_free: bool) -> (bool, bool) {
    let legacy48 = len == 48 && nul_free;
    (mode == 0o600 && nul_free && (len == 47 || legacy48), legacy48)
}

fn is_executable(path: &Path) -> bool {
    mode_of(path).map(|m| m & 0o111 != 0).unwrap_or(false)
}

fn is_daemon_process(pid: u32) -> bool {
    let uid_root = fs::metadata(format!("/proc/{pid}")).map(|m| std::os::unix::fs::MetadataExt::uid(&m) == 0).unwrap_or(false);
    if !uid_root {
        return false;
    }
    let exe_ok = fs::read_link(format!("/proc/{pid}/exe"))
        .map(|p| {
            let s = p.to_string_lossy();
            s == defs::DAEMON_PATH || s.starts_with(&format!("{} (deleted)", defs::DAEMON_PATH))
        })
        .unwrap_or(false);
    if !exe_ok {
        return false;
    }
    let Ok(raw) = fs::read(format!("/proc/{pid}/cmdline")) else {
        return false;
    };
    let cmdline = String::from_utf8_lossy(&raw);
    let args: Vec<&str> = cmdline.split('\0').collect();
    let Some(argv0) = args.first() else {
        return false;
    };
    let is_apd = *argv0 == "apd" || argv0.ends_with("/apd");
    is_apd
        && args.iter().any(|arg| *arg == "daemon")
        && !args.iter().any(|arg| *arg == "--selftest")
}

#[derive(Debug, PartialEq, Eq)]
enum SymlinkState {
    Correct,
    Missing,
    Wrong(String),
}

fn symlink_target_state(path: &str) -> SymlinkState {
    let p = Path::new(path);
    match fs::symlink_metadata(p) {
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => SymlinkState::Missing,
        Err(_) => SymlinkState::Missing,
        Ok(_) => match fs::canonicalize(p) {
            Ok(target) if target.display().to_string() == defs::DAEMON_PATH => {
                SymlinkState::Correct
            }
            Ok(target) => SymlinkState::Wrong(target.display().to_string()),
            Err(_) => SymlinkState::Wrong("<dangling>".to_string()),
        },
    }
}

fn path_probe_is_determinable() -> bool {
    [defs::BINARY_DIR, defs::ADB_DIR].iter().any(|dir| {
        let path = Path::new(dir);
        fs::read_dir(path).is_ok() || !path.exists()
    })
}

fn running_daemon_pid() -> Option<u32> {
    if let Some(pid) = daemon::daemon_pid() {
        if is_daemon_process(pid) {
            return Some(pid);
        }
    }
    for entry in fs::read_dir("/proc").ok()?.flatten() {
        let Some(pid) = entry
            .file_name()
            .to_str()
            .and_then(|name| name.parse::<u32>().ok())
        else {
            continue;
        };
        if is_daemon_process(pid) {
            return Some(pid);
        }
    }
    None
}

fn proc_scan_available() -> bool {
    fs::read_dir("/proc").is_ok()
}

fn running_from() -> (PathBuf, &'static str) {
    let exe = std::env::current_exe().unwrap_or_else(|_| PathBuf::from("<unknown>"));
    let text = exe.to_string_lossy();
    let origin = if text.starts_with(defs::ADB_DIR) {
        "filesystem(/data/adb)"
    } else if text.contains("/lib/") || text.contains("arm64-v8a") {
        "nativeLibraryDir(APK)"
    } else {
        "other"
    };
    (exe, origin)
}

fn avb_verdict(
    state: Option<&deploy::DeployState>,
    observed: &deploy::AvbObservation,
) -> Check {
    const NO_PASS: &str = "unknown — cannot be verified, NOT a pass";

    let Some(state) = state else {
        return Check::unknown(
            "avb_untouched",
            format!("{NO_PASS}: no state.json (deploy has not recorded an observation)"),
        );
    };

    let recorded_code = state.avb.as_str();
    let live = observed.code();

    if live == "avb_unobservable" {
        return Check::unknown(
            "avb_untouched",
            format!(
                "{NO_PASS}: boot partition unreadable ({})",
                observed.problem.as_deref().unwrap_or("-")
            ),
        );
    }

    if recorded_code != "avb_ok" && recorded_code != "avb_no_footer" {
        return Check::unknown(
            "avb_untouched",
            format!(
                "unknown — recorded audit={recorded_code:?} is not a measurement \
                 (deploy could not observe AVB); NOT a pass"
            ),
        );
    }

    if live == "avb_malformed" {
        let was_ok = recorded_code == "avb_ok";
        return Check::new(
            "avb_untouched",
            false,
            was_ok,
            format!(
                "AVB footer present but structurally invalid ever since \
                 (recorded={recorded_code}): {}{}",
                observed.problem.as_deref().unwrap_or("-"),
                if was_ok {
                    "; the boot partition was modified after deploy"
                } else {
                    "; no valid baseline exists, so this cannot be verified"
                }
            ),
        );
    }

    if recorded_code == "avb_ok" && live == "avb_no_footer" {
        return Check::new(
            "avb_untouched",
            false,
            true,
            format!(
                "AVB footer was present at deploy ({} B) but is missing now ({}): \
                 the boot partition was rewritten",
                state.avb_partition_bytes.unwrap_or(0),
                observed.problem.as_deref().unwrap_or("-")
            ),
        );
    }

    if recorded_code == "avb_no_footer" && live == "avb_ok" {
        return Check::new(
            "avb_untouched",
            false,
            true,
            format!(
                "AVB footer absent at deploy but present now ({}): the boot partition \
                 was rewritten",
                observed.source
            ),
        );
    }

    if live == "avb_no_footer" {
        return Check::unknown(
            "avb_untouched",
            format!(
                "measured: boot partition has no AVB footer ({}); nothing was verified \
                 — not a pass",
                observed.problem.as_deref().unwrap_or("-")
            ),
        );
    }

    let footer_match = match (&state.avb_footer_sha256, &observed.footer_sha256) {
        (Some(recorded), Some(live)) => recorded == live,
        _ => false,
    };
    let vbmeta_match = match (&state.avb_vbmeta_sha256, &observed.vbmeta_sha256) {
        (Some(recorded), Some(live)) => recorded == live,
        _ => false,
    };
    let len_match = state.avb_partition_bytes == Some(observed.partition_bytes);

    if footer_match && vbmeta_match && len_match {
        return Check::new(
            "avb_untouched",
            true,
            true,
            format!(
                "measured OK: AVB footer + vbmeta unchanged since deploy \
                 (source={} partition={} B footer_sha256={} vbmeta_sha256={})",
                observed.source,
                observed.partition_bytes,
                short_sha(state.avb_footer_sha256.as_deref()),
                short_sha(state.avb_vbmeta_sha256.as_deref()),
            ),
        );
    }

    let mut diffs = Vec::new();
    if !len_match {
        diffs.push(format!(
            "partition size {} B != recorded {:?}",
            observed.partition_bytes, state.avb_partition_bytes
        ));
    }
    if !footer_match {
        diffs.push(format!(
            "footer digest {} != recorded {}",
            short_sha(observed.footer_sha256.as_deref()),
            short_sha(state.avb_footer_sha256.as_deref())
        ));
    }
    if !vbmeta_match {
        diffs.push(format!(
            "vbmeta digest {} != recorded {}",
            short_sha(observed.vbmeta_sha256.as_deref()),
            short_sha(state.avb_vbmeta_sha256.as_deref())
        ));
    }
    Check::new(
        "avb_untouched",
        false,
        true,
        format!(
            "AVB structures changed since deploy ({}): {}", observed.source, diffs.join("; ")
        ),
    )
}

fn short_sha(value: Option<&str>) -> String {
    match value {
        Some(sha) if sha.chars().count() >= 16 => {
            format!("{}…", sha.chars().take(16).collect::<String>())
        }
        Some(sha) => sha.to_string(),
        None => "<none>".to_string(),
    }
}

pub fn run(json: bool) -> Result<()> {
    let mut checks: Vec<Check> = Vec::new();

    let deployed = Path::new(defs::DAEMON_PATH).exists() && !deploy::deploy_is_incomplete();
    let stage = if deployed { "deployed" } else { "undeployed" };

    let uid = unsafe { libc::getuid() };
    checks.push(Check::new(
        "root",
        uid == 0,
        true,
        format!("uid={uid} (root-exec/deploy expect 0)"),
    ));

    let (exe, origin) = running_from();
    let exe_ok = exe.is_file() && is_executable(&exe);
    checks.push(Check::new(
        "self_binary",
        exe_ok,
        true,
        format!(
            "path={} origin={} mode={:?} version={} commit={}",
            exe.display(),
            origin,
            mode_of(&exe),
            defs::VERSION_NAME.trim(),
            defs::VERSION_COMMIT.trim()
        ),
    ));

    let deployed_bin = if deployed {
        Check::new(
            "deployed_binary",
            is_executable(Path::new(defs::DAEMON_PATH)),
            true,
            format!(
                "{} mode={:?}",
                defs::DAEMON_PATH,
                mode_of(Path::new(defs::DAEMON_PATH))
            ),
        )
    } else {
        Check::pending("deployed_binary", "first-boot self-check")
    };
    checks.push(deployed_bin);

    let key_check = if deployed || Path::new(defs::SPROOT_KEY_FILE).exists() {
        let mut detail = "missing".to_string();
        let mut ok = false;
        if Path::new(defs::SPROOT_KEY_FILE).exists() {
            let mode = mode_of(Path::new(defs::SPROOT_KEY_FILE)).unwrap_or(0);
            match secret::read_key_file(Path::new(defs::SPROOT_KEY_FILE)) {
                Some(key) => {
                    let len = key.len();
                    let alnum = key.as_str().chars().all(|c| c.is_ascii_alphanumeric());
                    ok = mode == 0o600 && (len == 47 || len == 48) && alnum && key.is_locked();
                    detail = format!(
                        "mode={mode:o} len={len} alnum={alnum} mlocked={}{}",
                        key.is_locked(),
                        if len == 48 {
                            " legacy48=true (历史 48 位文件，运行时按前 47 使用)"
                        } else {
                            ""
                        }
                    );
                }
                None => detail = format!("mode={mode:o} unreadable/empty"),
            }
        }
        Check::new("key_file", ok, true, detail)
    } else {
        Check::pending("key_file", "first-boot self-check")
    };
    checks.push(key_check);
    checks.push(Check::new(
        "mlock_supported",
        secret::mlock_supported(),
        false,
        "platform allows locking key pages".to_string(),
    ));

    let key_path = Path::new(defs::SPROOT_KEY_FILE);
    let superkey_check = match fs::read(key_path) {
        Ok(mut bytes) => {
            let mode = mode_of(key_path).unwrap_or(0);
            let len = bytes.len();
            let nul_free = !bytes.contains(&0);
            unsafe { secret::wipe_bytes(bytes.as_mut_ptr(), bytes.len()) };
            let (ok, legacy48) = superkey_abi_verdict(mode, len, nul_free);
            if legacy48 {
                warn!(
                    "[selftest] {} 是历史 48 字节文件：AP 侧 ABI 为 47 字节，运行时按前 47 使用；建议重部署或重新生成密钥",
                    defs::SPROOT_KEY_FILE
                );
            }
            let detail = if legacy48 {
                format!(
                    "{} mode={mode:o} len=48 nul_free=true legacy48=true (检测到 48 位历史文件，已按前 47 位使用；建议重部署/重新生成密钥)",
                    defs::SPROOT_KEY_FILE
                )
            } else {
                format!(
                    "{} mode={mode:o} len={len} nul_free={nul_free} (AP-side ABI: 47 plain bytes)",
                    defs::SPROOT_KEY_FILE
                )
            };
            Check::new("superkey_file", ok, deployed, detail)
        }
        Err(_) if deployed => Check::new(
            "superkey_file",
            false,
            true,
            format!(
                "missing: {} (deploy must write it; rc starts the daemon with this path)",
                defs::SPROOT_KEY_FILE
            ),
        ),
        Err(_) => Check::pending("superkey_file", "first-boot self-check"),
    };
    checks.push(superkey_check);

    let rc_path = Path::new(defs::SPROOT_RC_FILE);
    let rc_check = if rc_path.is_file() {
        Check::new(
            "rc_template_present",
            true,
            false,
            format!(
                "{} present (audit copy; ramdisk /init.sproot.rc is authoritative)",
                defs::SPROOT_RC_FILE
            ),
        )
    } else if deployed {
        Check::new(
            "rc_template_present",
            false,
            false,
            format!(
                "missing: {} (deploy writes this audit copy)",
                defs::SPROOT_RC_FILE
            ),
        )
    } else {
        Check::pending("rc_template_present", "first-boot self-check")
    };
    checks.push(rc_check);

    let rc_started_check = if !deployed {
        Check::new(
            "rc_started",
            true,
            false,
            "unknown (not applicable)".to_string(),
        )
    } else if let Some(pid) = running_daemon_pid() {
        Check::new(
            "rc_started",
            true,
            false,
            format!("daemon running as service: pid={pid}"),
        )
    } else if proc_scan_available() {
        Check::new(
            "rc_started",
            false,
            false,
            "daemon not observed (rc start pending or device not rebooted)".to_string(),
        )
    } else {
        Check::new(
            "rc_started",
            true,
            false,
            "unknown (not applicable)".to_string(),
        )
    };
    checks.push(rc_started_check);

    let acl_check = if deployed {
        let stats = auth_list::stats();
        Check::new(
            "allow_list",
            stats.valid,
            true,
            format!(
                "{} entries={} allow={} deny={} ask={} legacy_migrated={} (legacy csv {} kept as read-only migration source)",
                defs::AUTH_LIST_FILE,
                stats.entries,
                stats.allow,
                stats.deny,
                stats.ask,
                stats.migrated_legacy,
                defs::ALLOW_LIST_FILE,
            ),
        )
    } else {
        Check::pending("allow_list", "first-boot self-check")
    };
    checks.push(acl_check);

    let package_config = Path::new(defs::APATCH_PACKAGE_CONFIG);
    let package_config_exists = package_config.is_file();
    let package_config_mode = mode_of(package_config).unwrap_or(0);
    let package_config_readable = package_config_exists
        && (package_config_mode & 0o044) != 0
        && (package_config_mode & 0o022) == 0;
    let zygiskd = zygiskd_pid();
    let module_prop = zygisk_module_prop();
    checks.push(Check::new(
        "zygisk",
        zygiskd.is_some() && package_config_readable,
        false,
        format!(
            "apatch_compat_version={} zygiskd_pid={zygiskd:?} running={} module={} version={} package_config={} exists={package_config_exists} mode={package_config_mode:o} readable={package_config_readable} (Phase 1 placeholder: built-in Zygisk packaging pending)",
            defs::APATCH_COMPAT_VERSION,
            zygiskd.is_some(),
            module_prop.as_ref().map(|(path, _)| path.as_str()).unwrap_or("-"),
            module_prop.as_ref().map(|(_, version)| version.as_str()).unwrap_or("-"),
            defs::APATCH_PACKAGE_CONFIG,
        ),
    ));

    let su_link = format!("{}su", defs::BINARY_DIR);
    let su_check = if deployed {
        let ok = (|| {
            let link = fs::symlink_metadata(&su_link).ok()?;
            if !link.file_type().is_symlink() {
                return None;
            }
            let target = fs::read_link(&su_link).ok()?;
            Some(mode_of(&target)? == 0o700)
        })()
        .unwrap_or(false);
        Check::new("hidden_su", ok, true, format!("{su_link} -> 0700 target"))
    } else {
        Check::pending("hidden_su", "first-boot self-check")
    };
    checks.push(su_check);

    let su_client_check = if deployed {
        let path = Path::new(defs::SU_CLIENT_PATH);
        let executable = is_executable(path);
        let dir_ok = mode_of(Path::new(defs::SU_CLIENT_DIR)) == Some(0o755);
        Check::new(
            "su_client",
            executable && dir_ok,
            false,
            format!(
                "{} executable={} dir_mode={:?} sock_file={}",
                defs::SU_CLIENT_PATH,
                executable,
                mode_of(Path::new(defs::SU_CLIENT_DIR)),
                Path::new(defs::SU_CLIENT_SOCK_FILE).is_file()
            ),
        )
    } else {
        Check::pending("su_client", "first-boot self-check")
    };
    checks.push(su_client_check);

    for (name, path, want) in [
        ("dir_sproot", defs::SPROOT_DIR, 0o700u32),
        ("dir_ap", defs::WORKING_DIR, 0o700),
        ("dir_bin", defs::BINARY_DIR, 0o755),
    ] {
        let mode = mode_of(Path::new(path)).unwrap_or(0);
        checks.push(Check::new(
            name,
            !deployed || mode == want,
            false,
            format!("{path} mode={mode:o} want={want:o}"),
        ));
    }

    let apd_path_check = if !deployed {
        Check::pending("apd_in_path", "first-boot self-check")
    } else {
        let path_env = crate::module::module_script_path(
            &std::env::var("PATH").unwrap_or_default(),
        );
        let verdict = crate::module::apd_path_verdict(&path_env, |entry| {
            let candidate = Path::new(entry).join(crate::module::APD_IN_PATH_NAME);
            fs::canonicalize(candidate).ok()
        });
        let symlink = crate::module::apd_in_path_symlink();
        let symlink_state = symlink_target_state(&symlink);
        match verdict {
            crate::module::ApdPathVerdict::Resolved => match symlink_state {
                SymlinkState::Correct => Check::new(
                    "apd_in_path",
                    true,
                    true,
                    format!(
                        "`apd` resolves from module-script PATH ({} -> {}); PATH carries {} and {}",
                        symlink,
                        defs::DAEMON_PATH,
                        defs::BINARY_DIR.trim_end_matches('/'),
                        defs::ADB_DIR.trim_end_matches('/'),
                    ),
                ),
                SymlinkState::Missing => Check::new(
                    "apd_in_path",
                    false,
                    true,
                    format!(
                        "{symlink} is MISSING (deploy must create it). `apd` currently still \
                         resolves via the {} PATH entry, so Zygisk works today — but the \
                         documented symlink is gone, so any module that rewrites PATH brings \
                         back the silent RootImpl::None failure. Re-run deploy.",
                        defs::ADB_DIR.trim_end_matches('/')
                    ),
                ),
                SymlinkState::Wrong(other) => Check::new(
                    "apd_in_path",
                    false,
                    true,
                    format!(
                        "{symlink} points to {other}, expected {} (stale/foreign entry; \
                         re-run deploy to recreate it)",
                        defs::DAEMON_PATH
                    ),
                ),
            },
            crate::module::ApdPathVerdict::NotFound
                if !path_probe_is_determinable() =>
            {
                Check::unknown(
                    "apd_in_path",
                    format!(
                        "unknown — cannot enumerate {} or {} (permission denied or missing \
                         mount); `apd` was not found but neither can we prove it is absent. \
                         NOT a pass",
                        defs::BINARY_DIR,
                        defs::ADB_DIR,
                    ),
                )
            }
            crate::module::ApdPathVerdict::NotFound => Check::new(
                "apd_in_path",
                false,
                true,
                format!(
                    "module scripts CANNOT resolve `apd` (no {symlink}, and no {} on PATH) \
                     -> NeoZygisk falls back to RootImpl::None and the Zygisk chain fails \
                     silently",
                    defs::DAEMON_PATH
                ),
            ),
            crate::module::ApdPathVerdict::WrongTarget(found) => Check::new(
                "apd_in_path",
                false,
                true,
                format!(
                    "`apd` on PATH resolves to {found}, expected {} (stale/foreign entry; \
                     re-run deploy to recreate {symlink})",
                    defs::DAEMON_PATH
                ),
            ),
            crate::module::ApdPathVerdict::MissingEntry(entry) => Check::new(
                "apd_in_path",
                false,
                true,
                format!(
                    "module-script PATH is missing {entry} (required so `apd` resolves); \
                     a path string without it is contract drift, not a working install"
                ),
            ),
        }
    };
    checks.push(apd_path_check);

    let mut daemon_alive = false;
    if deployed {
        daemon_alive = running_daemon_pid().is_some();
        checks.push(Check::new(
            "daemon",
            daemon_alive,
            false,
            format!("pid={:?} alive={daemon_alive}", daemon::daemon_pid()),
        ));
    } else {
        checks.push(Check::pending("daemon", "first-boot self-check"));
    }

    let sock_name = fs::read_to_string(defs::AUTH_SOCK_FILE)
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let (sock_state, sock_ok) = match &sock_name {
        None => ("socket name file missing/unreadable".to_string(), false),
        Some(name) => match daemon::probe_abstract_bind(name) {
            Ok(()) => (format!("@{name} bindable -> daemon NOT listening"), !deployed),
            Err(e) if e.raw_os_error() == Some(libc::EADDRINUSE) => {
                (format!("@{name} in use -> daemon listening"), true)
            }
            Err(e) => (format!("@{name} probe failed: {e}"), false),
        },
    };
    checks.push(Check::new(
        "auth_socket",
        sock_ok,
        false,
        sock_state,
    ));

    let deploy_consistency = {
        let binary = Path::new(defs::DAEMON_PATH).exists();
        let state_present = deploy::read_state().is_some();
        let incomplete = deploy::deploy_is_incomplete();
        if incomplete {
            Check::new(
                "deploy_consistency",
                false,
                true,
                format!(
                    "a deploy was INTERRUPTED ({} present): files may be on disk that \
                     state.json does not describe. Re-run deploy to finish, or undeploy to \
                     clean up. NOT treated as deployed.",
                    defs::DEPLOY_INCOMPLETE_FILE
                ),
            )
        } else if !deployed && !binary {
            Check::pending("deploy_consistency", "first-boot self-check")
        } else if binary && !state_present {
            Check::new(
                "deploy_consistency",
                false,
                true,
                format!(
                    "{} exists but {} is missing — the install is INCONSISTENT (written by \
                     an older build, or state.json was deleted). Re-run deploy.",
                    defs::DAEMON_PATH,
                    defs::SPROOT_STATE_FILE
                ),
            )
        } else {
            Check::new(
                "deploy_consistency",
                state_present,
                true,
                format!(
                    "binary={binary} state.json={state_present} marker={incomplete} \
                     (consistent)"
                ),
            )
        }
    };
    checks.push(deploy_consistency);

    let subsystems_check = if !deployed {
        Check::pending("daemon_subsystems", "first-boot self-check")
    } else {
        match daemon::read_subsystem_state() {
            None => Check::unknown(
                "daemon_subsystems",
                format!(
                    "unknown — the daemon has not published {} (it is not running, or this \
                     is not a daemon-managed boot). NOT a pass: a missing snapshot cannot \
                     distinguish \"healthy\" from \"never started\".",
                    defs::DAEMON_SUBSYSTEM_STATE_FILE
                ),
            ),
            Some(v) => {
                let items = v
                    .get("subsystems")
                    .and_then(|s| s.as_array())
                    .cloned()
                    .unwrap_or_default();
                let mut down: Vec<String> = Vec::new();
                let mut restarting: Vec<String> = Vec::new();
                let mut summary: Vec<String> = Vec::new();
                for it in &items {
                    let name = it.get("name").and_then(|x| x.as_str()).unwrap_or("?");
                    let state = it.get("state").and_then(|x| x.as_str()).unwrap_or("?");
                    let restarts = it.get("restarts").and_then(|x| x.as_u64()).unwrap_or(0);
                    summary.push(format!("{name}={state}(restarts={restarts})"));
                    match state {
                        "gave_up" => down.push(name.to_string()),
                        "restarting" => restarting.push(name.to_string()),
                        "running" => {}
                        other => down.push(format!("{name}({other})")),
                    }
                }
                let pid = v.get("pid").and_then(|x| x.as_u64());
                let pid_matches = pid
                    .and_then(|p| u32::try_from(p).ok())
                    .map(|p| running_daemon_pid() == Some(p))
                    .unwrap_or(false);
                let detail = format!(
                    "{} (pid={:?}, source={})",
                    if summary.is_empty() {
                        "<no subsystems listed>".to_string()
                    } else {
                        summary.join(" ")
                    },
                    pid,
                    defs::DAEMON_SUBSYSTEM_STATE_FILE
                );
                if !pid_matches {
                    Check::new(
                        "daemon_subsystems",
                        false,
                        true,
                        format!("{detail} — snapshot pid does not match the live daemon (stale snapshot); NOT healthy"),
                    )
                } else if !down.is_empty() {
                    Check::new(
                        "daemon_subsystems",
                        false,
                        true,
                        format!(
                            "{detail} — DOWN: {}. These gave up after {} restart attempt(s); \
                             the daemon is running but degraded (su requests and/or app-install \
                             list sync will not work).",
                            down.join(", "),
                            defs::SUBSYSTEM_MAX_RESTARTS
                        ),
                    )
                } else if summary.is_empty() {
                    Check::unknown(
                        "daemon_subsystems",
                        format!("unknown — {detail} carries no `subsystems` array. NOT a pass."),
                    )
                } else if items.iter().all(|it| matches!(it.get("state").and_then(|x| x.as_str()), Some("running") | Some("restarting"))) {
                    Check::new(
                        "daemon_subsystems",
                        true,
                        true,
                        if restarting.is_empty() {
                            format!("{detail} — both subsystems running")
                        } else {
                            format!(
                                "{detail} — {} recovering (has restarted at least once)",
                                restarting.join(", ")
                            )
                        },
                    )
                } else {
                    Check::new(
                        "daemon_subsystems",
                        false,
                        true,
                        format!("{detail} — at least one subsystem is not running"),
                    )
                }
            }
        }
    };
    checks.push(subsystems_check);

    let boot_count = fs::read_to_string(defs::SPROOT_BOOT_COUNT_FILE)
        .ok()
        .map(|s| s.trim().to_string())
        .unwrap_or_else(|| "-".to_string());
    let safemode = Path::new(defs::SPROOT_SAFEMODE_FILE).exists();
    checks.push(Check::new(
        "bootstate",
        true,
        false,
        format!("boot_count={boot_count} safemode={safemode}"),
    ));

    let state = deploy::read_state();
    if deployed {
        let commit_match = state
            .as_ref()
            .map(|s| s.commit == defs::VERSION_COMMIT.trim())
            .unwrap_or(false);
        checks.push(Check::new(
            "version_consistency",
            commit_match,
            true,
            format!(
                "deployed_commit={:?} binary_commit={}",
                state.as_ref().map(|s| s.commit.clone()),
                defs::VERSION_COMMIT.trim()
            ),
        ));
        let observed = deploy::probe_avb();
        checks.push(avb_verdict(state.as_ref(), &observed));
    } else {
        checks.push(Check::pending(
            "version_consistency",
            "first-boot self-check",
        ));
        checks.push(Check::pending("avb_untouched", "first-boot self-check"));
    }

    checks.push(Check::new(
        "selinux",
        true,
        false,
        format!(
            "present={} context={:?}",
            selinux::selinux_present(),
            selinux::current_context()
        ),
    ));

    let critical_ok = checks.iter().filter(|c| c.critical).all(|c| c.ok);
    let summary = if !critical_ok {
        "needs_repair"
    } else if !deployed {
        "undeployed"
    } else if daemon_alive {
        "daemon_ready"
    } else {
        "deployed"
    };
    if json {
        let payload = serde_json::json!({
            "ok": critical_ok,
            "stage": summary,
            "deployment": stage,
            "summary": summary,
            "checks": checks,
        });
        println!("{}", serde_json::to_string_pretty(&payload)?);
    } else {
        println!("stage: {stage}");
        for c in &checks {
            println!(
                "[{}] {}{} — {}",
                c.status,
                c.name,
                if c.critical { " (critical)" } else { "" },
                c.detail
            );
        }
        println!("selftest: {}", if critical_ok { "ok" } else { "FAILED" });
    }
    if !critical_ok {
        std::process::exit(1);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn module_prop_version_parsing() {
        assert_eq!(
            parse_module_prop_version("id=zygisksu\nversion=v3.1\n"),
            Some("v3.1".to_string())
        );
        assert_eq!(
            parse_module_prop_version("# no version here\nid=x\n"),
            None
        );
        assert_eq!(parse_module_prop_version("version=   \n"), None);
        assert_eq!(parse_module_prop_version(""), None);
    }

    #[test]
    fn superkey_verdict_accepts_47_and_legacy_48() {
        assert_eq!(superkey_abi_verdict(0o600, 47, true), (true, false));
        assert_eq!(superkey_abi_verdict(0o600, 48, true), (true, true));
        assert_eq!(superkey_abi_verdict(0o644, 47, true), (false, false));
        assert_eq!(superkey_abi_verdict(0o600, 46, true), (false, false));
        assert_eq!(superkey_abi_verdict(0o600, 49, true), (false, false));
        assert_eq!(superkey_abi_verdict(0o600, 47, false), (false, false));
        assert_eq!(superkey_abi_verdict(0o600, 48, false), (false, false));
        assert_eq!(superkey_abi_verdict(0o600, 48, false), (false, false));
    }


    fn avb_state(
        code: &str,
        footer: Option<&str>,
        vbmeta: Option<&str>,
        bytes: Option<u64>,
    ) -> deploy::DeployState {
        deploy::DeployState {
            version: "test".into(),
            commit: "0".into(),
            avb: code.into(),
            avb_footer_sha256: footer.map(str::to_string),
            avb_vbmeta_sha256: vbmeta.map(str::to_string),
            avb_source: Some("/dev/block/by-name/boot".into()),
            avb_probe_trace: Some("fixture".into()),
            avb_partition_bytes: bytes,
            deployed_at: 0,
            hidden_file: "x".into(),
            hidden_dir: None,
            source: "/tmp".into(),
        }
    }

    fn observed(
        partition_bytes: u64,
        footer: Option<&str>,
        vbmeta: Option<&str>,
        problem: Option<&str>,
    ) -> deploy::AvbObservation {
        let (outcome, footer_present) = if footer.is_none() {
            (deploy::AvbOutcome::Unobservable, false)
        } else {
            (deploy::AvbOutcome::Ok, true)
        };
        deploy::AvbObservation {
            source: "/dev/block/by-name/boot".into(),
            partition_bytes,
            footer_sha256: footer.map(str::to_string),
            vbmeta_sha256: vbmeta.map(str::to_string),
            footer_present,
            outcome,
            problem: problem.map(str::to_string),
        }
    }

    fn observed_as(
        code: &str,
        partition_bytes: u64,
        problem: Option<&str>,
    ) -> deploy::AvbObservation {
        let outcome = match code {
            "avb_ok" => deploy::AvbOutcome::Ok,
            "avb_no_footer" => deploy::AvbOutcome::NoFooter,
            "avb_malformed" => deploy::AvbOutcome::Malformed,
            _ => deploy::AvbOutcome::Unobservable,
        };
        let present = outcome == deploy::AvbOutcome::Ok;
        deploy::AvbObservation {
            source: "/dev/block/by-name/boot".into(),
            partition_bytes,
            footer_sha256: if present { Some(F.to_string()) } else { None },
            vbmeta_sha256: if present { Some(V.to_string()) } else { None },
            footer_present: present,
            outcome,
            problem: problem.map(str::to_string),
        }
    }

    const F: &str = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    const V: &str = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    #[test]
    fn avb_verdict_passes_only_on_matching_measurements() {
        let state = avb_state("avb_ok", Some(F), Some(V), Some(8192));
        let live = observed(8192, Some(F), Some(V), None);
        let c = avb_verdict(Some(&state), &live);
        assert!(c.ok, "detail={}", c.detail);
        assert!(c.critical, "a verified AVB claim stays critical: {}", c.detail);
        assert_eq!(c.status, "ok");
        assert!(c.detail.contains("measured OK"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_fails_when_footer_disappears() {
        let state = avb_state("avb_ok", Some(F), Some(V), Some(8192));
        let live = observed_as("avb_no_footer", 8192, Some("no AVB footer (magic at -64 is ...)"));
        let c = avb_verdict(Some(&state), &live);
        assert!(!c.ok, "missing footer must FAIL: {}", c.detail);
        assert!(c.critical, "a destroyed footer is a real regression: {}", c.detail);
        assert_eq!(c.status, "fail");
        assert!(c.detail.contains("missing now"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_fails_when_vbmeta_changes() {
        let state = avb_state("avb_ok", Some(F), Some(V), Some(8192));
        let tampered_vbmeta = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
        let c = avb_verdict(Some(&state), &observed(8192, Some(F), Some(tampered_vbmeta), None));
        assert!(!c.ok, "changed vbmeta must FAIL: {}", c.detail);
        assert!(c.critical);
        assert_eq!(c.status, "fail");
        assert!(c.detail.contains("vbmeta digest"), "detail={}", c.detail);

        let tampered_footer = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd";
        let c = avb_verdict(
            Some(&state),
            &observed(8192, Some(tampered_footer), Some(V), None),
        );
        assert!(!c.ok, "changed footer must FAIL: {}", c.detail);
        assert!(c.detail.contains("footer digest"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_fails_when_partition_size_changes() {
        let state = avb_state("avb_ok", Some(F), Some(V), Some(8192));
        let c = avb_verdict(Some(&state), &observed(16384, Some(F), Some(V), None));
        assert!(!c.ok, "resize must FAIL: {}", c.detail);
        assert!(c.critical);
        assert!(c.detail.contains("partition size"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_fails_when_footer_appears() {
        let state = avb_state("avb_no_footer", None, None, Some(8192));
        let c = avb_verdict(Some(&state), &observed(8192, Some(F), Some(V), None));
        assert!(!c.ok, "appearing footer must FAIL: {}", c.detail);
        assert!(c.critical);
        assert!(c.detail.contains("was rewritten"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_no_footer_is_not_a_pass() {
        let state = avb_state("avb_no_footer", None, None, Some(8192));
        let c = avb_verdict(
            Some(&state),
            &observed_as("avb_no_footer", 8192, Some("no AVB footer")),
        );
        assert!(!c.ok, "no footer must not be reported as ok: {}", c.detail);
        assert!(!c.critical, "unverifiable device state must not be critical: {}", c.detail);
        assert_eq!(c.status, "unknown", "must render as unknown, not [ok]");
        assert!(c.detail.contains("not a pass"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_unobservable_is_unknown_not_pass() {
        let state = avb_state("avb_ok", Some(F), Some(V), Some(8192));
        let c = avb_verdict(Some(&state), &observed(0, None, None, Some("no readable boot partition")));
        assert!(!c.ok, "unobservable must not pass: {}", c.detail);
        assert!(!c.critical, "unknown must not be critical: {}", c.detail);
        assert_eq!(c.status, "unknown");
        assert!(c.detail.contains("unknown"), "detail={}", c.detail);
        assert!(c.detail.contains("NOT a pass"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_without_recorded_measurement_never_passes() {
        let state = avb_state("avb_unobservable", None, None, None);
        let c = avb_verdict(Some(&state), &observed(8192, Some(F), Some(V), None));
        assert!(!c.ok, "no baseline must not pass: {}", c.detail);
        assert_eq!(c.status, "unknown");
        assert!(c.detail.contains("NOT a pass"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_rejects_legacy_self_referential_sentinel() {
        let legacy = avb_state("vbmeta_untouched", None, None, None);
        let c = avb_verdict(Some(&legacy), &observed(8192, Some(F), Some(V), None));
        assert!(
            !c.ok,
            "the legacy constant must no longer be accepted (that was the bug): {}",
            c.detail
        );
        assert_eq!(c.status, "unknown");
        assert!(c.detail.contains("not a measurement"), "detail={}", c.detail);
    }

    #[test]
    fn avb_verdict_without_state_is_not_a_pass() {
        let c = avb_verdict(None, &observed(8192, Some(F), Some(V), None));
        assert!(!c.ok, "detail={}", c.detail);
        assert_eq!(c.status, "unknown");
        assert!(c.detail.contains("no state.json"), "detail={}", c.detail);
    }

    #[test]
    fn pending_and_unknown_are_distinct_statuses() {
        let pending = Check::pending("avb_untouched", "first-boot self-check");
        assert!(pending.ok);
        assert!(!pending.critical);
        assert_eq!(pending.status, "pending");

        let unknown = Check::unknown("avb_untouched", "cannot read".into());
        assert!(!unknown.ok);
        assert!(!unknown.critical);
        assert_eq!(unknown.status, "unknown");
        assert_ne!(pending.status, unknown.status);
        assert_ne!(unknown.status, "ok");
    }


    #[test]
    fn short_sha_handles_multibyte_and_short_inputs() {
        let multibyte = "Ω".repeat(40);
        let out = short_sha(Some(&multibyte));
        assert_eq!(out.chars().count(), 17, "16 chars + ellipsis: {out}");
        assert!(out.ends_with('…'), "{out}");

        for s in [
            "日本語".repeat(20),
            "😀".repeat(20),
            format!("{}{}", "Ω".repeat(9), "日本語日本語日本"),
        ] {
            let out = short_sha(Some(&s));
            assert!(out.ends_with('…'), "{out}");
        }

        let boundary = format!("{}{}", "a".repeat(15), "Ω".repeat(10));
        let _ = short_sha(Some(&boundary));

        assert_eq!(short_sha(Some("abc")), "abc");
        assert_eq!(short_sha(Some("Ω")), "Ω");
        assert_eq!(short_sha(None), "<none>");

        let sixteen = "a".repeat(16);
        assert_eq!(short_sha(Some(&sixteen)), format!("{}…", "a".repeat(16)));
        assert_eq!(short_sha(Some(&"a".repeat(15))), "a".repeat(15));
    }

    #[test]
    fn avb_verdict_malformed_footer_is_distinct_from_no_footer() {
        let state = avb_state("avb_ok", Some(F), Some(V), Some(8192));
        let malformed = observed_as("avb_malformed", 8192, Some("vbmeta range exceeds partition"));
        let c = avb_verdict(Some(&state), &malformed);
        assert!(!c.ok, "malformed must fail: {}", c.detail);
        assert!(c.critical, "a footer that became malformed is a regression: {}", c.detail);
        assert_eq!(c.status, "fail");
        assert!(c.detail.contains("structurally invalid"), "detail={}", c.detail);

        let no_baseline = avb_state("avb_no_footer", None, None, Some(8192));
        let c = avb_verdict(Some(&no_baseline), &malformed);
        assert!(!c.ok, "detail={}", c.detail);
        assert_eq!(c.status, "fail");
    }


    struct LinkScratch(PathBuf);
    impl LinkScratch {
        fn new(tag: &str) -> Self {
            let dir = std::env::temp_dir().join(format!(
                "sproot-apdpath-{tag}-{}-{}",
                std::process::id(),
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map(|d| d.as_nanos())
                    .unwrap_or(0)
            ));
            fs::create_dir_all(&dir).expect("create scratch");
            LinkScratch(dir)
        }
        fn path(&self, name: &str) -> String {
            self.0.join(name).display().to_string()
        }
    }
    impl Drop for LinkScratch {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn symlink_state_reports_missing() {
        let scratch = LinkScratch::new("missing");
        assert_eq!(
            symlink_target_state(&scratch.path("apd")),
            SymlinkState::Missing
        );
    }

    #[test]
    fn symlink_state_reports_wrong_target() {
        let scratch = LinkScratch::new("wrong");
        let real = scratch.path("not-apd");
        fs::write(&real, b"x").unwrap();
        let link = scratch.path("apd");
        std::os::unix::fs::symlink(&real, &link).unwrap();
        match symlink_target_state(&link) {
            SymlinkState::Wrong(found) => assert!(
                found.contains("not-apd"),
                "detail must name the actual target: {found}"
            ),
            other => panic!("expected Wrong, got {other:?}"),
        }
    }

    #[test]
    fn symlink_state_reports_dangling_as_wrong() {
        let scratch = LinkScratch::new("dangling");
        let link = scratch.path("apd");
        std::os::unix::fs::symlink(scratch.path("gone"), &link).unwrap();
        assert_eq!(
            symlink_target_state(&link),
            SymlinkState::Wrong("<dangling>".to_string())
        );
    }

    #[test]
    fn symlink_state_rejects_a_plain_file() {
        let scratch = LinkScratch::new("plainfile");
        let path = scratch.path("apd");
        fs::write(&path, b"#!/bin/sh\n").unwrap();
        match symlink_target_state(&path) {
            SymlinkState::Wrong(found) => assert!(found.contains("apd"), "{found}"),
            other => panic!("a plain file must not count as the daemon link: {other:?}"),
        }
    }
}
