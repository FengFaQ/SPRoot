
use std::{
    io::{self, Read, Write},
    os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd},
    os::unix::net::UnixStream,
    path::Path,
    sync::atomic::{AtomicBool, AtomicUsize, Ordering},
    thread,
    time::Duration,
};

use anyhow::{Context, Result, bail};
use log::{error, info, warn};

use crate::{auth_list, defs, event, secret::SecretKey, supercall, utils};

const BOOT_WAIT_SECS: u64 = 180;
const PROP_POLL_INTERVAL: Duration = Duration::from_secs(1);

static BOOT_DONE: AtomicBool = AtomicBool::new(false);


#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum SubsystemState {
    NotStarted = 0,
    Running = 1,
    Restarting = 2,
    GaveUp = 3,
}

impl SubsystemState {
    pub fn as_str(self) -> &'static str {
        match self {
            SubsystemState::NotStarted => "not_started",
            SubsystemState::Running => "running",
            SubsystemState::Restarting => "restarting",
            SubsystemState::GaveUp => "gave_up",
        }
    }
}

pub fn restart_delay(attempt: u32, max_restarts: u32) -> Option<Duration> {
    if attempt == 0 || attempt > max_restarts {
        return None;
    }
    let exp = attempt.saturating_sub(1).min(16);
    let secs = defs::SUBSYSTEM_RESTART_BASE_SECS
        .saturating_mul(1u64 << exp)
        .min(defs::SUBSYSTEM_MAX_BACKOFF_SECS);
    Some(Duration::from_secs(secs))
}

struct SubsystemStatus {
    name: &'static str,
    state: std::sync::atomic::AtomicU8,
    restarts: std::sync::atomic::AtomicU32,
}

impl SubsystemStatus {
    const fn new(name: &'static str) -> Self {
        SubsystemStatus {
            name,
            state: std::sync::atomic::AtomicU8::new(0),
            restarts: std::sync::atomic::AtomicU32::new(0),
        }
    }

    fn set_state(&self, s: SubsystemState) {
        self.state.store(s as u8, Ordering::SeqCst);
    }

    fn state(&self) -> SubsystemState {
        match self.state.load(Ordering::SeqCst) {
            1 => SubsystemState::Running,
            2 => SubsystemState::Restarting,
            3 => SubsystemState::GaveUp,
            _ => SubsystemState::NotStarted,
        }
    }

    fn restarts(&self) -> u32 {
        self.restarts.load(Ordering::SeqCst)
    }
}

static UID_LISTENER: SubsystemStatus = SubsystemStatus::new("uid_listener");
static AUTH_SOCKET: SubsystemStatus = SubsystemStatus::new("auth_socket");

const MAX_AUTH_CONNECTIONS: usize = 32;
const MAX_CONNECTIONS_PER_UID: usize = 8;

static PER_UID_CONNECTIONS: std::sync::Mutex<Option<std::collections::HashMap<u32, usize>>> =
    std::sync::Mutex::new(None);

struct UidPermit(u32);

impl UidPermit {
    fn try_acquire(uid: u32) -> Option<Self> {
        let mut guard = PER_UID_CONNECTIONS.lock().unwrap_or_else(|e| e.into_inner());
        let map = guard.get_or_insert_with(std::collections::HashMap::new);
        let count = map.get(&uid).copied().unwrap_or(0);
        if count >= MAX_CONNECTIONS_PER_UID {
            return None;
        }
        map.insert(uid, count + 1);
        Some(Self(uid))
    }
}

impl Drop for UidPermit {
    fn drop(&mut self) {
        let mut guard = PER_UID_CONNECTIONS.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(map) = guard.as_mut() {
            if let Some(count) = map.get_mut(&self.0) {
                *count = count.saturating_sub(1);
                if *count == 0 {
                    map.remove(&self.0);
                }
            }
        }
    }
}
static ACTIVE_AUTH_CONNECTIONS: AtomicUsize = AtomicUsize::new(0);

struct ConnectionPermit;

impl ConnectionPermit {
    fn try_acquire() -> Option<Self> {
        ACTIVE_AUTH_CONNECTIONS
            .fetch_update(Ordering::AcqRel, Ordering::Acquire, |active| {
                (active < MAX_AUTH_CONNECTIONS).then_some(active + 1)
            })
            .ok()
            .map(|_| Self)
    }
}

impl Drop for ConnectionPermit {
    fn drop(&mut self) {
        ACTIVE_AUTH_CONNECTIONS.fetch_sub(1, Ordering::AcqRel);
    }
}

#[derive(Debug, Clone, serde::Serialize)]
pub struct SubsystemReport {
    pub name: &'static str,
    pub state: &'static str,
    pub restarts: u32,
    pub healthy: bool,
}

pub fn subsystems_report() -> Vec<SubsystemReport> {
    [&UID_LISTENER, &AUTH_SOCKET]
        .into_iter()
        .map(|s| {
            let state = s.state();
            SubsystemReport {
                name: s.name,
                state: state.as_str(),
                restarts: s.restarts(),
                healthy: state == SubsystemState::Running,
            }
        })
        .collect()
}

