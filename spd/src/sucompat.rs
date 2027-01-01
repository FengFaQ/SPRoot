//! sucompat client support (KSU/APatch model).
//!
//! The kernel do_execve hook rewrites `execve("/system/bin/su", ...)` in place to
//! [`defs::SU_CLIENT_PATH`] (`/data/local/tmp/.sproot/su`). That path is a copy of
//! `apd` (0755, `shell_data_file` label) living in a root-owned 0755 directory, so
//! an ordinary app can execute it. The binary then enters `root_shell()` with argv0
//! `su`, sees non-root uid and talks to the resident daemon over its abstract
//! socket. Authorization is decided solely by the daemon from `SO_PEERCRED` uid
//! against `auth_list` — never by an env var or argument supplied by the caller.

use std::fs;
use std::io::{self, Read, Write};
use std::net::Shutdown;
use std::os::fd::{AsRawFd, FromRawFd, RawFd};
use std::os::unix::fs::{MetadataExt, OpenOptionsExt, PermissionsExt};
use std::os::unix::net::UnixStream;
use std::path::{Path, PathBuf};
use std::time::Duration;

use anyhow::{Context, Result, bail, ensure};
use log::{info, warn};
use serde::Deserialize;

use crate::{defs, restorecon, selinux, sepolicy};

pub const MAGISK_CONTEXT: &str = "u:r:magisk:s0";
pub const SHELL_DATA_CON: &str = "u:object_r:shell_data_file:s0";
pub const SYSTEM_FILE_CON: &str = "u:object_r:system_file:s0";
const MAX_SOCK_NAME_LEN: usize = 100;
const MAX_REPLY_BYTES: usize = 32 * 1024 * 1024;

#[derive(Debug, Deserialize)]
pub struct Reply {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub stdout: String,
    #[serde(default)]
    pub stderr: String,
    #[serde(default = "default_exit")]
    pub exit: i32,
    #[serde(default)]
    pub decision: String,
}

fn default_exit() -> i32 {
    1
}

pub fn is_valid_socket_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= MAX_SOCK_NAME_LEN
        && name.bytes().all(|b| (0x21..0x7f).contains(&b))
}

fn ensure_client_dir() -> Result<()> {
    let dir = Path::new(defs::SU_CLIENT_DIR);
    if let Ok(meta) = fs::symlink_metadata(dir) {
        if meta.file_type().is_symlink() || !meta.is_dir() {
            fs::remove_file(dir).with_context(|| format!("remove non-dir {}", dir.display()))?;
        }
    }
    fs::create_dir_all(dir).with_context(|| format!("create {}", dir.display()))?;
    fs::set_permissions(dir, fs::Permissions::from_mode(0o755))?;
    set_owner_root(dir);
    let _ = crate::restorecon::lsetfilecon(dir, SHELL_DATA_CON);
    Ok(())
}

fn set_owner_root(path: &Path) {
    if let Ok(c) = std::ffi::CString::new(path.as_os_str().as_encoded_bytes()) {
        unsafe {
            libc::chown(c.as_ptr(), 0, 0);
        }
    }
}

fn write_file_atomic(path: &Path, bytes: &[u8], mode: u32, label: &str) -> Result<()> {
    let name = path
        .file_name()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|| "file".to_string());
    let tmp = path.with_file_name(format!(".{name}.{}.tmp", std::process::id()));
    let _ = fs::remove_file(&tmp);
    {
        let mut f = fs::OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(mode)
            .open(&tmp)
            .with_context(|| format!("create {}", tmp.display()))?;
        f.write_all(bytes)
            .with_context(|| format!("write {}", tmp.display()))?;
        f.set_permissions(fs::Permissions::from_mode(mode))?;
        f.sync_all()?;
    }
    set_owner_root(&tmp);
    if let Err(e) = crate::restorecon::lsetfilecon(&tmp, label) {
        warn!("[sucompat] set label {label} on {} failed: {e:#}", tmp.display());
    }
    fs::rename(&tmp, path).with_context(|| format!("rename into {}", path.display()))?;
    if let Ok(dir) = fs::File::open(path.parent().unwrap_or_else(|| Path::new("/"))) {
        let _ = dir.sync_all();
    }
    Ok(())
}

