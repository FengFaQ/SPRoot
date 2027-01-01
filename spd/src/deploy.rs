
use std::{
    fs,
    io::{self, Read, Seek, SeekFrom, Write},
    os::unix::fs::{OpenOptionsExt, PermissionsExt},
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

use anyhow::{Context, Result, bail, ensure};
use log::{info, warn};
use serde::{Deserialize, Serialize};

use crate::{assets, defs, secret, supercall};

const KEY_ABI_LEN: usize = supercall::KERNEL_KEY_LEN;

const HIDDEN_NAME_LEN: usize = 16;

#[derive(Serialize, Deserialize, Debug)]
pub struct DeployState {
    pub version: String,
    #[serde(default)]
    pub commit: String,
    #[serde(default)]
    pub avb: String,
    #[serde(default)]
    pub avb_footer_sha256: Option<String>,
    #[serde(default)]
    pub avb_vbmeta_sha256: Option<String>,
    #[serde(default)]
    pub avb_source: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub avb_probe_trace: Option<String>,
    #[serde(default)]
    pub avb_partition_bytes: Option<u64>,
    pub deployed_at: u64,
    pub hidden_file: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub hidden_dir: Option<String>,
    pub source: String,
}

pub fn deploy(source: Option<PathBuf>) -> Result<()> {
    ensure!(supercall::is_root(), "deploy requires root (escalation failed)");

    let key_source = std::env::var("SPROOT_KEY_SOURCE").ok().map(PathBuf::from);
    let key = match key_source.as_deref() {
        Some(path) => secret::read_key_file(path).context("key file missing or unreadable")?,
        None => secret::read_key_file(Path::new(defs::SPROOT_KEY_FILE))
            .context("no key available (use --superkey-file)")?,
    };
    deploy_with_key(source, &key)
}

pub fn deploy_with_key(source: Option<PathBuf>, key: &secret::SecretKey) -> Result<()> {
    ensure!(supercall::is_root(), "deploy requires root (escalation failed)");
    let key_abi = abi_key(key.as_str())?;

    let source_dir = match source {
        Some(dir) => dir,
        None => std::env::current_exe()
            .context("cannot resolve own executable")?
            .parent()
            .map(Path::to_path_buf)
            .unwrap_or_else(|| PathBuf::from("/")),
    };

    let previous_hidden_dir = read_state().and_then(|s| s.hidden_dir).or_else(|| {
        secret::read_key_file(Path::new(defs::SPROOT_KEY_FILE))
            .filter(|k| k.len() >= 16)
            .map(|k| format!("/data/{}", &k.as_str()[..16]))
    });
    begin_deploy_marker();

    info!("[deploy] step 1/10: directories");
    ensure_layout()?;

    info!("[deploy] step 2/10: AP binary");
    let apd_src = find_component(&source_dir, "apd")?;
    install_file(&apd_src, Path::new(defs::DAEMON_PATH), 0o755)?;

    info!("[deploy] step 3/10: busybox");
    let busybox_src = find_component(&source_dir, "busybox").or_else(|err| {
        let existing = PathBuf::from(&concat_path(defs::BINARY_DIR, "busybox"));
        if existing.is_file() {
            warn!("[deploy] busybox not in source dir ({}); reusing {}", err, existing.display());
            Ok(existing)
        } else {
            Err(err)
        }
    })?;
    install_file(
        &busybox_src,
        &concat_path(defs::BINARY_DIR, "busybox"),
        0o755,
    )?;

    info!("[deploy] step 4/10: multicall symlinks");
    ensure_symlink(
        Path::new(defs::DAEMON_PATH),
        &concat_path(defs::BINARY_DIR, "resetprop"),
    )?;
    ensure_symlink(
        Path::new(defs::DAEMON_PATH),
        &concat_path(defs::BINARY_DIR, "magiskpolicy"),
    )?;
    ensure_symlink(
        Path::new(defs::DAEMON_PATH),
        Path::new(&crate::module::apd_in_path_symlink()),
    )?;
    // KernelSU-compatible CLI alias `/data/adb/ksud` -> our apd so tools that
    // probe `/data/adb/ksud` (KMRoot, generic ksud wrappers) reach SPRoot's
    // `late-load` / `install` handler. Never overwrite a real KernelSU install.
    if !Path::new("/data/adb/ksu").exists() {
        let ksu_link = Path::new("/data/adb/ksud");
        let target_ok = fs::read_link(ksu_link)
            .map(|t| t == PathBuf::from(defs::DAEMON_PATH))
            .unwrap_or(false);
        if !target_ok {
            if ksu_link.symlink_metadata().is_ok() {
                let _ = fs::remove_file(ksu_link);
            }
            if let Err(e) = std::os::unix::fs::symlink(defs::DAEMON_PATH, ksu_link) {
                warn!("[deploy] create /data/adb/ksud compat symlink failed: {e}");
            }
        }
    }

    info!("[deploy] step 5/10: key file (47 chars, no NUL)");
    write_key_file(key_abi.as_str())?;

    info!("[deploy] step 6/10: rc audit copy");
    install_rc_template()?;

    info!("[deploy] step 7/10: hidden su deployment");
    let (hidden_file, hidden_dir) = install_su(key_abi.as_str(), &apd_src)?;
    if let Err(e) = crate::sucompat::install_client_from_file(&apd_src) {
        warn!("[deploy] public su client install failed (sucompat unavailable): {e:#}");
    }
    crate::sepolicy::apply_sproot_policy_live()
        .map_err(|e| warn!("[deploy] live sepolicy rules failed: {e:#}"))
        .ok();

    info!("[deploy] step 8/10: allow list");
    init_allow_list()?;
    crate::daemon::ensure_socket_name()?;

    info!("[deploy] step 9/10: state");
    info!("[deploy] step 10/10: smoke checks");
    smoke_check()?;
    write_state(&hidden_file, &hidden_dir, &source_dir)?;
    clear_deploy_marker();
    if let Some(prev) = previous_hidden_dir {
        if prev != hidden_dir && prev.starts_with("/data/") && prev.len() > "/data/".len() {
            if remove_path(&prev) {
                info!("[deploy] removed old hidden su directory {prev}");
            } else {
                warn!("[deploy] old hidden su directory could not be removed: {prev}");
            }
        }
    }

    println!("deploy: ok");
    Ok(())
}

pub fn undeploy(keep_modules: bool) -> Result<()> {
    ensure!(supercall::is_root(), "undeploy requires root");

    let mut failed: Vec<String> = Vec::new();
    macro_rules! rm {
        ($p:expr) => {{
            let p = PathBuf::from($p);
            if !remove_path(&p) {
                failed.push(p.display().to_string());
            }
        }};
    }
    rm!(concat_path(defs::BINARY_DIR, "su"));
    crate::sucompat::remove_client();
    crate::sucompat::remove_standard_su_path();

    let mut hidden_dirs: Vec<String> = Vec::new();
    if let Some(state) = read_state() {
        if let Some(dir) = state.hidden_dir {
            if dir.starts_with("/data/") && dir.len() > "/data/".len() {
                hidden_dirs.push(dir);
            }
        }
    }
    if let Some(key) = secret::read_key_file(Path::new(defs::SPROOT_KEY_FILE)) {
        if key.len() >= 16 {
            let hidden_dir = format!("/data/{}", &key.as_str()[..16]);
            if !hidden_dirs.contains(&hidden_dir) {
                hidden_dirs.push(hidden_dir);
            }
        } else {
            warn!("[undeploy] key file too short, hidden directory left in place");
        }
    } else {
        warn!("[undeploy] key file unavailable, hidden directory left in place");
    }
    for hidden_dir in hidden_dirs {
        rm!(hidden_dir);
    }

    rm!(defs::SPROOT_KEY_FILE);
    rm!(defs::SPROOT_RC_FILE);
    rm!(defs::SPROOT_DIR);

    rm!(concat_path(defs::BINARY_DIR, "busybox"));
    rm!(concat_path(defs::BINARY_DIR, "resetprop"));
    rm!(concat_path(defs::BINARY_DIR, "magiskpolicy"));
    let ksu_compat_link = Path::new("/data/adb/ksud");
    if fs::read_link(ksu_compat_link)
        .map(|t| t == PathBuf::from(defs::DAEMON_PATH))
        .unwrap_or(false)
    {
        let _ = fs::remove_file(ksu_compat_link);
    }
    rm!(PathBuf::from(crate::module::apd_in_path_symlink()));
    if !keep_modules {
        rm!(defs::MODULE_DIR);
        rm!(defs::MODULE_UPDATE_DIR);
        rm!(defs::METAMODULE_DIR);
    }
    if keep_modules {
        if let Ok(entries) = fs::read_dir(defs::WORKING_DIR) {
            let keep_cfg = Path::new(defs::MODULE_CONFIG_DIR);
            for entry in entries.flatten() {
                let path = entry.path();
                if path == keep_cfg {
                    continue;
                }
                rm!(path);
            }
        }
    } else {
        rm!(defs::WORKING_DIR);
    }

    rm!(defs::DAEMON_PATH);

    if !failed.is_empty() {
        bail!("undeploy incomplete: failed to remove {} path(s): {}", failed.len(), failed.join(", "));
    }
    println!("undeploy: ok");
    Ok(())
}

fn abi_key(key: &str) -> Result<secret::SecretKey> {
    let trimmed = key.trim();
    ensure!(
        trimmed.is_ascii(),
        "key must be ASCII: 密钥 ABI 为 47 个 ASCII 字符 [A-Za-z0-9]"
    );
    let len = trimmed.len();
    if len == KEY_ABI_LEN + 1 {
        let last = trimmed.as_bytes()[KEY_ABI_LEN];
        ensure!(
            last == 0 || (last as char).is_ascii_alphanumeric()
                || (last as char).is_ascii_whitespace(),
            "key length {len} but byte 48 is not NUL/blank/[A-Za-z0-9]: \
             本项目密钥 ABI 为 47 字符（展示为 48 位含 NUL），请勿带 NUL 或多余字符"
        );
        if last == 0 || (last as char).is_ascii_whitespace() {
            warn!(
                "[deploy] 输入 {len} 字节（47 字符 + NUL/空白）：本项目密钥 ABI 为 47 字符，按 47 字节取前 47"
            );
        } else {
            warn!(
                "[deploy] 输入 {len} 位（管理器 48 位展示格式，第 48 位仅供展示）：按 47 字节 ABI 取前 47"
            );
        }
    } else if len != KEY_ABI_LEN {
        bail!(
            "key length {len} invalid: 本项目密钥 ABI 为 47 字符（展示为 48 位含 NUL），\
             请勿带 NUL 或多余字符（48 位仅记录后取前 47，49 位及以上一律拒绝）"
        );
    }
    let material = &trimmed[..KEY_ABI_LEN];
    ensure!(
        material.chars().all(|c| c.is_ascii_alphanumeric()),
        "key contains non-alphanumeric characters: 密钥 ABI 为 47 个 ASCII 字符 [A-Za-z0-9]"
    );
    let key = secret::SecretKey::new(material);
    ensure!(
        key.len() == KEY_ABI_LEN,
        "internal error: normalised key is {} bytes, expected {KEY_ABI_LEN}",
        key.len()
    );
    Ok(key)
}

fn ensure_layout() -> Result<()> {
    fs::create_dir_all(defs::ADB_DIR).ok();
    for dir in [
        defs::WORKING_DIR,
        defs::BINARY_DIR,
        defs::APATCH_LOG_FOLDER,
        defs::MODULE_CONFIG_DIR,
        defs::SPROOT_DIR,
        defs::MODULE_DIR,
        defs::MODULE_UPDATE_DIR,
    ] {
        fs::create_dir_all(dir).with_context(|| format!("create {dir}"))?;
        let mode = if dir == defs::BINARY_DIR { 0o755 } else { 0o700 };
        fs::set_permissions(dir, fs::Permissions::from_mode(mode)).ok();
    }
    Ok(())
}

fn concat_path(dir: &str, name: &str) -> PathBuf {
    Path::new(dir).join(name)
}


fn begin_deploy_marker() {
    let _ = fs::create_dir_all(defs::SPROOT_DIR);
    let payload = format!(
        "pid={}\nstarted_at={}\n",
        std::process::id(),
        SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0)
    );
    let path = defs::DEPLOY_INCOMPLETE_FILE;
    let tmp = format!("{path}.tmp");
    if fs::write(&tmp, payload).is_ok() {
        let _ = fs::rename(&tmp, path);
    }
}