fn supervise<F>(status: &'static SubsystemStatus, mut run: F)
where
    F: FnMut() -> Result<()>,
{
    let mut attempt: u32 = 0;
    loop {
        status.set_state(SubsystemState::Running);
        let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(&mut run));
        match outcome {
            Ok(Ok(())) => {
                error!(
                    "[daemon] {} exited unexpectedly (returned Ok); treating as a failure",
                    status.name
                );
            }
            Ok(Err(e)) => {
                error!("[daemon] {} stopped: {e:#}", status.name);
            }
            Err(_panic) => {
                error!(
                    "[daemon] {} PANICKED (caught; the daemon stays alive)",
                    status.name
                );
            }
        }

        attempt += 1;
        match restart_delay(attempt, defs::SUBSYSTEM_MAX_RESTARTS) {
            Some(delay) => {
                status.restarts.fetch_add(1, Ordering::SeqCst);
                status.set_state(SubsystemState::Restarting);
                warn!(
                    "[daemon] {} restarting in {:.1}s (attempt {}/{})",
                    status.name,
                    delay.as_secs_f64(),
                    attempt,
                    defs::SUBSYSTEM_MAX_RESTARTS
                );
                thread::sleep(delay);
            }
            None => {
                status.set_state(SubsystemState::GaveUp);
                error!(
                    "[daemon] {} GAVE UP after {} restart(s) — this subsystem is DOWN for the \
                     rest of this boot. su/list sync is degraded; check `apd selftest` and the \
                     logs above for the cause. Do NOT treat the daemon as healthy.",
                    status.name, attempt - 1
                );
                publish_subsystem_state();
                return;
            }
        }
    }
}

fn publish_subsystem_state() {
    use std::os::unix::fs::PermissionsExt;
    let payload = serde_json::json!({
        "pid": std::process::id(),
        "updated_at": std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0),
        "subsystems": subsystems_report(),
        "boot_stage_done": boot_stage_done(),
    });
    let path = defs::DAEMON_SUBSYSTEM_STATE_FILE;
    let tmp = format!("{path}.tmp");
    if std::fs::write(&tmp, payload.to_string()).is_ok() {
        let _ = std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o644));
        let _ = std::fs::rename(&tmp, path);
    }
}

pub fn read_subsystem_state() -> Option<serde_json::Value> {
    let text = std::fs::read_to_string(defs::DAEMON_SUBSYSTEM_STATE_FILE).ok()?;
    serde_json::from_str(&text).ok()
}

fn wait_daemon_ready(fd: RawFd, timeout: Duration) -> Option<u8> {
    let deadline = std::time::Instant::now() + timeout;
    loop {
        let remaining = deadline.saturating_duration_since(std::time::Instant::now());
        if remaining.is_zero() {
            return None;
        }
        let ms = remaining.as_millis().min(i32::MAX as u128) as i32;
        let mut pfd = libc::pollfd {
            fd,
            events: libc::POLLIN,
            revents: 0,
        };
        let rc = unsafe { libc::poll(&mut pfd, 1, ms) };
        if rc < 0 {
            if io::Error::last_os_error().kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return None;
        }
        if rc == 0 {
            return None;
        }
        let mut byte: u8 = 0;
        let n = unsafe {
            libc::read(
                fd,
                &mut byte as *mut u8 as *mut libc::c_void,
                1,
            )
        };
        if n == 1 {
            return Some(byte);
        }
        if n == 0 {
            return None;
        }
        if io::Error::last_os_error().kind() != io::ErrorKind::Interrupted {
            return None;
        }
    }
}

pub fn run_detached(superkey: Option<SecretKey>) -> Result<()> {
    let mut fds = [0i32; 2];
    if unsafe { libc::pipe(fds.as_mut_ptr()) } != 0 {
        bail!(
            "daemon --detach: pipe failed: {}",
            io::Error::last_os_error()
        );
    }
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        let err = io::Error::last_os_error();
        unsafe {
            libc::close(fds[0]);
            libc::close(fds[1]);
        }
        bail!("daemon --detach: fork failed: {err}");
    }
    if pid == 0 {
        unsafe { libc::close(fds[0]) };
        if unsafe { libc::setsid() } < 0 {
            let _ = unsafe { libc::write(fds[1], b"E".as_ptr() as *const libc::c_void, 1) };
            unsafe { libc::close(fds[1]) };
            unsafe { libc::_exit(111) };
        }
        let code = match run_with_ready(superkey, Some(fds[1])) {
            Ok(()) => 0,
            Err(e) => {
                warn!("[daemon] detached startup failed: {e:#}");
                1
            }
        };
        unsafe { libc::_exit(code) };
    }
    unsafe { libc::close(fds[1]) };
    let ready = wait_daemon_ready(
        fds[0],
        Duration::from_secs(defs::DAEMON_START_TIMEOUT_SECS),
    );
    unsafe { libc::close(fds[0]) };
    if ready == Some(b'R') {
        info!("[daemon] detached child pid={pid} reported ready");
        return Ok(());
    }
    if ready == Some(b'A') {
        info!("[daemon] another instance is already running; detached start treated as success");
        return Ok(());
    }
    warn!(
        "[daemon] detached child pid={pid} not ready within {}s (read={ready:?}); killing session",
        defs::DAEMON_START_TIMEOUT_SECS
    );
    unsafe {
        libc::kill(-pid, libc::SIGKILL);
        libc::kill(pid, libc::SIGKILL);
        let mut status = 0i32;
        libc::waitpid(pid, &mut status, 0);
    }
    bail!(
        "daemon startup did not become ready within {}s; child session killed",
        defs::DAEMON_START_TIMEOUT_SECS
    );
}

pub fn run(superkey: Option<SecretKey>) -> Result<()> {
    run_with_ready(superkey, None)
}

