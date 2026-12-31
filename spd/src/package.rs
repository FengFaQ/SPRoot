
use std::{
    fs::{File, OpenOptions},
    io::{self, BufRead},
    os::fd::AsRawFd,
    os::unix::fs::PermissionsExt,
    path::Path,
    thread,
    time::Duration,
};

use log::{info, warn};
use serde::{Deserialize, Serialize};

use crate::defs;

#[derive(Deserialize, Serialize, Clone, Debug)]
pub struct PackageConfig {
    pub pkg: String,
    pub exclude: i32,
    pub allow: i32,
    pub uid: i32,
    pub to_uid: i32,
    pub sctx: String,
}

pub struct PackageConfigRead {
    pub configs: Vec<PackageConfig>,
    pub valid: bool,
}

fn strip_bom(s: &str) -> &str {
    s.trim_start_matches('\u{FEFF}')
}

const HEADER: [&str; 6] = ["pkg", "exclude", "allow", "uid", "to_uid", "sctx"];

fn is_header_record(record: &csv::StringRecord) -> bool {
    if record.len() != HEADER.len() {
        return false;
    }
    record.iter().enumerate().all(|(i, field)| {
        let field = field.trim();
        let field = if i == 0 { strip_bom(field) } else { field };
        field == HEADER[i]
    })
}

fn is_blank_record(record: &csv::StringRecord) -> bool {
    record.iter().all(|f| f.trim().is_empty())
}

pub fn read_package_config_at(path: &str) -> PackageConfigRead {
    let file = match File::open(path) {
        Ok(file) => file,
        Err(e) if e.kind() == io::ErrorKind::NotFound => {
            return PackageConfigRead {
                configs: Vec::new(),
                valid: true,
            };
        }
        Err(e) => {
            warn!("Error opening package config {}: {}", path, e);
            return PackageConfigRead {
                configs: Vec::new(),
                valid: false,
            };
        }
    };

    let mut reader = csv::ReaderBuilder::new()
        .has_headers(false)
        .trim(csv::Trim::All)
        .flexible(true)
        .from_reader(file);
    let mut package_configs = Vec::new();
    for record in reader.records() {
        let record = match record {
            Ok(record) => record,
            Err(e) => {
                warn!("Error reading CSV record: {}", e);
                return PackageConfigRead { configs: Vec::new(), valid: false };
            }
        };
        if is_blank_record(&record) || is_header_record(&record) {
            continue;
        }
        match record.deserialize::<PackageConfig>(None) {
            Ok(mut config) => {
                if config.pkg.starts_with('\u{FEFF}') {
                    config.pkg = strip_bom(&config.pkg).to_owned();
                }
                package_configs.push(config);
            }
            Err(e) => {
                warn!("Error deserializing record: {}", e);
                return PackageConfigRead { configs: Vec::new(), valid: false };
            }
        }
    }
    PackageConfigRead { configs: package_configs, valid: true }
}

pub fn read_ap_package_config_validated() -> PackageConfigRead {
    let max_retry = 3;
    for attempt in 0..max_retry {
        let result = read_package_config_at(defs::ALLOW_LIST_FILE);
        if result.valid {
            return result;
        }
        if attempt + 1 < max_retry {
            thread::sleep(Duration::from_millis(20));
        }
    }
    PackageConfigRead {
        configs: Vec::new(),
        valid: false,
    }
}

#[allow(dead_code)]
pub fn read_ap_package_config() -> Vec<PackageConfig> {
    read_ap_package_config_validated().configs
}

#[allow(dead_code)]
pub fn write_ap_package_config(package_configs: &[PackageConfig]) -> io::Result<()> {
    let max_retry = 5;
    for _ in 0..max_retry {
        let temp_path = defs::ALLOW_LIST_TMP_FILE;
        let file = match File::create(temp_path) {
            Ok(file) => file,
            Err(e) => {
                warn!("Error creating allow_list.tmp: {}", e);
                thread::sleep(Duration::from_secs(1));
                continue;
            }
        };
        let _ = file.set_permissions(std::fs::Permissions::from_mode(0o600));

        let mut writer = csv::WriterBuilder::new()
            .has_headers(false)
            .from_writer(file);
        let mut success = true;

        if let Err(e) = writer.write_record(HEADER) {
            warn!("Error serializing header: {}", e);
            success = false;
        }

        if success {
            for config in package_configs {
                if let Err(e) = writer.serialize(config) {
                    warn!("Error serializing record: {}", e);
                    success = false;
                    break;
                }
            }
        }

        if success && let Err(e) = writer.flush() {
            warn!("Error flushing writer: {}", e);
            success = false;
        }

        if success && let Err(e) = writer.get_ref().sync_all() {
            warn!("Error syncing allow_list.tmp: {}", e);
            success = false;
        }
        drop(writer);

        if !success {
            thread::sleep(Duration::from_secs(1));
            continue;
        }

        if let Err(e) = std::fs::rename(temp_path, defs::ALLOW_LIST_FILE) {
            warn!("Error renaming allow_list.tmp: {}", e);
            thread::sleep(Duration::from_secs(1));
            continue;
        }
        return Ok(());
    }
    Err(io::Error::other("Failed after max retries"))
}