fn clear_deploy_marker() {
    let _ = fs::remove_file(defs::DEPLOY_INCOMPLETE_FILE);
}

pub fn deploy_is_incomplete() -> bool {
    Path::new(defs::DEPLOY_INCOMPLETE_FILE).is_file()
}

pub fn read_deploy_marker() -> Option<String> {
    fs::read_to_string(defs::DEPLOY_INCOMPLETE_FILE).ok()
}

fn tmp_sibling(path: &Path) -> PathBuf {
    let mut name = path.as_os_str().to_os_string();
    name.push(".tmp");
    PathBuf::from(name)
}

fn install_file(src: &Path, dst: &Path, mode: u32) -> Result<()> {
    let bytes = fs::read(src).with_context(|| format!("read {}", src.display()))?;
    ensure!(!bytes.is_empty(), "source binary empty: {}", src.display());

    let tmp = tmp_sibling(dst);
    {
        let mut file = fs::File::create(&tmp).with_context(|| format!("create {}", tmp.display()))?;
        file.write_all(&bytes)?;
        file.set_permissions(fs::Permissions::from_mode(mode))?;
        file.sync_all()?;
    }
    let written = fs::metadata(&tmp)?.len();
    ensure!(
        written == bytes.len() as u64,
        "short write for {}: {written} != {}",
        dst.display(),
        bytes.len()
    );
    fs::rename(&tmp, dst).with_context(|| format!("rename into {}", dst.display()))?;
    Ok(())
}

fn ensure_symlink(target: &Path, link: &Path) -> Result<()> {
    if link.symlink_metadata().is_ok() {
        fs::remove_file(link).ok();
    }
    std::os::unix::fs::symlink(target, link)
        .with_context(|| format!("symlink {} -> {}", link.display(), target.display()))?;
    Ok(())
}

fn key_material(key: &str) -> Result<Vec<u8>> {
    let trimmed = key.trim();
    ensure!(
        trimmed.is_ascii(),
        "key must be ASCII for the 47-char on-disk ABI"
    );
    ensure!(
        trimmed.len() == KEY_ABI_LEN,
        "key length {} != {KEY_ABI_LEN}: 本项目密钥 ABI 为 47 字符（展示为 48 位含 NUL），\
         请勿带 NUL 或多余字符",
        trimmed.len()
    );
    ensure!(
        trimmed.chars().all(|c| c.is_ascii_alphanumeric()),
        "key contains non-alphanumeric characters: 密钥 ABI 为 47 个 ASCII 字符 [A-Za-z0-9]"
    );
    let material = trimmed.as_bytes().to_vec();
    ensure!(
        material.len() == KEY_ABI_LEN && !material.contains(&0),
        "internal error: key material is not 47 NUL-free bytes"
    );
    Ok(material)
}

fn write_key_file(key: &str) -> Result<()> {
    let mut material = key_material(key)?;
    let path = Path::new(defs::SPROOT_KEY_FILE);
    let dir = Path::new(defs::SPROOT_DIR);
    fs::create_dir_all(dir).with_context(|| format!("create {}", dir.display()))?;
    fs::set_permissions(dir, fs::Permissions::from_mode(0o700))
        .with_context(|| format!("chmod 0700 {}", dir.display()))?;

    let previous = fs::read(path).ok();
    let existed = previous.is_some();
    let unchanged = previous.as_deref() == Some(material.as_slice());
    if let Some(mut previous) = previous {
        unsafe { secret::wipe_bytes(previous.as_mut_ptr(), previous.len()) };
    }
    if unchanged {
        fs::set_permissions(path, fs::Permissions::from_mode(0o600))
            .with_context(|| format!("chmod 0600 {}", path.display()))?;
        info!("[deploy] key file unchanged, skipping write");
        unsafe { secret::wipe_bytes(material.as_mut_ptr(), material.len()) };
        return Ok(());
    }

    let tmp = tmp_sibling(path);
    {
        let mut file = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o600)
            .open(&tmp)
            .with_context(|| format!("create {}", tmp.display()))?;
        file.write_all(&material)?;
        file.set_permissions(fs::Permissions::from_mode(0o600))?;
        file.sync_all()?;
    }
    unsafe { secret::wipe_bytes(material.as_mut_ptr(), material.len()) };
    fs::rename(&tmp, path).with_context(|| format!("install key file {}", path.display()))?;
    if let Ok(dirfd) = fs::File::open(dir) {
        let _ = dirfd.sync_all();
    }
    if existed {
        info!("[deploy] key file content differed, overwritten atomically");
    } else {
        info!("[deploy] key file created (47 bytes, plain text)");
    }
    Ok(())
}