fn run_with_ready(superkey: Option<SecretKey>, mut ready_fd: Option<RawFd>) -> Result<()> {
    if !supercall::is_root() {
        if let Some(fd) = ready_fd {
            let _ = unsafe { libc::write(fd, b"E".as_ptr() as *const libc::c_void, 1) };
        }
        info!("[daemon] not root yet (key missing or rejected), exiting silently");
        return Ok(());
    }
    let _instance_lock = match acquire_instance_lock() {
        LockOutcome::Acquired(lock) => lock,
        LockOutcome::AlreadyRunning => {
            if let Some(fd) = ready_fd {
                let _ = unsafe { libc::write(fd, b"A".as_ptr() as *const libc::c_void, 1) };
            }
            info!("[daemon] another instance holds the lock, exiting (AlreadyRunning)");
            return Ok(());
        }
        LockOutcome::Unavailable(why) => {
            if let Some(fd) = ready_fd {
                let _ = unsafe { libc::write(fd, b"E".as_ptr() as *const libc::c_void, 1) };
            }
            error!("[daemon] cannot acquire the instance lock ({why}) — daemon will NOT start");
            return Ok(());
        }
    };

    info!("[daemon] starting (pid={})", std::process::id());

    // Root via root-exec inherits the caller's app mount namespace. Move to init's
    // mount namespace (best effort) so late module mounts and spawned root shells
    // land in the global namespace. Also switch into `magisk` domain BEFORE the
    // auth socket is bound so the listening socket gets the magisk label
    // (mlstrustedsubject) and apps of any category can connect.
    if let Err(e) = utils::switch_mnt_ns(1) {
        warn!("[daemon] switch to global mount ns failed (continuing): {e:#}");
    }
    crate::sucompat::ensure_runtime();
    if let Err(e) = crate::sucompat::install_client_from_self() {
        warn!("[daemon] install public su client failed: {e:#}");
    }
    // Make `/system/bin/su` (or `/system/xbin/su`) visible in the global mount
    // namespace so tools that check for an existing su binary find SPRoot too.
    if let Err(e) = std::panic::catch_unwind(|| {
        crate::sucompat::install_standard_su_path_in_current_ns()
    }) {
        warn!("[daemon] standard su path mount panicked (ignored): {e:?}");
    }
    let _ = std::env::set_current_dir("/");

    if let Err(e) = auth_list::prepare_storage() {
        warn!("[daemon] auth store prepare failed: {e:#}");
    }

    // Fast swap of modules_update into modules happens before ready so the
    // manager immediately stops showing pending-reboot; heavy module scripts
    // run in a background thread after the ready byte (cannot block startup).
    let late_post_fs_needed = std::panic::catch_unwind(event::on_late_post_fs_data_swap)
        .unwrap_or(false);

    if let Err(e) = event::on_services(superkey.as_ref().map(SecretKey::as_str)) {
        warn!("[daemon] services stage failed: {e:#}");
    }

    thread::spawn(|| {
        supervise(&UID_LISTENER, || event::start_uid_listener());
        publish_subsystem_state();
    });

    thread::spawn(|| {
        supervise(&AUTH_SOCKET, || run_auth_socket());
        publish_subsystem_state();
    });

    let boot_key = superkey.clone();
    thread::spawn(move || {
        let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            let mut waited = 0u64;
            while waited < BOOT_WAIT_SECS {
                if utils::getprop(defs::BOOT_COMPLETED_PROP).as_deref() == Some("1") {
                    break;
                }
                thread::sleep(PROP_POLL_INTERVAL);
                waited += 1;
            }
            if waited >= BOOT_WAIT_SECS {
                warn!("[daemon] boot-completed not observed within {BOOT_WAIT_SECS}s");
                return;
            }
            if let Err(e) = event::on_boot_completed(boot_key.as_ref().map(SecretKey::as_str)) {
                warn!("[daemon] boot-completed stage failed: {e:#}");
            }
            BOOT_DONE.store(true, Ordering::SeqCst);
        }));
        if result.is_err() {
            error!("[daemon] boot-completed watcher PANICKED (caught; stage ③ did not run)");
        }
        publish_subsystem_state();
    });

    thread::sleep(Duration::from_millis(50));
    publish_subsystem_state();

    if let Some(fd) = ready_fd.take() {
        let byte = b'R';
        let _ = unsafe { libc::write(fd, &byte as *const u8 as *const libc::c_void, 1) };
        unsafe { libc::close(fd) };
    }

    if late_post_fs_needed {
        let key = superkey.clone();
        thread::spawn(move || {
            let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                event::on_late_post_fs_data_scripts(key.as_ref().map(SecretKey::as_str));
            }));
            publish_subsystem_state();
        });
    }

    info!(
        "[daemon] up; uid-listener + auth socket + boot watcher started \
         (subsystem restarts are bounded to {} per subsystem, see `apd selftest`)",
        defs::SUBSYSTEM_MAX_RESTARTS
    );
    loop {
        thread::sleep(Duration::from_secs(3600));
        publish_subsystem_state();
    }
}

#[derive(Debug)]
pub enum LockOutcome {
    Acquired(std::fs::File),
    AlreadyRunning,
    Unavailable(String),
}

fn acquire_instance_lock() -> LockOutcome {
    let file = match std::fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(defs::DAEMON_LOCK_FILE)
    {
        Ok(f) => f,
        Err(e) => {
            return LockOutcome::Unavailable(format!(
                "cannot open {}: {e}",
                defs::DAEMON_LOCK_FILE
            ));
        }
    };
    if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } != 0 {
        let err = io::Error::last_os_error();
        return match err.raw_os_error() {
            Some(code) if code == libc::EWOULDBLOCK => LockOutcome::AlreadyRunning,
            _ => LockOutcome::Unavailable(format!("flock failed: {err}")),
        };
    }
    let _ = std::fs::write(defs::DAEMON_LOCK_FILE, format!("{}\n", std::process::id()));
    LockOutcome::Acquired(file)
}