pub fn install_client_from_bytes(bytes: &[u8]) -> Result<()> {
    ensure!(!bytes.is_empty(), "su client payload is empty");
    ensure_client_dir()?;
    let dst = Path::new(defs::SU_CLIENT_PATH);
    if let Ok(existing) = fs::read(dst) {
        if existing == bytes {
            fs::set_permissions(dst, fs::Permissions::from_mode(0o755))?;
            set_owner_root(dst);
            let _ = crate::restorecon::lsetfilecon(dst, SHELL_DATA_CON);
            return Ok(());
        }
    }
    write_file_atomic(dst, bytes, 0o755, SHELL_DATA_CON)?;
    fs::set_permissions(dst, fs::Permissions::from_mode(0o755))?;
    info!("[sucompat] installed su client at {} ({} bytes)", dst.display(), bytes.len());
    Ok(())
}

pub fn install_client_from_file(src: &Path) -> Result<()> {
    let bytes = fs::read(src).with_context(|| format!("read su client source {}", src.display()))?;
    install_client_from_bytes(&bytes)
}

pub fn install_client_from_self() -> Result<()> {
    let exe: PathBuf = fs::read_link("/proc/self/exe")
        .or_else(|_| std::env::current_exe())
        .context("resolve self executable")?;
    install_client_from_file(&exe)
}

/// Mount the public su client at `/system/bin/su` (overlay on `/system/bin`)
/// or `/system/xbin/su` (tmpfs fallback on `/system/xbin`) in the **current**
/// mount namespace. Uses the standard `system_file` label so ordinary apps
/// (which already have `system_file` execute/search rules in stock sepolicy)
/// can run it without any domain transition.
///
/// Caller must switch into the target mount namespace first.
pub fn install_standard_su_path_in_current_ns() -> Option<String> {
    if Path::new(defs::SU_CLIENT_PATH).is_file() {
        match try_overlay_system_bin() {
            Ok(p) => {
                info!("[sucompat] su installed at {p} (overlay on /system/bin)");
                return Some(p);
            }
            Err(e) => warn!("[sucompat] overlay on /system/bin failed: {e:#}"),
        }
    }
    match try_tmpfs_xbin() {
        Ok(p) => {
            info!("[sucompat] su installed at {p} (tmpfs on /system/xbin)");
            Some(p)
        }
        Err(e) => {
            warn!("[sucompat] tmpfs su fallback on /system/xbin failed: {e:#}");
            None
        }
    }
}

fn mount_is_ours(target: &str, fstype: &str, marker: &str) -> bool {
    let tail_needle = format!(" - {fstype} {marker} ");
    fs::read_to_string("/proc/self/mountinfo")
        .map(|text| {
            text.lines().any(|line| {
                let fields: Vec<&str> = line.split_whitespace().collect();
                fields.len() > 4
                    && fields[4] == target
                    && (line.contains(&tail_needle) || line.contains(marker))
            })
        })
        .unwrap_or(false)
}

fn unmount_our_overlay() {
    for (target, marker) in [
        ("/system/bin", "upperdir=/data/adb/sproot/su_upper"),
        ("/system/xbin", "sproot_su"),
    ] {
        let ours = mount_is_ours(target, "overlay", marker)
            || mount_is_ours(target, "tmpfs", marker);
        if ours {
            let cpath = match std::ffi::CString::new(target) {
                Ok(c) => c,
                Err(_) => continue,
            };
            unsafe {
                libc::umount2(cpath.as_ptr(), libc::MNT_DETACH);
            }
        }
    }
}

fn try_overlay_system_bin() -> Result<String> {
    use std::ffi::CString;
    let upper = format!("{}su_upper", defs::SPROOT_DIR);
    let work = format!("{}su_work", defs::SPROOT_DIR);
    for dir in [&upper, &work] {
        fs::create_dir_all(dir).with_context(|| format!("create {dir}"))?;
        set_owner_root(Path::new(dir));
        // Upper root mode becomes /system/bin mode; must stay 0755.
        fs::set_permissions(dir, fs::Permissions::from_mode(0o755))?;
        let _ = restorecon::lsetfilecon(dir, SYSTEM_FILE_CON);
    }

    if let Ok(entries) = fs::read_dir(&upper) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.file_name().map(|n| n != "su").unwrap_or(true) {
                let _ = fs::remove_file(p);
            }
        }
    }
    let upper_su = format!("{upper}/su");
    write_file_atomic(
        Path::new(&upper_su),
        &fs::read(defs::SU_CLIENT_PATH)?,
        0o755,
        SYSTEM_FILE_CON,
    )?;
    fs::set_permissions(&upper_su, fs::Permissions::from_mode(0o755))?;
    restorecon::lsetfilecon(&upper_su, SYSTEM_FILE_CON)
        .context("label upper su system_file")?;

    unmount_our_overlay();

    let target = c"/system/bin";
    let opts = format!("lowerdir=/system/bin,upperdir={upper},workdir={work}");
    let copts = CString::new(opts).unwrap();
    let rc = unsafe {
        libc::mount(
            c"overlay".as_ptr(),
            target.as_ptr(),
            c"overlay".as_ptr(),
            0,
            copts.as_ptr() as *const libc::c_void,
        )
    };
    if rc != 0 {
        bail!("mount overlay /system/bin failed: {}", io::Error::last_os_error());
    }
    let sh_ok = fs::metadata("/system/bin/sh")
        .map(|m| m.is_file() && m.mode() & 0o111 != 0)
        .unwrap_or(false);
    let su_ok = fs::metadata("/system/bin/su")
        .map(|m| m.is_file() && m.mode() & 0o111 != 0)
        .unwrap_or(false);
    if !sh_ok || !su_ok {
        unsafe {
            libc::umount2(target.as_ptr(), libc::MNT_DETACH);
        }
        bail!("post-mount sanity failed (sh_ok={sh_ok}, su_ok={su_ok}); rolled back");
    }
    Ok("/system/bin/su".to_string())
}

