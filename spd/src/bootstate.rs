
use std::{fs, io::Write, path::Path};

use log::{info, warn};

use crate::defs;

const BOOT_COUNT_THRESHOLD: u32 = 2;

fn read_count() -> u32 {
    fs::read_to_string(defs::SPROOT_BOOT_COUNT_FILE)
        .ok()
        .and_then(|s| s.trim().parse::<u32>().ok())
        .unwrap_or(0)
}

fn write_count(count: u32) {
    let _ = fs::create_dir_all(defs::SPROOT_DIR);
    if let Ok(mut file) = fs::File::create(defs::SPROOT_BOOT_COUNT_FILE) {
        let _ = writeln!(file, "{count}");
        let _ = file.sync_all();
    }
}

pub fn boot_id_path() -> &'static str {
    "/data/adb/sproot/boot_id"
}

pub fn current_boot_id() -> String {
    fs::read_to_string("/proc/sys/kernel/random/boot_id")
        .unwrap_or_default()
        .trim()
        .to_string()
}

pub fn post_fs_data_ran_this_boot() -> bool {
    let boot_id = current_boot_id();
    if boot_id.is_empty() {
        return false;
    }
    fs::read_to_string(boot_id_path())
        .map(|s| s.trim() == boot_id)
        .unwrap_or(false)
}

pub fn mark_post_fs_data_ran_this_boot() {
    let boot_id = current_boot_id();
    if boot_id.is_empty() {
        return;
    }
    let _ = fs::create_dir_all(defs::SPROOT_DIR);
    let _ = fs::write(boot_id_path(), &boot_id);
}

pub fn post_fs_data_start() -> u32 {
    const BOOT_ID_FILE: &str = "/data/adb/sproot/boot_id";
    let boot_id = current_boot_id();
    if !boot_id.is_empty()
        && fs::read_to_string(BOOT_ID_FILE).map(|s| s.trim() == boot_id).unwrap_or(false)
    {
        let count = read_count();
        info!("[bootstate] post-fs-data already recorded for this boot (count={count})");
        return count;
    }
    let count = read_count().saturating_add(1);
    write_count(count);
    mark_post_fs_data_ran_this_boot();
    info!("[bootstate] boot attempt #{count}");

    if count >= BOOT_COUNT_THRESHOLD
        && crate::utils::getprop("sys.boot_completed").as_deref() != Some("1")
    {
        warn!(
            "[bootstate] {count} consecutive boots without boot-completed; forcing safe mode"
        );
        force_safe_mode();
    }
    count
}

pub fn boot_completed() {
    let _ = fs::remove_file(defs::SPROOT_BOOT_COUNT_FILE);
    if fs::remove_file(defs::SPROOT_SAFEMODE_FILE).is_ok() {
        info!("[bootstate] boot completed, automatic safe-mode marker cleared (module disable flags kept)");
    }
    info!("[bootstate] boot completed, counter cleared");
}

pub fn force_safe_mode() {
    let _ = fs::create_dir_all(defs::SPROOT_DIR);
    let _ = fs::File::create(defs::SPROOT_SAFEMODE_FILE);
    if let Err(e) = crate::module::disable_all_modules() {
        warn!("[bootstate] disable all modules failed: {e}");
    }
}

pub fn safe_mode_file_present() -> bool {
    Path::new(defs::SPROOT_SAFEMODE_FILE).exists()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn threshold_is_at_least_two() {
        assert!(BOOT_COUNT_THRESHOLD >= 2);
    }
}