fn socket_name() -> String {
    match ensure_socket_name() {
        Ok(name) => name,
        Err(e) => {
            let name = generate_socket_name();
            warn!(
                "[daemon] socket name unavailable ({e:#}); using a fresh random \
                 name @{name} (the client library must be told via deploy; a fixed \
                 fallback would be pre-squattable)"
            );
            name
        }
    }
}

pub fn ensure_socket_name() -> Result<String> {
    if let Ok(name) = std::fs::read_to_string(defs::AUTH_SOCK_FILE) {
        let name = name.trim();
        if !name.is_empty() {
            if let Err(e) = crate::sucompat::write_public_socket_name(name) {
                warn!("[daemon] public socket name publish failed: {e:#}");
            }
            return Ok(name.to_string());
        }
    }
    let name = generate_socket_name();
    write_socket_name(&name)?;
    Ok(name)
}

fn run_auth_socket() -> Result<()> {
    let name = socket_name();
    let listener_raw = bind_abstract(&name)
        .with_context(|| format!("bind abstract socket @{name} (daemon must be root)"))?;
    let listener = unsafe { OwnedFd::from_raw_fd(listener_raw) };
    info!("[daemon] auth socket listening on @{name}");

    loop {
        let raw = unsafe {
            libc::accept(
                listener.as_raw_fd(),
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            )
        };
        if raw < 0 {
            let err = io::Error::last_os_error();
            if err.kind() == io::ErrorKind::Interrupted {
                continue;
            }
            error!("[daemon] accept failed: {err}");
            thread::sleep(Duration::from_secs(1));
            continue;
        }
        let fd = unsafe { OwnedFd::from_raw_fd(raw) };
        let uid = match peer_uid(raw) {
            Ok(uid) => uid,
            Err(e) => {
                warn!("[daemon] auth peer uid unavailable: {e}");
                drop(fd);
                continue;
            }
        };
        let Some(uid_permit) = UidPermit::try_acquire(uid) else {
            warn!("[daemon] per-uid auth connection cap reached ({MAX_CONNECTIONS_PER_UID}); rejecting uid {uid}");
            drop(fd);
            continue;
        };
        let Some(permit) = ConnectionPermit::try_acquire() else {
            warn!("[daemon] auth connection cap reached ({MAX_AUTH_CONNECTIONS}); rejecting new connection");
            drop(fd);
            continue;
        };
        let spawned = thread::Builder::new()
            .name("spr-auth".to_string())
            .spawn(move || {
                let _permit = permit;
                let _uid_permit = uid_permit;
                if let Err(e) = handle_client(fd) {
                    warn!("[daemon] client session error: {e:#}");
                }
            });
        if let Err(e) = spawned {
            warn!("[daemon] cannot spawn auth worker: {e}");
        }
    }
}

fn bind_abstract(name: &str) -> io::Result<RawFd> {
    unsafe {
        let fd = libc::socket(libc::AF_UNIX, libc::SOCK_STREAM, 0);
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        let mut addr: libc::sockaddr_un = std::mem::zeroed();
        addr.sun_family = libc::AF_UNIX as libc::sa_family_t;
        let name_bytes = name.as_bytes();
        let max = addr.sun_path.len() - 2;
        if name_bytes.len() > max {
            libc::close(fd);
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "abstract socket name too long",
            ));
        }
        for (i, byte) in name_bytes.iter().enumerate() {
            addr.sun_path[i + 1] = *byte as libc::c_char;
        }
        let len = (std::mem::size_of::<libc::sa_family_t>() + 1 + name_bytes.len()) as libc::socklen_t;
        if libc::bind(fd, &addr as *const _ as *const libc::sockaddr, len) != 0 {
            let err = io::Error::last_os_error();
            libc::close(fd);
            return Err(err);
        }
        if libc::listen(fd, 16) != 0 {
            let err = io::Error::last_os_error();
            libc::close(fd);
            return Err(err);
        }
        Ok(fd)
    }
}

pub(crate) fn probe_abstract_bind(name: &str) -> io::Result<()> {
    let fd = bind_abstract(name)?;
    unsafe { libc::close(fd) };
    Ok(())
}

fn peer_uid(fd: RawFd) -> io::Result<u32> {
    unsafe {
        let mut cred: libc::ucred = std::mem::zeroed();
        let mut len = std::mem::size_of::<libc::ucred>() as libc::socklen_t;
        let rc = libc::getsockopt(
            fd,
            libc::SOL_SOCKET,
            libc::SO_PEERCRED,
            &mut cred as *mut _ as *mut libc::c_void,
            &mut len,
        );
        if rc != 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(cred.uid)
    }
}