fn try_tmpfs_xbin() -> Result<String> {
    let xbin = Path::new("/system/xbin");
    if !xbin.is_dir() {
        bail!("/system/xbin does not exist");
    }
    // Refuse if /system/xbin is a symlink to /system/bin (a tmpfs mount there
    // would shadow /system/bin and break the system).
    let resolved = fs::canonicalize(xbin).context("canonicalize /system/xbin")?;
    if resolved != Path::new("/system/xbin") {
        bail!("/system/xbin resolves to {resolved:?}; refusing to mount tmpfs over it");
    }
    unmount_our_overlay();
    let target = c"/system/xbin";
    let rc = unsafe {
        libc::mount(
            c"sproot_su".as_ptr(),
            target.as_ptr(),
            c"tmpfs".as_ptr(),
            0,
            c"mode=0755".as_ptr() as *const libc::c_void,
        )
    };
    if rc != 0 {
        bail!("mount tmpfs /system/xbin failed: {}", io::Error::last_os_error());
    }
    let dst = Path::new("/system/xbin/su");
    write_file_atomic(dst, &fs::read(defs::SU_CLIENT_PATH)?, 0o755, SYSTEM_FILE_CON)?;
    restorecon::lsetfilecon(dst, SYSTEM_FILE_CON).ok();
    if dst.is_file() {
        return Ok(dst.display().to_string());
    }
    unsafe {
        libc::umount2(target.as_ptr(), libc::MNT_DETACH);
    }
    bail!("su not visible on /system/xbin after mount");
}

fn open_mnt_ns_file(path: &str) -> Option<std::fs::File> {
    fs::File::open(path).ok()
}

fn setns_mnt(file: &std::fs::File) {
    unsafe {
        libc::setns(file.as_raw_fd(), libc::CLONE_NEWNS);
    }
}

/// Switch into global (PID 1) mount namespace, mount su, then restore the
/// caller's previous mount namespace. Used by `late-load` / `sproot-handoff`
/// which also run daemon in the global mount namespace.
pub fn install_standard_su_path_global() -> Option<String> {
    let saved = open_mnt_ns_file("/proc/self/ns/mnt");
    if let Some(global) = open_mnt_ns_file("/proc/1/ns/mnt") {
        setns_mnt(&global);
    }
    let result = install_standard_su_path_in_current_ns();
    if let Some(saved) = saved {
        setns_mnt(&saved);
    }
    result
}

pub fn remove_standard_su_path() {
    let saved = open_mnt_ns_file("/proc/self/ns/mnt");
    if let Some(global) = open_mnt_ns_file("/proc/1/ns/mnt") {
        setns_mnt(&global);
    }
    unmount_our_overlay();
    if let Some(saved) = saved {
        setns_mnt(&saved);
    }
    let _ = fs::remove_file(format!("{}su_upper/su", defs::SPROOT_DIR));
    let _ = fs::remove_dir(format!("{}su_upper", defs::SPROOT_DIR));
    let _ = fs::remove_dir(format!("{}su_work", defs::SPROOT_DIR));
}

pub fn remove_client() {
    let _ = fs::remove_file(defs::SU_CLIENT_PATH);
    let _ = fs::remove_file(defs::SU_CLIENT_SOCK_FILE);
    let _ = fs::remove_dir(defs::SU_CLIENT_DIR);
}

pub fn write_public_socket_name(name: &str) -> Result<()> {
    ensure!(is_valid_socket_name(name), "invalid socket name");
    ensure_client_dir()?;
    write_file_atomic(
        Path::new(defs::SU_CLIENT_SOCK_FILE),
        name.as_bytes(),
        0o644,
        SHELL_DATA_CON,
    )?;
    Ok(())
}