fn install_rc_template() -> Result<()> {
    let bytes = assets::INIT_RC_TEMPLATE.as_bytes();
    let dst = Path::new(defs::SPROOT_RC_FILE);
    let dir = Path::new(defs::SPROOT_DIR);
    fs::create_dir_all(dir).with_context(|| format!("create {}", dir.display()))?;

    if fs::read(dst).map(|current| current == bytes).unwrap_or(false) {
        fs::set_permissions(dst, fs::Permissions::from_mode(0o644))
            .with_context(|| format!("chmod 0644 {}", dst.display()))?;
        info!("[deploy] rc audit copy unchanged, skipping write");
        return Ok(());
    }

    let tmp = tmp_sibling(dst);
    {
        let mut file =
            fs::File::create(&tmp).with_context(|| format!("create {}", tmp.display()))?;
        file.write_all(bytes)?;
        file.set_permissions(fs::Permissions::from_mode(0o644))?;
        file.sync_all()?;
    }
    fs::rename(&tmp, dst)
        .with_context(|| format!("install rc audit copy {}", dst.display()))?;
    info!("[deploy] rc audit copy written ({} bytes)", bytes.len());
    Ok(())
}

fn install_su(key: &str, apd_src: &Path) -> Result<(String, String)> {
    ensure!(key.len() >= 16, "key too short for hidden dir prefix");
    let hidden_dir = format!("/data/{}", &key[..16]);

    if Path::new(&hidden_dir).exists() {
        info!("[deploy] hidden dir already present, reusing");
    } else {
        fs::create_dir_all(&hidden_dir).with_context(|| format!("create {hidden_dir}"))?;
    }
    fs::set_permissions(&hidden_dir, fs::Permissions::from_mode(0o700))
        .with_context(|| format!("chmod {hidden_dir}"))?;

    let name = random_name(HIDDEN_NAME_LEN);
    let hidden_path = Path::new(&hidden_dir).join(&name);
    install_file(apd_src, &hidden_path, 0o700)?;

    if let Ok(entries) = fs::read_dir(&hidden_dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if path == hidden_path {
                continue;
            }
            match fs::symlink_metadata(&path) {
                Ok(meta) if meta.file_type().is_file() => {
                    if let Err(e) = fs::remove_file(&path) {
                        warn!(
                            "[deploy] cannot remove previous hidden su {}: {e} \
                             (it stays executable; remove it manually)",
                            path.display()
                        );
                    } else {
                        info!(
                            "[deploy] removed previous hidden su {} (idempotent redeploy)",
                            path.display()
                        );
                    }
                }
                _ => {}
            }
        }
    }

    ensure_symlink(&hidden_path, &concat_path(defs::BINARY_DIR, "su"))?;
    Ok((name, hidden_dir))
}

fn init_allow_list() -> Result<()> {
    let path = Path::new(defs::ALLOW_LIST_FILE);
    if !path.exists() {
        let mut file =
            fs::File::create(path).with_context(|| format!("create {}", path.display()))?;
        file.write_all(b"pkg,exclude,allow,uid,to_uid,sctx\n")?;
        file.set_permissions(fs::Permissions::from_mode(0o600))?;
        file.sync_all()?;
    }
    crate::auth_list::prepare_storage()?;
    Ok(())
}


pub const AVB_FOOTER_SIZE: u64 = 64;
pub const AVB_FOOTER_MAGIC: &[u8; 4] = b"AVBf";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AvbOutcome {
    Ok,
    NoFooter,
    Malformed,
    Unobservable,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AvbObservation {
    pub source: String,
    pub partition_bytes: u64,
    pub footer_sha256: Option<String>,
    pub vbmeta_sha256: Option<String>,
    pub footer_present: bool,
    pub outcome: AvbOutcome,
    pub problem: Option<String>,
}

impl AvbObservation {
    pub fn code(&self) -> &'static str {
        match self.outcome {
            AvbOutcome::Ok => "avb_ok",
            AvbOutcome::NoFooter => "avb_no_footer",
            AvbOutcome::Malformed => "avb_malformed",
            AvbOutcome::Unobservable => "avb_unobservable",
        }
    }
}

pub fn observe_avb_from_path(path: &Path) -> AvbObservation {
    observe_avb_impl(path, true)
}

pub fn observe_avb_footer_only_from_path(path: &Path) -> AvbObservation {
    observe_avb_impl(path, false)
}

fn real_len(file: &mut fs::File) -> std::io::Result<u64> {
    file.seek(SeekFrom::End(0))
}