fn handle_client(fd: OwnedFd) -> Result<()> {
    let mut stream: UnixStream = fd.into();

    let uid = peer_uid(stream.as_raw_fd()).context("read peer credentials")?;
    let raw_request = read_request(&mut stream)?;
    let trimmed = raw_request.trim();
    if trimmed.is_empty() {
        return respond(&mut stream, false, "", "empty request", 2, "deny");
    }

    let mut interactive = false;
    let cmd = if let Ok(value) = serde_json::from_str::<serde_json::Value>(trimmed) {
        if value.get("interactive").and_then(|v| v.as_bool()) == Some(true) {
            interactive = true;
            String::from("<interactive>")
        } else if let Some(cmd) = value.get("cmd").and_then(|v| v.as_str()) {
            cmd.trim().to_string()
        } else {
            trimmed.to_string()
        }
    } else {
        trimmed.to_string()
    };
    if !interactive && cmd.is_empty() {
        return respond(&mut stream, false, "", "empty command", 2, "deny");
    }

    let decision = auth_list::authorize(Some(uid as i32));
    auth_list::record_request(uid as i32, decision, Some(&cmd));
    match decision {
        auth_list::Decision::Allow => {}
        auth_list::Decision::Deny => {
            warn!("[daemon] denied uid {uid}: not in root whitelist");
            return respond(&mut stream, false, "", "", 1, "deny");
        }
    }

    let su_path = format!("{}su", defs::BINARY_DIR);
    let su = Path::new(&su_path);
    if !su.exists() {
        return respond(&mut stream, false, "", "su not deployed", 126, "allow");
    }

    if interactive {
        stream.set_read_timeout(None).ok();
        stream.set_write_timeout(None).ok();
        respond_interactive_ack(&mut stream)?;
        if let Err(e) = run_su_interactive(&mut stream, su, uid) {
            warn!("[daemon] interactive su session for uid {uid} failed: {e:#}");
        }
        let _ = stream.shutdown(std::net::Shutdown::Both);
        return Ok(());
    }

    let (stdout, stderr, code) = match run_su(su, &cmd, uid) {
        Ok(tuple) => tuple,
        Err(e) => (String::new(), format!("{e:#}"), 1),
    };
    respond(&mut stream, true, &stdout, &stderr, code, "allow")
}

fn read_request(stream: &mut UnixStream) -> Result<String> {
    stream
        .set_read_timeout(Some(Duration::from_millis(750)))
        .ok();
    let deadline = std::time::Instant::now() + Duration::from_secs(2);
    let mut buf = Vec::new();
    let mut chunk = [0u8; 1024];
    loop {
        if std::time::Instant::now() >= deadline {
            return Err(anyhow::anyhow!("request header deadline exceeded"));
        }
        match stream.read(&mut chunk) {
            Ok(0) => break,
            Ok(n) => {
                buf.extend_from_slice(&chunk[..n]);
                if buf.len() > 64 * 1024 || buf.contains(&b'\n') {
                    break;
                }
            }
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e.into()),
        }
    }
    Ok(String::from_utf8_lossy(&buf).to_string())
}

type Drain = (
    std::thread::JoinHandle<Vec<u8>>,
    std::sync::Arc<AtomicBool>,
);

fn drain_stream<S>(stream: S) -> Drain
where
    S: std::io::Read + std::os::fd::AsRawFd + Send + 'static,
{
    let stop = std::sync::Arc::new(AtomicBool::new(false));
    let worker = {
        let stop = stop.clone();
        std::thread::spawn(move || {
        let mut buf = Vec::new();
        let mut chunk = [0u8; 8192];
        let mut stream = stream;
        let fd = stream.as_raw_fd();
        loop {
            if stop.load(Ordering::Acquire) {
                break;
            }
            let mut pfd = libc::pollfd {
                fd,
                events: libc::POLLIN,
                revents: 0,
            };
            let ready = unsafe { libc::poll(&mut pfd, 1, 1000) };
            if ready == 0 {
                if stop.load(Ordering::Acquire) {
                    break;
                }
                continue;
            }
            if ready < 0 {
                if std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted {
                    continue;
                }
                break;
            }
            if pfd.revents & libc::POLLIN == 0 {
                match stream.read(&mut chunk) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => {
                        let room = DRAIN_OUTPUT_CAP.saturating_sub(buf.len());
                        buf.extend_from_slice(&chunk[..n.min(room)]);
                    }
                }
                continue;
            }
            match stream.read(&mut chunk) {
                Ok(0) | Err(_) => break,
                Ok(n) => {
                    let room = DRAIN_OUTPUT_CAP.saturating_sub(buf.len());
                    buf.extend_from_slice(&chunk[..n.min(room)]);
                }
            }
        }
        buf
        })
    };
    (worker, stop)
}

const DRAIN_OUTPUT_CAP: usize = 16 << 20;

fn drain_result(drain: Option<Drain>) -> String {
    let Some((handle, stop)) = drain else {
        return String::new();
    };
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        let _ = tx.send(handle.join().unwrap_or_default());
    });
    let result = rx.recv_timeout(Duration::from_secs(2));
    stop.store(true, Ordering::Release);
    result
        .map(|bytes| String::from_utf8_lossy(&bytes).to_string())
        .unwrap_or_default()
}

fn run_su(su: &Path, cmd: &str, uid: u32) -> Result<(String, String, i32)> {
    use std::os::unix::process::CommandExt;
    let mut child = std::process::Command::new(su)
        .arg("-c")
        .arg(cmd)
        .env(supercall::REQUEST_UID_ENV, uid.to_string())
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::piped())
        .process_group(0)
        .spawn()
        .with_context(|| format!("spawn {}", su.display()))?;

    let stdout_thread = child.stdout.take().map(drain_stream);
    let stderr_thread = child.stderr.take().map(drain_stream);

    let timeout = Duration::from_secs(crate::defs::SCRIPT_TIMEOUT_SECS);
    let status = utils::wait_timeout(&mut child, timeout)?;
    let code = match status {
        Some(status) => status.code().unwrap_or(1),
        None => {
            warn!("[daemon] su session timed out after {}s, killed", timeout.as_secs());
            124
        }
    };
    let stdout = drain_result(stdout_thread);
    let stderr = drain_result(stderr_thread);
    Ok((stdout, stderr, code))
}

fn respond(
    stream: &mut UnixStream,
    ok: bool,
    stdout: &str,
    stderr: &str,
    code: i32,
    decision: &str,
) -> Result<()> {
    let payload = serde_json::json!({
        "ok": ok,
        "stdout": stdout,
        "stderr": stderr,
        "exit": code,
        "decision": decision,
    });
    let _ = stream.set_write_timeout(Some(Duration::from_secs(5)));
    stream
        .write_all(format!("{payload}\n").as_bytes())
        .context("write response")?;
    stream.flush().ok();
    Ok(())
}