pub fn read_public_socket_name() -> Result<String> {
    for path in [defs::SU_CLIENT_SOCK_FILE, defs::AUTH_SOCK_FILE] {
        if let Ok(raw) = fs::read_to_string(path) {
            let name = raw.trim();
            if is_valid_socket_name(name) {
                return Ok(name.to_string());
            }
        }
    }
    bail!("socket name file is missing or unreadable (is the daemon running?)")
}

fn try_setcon_magisk() -> io::Result<()> {
    selinux::setcon(MAGISK_CONTEXT)?;
    match selinux::current_context() {
        Some(cur) if cur.starts_with("u:r:magisk:") => Ok(()),
        other => Err(io::Error::other(format!("context is now {other:?}"))),
    }
}

/// Put the daemon into the `magisk` domain BEFORE it binds the auth socket, so
/// the listening socket inherits `u:r:magisk:s0` (mlstrustedsubject). Apps of any
/// category can then pass MLS `connectto` constraints.
pub fn ensure_runtime() {
    if selinux::selinux_present() {
        if let Err(first) = try_setcon_magisk() {
            info!("[sucompat] setcon {MAGISK_CONTEXT} failed ({first}); applying policy live");
            if let Err(e) = sepolicy::apply_sproot_policy_live() {
                warn!("[sucompat] policy injection failed: {e:#}");
            }
            match try_setcon_magisk() {
                Ok(()) => info!("[sucompat] daemon switched to {MAGISK_CONTEXT}"),
                Err(e) => warn!(
                    "[sucompat] setcon {MAGISK_CONTEXT} still failed ({e}); continuing with root creds"
                ),
            }
        } else {
            info!("[sucompat] daemon running in {MAGISK_CONTEXT}");
        }
    }
}

pub fn connect_abstract(name: &str) -> io::Result<UnixStream> {
    if !is_valid_socket_name(name) {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "invalid socket name"));
    }
    unsafe {
        let fd: RawFd = libc::socket(libc::AF_UNIX, libc::SOCK_STREAM | libc::SOCK_CLOEXEC, 0);
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        let mut addr: libc::sockaddr_un = std::mem::zeroed();
        addr.sun_family = libc::AF_UNIX as libc::sa_family_t;
        let bytes = name.as_bytes();
        for (i, b) in bytes.iter().enumerate() {
            addr.sun_path[i + 1] = *b as libc::c_char;
        }
        let len = (std::mem::size_of::<libc::sa_family_t>() + 1 + bytes.len()) as libc::socklen_t;
        if libc::connect(fd, &addr as *const _ as *const libc::sockaddr, len) != 0 {
            let err = io::Error::last_os_error();
            libc::close(fd);
            return Err(err);
        }
        Ok(UnixStream::from_raw_fd(fd))
    }
}

pub fn connect_daemon() -> Result<UnixStream> {
    let name = read_public_socket_name()?;
    connect_abstract(&name).with_context(|| format!("connect @{name}"))
}

pub fn request_once(stream: &mut UnixStream, cmd: &str) -> Result<Reply> {
    let timeout = Duration::from_secs(defs::SCRIPT_TIMEOUT_SECS + 15);
    stream.set_read_timeout(Some(timeout)).ok();
    stream.set_write_timeout(Some(Duration::from_secs(5))).ok();
    let payload = serde_json::json!({ "cmd": cmd });
    stream.write_all(format!("{payload}\n").as_bytes())?;
    stream.flush()?;
    let mut buf = Vec::new();
    let mut chunk = [0u8; 8192];
    loop {
        let n = stream.read(&mut chunk)?;
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&chunk[..n]);
        if buf.len() > MAX_REPLY_BYTES {
            bail!("reply exceeded {} bytes", MAX_REPLY_BYTES);
        }
        if buf.contains(&b'\n') {
            break;
        }
    }
    let line_end = buf.iter().position(|&b| b == b'\n').unwrap_or(buf.len());
    parse_reply_line(&buf[..line_end])
}

pub fn parse_reply_line(line: &[u8]) -> Result<Reply> {
    let text = std::str::from_utf8(line).context("reply is not utf-8")?;
    let reply: Reply = serde_json::from_str(text.trim()).context("parse reply json")?;
    Ok(reply)
}