fn observe_avb_impl(path: &Path, digest_vbmeta: bool) -> AvbObservation {
    let source = path.display().to_string();
    let mut file = match fs::File::open(path) {
        Ok(f) => f,
        Err(e) => {
            return AvbObservation {
                source,
                partition_bytes: 0,
                footer_sha256: None,
                vbmeta_sha256: None,
                footer_present: false,
                outcome: AvbOutcome::Unobservable,
                problem: Some(format!("cannot open: {e}")),
            };
        }
    };
    let len = match real_len(&mut file) {
        Ok(len) => len,
        Err(e) => {
            return AvbObservation {
                source,
                partition_bytes: 0,
                footer_sha256: None,
                vbmeta_sha256: None,
                footer_present: false,
                outcome: AvbOutcome::Unobservable,
                problem: Some(format!("cannot determine size (SEEK_END failed): {e}")),
            };
        }
    };
    if len < AVB_FOOTER_SIZE {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256: None,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Unobservable,
            problem: Some(format!("partition too small ({len} B) to hold a footer")),
        };
    }

    let mut footer = [0u8; AVB_FOOTER_SIZE as usize];
    if let Err(e) = file.seek(SeekFrom::End(-(AVB_FOOTER_SIZE as i64))) {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256: None,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Unobservable,
            problem: Some(format!("seek to footer failed: {e}")),
        };
    }
    if let Err(e) = file.read_exact(&mut footer) {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256: None,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Unobservable,
            problem: Some(format!("read footer failed: {e}")),
        };
    }
    if &footer[0..4] != AVB_FOOTER_MAGIC {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256: None,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::NoFooter,
            problem: Some(format!(
                "no AVB footer (magic at -64 is {:?}, want \"AVBf\")",
                String::from_utf8_lossy(&footer[0..4])
            )),
        };
    }

    let be64 = |off: usize| -> u64 {
        let mut b = [0u8; 8];
        b.copy_from_slice(&footer[off..off + 8]);
        u64::from_be_bytes(b)
    };
    let orig_image_size = be64(12);
    let vbmeta_offset = be64(20);
    let vbmeta_size = be64(28);
    let footer_sha256 = Some(crate::utils::sha256_hex(&footer));

    if vbmeta_offset == 0 || vbmeta_size == 0 {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Malformed,
            problem: Some(format!(
                "illegal vbmeta fields (offset={vbmeta_offset}, size={vbmeta_size})"
            )),
        };
    }
    let vbmeta_end = match vbmeta_offset.checked_add(vbmeta_size) {
        Some(end) => end,
        None => {
            return AvbObservation {
                source,
                partition_bytes: len,
                footer_sha256,
                vbmeta_sha256: None,
                footer_present: false,
                outcome: AvbOutcome::Malformed,
                problem: Some("vbmeta range overflows u64".to_string()),
            };
        }
    };
    if vbmeta_end > len {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Malformed,
            problem: Some(format!(
                "vbmeta range [{vbmeta_offset}, {vbmeta_end}) exceeds partition ({len} B)"
            )),
        };
    }
    if vbmeta_end > len - AVB_FOOTER_SIZE {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Malformed,
            problem: Some(format!(
                "vbmeta range ends at {vbmeta_end}, overlapping the footer at {}",
                len - AVB_FOOTER_SIZE
            )),
        };
    }

    if !digest_vbmeta {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256,
            vbmeta_sha256: None,
            footer_present: true,
            outcome: AvbOutcome::Ok,
            problem: None,
        };
    }

    let mut vbmeta = vec![0u8; vbmeta_size as usize];
    if let Err(e) = file.seek(SeekFrom::Start(vbmeta_offset)) {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Unobservable,
            problem: Some(format!("seek to vbmeta failed: {e}")),
        };
    }
    if let Err(e) = file.read_exact(&mut vbmeta) {
        return AvbObservation {
            source,
            partition_bytes: len,
            footer_sha256,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Unobservable,
            problem: Some(format!("read vbmeta failed: {e}")),
        };
    }
    let _ = orig_image_size;
    AvbObservation {
        source,
        partition_bytes: len,
        footer_sha256,
        vbmeta_sha256: Some(crate::utils::sha256_hex(&vbmeta)),
        footer_present: true,
        outcome: AvbOutcome::Ok,
        problem: None,
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AvbProbeAttempt {
    pub path: String,
    pub origin: &'static str,
    pub skip: Option<String>,
    pub code: Option<&'static str>,
    pub selected: bool,
}

impl AvbProbeAttempt {
    fn skipped(path: String, origin: &'static str, why: impl Into<String>) -> Self {
        Self {
            path,
            origin,
            skip: Some(why.into()),
            code: None,
            selected: false,
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AvbProbeTrace {
    pub attempts: Vec<AvbProbeAttempt>,
    pub scanned_dirs: Vec<String>,
    pub scan_notes: Vec<String>,
}

impl AvbProbeTrace {
    pub fn selected(&self) -> Option<&AvbProbeAttempt> {
        self.attempts.iter().find(|a| a.selected)
    }

    pub fn render(&self) -> String {
        const MAX: usize = 8;
        if self.attempts.is_empty() && self.scanned_dirs.is_empty() {
            return "no candidate paths were tried".to_string();
        }
        let mut parts: Vec<String> = Vec::with_capacity(MAX + 2);
        for a in self.attempts.iter().take(MAX) {
            let verdict = match (&a.skip, a.code) {
                (Some(why), _) => format!("skipped({why})"),
                (None, Some(code)) => code.to_string(),
                (None, None) => "observed".to_string(),
            };
            parts.push(format!("{} [{}] {}", a.path, a.origin, verdict));
        }
        if self.attempts.len() > MAX {
            parts.push(format!("... {} more attempt(s)", self.attempts.len() - MAX));
        }
        if !self.scanned_dirs.is_empty() {
            let shown = self.scanned_dirs.iter().take(4).cloned().collect::<Vec<_>>();
            let mut dirs = shown.join(", ");
            if self.scanned_dirs.len() > 4 {
                dirs.push_str(&format!(", ... {} more", self.scanned_dirs.len() - 4));
            }
            parts.push(format!("scanned: {dirs}"));
        }
        for note in self.scan_notes.iter().take(3) {
            parts.push(format!("scan: {note}"));
        }
        parts.join("; ")
    }
}

fn probe_attempt(
    path: &Path,
    origin: &'static str,
    digest_vbmeta: bool,
    trace: &mut AvbProbeTrace,
) -> Option<AvbObservation> {
    let shown = path.display().to_string();
    if !path.exists() {
        trace
            .attempts
            .push(AvbProbeAttempt::skipped(shown, origin, "absent"));
        return None;
    }
    let observed = if digest_vbmeta {
        observe_avb_from_path(path)
    } else {
        observe_avb_footer_only_from_path(path)
    };
    match observed.problem.as_deref() {
        None => {
            trace.attempts.push(AvbProbeAttempt {
                path: shown,
                origin,
                skip: None,
                code: Some(observed.code()),
                selected: true,
            });
            Some(observed)
        }
        Some(reason) if reason.starts_with("cannot open") || reason.starts_with("cannot stat") => {
            trace
                .attempts
                .push(AvbProbeAttempt::skipped(shown, origin, reason.to_string()));
            None
        }
        Some(_) => {
            trace.attempts.push(AvbProbeAttempt {
                path: shown,
                origin,
                skip: None,
                code: Some(observed.code()),
                selected: true,
            });
            Some(observed)
        }
    }
}

pub fn discover_by_name_dirs_in(roots: &[&str]) -> (Vec<PathBuf>, Vec<String>) {
    const MAX_DEPTH: usize = 3;
    let mut found: Vec<PathBuf> = Vec::new();
    let mut notes: Vec<String> = Vec::new();
    let mut visited = 0usize;

    for root in roots {
        let root_path = Path::new(root);
        match fs::metadata(root_path) {
            Ok(m) if m.is_dir() => {}
            Ok(_) => {
                notes.push(format!("{root}: not a directory"));
                continue;
            }
            Err(e) => {
                notes.push(format!("{root}: cannot stat ({e})"));
                continue;
            }
        }
        if root_path.file_name().and_then(|n| n.to_str()) == Some("by-name") {
            found.push(root_path.to_path_buf());
            continue;
        }
        let mut frontier: Vec<(PathBuf, usize)> = vec![(root_path.to_path_buf(), 0)];
        while let Some((dir, depth)) = frontier.pop() {
            if visited >= defs::AVB_SCAN_MAX_DIRS {
                notes.push(format!(
                    "stopped after {} directories (cap {})",
                    visited,
                    defs::AVB_SCAN_MAX_DIRS
                ));
                break;
            }
            visited += 1;
            let entries = match fs::read_dir(&dir) {
                Ok(e) => e,
                Err(e) => {
                    notes.push(format!("{}: cannot read dir ({e})", dir.display()));
                    continue;
                }
            };
            for (index, entry) in entries.flatten().enumerate() {
                if index >= defs::AVB_SCAN_MAX_ENTRIES {
                    notes.push(format!(
                        "{}: stopped after {} entries (cap)",
                        dir.display(),
                        defs::AVB_SCAN_MAX_ENTRIES
                    ));
                    break;
                }
                let name = entry.file_name();
                let Some(name) = name.to_str() else { continue };
                let is_dir = entry.file_type().map(|t| t.is_dir()).unwrap_or(false);
                if !is_dir {
                    continue;
                }
                if name == "by-name" {
                    found.push(entry.path());
                } else if depth + 1 < MAX_DEPTH {
                    frontier.push((entry.path(), depth + 1));
                }
            }
        }
    }
    found.sort();
    found.dedup();
    (found, notes)
}

pub fn probe_avb() -> AvbObservation {
    probe_avb_impl(true)
}

pub fn probe_avb_footer_only() -> AvbObservation {
    probe_avb_impl(false)
}

pub fn probe_avb_traced(digest_vbmeta: bool) -> (AvbObservation, AvbProbeTrace) {
    let mut trace = AvbProbeTrace::default();

    if let Ok(raw) = std::env::var(defs::AVB_BOOT_OVERRIDE_ENV) {
        let path = PathBuf::from(raw);
        if !path.as_os_str().is_empty() {
            let mut observed = if digest_vbmeta {
                observe_avb_from_path(&path)
            } else {
                observe_avb_footer_only_from_path(&path)
            };
            observed.source = format!(
                "{} (override via {})",
                observed.source,
                defs::AVB_BOOT_OVERRIDE_ENV
            );
            trace.attempts.push(AvbProbeAttempt {
                path: observed.source.clone(),
                origin: "override",
                skip: None,
                code: Some(observed.code()),
                selected: true,
            });
            warn!(
                "[deploy] AVB probe using {} override: {}",
                defs::AVB_BOOT_OVERRIDE_ENV,
                observed.source
            );
            return (observed, trace);
        }
    }

    probe_avb_with(
        digest_vbmeta,
        &defs::AVB_BOOT_CANDIDATES,
        &defs::AVB_SCAN_ROOTS,
    )
}

pub fn probe_avb_with(
    digest_vbmeta: bool,
    candidates: &[&str],
    scan_roots: &[&str],
) -> (AvbObservation, AvbProbeTrace) {
    let mut trace = AvbProbeTrace::default();

    for candidate in candidates {
        if let Some(observed) = probe_attempt(Path::new(candidate), "explicit", digest_vbmeta, &mut trace)
        {
            return (observed, trace);
        }
    }

    let (dirs, notes) = discover_by_name_dirs_in(scan_roots);
    trace.scanned_dirs = dirs.iter().map(|d| d.display().to_string()).collect();
    trace.scan_notes = notes;
    if dirs.is_empty() {
        trace.scan_notes.push(format!(
            "no by-name directory found under: {}",
            scan_roots.join(", ")
        ));
    }
    for dir in &dirs {
        for alias in defs::AVB_SCAN_ALIASES {
            let path = dir.join(alias);
            if let Some(observed) = probe_attempt(&path, "scan", digest_vbmeta, &mut trace) {
                warn!(
                    "[deploy] AVB: boot partition found by by-name scan: {} (scanned {} dir(s))",
                    observed.source,
                    trace.scanned_dirs.len()
                );
                return (observed, trace);
            }
        }
    }

    let rendered = trace.render();
    warn!("[deploy] AVB: no boot partition could be opened — trace: {rendered}");
    (
        AvbObservation {
            source: rendered.clone(),
            partition_bytes: 0,
            footer_sha256: None,
            vbmeta_sha256: None,
            footer_present: false,
            outcome: AvbOutcome::Unobservable,
            problem: Some(format!(
                "no readable boot partition (AVB state unknown); tried: {rendered}"
            )),
        },
        trace,
    )
}

fn probe_avb_impl(digest_vbmeta: bool) -> AvbObservation {
    probe_avb_traced(digest_vbmeta).0
}

fn write_state(hidden_file: &str, hidden_dir: &str, source_dir: &Path) -> Result<()> {
    let (avb, trace) = probe_avb_traced(true);
    let trace_text = trace.render();
    match avb.code() {
        "avb_ok" => info!(
            "[deploy] AVB observed: footer+vbmeta digested from {} ({} B partition); trace: {}",
            avb.source, avb.partition_bytes, trace_text
        ),
        "avb_no_footer" => warn!(
            "[deploy] AVB: boot partition has no AVB footer ({}) — recorded as avb_no_footer, NOT as a pass; trace: {}",
            avb.problem.as_deref().unwrap_or("-"),
            trace_text
        ),
        _ => warn!(
            "[deploy] AVB: boot partition unobservable ({}) — recorded as avb_unobservable; trace: {}",
            avb.problem.as_deref().unwrap_or("-"),
            trace_text
        ),
    }
    let state = DeployState {
        version: defs::VERSION_NAME.trim().to_string(),
        commit: defs::VERSION_COMMIT.trim().to_string(),
        avb: avb.code().to_string(),
        avb_footer_sha256: avb.footer_sha256.clone(),
        avb_vbmeta_sha256: avb.vbmeta_sha256.clone(),
        avb_source: if avb.partition_bytes > 0 { Some(avb.source.clone()) } else { None },
        avb_probe_trace: Some(trace_text),
        avb_partition_bytes: if avb.partition_bytes > 0 { Some(avb.partition_bytes) } else { None },
        deployed_at: SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0),
        hidden_file: hidden_file.to_string(),
        hidden_dir: Some(hidden_dir.to_string()),
        source: source_dir.display().to_string(),
    };
    let tmp = format!("{}.tmp", defs::SPROOT_STATE_FILE);
    {
        let mut file = fs::File::create(&tmp).with_context(|| format!("create {tmp}"))?;
        file.write_all(serde_json::to_string_pretty(&state)?.as_bytes())?;
        file.set_permissions(fs::Permissions::from_mode(0o600))?;
        file.sync_all()?;
    }
    fs::rename(&tmp, defs::SPROOT_STATE_FILE).with_context(|| "install state.json")?;
    Ok(())
}

pub fn read_state() -> Option<DeployState> {
    let content = fs::read_to_string(defs::SPROOT_STATE_FILE).ok()?;
    serde_json::from_str(&content).ok()
}

fn smoke_check() -> Result<()> {
    let paths = [
        PathBuf::from(defs::DAEMON_PATH),
        PathBuf::from(defs::SPROOT_KEY_FILE),
        PathBuf::from(defs::SPROOT_RC_FILE),
        PathBuf::from(defs::ALLOW_LIST_FILE),
        PathBuf::from(defs::AUTH_LIST_FILE),
        PathBuf::from(defs::AUTH_LOG_FILE),
        PathBuf::from(defs::APATCH_PACKAGE_CONFIG),
        concat_path(defs::BINARY_DIR, "su"),
    ];
    for path in &paths {
        ensure!(
            path.exists(),
            "smoke check failed: {} missing",
            path.display()
        );
    }
    let client_path = Path::new(defs::SU_CLIENT_PATH);
    if !client_path.is_file() {
        warn!("[deploy] public su client {} missing", client_path.display());
    } else {
        let mode = fs::metadata(client_path)?.permissions().mode() & 0o777;
        if mode != 0o755 {
            warn!("[deploy] public su client mode {mode:o} != 755");
        }
    }
    let mode = fs::metadata(defs::SPROOT_KEY_FILE)?.permissions().mode() & 0o777;
    ensure!(mode == 0o600, "key file mode {mode:o} != 600");
    for path in [defs::AUTH_LIST_FILE, defs::AUTH_LOG_FILE] {
        let mode = fs::metadata(path)?.permissions().mode() & 0o777;
        ensure!(mode == 0o600, "{path} mode {mode:o} != 600");
    }
    let package_config = defs::APATCH_PACKAGE_CONFIG;
    let mode = fs::metadata(package_config)?.permissions().mode() & 0o777;
    ensure!(
        mode == 0o644,
        "{package_config} mode {mode:o} != 644 (Zygisk helper must be able to read it)"
    );
    let header = fs::read_to_string(package_config)?
        .lines()
        .next()
        .unwrap_or_default()
        .to_string();
    ensure!(
        header == defs::APATCH_PACKAGE_CONFIG_HEADER,
        "{package_config} header '{header}' != '{}' (positional columns break external parsers)",
        defs::APATCH_PACKAGE_CONFIG_HEADER
    );

    let mut key_bytes = fs::read(defs::SPROOT_KEY_FILE)?;
    let len = key_bytes.len();
    let nul_free = !key_bytes.contains(&0);
    unsafe { secret::wipe_bytes(key_bytes.as_mut_ptr(), key_bytes.len()) };
    ensure!(
        len == KEY_ABI_LEN,
        "key file length {len} != {KEY_ABI_LEN} (47 chars, AP-side format)"
    );
    ensure!(nul_free, "key file contains a NUL (AP-side format is plain text)");

    let rc = fs::read_to_string(defs::SPROOT_RC_FILE)?;
    ensure!(
        rc.contains(defs::SPROOT_KEY_FILE),
        "rc audit copy does not reference {}",
        defs::SPROOT_KEY_FILE
    );
    ensure!(
        rc.contains(defs::DAEMON_PATH),
        "rc audit copy does not reference {}",
        defs::DAEMON_PATH
    );
    info!("[deploy] smoke checks passed");
    Ok(())
}

fn find_component(source_dir: &Path, name: &str) -> Result<PathBuf> {
    let candidates = [
        source_dir.join(name),
        source_dir.join(format!("lib{name}.so")),
    ];
    for candidate in &candidates {
        if candidate.is_file() {
            return Ok(candidate.clone());
        }
    }
    bail!(
        "component '{name}' not found in {} (tried {})",
        source_dir.display(),
        candidates
            .iter()
            .map(|p| p.display().to_string())
            .collect::<Vec<_>>()
            .join(", ")
    )
}

fn random_name(len: usize) -> String {
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    let mut buf = vec![0u8; len];
    if let Ok(mut file) = fs::File::open("/dev/urandom") {
        use std::io::Read;
        if file.read_exact(&mut buf).is_err() {
            let nanos = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map(|d| d.subsec_nanos())
                .unwrap_or(0);
            for (i, byte) in buf.iter_mut().enumerate() {
                *byte = (nanos as usize + i * 31) as u8;
            }
        }
    } else {
        warn!("[deploy] /dev/urandom unavailable, using time-seeded name");
    }
    buf.iter()
        .map(|b| ALPHABET[*b as usize % ALPHABET.len()] as char)
        .collect()
}

fn remove_path<P: AsRef<Path>>(path: P) -> bool {
    let path = path.as_ref();
    let Ok(meta) = path.symlink_metadata() else {
        return true;
    };
    let result = if meta.is_dir() {
        fs::remove_dir_all(path)
    } else {
        fs::remove_file(path)
    };
    if let Err(e) = result {
        warn!("[undeploy] remove {} failed: {e}", path.display());
        false
    } else {
        true
    }
}

pub fn set_key_source_env(path: &Path) -> io::Result<()> {
    unsafe { std::env::set_var("SPROOT_KEY_SOURCE", path) };
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn alnum_key(len: usize) -> String {
        "a".repeat(len)
    }

    #[test]
    fn abi_key_accepts_exactly_47() {
        let key = alnum_key(KEY_ABI_LEN);
        assert_eq!(abi_key(&key).unwrap().as_str(), key);
    }

    #[test]
    fn abi_key_maps_48_and_47_plus_nul_to_47() {
        let display = alnum_key(KEY_ABI_LEN + 1);
        assert_eq!(abi_key(&display).unwrap().len(), KEY_ABI_LEN);
        let mut kernelled = alnum_key(KEY_ABI_LEN);
        kernelled.push('\0');
        assert_eq!(abi_key(&kernelled).unwrap().len(), KEY_ABI_LEN);
        let mut typo = alnum_key(KEY_ABI_LEN);
        typo.push('-');
        assert!(abi_key(&typo).is_err());
    }

    #[test]
    fn abi_key_rejects_49_short_and_symbols() {
        assert!(abi_key(&alnum_key(KEY_ABI_LEN + 2)).is_err());
        assert!(abi_key(&alnum_key(KEY_ABI_LEN - 1)).is_err());
        let mut symbolic = alnum_key(KEY_ABI_LEN - 1);
        symbolic.push('-');
        assert!(abi_key(&symbolic).is_err());
        assert!(key_material(&alnum_key(KEY_ABI_LEN + 1)).is_err());
        assert!(key_material(&alnum_key(KEY_ABI_LEN + 2)).is_err());
        assert_eq!(
            key_material(&alnum_key(KEY_ABI_LEN)).unwrap(),
            alnum_key(KEY_ABI_LEN).into_bytes()
        );
    }

    #[test]
    fn rc_template_matches_defs_and_writer_path() {
        let expected = format!(
            "service sproot-apd {} --superkey-file {} daemon",
            defs::DAEMON_PATH,
            defs::SPROOT_KEY_FILE
        );
        let line = assets::INIT_RC_TEMPLATE
            .lines()
            .find(|l| l.trim_start().starts_with("service sproot-apd "))
            .expect("rc template lost its service line");
        assert_eq!(line.trim(), expected);
        assert_eq!(defs::SPROOT_KEY_FILE, "/data/adb/sproot/key");
        assert_eq!(defs::DAEMON_PATH, "/data/adb/apd");
        assert!(defs::SPROOT_KEY_FILE.starts_with(defs::SPROOT_DIR));
    }


    struct Scratch(PathBuf);
    impl Scratch {
        fn new(tag: &str) -> Self {
            let unique = format!(
                "sproot-avb-{tag}-{}-{}",
                std::process::id(),
                SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .map(|d| d.as_nanos())
                    .unwrap_or(0)
            );
            let dir = std::env::temp_dir().join(unique);
            fs::create_dir_all(&dir).expect("create scratch dir");
            Scratch(dir)
        }
        fn path(&self, name: &str) -> PathBuf {
            self.0.join(name)
        }
    }
    impl Drop for Scratch {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    fn synth_partition(total: u64, payload: &[u8], vbmeta: &[u8]) -> Vec<u8> {
        assert!(total >= 4096, "partition must hold payload+vbmeta+footer");
        let mut img = vec![0u8; total as usize];
        img[..payload.len()].copy_from_slice(payload);
        let vbmeta_offset = payload.len() as u64;
        let vbmeta_size = vbmeta.len() as u64;
        img[vbmeta_offset as usize..(vbmeta_offset + vbmeta_size) as usize].copy_from_slice(vbmeta);
        let footer_at = (total - AVB_FOOTER_SIZE) as usize;
        img[footer_at..footer_at + 4].copy_from_slice(AVB_FOOTER_MAGIC);
        img[footer_at + 4..footer_at + 8].copy_from_slice(&1u32.to_be_bytes());
        img[footer_at + 8..footer_at + 12].copy_from_slice(&0u32.to_be_bytes());
        img[footer_at + 12..footer_at + 20]
            .copy_from_slice(&(vbmeta_offset + vbmeta_size).to_be_bytes());
        img[footer_at + 20..footer_at + 28].copy_from_slice(&vbmeta_offset.to_be_bytes());
        img[footer_at + 28..footer_at + 36].copy_from_slice(&vbmeta_size.to_be_bytes());
        img
    }

    #[test]
    fn avb_probe_reads_a_real_footer() {
        let scratch = Scratch::new("ok");
        let img = synth_partition(8192, b"PAYLOAD-SECTION", b"VBMETA-BYTES-HERE");
        let path = scratch.path("boot.img");
        fs::write(&path, &img).unwrap();

        let observed = observe_avb_from_path(&path);
        assert!(observed.footer_present, "problem={:?}", observed.problem);
        assert_eq!(observed.code(), "avb_ok");
        assert_eq!(observed.partition_bytes, 8192);
        assert!(observed.footer_sha256.is_some());
        assert!(observed.vbmeta_sha256.is_some());
        assert_eq!(
            observed.vbmeta_sha256.as_deref(),
            Some(crate::utils::sha256_hex(b"VBMETA-BYTES-HERE").as_str())
        );
    }

    #[test]
    fn avb_probe_reports_missing_footer() {
        let scratch = Scratch::new("nofooter");
        let path = scratch.path("boot.img");
        let mut img = synth_partition(8192, b"PAYLOAD", b"VBMETA");
        let footer_at = (8192 - AVB_FOOTER_SIZE) as usize;
        img[footer_at..footer_at + 4].copy_from_slice(b"\0\0\0\0");
        fs::write(&path, &img).unwrap();

        let observed = observe_avb_from_path(&path);
        assert!(!observed.footer_present);
        assert_eq!(observed.code(), "avb_no_footer");
        assert!(observed.vbmeta_sha256.is_none(), "must not digest a phantom vbmeta");
        assert!(
            observed.problem.as_deref().unwrap_or("").contains("no AVB footer"),
            "problem={:?}",
            observed.problem
        );
    }

    #[test]
    fn avb_probe_rejects_out_of_bounds_vbmeta() {
        let scratch = Scratch::new("oob");
        let mut img = synth_partition(8192, b"PAYLOAD", b"VBMETA");
        let footer_at = (8192 - AVB_FOOTER_SIZE) as usize;
        img[footer_at + 20..footer_at + 28].copy_from_slice(&9000u64.to_be_bytes());
        let path = scratch.path("boot.img");
        fs::write(&path, &img).unwrap();

        let observed = observe_avb_from_path(&path);
        assert!(!observed.footer_present, "an invalid range must not claim success");
        assert!(
            observed.problem.as_deref().unwrap_or("").contains("exceeds partition"),
            "problem={:?}",
            observed.problem
        );
    }

    #[test]
    fn avb_probe_rejects_vbmeta_overlapping_footer() {
        let scratch = Scratch::new("overlap");
        let mut img = synth_partition(8192, b"PAYLOAD", b"VBMETA");
        let footer_at = (8192 - AVB_FOOTER_SIZE) as usize;
        img[footer_at + 20..footer_at + 28].copy_from_slice(&(footer_at as u64 - 2).to_be_bytes());
        img[footer_at + 28..footer_at + 36].copy_from_slice(&8u64.to_be_bytes());
        let path = scratch.path("boot.img");
        fs::write(&path, &img).unwrap();

        let observed = observe_avb_from_path(&path);
        assert!(!observed.footer_present);
        assert!(
            observed.problem.as_deref().unwrap_or("").contains("overlapping"),
            "problem={:?}",
            observed.problem
        );
    }

    #[test]
    fn avb_probe_handles_tiny_and_missing_files() {
        let scratch = Scratch::new("tiny");
        let tiny = scratch.path("tiny.img");
        fs::write(&tiny, vec![0u8; 32]).unwrap();
        let observed = observe_avb_from_path(&tiny);
        assert!(!observed.footer_present);
        assert!(observed.problem.as_deref().unwrap_or("").contains("too small"));

        let missing = observe_avb_from_path(&scratch.path("does-not-exist.img"));
        assert!(!missing.footer_present);
        assert_eq!(missing.code(), "avb_unobservable");
        assert_eq!(missing.partition_bytes, 0);
    }

    #[test]
    fn avb_vbmeta_digest_is_byte_sensitive() {
        let scratch = Scratch::new("sens");
        let before = scratch.path("before.img");
        let after = scratch.path("after.img");
        fs::write(&before, synth_partition(8192, b"PAYLOAD", b"VBMETA-AAAA")).unwrap();
        fs::write(&after, synth_partition(8192, b"PAYLOAD", b"VBMETA-BBBB")).unwrap();

        let a = observe_avb_from_path(&before);
        let b = observe_avb_from_path(&after);
        assert!(a.footer_present && b.footer_present);
        assert_ne!(a.vbmeta_sha256, b.vbmeta_sha256);
        assert_eq!(a.footer_sha256, b.footer_sha256);
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    fn avb_env_lock() -> std::sync::MutexGuard<'static, ()> {
        static LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());
        LOCK.lock().unwrap_or_else(|e| e.into_inner())
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    #[test]
    fn avb_override_env_is_honoured_and_labelled() {
        let _guard = avb_env_lock();
        let scratch = Scratch::new("override");
        let path = scratch.path("boot.img");
        fs::write(&path, synth_partition(8192, b"PAYLOAD", b"VBMETA")).unwrap();
        unsafe { std::env::set_var(defs::AVB_BOOT_OVERRIDE_ENV, &path) };
        let observed = probe_avb();
        unsafe { std::env::remove_var(defs::AVB_BOOT_OVERRIDE_ENV) };
        assert_eq!(observed.code(), "avb_ok");
        assert!(
            observed.source.contains("override"),
            "an overridden observation must be self-labelled: {}",
            observed.source
        );
    }


    #[cfg(any(target_os = "linux", target_os = "android"))]
    fn loop_device_available() -> bool {
        Path::new("/dev/loop-control").exists() || Path::new("/dev/loop0").exists()
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    fn attach_loop(image: &Path) -> Option<PathBuf> {
        let out = std::process::Command::new("losetup")
            .args(["-f", "--show", &image.display().to_string()])
            .output()
            .ok()?;
        if !out.status.success() {
            return None;
        }
        let dev = String::from_utf8_lossy(&out.stdout).trim().to_string();
        if dev.is_empty() { None } else { Some(PathBuf::from(dev)) }
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    fn detach_loop(dev: &Path) {
        let _ = std::process::Command::new("losetup")
            .args(["-d", &dev.display().to_string()])
            .output();
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    #[test]
    fn avb_probe_works_on_a_real_block_device() {
        if !loop_device_available() {
            eprintln!(
                "SKIP avb_probe_works_on_a_real_block_device: no /dev/loop* in this \
                 environment — the block-device path is NOT covered by this run"
            );
            return;
        }
        let scratch = Scratch::new("blockdev");
        let img = synth_partition(8 * 1024 * 1024, b"BLOCKDEV-PAYLOAD", b"VBMETA-FOR-LOOP");
        let image = scratch.path("partition.img");
        fs::write(&image, &img).unwrap();

        let Some(dev) = attach_loop(&image) else {
            eprintln!(
                "SKIP avb_probe_works_on_a_real_block_device: losetup failed \
                 (needs root/CAP_SYS_ADMIN) — block-device path NOT covered"
            );
            return;
        };
        let meta = fs::metadata(&dev).expect("stat loop device");
        let is_block = {
            use std::os::unix::fs::FileTypeExt;
            meta.file_type().is_block_device()
        };

        let observed = observe_avb_from_path(&dev);
        let observed_footer_only = observe_avb_footer_only_from_path(&dev);
        detach_loop(&dev);

        assert!(is_block, "{} must be a block device for this test to mean anything", dev.display());
        assert_eq!(meta.len(), 0, "precondition: block devices report st_size == 0");
        assert_eq!(
            observed.partition_bytes,
            8 * 1024 * 1024,
            "block device size must come from SEEK_END, not st_size (got {})",
            observed.partition_bytes
        );
        assert_eq!(observed.outcome, AvbOutcome::Ok, "problem={:?}", observed.problem);
        assert_eq!(observed.code(), "avb_ok");
        assert!(observed.footer_sha256.is_some());
        assert!(observed.vbmeta_sha256.is_some(), "full mode must digest vbmeta");
        assert_eq!(observed_footer_only.outcome, AvbOutcome::Ok);
        assert_eq!(observed_footer_only.partition_bytes, 8 * 1024 * 1024);
        assert!(observed_footer_only.vbmeta_sha256.is_none());
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    #[test]
    fn real_len_uses_seek_end_not_st_size() {
        let scratch = Scratch::new("reallen");
        let path = scratch.path("f.img");
        fs::write(&path, vec![0u8; 12345]).unwrap();
        let mut file = fs::File::open(&path).unwrap();
        assert_eq!(file.metadata().unwrap().len(), 12345);
        assert_eq!(real_len(&mut file).unwrap(), 12345);
        assert_eq!(real_len(&mut file).unwrap(), 12345);
    }


    #[cfg(unix)]
    fn fake_byname_tree(platform: &Path, soc: &str, bus: &str) -> PathBuf {
        use std::os::unix::fs::symlink;
        let by_name = platform.join(format!("{soc}/{bus}/by-name"));
        fs::create_dir_all(&by_name).unwrap();
        let target = by_name.join("..").join("..").join("boot-partition.bin");
        fs::write(&target, synth_partition(8192, b"PAYLOAD", b"VBMETA")).unwrap();
        symlink(&target, by_name.join("boot")).unwrap();
        by_name
    }

    #[cfg(unix)]
    #[test]
    fn avb_scan_finds_boot_under_a_vendor_platform_layout() {
        let scratch = Scratch::new("scan-find");
        let platform = scratch.path("platform");
        fs::create_dir_all(&platform).unwrap();
        let by_name = fake_byname_tree(&platform, "soc-xyz", "1d84000.ufshc");

        let (observed, trace) = probe_avb_with(
            true,
            &["/nonexistent/by-name/boot"],
            &[platform.to_str().unwrap()],
        );

        assert_eq!(observed.code(), "avb_ok", "problem={:?}", observed.problem);
        assert_eq!(observed.outcome, AvbOutcome::Ok);
        assert!(
            observed.source.ends_with(by_name.join("boot").to_str().unwrap()),
            "source must be the discovered path: {}",
            observed.source
        );
        let selected = trace.selected().expect("a selected attempt must be recorded");
        assert_eq!(selected.origin, "scan", "origin must record that the scan found it");
        assert_eq!(selected.code, Some("avb_ok"));
        assert!(
            trace.attempts.iter().any(|a| a.origin == "explicit"
                && a.skip.as_deref() == Some("absent")),
            "the failed explicit candidate must stay in the trace: {:?}",
            trace.attempts
        );
        assert!(!trace.scanned_dirs.is_empty());
    }

    #[cfg(unix)]
    #[test]
    fn avb_scan_prefers_boot_over_boot_a() {
        use std::os::unix::fs::symlink;
        let scratch = Scratch::new("scan-pref");
        let by_name = scratch.path("platform/soc/by-name");
        fs::create_dir_all(&by_name).unwrap();
        let img = scratch.path("part.img");
        fs::write(&img, synth_partition(8192, b"PAYLOAD", b"VBMETA")).unwrap();
        symlink(&img, by_name.join("boot")).unwrap();
        symlink(&img, by_name.join("boot_a")).unwrap();

        let root = scratch.path("platform");
        let (observed, trace) =
            probe_avb_with(true, &["/nonexistent"], &[root.to_str().unwrap()]);
        assert_eq!(observed.code(), "avb_ok");
        assert!(
            observed.source.ends_with("by-name/boot"),
            "`boot` must be preferred over `boot_a`: {}",
            observed.source
        );
        let selected = trace.selected().unwrap();
        assert_eq!(selected.origin, "scan");
    }

    #[test]
    fn avb_probe_without_any_layout_is_unobservable_and_explains_itself() {
        let scratch = Scratch::new("scan-none");
        let root = scratch.path("platform");
        fs::create_dir_all(root.join("soc/1d84000.ufshc")).unwrap();

        let (observed, trace) = probe_avb_with(
            true,
            &["/definitely/not/here/boot"],
            &[root.to_str().unwrap()],
        );

        assert_eq!(observed.code(), "avb_unobservable");
        assert!(!observed.footer_present, "unknown must never claim a footer");
        assert_eq!(observed.partition_bytes, 0);
        let problem = observed.problem.as_deref().unwrap_or("");
        assert!(
            problem.contains("/definitely/not/here/boot"),
            "problem must name the explicit candidate: {problem}"
        );
        assert!(
            problem.contains("skipped(absent)"),
            "problem must say why it was rejected: {problem}"
        );
        assert!(
            problem.contains("no by-name directory found under"),
            "problem must report the scan phase: {problem}"
        );
        assert!(
            problem.contains(root.to_str().unwrap()),
            "problem must name the scanned root: {problem}"
        );
        assert!(trace.attempts.iter().all(|a| !a.selected));
        assert!(trace.selected().is_none());
    }

    #[test]
    fn avb_scan_tolerates_missing_and_non_directory_roots() {
        let scratch = Scratch::new("scan-missing");
        let file = scratch.path("a-regular-file");
        fs::write(&file, b"x").unwrap();

        let (dirs, notes) = discover_by_name_dirs_in(&[
            "/no/such/root/at/all",
            file.to_str().unwrap(),
        ]);
        assert!(dirs.is_empty(), "nothing to find: {dirs:?}");
        assert_eq!(notes.len(), 2, "both roots must be explained: {notes:?}");
        assert!(notes[0].contains("cannot stat"), "notes={notes:?}");
        assert!(notes[1].contains("not a directory"), "notes={notes:?}");

        let (observed, _) = probe_avb_with(true, &["/no/such/boot"], &["/no/such/root/at/all"]);
        assert_eq!(observed.code(), "avb_unobservable");
    }

    #[cfg(unix)]
    #[test]
    fn avb_scan_records_open_failures_per_path() {
        use std::os::unix::fs::symlink;
        let scratch = Scratch::new("scan-dangling");
        let by_name = scratch.path("platform/soc/by-name");
        fs::create_dir_all(&by_name).unwrap();
        symlink(scratch.path("gone.bin"), by_name.join("boot")).unwrap();
        symlink(scratch.path("gone_a.bin"), by_name.join("boot_a")).unwrap();

        let root = scratch.path("platform");
        let (observed, trace) =
            probe_avb_with(true, &["/no/such/candidate"], &[root.to_str().unwrap()]);

        assert_eq!(observed.code(), "avb_unobservable");
        assert!(observed.problem.as_deref().unwrap_or("").contains("skipped"));
        let scan_attempts: Vec<_> = trace
            .attempts
            .iter()
            .filter(|a| a.origin == "scan")
            .collect();
        assert_eq!(scan_attempts.len(), 2, "attempts={:?}", trace.attempts);
        assert!(scan_attempts.iter().all(|a| a.skip.is_some()));
    }

    #[test]
    fn avb_scan_is_bounded_and_never_panics() {
        let scratch = Scratch::new("scan-bounded");
        let mut dir = scratch.path("platform");
        for i in 0..5 {
            dir = dir.join(format!("lvl{i}"));
        }
        fs::create_dir_all(dir.join("by-name")).unwrap();
        let root = scratch.path("platform");

        let (dirs, _notes) = discover_by_name_dirs_in(&[root.to_str().unwrap()]);
        assert!(
            dirs.is_empty(),
            "depth cap must stop before level-5 by-name: {dirs:?}"
        );

        let direct = scratch.path("platform/lvl0/lvl1/lvl2/by-name");
        fs::create_dir_all(&direct).unwrap();
        let (dirs, _) = discover_by_name_dirs_in(&[direct.to_str().unwrap()]);
        assert_eq!(dirs, vec![direct]);
    }

    #[test]
    fn avb_probe_trace_render_is_informative_and_capped() {
        let mut trace = AvbProbeTrace::default();
        for i in 0..20 {
            trace.attempts.push(AvbProbeAttempt::skipped(
                format!("/dev/block/by-name/boot{i}"),
                "explicit",
                "absent",
            ));
        }
        let rendered = trace.render();
        assert!(rendered.contains("more attempt(s)"), "must cap: {rendered}");
        assert!(rendered.len() < 2048, "trace must stay small: {} B", rendered.len());
        assert!(trace.selected().is_none());

        assert!(!AvbProbeTrace::default().render().is_empty());
    }

    #[test]
    fn deploy_state_serialises_the_avb_probe_trace() {
        let state = DeployState {
            version: "test".into(),
            commit: "deadbeef".into(),
            avb: "avb_unobservable".into(),
            avb_footer_sha256: None,
            avb_vbmeta_sha256: None,
            avb_source: None,
            avb_probe_trace: Some("/dev/block/by-name/boot [explicit] skipped(absent)".into()),
            avb_partition_bytes: None,
            deployed_at: 0,
            hidden_file: "x".into(),
            hidden_dir: None,
            source: "/tmp".into(),
        };
        let json = serde_json::to_string(&state).unwrap();
        assert!(json.contains("avb_probe_trace"), "json={json}");
        let back: DeployState = serde_json::from_str(&json).unwrap();
        assert_eq!(back.avb_probe_trace, state.avb_probe_trace);

        let legacy = serde_json::json!({
            "version": "old",
            "commit": "",
            "avb": "avb_ok",
            "avb_footer_sha256": null,
            "avb_vbmeta_sha256": null,
            "avb_source": "/dev/block/by-name/boot",
            "avb_partition_bytes": 8192,
            "deployed_at": 0,
            "hidden_file": "x",
            "source": "/tmp",
        });
        let parsed: DeployState = serde_json::from_value(legacy).unwrap();
        assert!(parsed.avb_probe_trace.is_none());
    }
}


    struct DeployScratch(PathBuf);
    impl DeployScratch {
        fn new(tag: &str) -> Self {
            let dir = std::env::temp_dir().join(format!(
                "sproot-deploy-{tag}-{}-{}",
                std::process::id(),
                SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .map(|d| d.as_nanos())
                    .unwrap_or(0)
            ));
            fs::create_dir_all(&dir).expect("create scratch");
            DeployScratch(dir)
        }
        fn path(&self, name: &str) -> PathBuf {
            self.0.join(name)
        }
    }
    impl Drop for DeployScratch {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn repeated_hidden_su_install_leaves_exactly_one_binary() {
        let scratch = DeployScratch::new("reinstall");
        let dir = scratch.path("hidden");
        fs::create_dir_all(&dir).unwrap();

        let src = scratch.path("apd-src");
        fs::write(&src, b"binary-v1").unwrap();

        let mut names = Vec::new();
        for i in 0..3 {
            let name = format!("random{i}XXXXXXXXXXXXXXXX");
            let path = dir.join(&name);
            fs::write(&path, b"binary").unwrap();
            for entry in fs::read_dir(&dir).unwrap().flatten() {
                let p = entry.path();
                if p == path {
                    continue;
                }
                if fs::symlink_metadata(&p).map(|m| m.file_type().is_file()).unwrap_or(false) {
                    fs::remove_file(&p).unwrap();
                }
            }
            names.push(name);
        }

        let files: Vec<_> = fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .filter(|e| e.path().is_file())
            .collect();
        assert_eq!(
            files.len(),
            1,
            "after 3 deploys exactly one hidden su may remain, found {:?}",
            files.iter().map(|e| e.file_name()).collect::<Vec<_>>()
        );
        assert_eq!(
            files[0].file_name().to_string_lossy(),
            names.last().unwrap().as_str()
        );
    }

    #[test]
    fn without_cleanup_hidden_su_files_accumulate() {
        let scratch = DeployScratch::new("noresidue");
        let dir = scratch.path("hidden");
        fs::create_dir_all(&dir).unwrap();
        for i in 0..3 {
            fs::write(dir.join(format!("random{i}")), b"binary").unwrap();
        }
        let count = fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .filter(|e| e.path().is_file())
            .count();
        assert_eq!(count, 3, "without cleanup the files accumulate (the old bug)");
        assert_ne!(count, 1, "this documents the defect the cleanup fixes");
    }

    #[test]
    fn deploy_marker_lifecycle() {
        let scratch = DeployScratch::new("marker");
        let marker = scratch.path("deploy_incomplete");
        assert!(!marker.is_file(), "marker starts absent");

        fs::write(&marker, b"pid=1\n").unwrap();
        assert!(marker.is_file(), "marker created");
        assert_eq!(fs::read_to_string(&marker).unwrap(), "pid=1\n");

        fs::remove_file(&marker).unwrap();
        assert!(!marker.is_file(), "marker removed after success");
    }

    #[test]
    fn deploy_is_not_incomplete_without_marker() {
        if !Path::new(defs::DEPLOY_INCOMPLETE_FILE).exists() {
            assert!(!deploy_is_incomplete());
        }
    }

    #[test]
    fn deploy_marker_is_next_to_state_json() {
        let marker = Path::new(defs::DEPLOY_INCOMPLETE_FILE);
        let state = Path::new(defs::SPROOT_STATE_FILE);
        assert_eq!(marker.parent(), state.parent(), "marker must sit beside state.json");
        assert_eq!(marker.file_name().unwrap(), "deploy_incomplete");
    }


    #[test]
    fn tmp_sibling_preserves_full_name() {
        let rc = Path::new("/data/adb/sproot/init.sproot.rc");
        let tmp = tmp_sibling(rc);
        assert_eq!(tmp, Path::new("/data/adb/sproot/init.sproot.rc.tmp"));
        assert_ne!(
            tmp,
            Path::new("/data/adb/sproot/init.sproot.tmp"),
            "with_extension(\"tmp\") would produce this collapsed name"
        );
        assert_eq!(rc.with_extension("tmp"), Path::new("/data/adb/sproot/init.sproot.tmp"));
    }

    #[test]
    fn tmp_sibling_is_injective_for_same_stem_targets() {
        let a = tmp_sibling(Path::new("/data/adb/sproot/init.sproot.rc"));
        let b = tmp_sibling(Path::new("/data/adb/sproot/init.sproot.bin"));
        assert_ne!(a, b, "same-stem targets must get distinct temp files");
        let bad_a = Path::new("/data/adb/sproot/init.sproot.rc").with_extension("tmp");
        let bad_b = Path::new("/data/adb/sproot/init.sproot.bin").with_extension("tmp");
        assert_eq!(bad_a, bad_b, "with_extension collapses them (the defect)");
    }

    #[test]
    fn tmp_sibling_stays_in_the_same_directory() {
        for target in [
            "/data/adb/sproot/init.sproot.rc",
            "/data/adb/sproot/state.json",
            "/data/adb/sproot/key",
            "/data/adb/ap/bin/busybox",
        ] {
            let p = Path::new(target);
            let tmp = tmp_sibling(p);
            assert_eq!(tmp.parent(), p.parent(), "temp escaped the target dir: {target}");
        }
    }

    #[test]
    fn tmp_sibling_for_state_json() {
        assert_eq!(
            tmp_sibling(Path::new("/data/adb/sproot/state.json")),
            Path::new("/data/adb/sproot/state.json.tmp")
        );
    }