fn respond_interactive_ack(stream: &mut UnixStream) -> Result<()> {
    let payload = serde_json::json!({
        "ok": true,
        "exit": 0,
        "decision": "allow",
        "interactive": true,
    });
    stream
        .write_all(format!("{payload}\n").as_bytes())
        .context("write interactive ack")?;
    stream.flush().ok();
    Ok(())
}

fn run_su_interactive(stream: &mut UnixStream, su: &Path, uid: u32) -> Result<()> {
    use std::os::unix::process::CommandExt;
    use std::sync::mpsc;

    let mut child = std::process::Command::new(su)
        .env(supercall::REQUEST_UID_ENV, uid.to_string())
        .stdin(std::process::Stdio::piped())
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::piped())
        .process_group(0)
        .spawn()
        .with_context(|| format!("spawn interactive {}", su.display()))?;

    let stdout = child.stdout.take().context("interactive stdout")?;
    let stderr = child.stderr.take().context("interactive stderr")?;
    let mut child_stdin = child.stdin.take().context("interactive stdin")?;
    let mut socket_out = stream.try_clone().context("clone socket for output")?;
    let mut socket_in = stream.try_clone().context("clone socket for input")?;

    let (tx, rx) = mpsc::channel::<Vec<u8>>();
    let pump = |mut pipe: Box<dyn io::Read + Send>| {
        let tx = tx.clone();
        thread::spawn(move || {
            let mut buf = [0u8; 8192];
            loop {
                match pipe.read(&mut buf) {
                    Ok(0) | Err(_) => break,
                    Ok(n) => {
                        if tx.send(buf[..n].to_vec()).is_err() {
                            break;
                        }
                    }
                }
            }
        })
    };
    let _out_pump = pump(Box::new(stdout));
    let _err_pump = pump(Box::new(stderr));
    drop(tx);

    let _writer_thread = thread::spawn(move || {
        while let Ok(bytes) = rx.recv() {
            if socket_out.write_all(&bytes).is_err() {
                break;
            }
            let _ = socket_out.flush();
        }
        let _ = socket_out.shutdown(std::net::Shutdown::Write);
    });

    // stdin -> shell; detach cleanly when shell closes stdin or socket EOFs.
    let _in_thread = thread::spawn(move || {
        let mut buf = [0u8; 8192];
        loop {
            match socket_in.read(&mut buf) {
                Ok(0) | Err(_) => break,
                Ok(n) => {
                    if child_stdin.write_all(&buf[..n]).is_err() {
                        break;
                    }
                    let _ = child_stdin.flush();
                }
            }
        }
        drop(child_stdin);
        let _ = socket_in.shutdown(std::net::Shutdown::Both);
    });

    // Do not join pipe pumps: background daemons spawned by the root shell may
    // inherit stdout/stderr write ends and keep them open long after shell exit.
    let _ = child.wait();
    let _ = stream.shutdown(std::net::Shutdown::Both);
    Ok(())
}

pub fn generate_socket_name() -> String {
    const HEX: &[u8] = b"0123456789abcdef";
    let mut bytes = [0u8; 12];
    if let Ok(mut file) = std::fs::File::open("/dev/urandom") {
        let _ = file.read_exact(&mut bytes);
    } else {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.subsec_nanos())
            .unwrap_or(0);
        for (i, b) in bytes.iter_mut().enumerate() {
            *b = (now as usize + i) as u8;
        }
    }
    let suffix: String = bytes.iter().map(|b| HEX[(*b % 16) as usize] as char).collect();
    format!("sproot-{suffix}")
}

pub fn write_socket_name(name: &str) -> Result<()> {
    std::fs::create_dir_all(defs::BINARY_DIR)?;
    let path = Path::new(defs::AUTH_SOCK_FILE);
    std::fs::write(path, name)?;
    use std::os::unix::fs::PermissionsExt;
    std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o644))?;
    if let Err(e) = crate::sucompat::write_public_socket_name(name) {
        warn!("[daemon] write public socket name failed (non-fatal): {e:#}");
    }
    Ok(())
}

pub fn boot_stage_done() -> bool {
    BOOT_DONE.load(Ordering::SeqCst)
}

pub fn daemon_pid() -> Option<u32> {
    std::fs::read_to_string(defs::DAEMON_LOCK_FILE)
        .ok()
        .and_then(|s| s.trim().parse::<u32>().ok())
}

#[cfg(test)]
mod tests {
    use super::*;


    #[test]
    fn restart_delay_is_exponential() {
        assert_eq!(restart_delay(1, 3), Some(Duration::from_secs(1)));
        assert_eq!(restart_delay(2, 3), Some(Duration::from_secs(2)));
        assert_eq!(restart_delay(3, 3), Some(Duration::from_secs(4)));
    }

    #[test]
    fn restart_delay_gives_up_past_the_budget() {
        assert_eq!(
            restart_delay(4, defs::SUBSYSTEM_MAX_RESTARTS),
            None,
            "attempt {} must give up (budget {})",
            4,
            defs::SUBSYSTEM_MAX_RESTARTS
        );
        assert_eq!(restart_delay(u32::MAX, 3), None);
    }

    #[test]
    fn budget_of_zero_means_no_restart_at_all() {
        assert_eq!(restart_delay(1, 0), None);
        assert!(
            defs::SUBSYSTEM_MAX_RESTARTS >= 1,
            "a budget of 0 would reproduce the pre-APD-2 'never restart' behaviour"
        );
    }