pub struct ConfigLock {
    _file: Option<File>,
}

impl ConfigLock {
    pub fn acquire() -> ConfigLock {
        let file = match OpenOptions::new()
            .create(true)
            .truncate(false)
            .read(true)
            .write(true)
            .open(defs::ALLOW_LIST_LOCK_FILE)
        {
            Ok(file) => file,
            Err(e) => {
                warn!("Failed to open allow_list lock, proceeding unlocked: {}", e);
                return ConfigLock { _file: None };
            }
        };
        if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX) } != 0 {
            warn!(
                "Failed to acquire allow_list lock, proceeding unlocked: {}",
                io::Error::last_os_error()
            );
            return ConfigLock { _file: None };
        }
        ConfigLock { _file: Some(file) }
    }
}

impl Drop for ConfigLock {
    fn drop(&mut self) {
        if let Some(file) = &self._file {
            unsafe {
                libc::flock(file.as_raw_fd(), libc::LOCK_UN);
            }
        }
    }
}

pub fn read_system_packages() -> Option<Vec<(String, i32)>> {
    let lines = read_lines("/data/system/packages.list").ok()?;
    let mut packages = Vec::new();
    for line in lines.flatten() {
        let mut fields = line.split_whitespace();
        let (Some(pkg), Some(uid)) = (fields.next(), fields.next()) else {
            continue;
        };
        let Ok(uid) = uid.parse::<i32>() else {
            continue;
        };
        if uid >= 0 {
            packages.push((pkg.to_string(), uid));
        }
    }
    if packages.is_empty() {
        None
    } else {
        Some(packages)
    }
}

fn read_lines<P>(filename: P) -> io::Result<io::Lines<io::BufReader<File>>>
where
    P: AsRef<Path>,
{
    File::open(filename).map(|file| io::BufReader::new(file).lines())
}

#[allow(dead_code)]
pub fn synchronize_package_uid_locked() -> io::Result<()> {
    info!("[synchronize_package_uid] Start synchronizing allow list with system packages...");

    let max_retry = 5;
    for _ in 0..max_retry {
        match read_lines("/data/system/packages.list") {
            Ok(lines) => {
                #[allow(clippy::lines_filter_map_ok)]
                let lines: Vec<_> = lines.filter_map(|line| line.ok()).collect();

                let system_packages: Vec<String> = lines
                    .iter()
                    .filter_map(|line| line.split_whitespace().next())
                    .map(|pkg| pkg.to_string())
                    .collect();

                if system_packages.is_empty() {
                    warn!(
                        "[synchronize_package_uid] packages.list has no parsable entries, aborting sync"
                    );
                    return Err(io::Error::other("packages.list is empty"));
                }

                let read = read_ap_package_config_validated();
                if !read.valid {
                    warn!("[synchronize_package_uid] allow_list unreadable, skipping sync");
                    return Err(io::Error::other("allow_list is unreadable"));
                }
                let mut package_configs = read.configs;

                let original_len = package_configs.len();
                package_configs.retain(|config| system_packages.contains(&config.pkg));
                let removed_count = original_len - package_configs.len();

                if removed_count > 0 {
                    info!(
                        "Removed {} uninstalled package configurations",
                        removed_count
                    );
                }

                let mut updated = false;

                for line in &lines {
                    let words: Vec<&str> = line.split_whitespace().collect();
                    if words.len() >= 2 {
                        let pkg_name = words[0];
                        if let Ok(uid) = words[1].parse::<i32>() {
                            for config in package_configs
                                .iter_mut()
                                .filter(|config| config.pkg == pkg_name)
                            {
                                if config.uid % 100000 != uid % 100000 {
                                    let new_uid = config.uid / 100000 * 100000 + uid % 100000;
                                    info!(
                                        "Updating uid for package {}: {} -> {}",
                                        pkg_name, config.uid, new_uid
                                    );
                                    config.uid = new_uid;
                                    updated = true;
                                }
                            }
                        } else {
                            warn!("Error parsing uid: {}", words[1]);
                        }
                    }
                }

                if updated || removed_count > 0 {
                    write_ap_package_config(&package_configs)?;
                }
                return Ok(());
            }
            Err(e) => {
                warn!("Error reading packages.list: {}", e);
                thread::sleep(Duration::from_secs(1));
            }
        }
    }
    Err(io::Error::other("Failed after max retries"))
}

#[allow(dead_code)]
pub fn synchronize_package_uid() -> io::Result<()> {
    let _lock = ConfigLock::acquire();
    synchronize_package_uid_locked()
}