/// Interactive session after the daemon has accepted `{"interactive":true}` and
/// sent a one-line JSON ack. Returns the process exit code for the client.
pub fn run_interactive_after_ack(mut stream: UnixStream) -> i32 {
    stream.set_read_timeout(None).ok();
    stream.set_write_timeout(None).ok();
    let mut writer = match stream.try_clone() {
        Ok(w) => w,
        Err(e) => {
            eprintln!("su: socket clone failed: {e}");
            return 1;
        }
    };
    let stdin_thread = std::thread::Builder::new()
        .name("su-stdin".to_string())
        .spawn(move || {
            let mut stdin = io::stdin();
            let mut buf = [0u8; 8192];
            loop {
                match stdin.read(&mut buf) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => {
                        if writer.write_all(&buf[..n]).is_err() {
                            break;
                        }
                        let _ = writer.flush();
                    }
                }
            }
            let _ = writer.shutdown(Shutdown::Write);
        });
    if let Err(e) = stdin_thread {
        warn!("[sucompat] cannot spawn stdin pump: {e}");
        return 1;
    }

    let mut stdout = io::stdout();
    let mut chunk = [0u8; 8192];
    loop {
        match stream.read(&mut chunk) {
            Ok(0) | Err(_) => break,
            Ok(n) => {
                if stdout.write_all(&chunk[..n]).is_err() {
                    let _ = stream.shutdown(Shutdown::Both);
                    break;
                }
                let _ = stdout.flush();
            }
        }
    }
    let _ = stream.shutdown(Shutdown::Both);
    0
}

pub fn read_ack_line(stream: &mut UnixStream) -> Result<Reply> {
    stream.set_read_timeout(Some(Duration::from_secs(10))).ok();
    let mut buf = Vec::new();
    let mut one = [0u8; 1];
    while buf.len() < 64 * 1024 {
        let n = stream.read(&mut one)?;
        if n == 0 || one[0] == b'\n' {
            break;
        }
        buf.push(one[0]);
    }
    parse_reply_line(&buf)
}

/// Client entry used by `apd` when invoked as `su` by a non-root caller.
pub fn client_main(cmd: Option<String>) -> Result<i32> {
    let mut stream = connect_daemon()?;
    if let Some(command) = cmd {
        let reply = request_once(&mut stream, &command)?;
        if reply.decision == "deny" {
            return Ok(1);
        }
        let mut out = io::stdout();
        let mut err = io::stderr();
        let _ = out.write_all(reply.stdout.as_bytes());
        let _ = out.flush();
        let _ = err.write_all(reply.stderr.as_bytes());
        let _ = err.flush();
        return Ok(reply.exit);
    }

    stream.write_all(b"{\"interactive\":true}\n")?;
    stream.flush()?;
    let ack = read_ack_line(&mut stream)?;
    if !ack.ok || ack.decision == "deny" {
        if !ack.stderr.is_empty() && ack.decision != "deny" {
            eprintln!("{}", ack.stderr);
        }
        return Ok(if ack.exit == 0 { 1 } else { ack.exit });
    }
    Ok(run_interactive_after_ack(stream))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn client_paths_match_kernel_contract() {
        assert_eq!(defs::SU_CLIENT_DIR, "/data/local/tmp/.sproot/");
        assert_eq!(defs::SU_CLIENT_PATH, "/data/local/tmp/.sproot/su");
        assert!(defs::SU_CLIENT_PATH.len() <= 26);
        assert_eq!(defs::SU_CLIENT_SOCK_FILE, "/data/local/tmp/.sproot/sock");
        assert!(defs::SU_CLIENT_SOCK_FILE.starts_with(defs::SU_CLIENT_DIR));
    }

    #[test]
    fn socket_name_validation_rejects_untrusted_shapes() {
        assert!(is_valid_socket_name("sproot-0123456789ab"));
        assert!(!is_valid_socket_name(""));
        assert!(!is_valid_socket_name("bad name with space"));
        assert!(!is_valid_socket_name("bad\nname"));
        assert!(!is_valid_socket_name("bad\0name"));
        assert!(!is_valid_socket_name(&"a".repeat(MAX_SOCK_NAME_LEN + 1)));
    }

    #[test]
    fn reply_parsing_handles_fields_and_rejects_garbage() {
        let r = parse_reply_line(b"{\"ok\":true,\"stdout\":\"uid=0(root)\\n\",\"exit\":0,\"decision\":\"allow\"}")
            .expect("valid reply");
        assert!(r.ok);
        assert_eq!(r.stdout, "uid=0(root)\n");
        assert_eq!(r.exit, 0);
        assert_eq!(r.decision, "allow");
        assert!(parse_reply_line(b"not json").is_err());
        assert!(parse_reply_line(b"").is_err());
    }
}