    #[test]
    fn restart_delay_rejects_attempt_zero() {
        assert_eq!(restart_delay(0, 3), None);
        assert_ne!(restart_delay(0, 3), Some(Duration::ZERO));
    }

    #[test]
    fn restart_delay_is_never_zero() {
        for attempt in 1..=defs::SUBSYSTEM_MAX_RESTARTS {
            let d = restart_delay(attempt, defs::SUBSYSTEM_MAX_RESTARTS)
                .unwrap_or_else(|| panic!("attempt {attempt} must be allowed"));
            assert!(d > Duration::ZERO, "attempt {attempt} produced a zero backoff");
        }
    }

    #[test]
    fn restart_delay_is_capped() {
        let cap = Duration::from_secs(defs::SUBSYSTEM_MAX_BACKOFF_SECS);
        for attempt in 1..=20u32 {
            if let Some(d) = restart_delay(attempt, 100) {
                assert!(d <= cap, "attempt {attempt} delay {d:?} exceeds the cap {cap:?}");
            }
        }
    }

    #[test]
    fn restart_delay_is_monotonic() {
        let mut prev = Duration::ZERO;
        for attempt in 1..=defs::SUBSYSTEM_MAX_RESTARTS {
            let d = restart_delay(attempt, defs::SUBSYSTEM_MAX_RESTARTS).unwrap();
            assert!(d >= prev, "delay shrank at attempt {attempt}");
            prev = d;
        }
    }


    #[test]
    fn subsystem_state_roundtrip() {
        let s = SubsystemStatus::new("test");
        for st in [
            SubsystemState::NotStarted,
            SubsystemState::Running,
            SubsystemState::Restarting,
            SubsystemState::GaveUp,
        ] {
            s.set_state(st);
            assert_eq!(s.state(), st, "state {st:?} did not round-trip");
        }
    }

    #[test]
    fn gave_up_is_not_healthy() {
        let s = SubsystemStatus::new("test");
        s.set_state(SubsystemState::GaveUp);
        let st = s.state();
        assert_eq!(st, SubsystemState::GaveUp);
        assert_ne!(st, SubsystemState::Running);
        assert_eq!(st.as_str(), "gave_up");
    }

    #[test]
    fn subsystem_state_strings_are_distinct() {
        let names = [
            SubsystemState::NotStarted.as_str(),
            SubsystemState::Running.as_str(),
            SubsystemState::Restarting.as_str(),
            SubsystemState::GaveUp.as_str(),
        ];
        let mut uniq = names.to_vec();
        uniq.sort_unstable();
        uniq.dedup();
        assert_eq!(uniq.len(), names.len(), "state strings collide: {names:?}");
    }


    #[test]
    fn supervisor_retries_then_gives_up() {
        let mut attempts = 0u32;
        let mut attempt = 1u32;
        while restart_delay(attempt, defs::SUBSYSTEM_MAX_RESTARTS).is_some() {
            attempts += 1;
            attempt += 1;
        }
        assert_eq!(
            attempts, defs::SUBSYSTEM_MAX_RESTARTS,
            "supervisor must allow exactly {} restarts, got {attempts}",
            defs::SUBSYSTEM_MAX_RESTARTS
        );
        assert!(
            attempts > 1,
            "a single attempt is the pre-APD-2 'give up immediately' bug"
        );
    }

    #[test]
    fn subsystems_report_lists_both_subsystems() {
        let report = subsystems_report();
        let names: Vec<&str> = report.iter().map(|r| r.name).collect();
        assert!(names.contains(&"uid_listener"), "{names:?}");
        assert!(names.contains(&"auth_socket"), "{names:?}");
        assert_eq!(report.len(), 2);
    }

    #[test]
    fn fresh_process_reports_not_running() {
        let report = subsystems_report();
        for r in &report {
            assert!(
                !r.healthy,
                "{} reported healthy without ever being started",
                r.name
            );
            assert_eq!(r.state, "not_started");
        }
    }


    fn run_su_piping(program: &Path, args: &[&str]) -> Result<(String, String, i32)> {
        use std::os::unix::process::CommandExt;
        let mut child = std::process::Command::new(program)
            .args(args)
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .process_group(0)
            .spawn()
            .with_context(|| format!("spawn {}", program.display()))?;

        let stdout_thread = child.stdout.take().map(drain_stream);
        let stderr_thread = child.stderr.take().map(drain_stream);

        let timeout = Duration::from_secs(30);
        let status = utils::wait_timeout(&mut child, timeout)?;
        let code = status
            .as_ref()
            .and_then(|s| s.code())
            .unwrap_or_else(|| {
                124
            });
        let stdout = drain_result(stdout_thread);
        let stderr = drain_result(stderr_thread);
        Ok((stdout, stderr, code))
    }

    #[test]
    fn large_stdout_does_not_deadlock_or_fake_timeout() {
        let sh = Path::new("/bin/sh");
        if !sh.exists() {
            eprintln!("SKIP: no /bin/sh in this environment");
            return;
        }
        let (stdout, _stderr, code) =
            run_su_piping(sh, &["-c", "seq 1 200000"]).expect("spawn sh");
        assert_ne!(
            code, 124,
            "a ~1.2MB-output command must complete, not fake-timeout"
        );
        assert_eq!(code, 0, "seq must exit cleanly");
        let lines: Vec<&str> = stdout.lines().collect();
        assert_eq!(
            lines.len(),
            200_000,
            "all output must be drained (got {} lines)",
            lines.len()
        );
        assert_eq!(lines[0], "1");
        assert_eq!(lines[199_999], "200000");
    }

    #[test]
    fn killed_session_still_returns_collected_output() {
        use std::os::unix::process::CommandExt;
        let sh = Path::new("/bin/sh");
        if !sh.exists() {
            eprintln!("SKIP: no /bin/sh in this environment");
            return;
        }
        let mut child = std::process::Command::new(sh)
            .args(["-c", "echo BEFORE-KILL; sleep 60"])
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .process_group(0)
            .spawn()
            .expect("spawn sh");
        let stdout_thread = child.stdout.take().map(drain_stream);
        let stderr_thread = child.stderr.take().map(drain_stream);
        let status = utils::wait_timeout(&mut child, Duration::from_secs(2)).expect("wait");
        assert!(status.is_none(), "the sleeper must be killed by the timeout");
        let stdout = drain_result(stdout_thread);
        if let Some((handle, stop)) = stderr_thread {
            stop.store(true, Ordering::Release);
            let _ = handle.join();
        }
        assert!(
            stdout.contains("BEFORE-KILL"),
            "output produced before the kill must be returned, got {stdout:?}"
        );
    }

    fn strip_rust_comments(src: &str) -> String {
        let mut code = String::with_capacity(src.len());
        for line in src.lines() {
            code.push_str(line.split("//").next().unwrap_or(line));
            code.push('\n');
        }
        code
    }

    #[test]
    fn run_su_starts_drainers_before_waiting() {
        let src = strip_rust_comments(include_str!("daemon.rs"));
        let fn_start = src
            .find("fn run_su(")
            .expect("run_su must exist");
        let fn_body = &src[fn_start..];
        let drain_at = fn_body
            .find("drain_stream")
            .expect("run_su must use drain_stream readers");
        let wait_at = fn_body
            .find("wait_timeout")
            .expect("run_su must wait with a timeout");
        assert!(
            drain_at < wait_at,
            "drain threads must start BEFORE wait_timeout \
             (the pre-fix wait-then-read order dead-locked on large output)"
        );
        let body_end = fn_body
            .find("fn respond(")
            .unwrap_or(fn_body.len());
        let body = &fn_body[..body_end];
        assert!(
            !body.contains("read_to_string"),
            "run_su must not read the pipes after waiting (BUG-APD-3 deadlock)"
        );
    }


    #[test]
    fn socket_name_fallback_never_uses_a_fixed_name() {
        let full = strip_rust_comments(include_str!("daemon.rs"));
        let code = full
            .split("mod tests")
            .next()
            .expect("daemon.rs must contain the tests module marker")
            .to_string();
        let fn_start = code.find("fn socket_name(").expect("socket_name must exist");
        let fn_body = &code[fn_start..];
        assert!(
            !fn_body.contains("sproot-default"),
            "socket_name must never fall back to a fixed name (it is \
             pre-squattable in the abstract namespace — BUG-APD-11)"
        );
        let fallback_at = fn_body
            .find("generate_socket_name()")
            .expect("the fallback must generate a random name");
        let err_at = fn_body
            .find("Err(e)")
            .expect("the fallback must handle the read error");
        assert!(
            err_at < fallback_at,
            "the random name must be produced on the Err branch of the name read"
        );
    }

    #[test]
    fn generated_socket_names_are_random_and_unpredictable() {
        let a = generate_socket_name();
        let b = generate_socket_name();
        assert!(a.starts_with("sproot-") && b.starts_with("sproot-"));
        assert_ne!(a, b, "two generated names must differ (randomness)");
        assert_ne!(a, "sproot-default");
        let suffix = &a["sproot-".len()..];
        assert_eq!(suffix.len(), 12);
        assert!(suffix.chars().all(|c| c.is_ascii_hexdigit()));
    }

    #[test]
    fn auth_connection_permits_are_bounded_and_released() {
        let before = ACTIVE_AUTH_CONNECTIONS.load(Ordering::SeqCst);
        let mut held = Vec::new();
        while let Some(p) = ConnectionPermit::try_acquire() {
            held.push(p);
        }
        assert_eq!(held.len(), MAX_AUTH_CONNECTIONS);
        assert!(ConnectionPermit::try_acquire().is_none(), "cap must reject the next connection");
        held.pop();
        let again = ConnectionPermit::try_acquire().expect("dropping a permit must free one slot");
        drop(again);
        drop(held);
        assert_eq!(ACTIVE_AUTH_CONNECTIONS.load(Ordering::SeqCst), before);
    }

    #[test]
    fn daemon_ready_pipe_is_bounded_and_detects_eof() {
        let (mut writer, reader) = std::os::unix::net::UnixStream::pair().unwrap();
        assert_eq!(
            wait_daemon_ready(reader.as_raw_fd(), Duration::from_millis(30)),
            None,
            "no readiness byte must time out"
        );
        writer.write_all(b"R").unwrap();
        assert_eq!(
            wait_daemon_ready(reader.as_raw_fd(), Duration::from_millis(500)),
            Some(b'R')
        );
        drop(writer);
        assert_eq!(
            wait_daemon_ready(reader.as_raw_fd(), Duration::from_millis(500)),
            None,
            "closed child end must surface EOF promptly, not wait for timeout"
        );
    }

    #[test]
    fn uid_connection_permits_are_capped_and_released() {
        let uid = 0x7fff_ff01;
        let held: Vec<UidPermit> = (0..MAX_CONNECTIONS_PER_UID)
            .map(|_| UidPermit::try_acquire(uid).expect("slot below cap"))
            .collect();
        assert!(UidPermit::try_acquire(uid).is_none(), "cap must reject overflow");
        assert!(UidPermit::try_acquire(uid.wrapping_add(1)).is_some(), "other uid unaffected");
        drop(held);
        assert!(UidPermit::try_acquire(uid).is_some(), "drop must release slot");
    }
}
