use crate::sepolicy::get_policy_main;
use anyhow::{Context, Result};
use libc::SIGPWR;
use log::{info, warn};
use notify::{
    Config, Event, EventKind, INotifyWatcher, RecursiveMode, Watcher,
    event::{ModifyKind, RenameMode},
};
use signal_hook::{consts::signal::*, iterator::Signals};
use std::{
    env, fs,
    os::unix::{fs::PermissionsExt, process::CommandExt},
    path::{Path, PathBuf},
    process::Command,
    sync::{Arc, Mutex},
    thread,
    time::Duration,
};

use crate::{
    assets, auth_list, bootstate, defs, lua, metamodule, module, restorecon,
    supercall::privilege_apd_profile,
    utils::{self, switch_cgroups},
};

fn report_kernel(_superkey: Option<&str>, event: &str, state: &str) {
    info!("[report_kernel] {event}/{state}");
}

fn refresh_allow_list(mutex: &std::sync::Arc<std::sync::Mutex<()>>) {
    let _lock = mutex.lock().unwrap_or_else(|e| e.into_inner());
    auth_list::refresh_allow_list();
}

#[derive(Debug)]
pub(crate) struct StageBudget {
    label: &'static str,
    total: Duration,
    started: std::time::Instant,
}

impl StageBudget {
    pub(crate) fn new(label: &'static str, total_secs: u64) -> Self {
        StageBudget {
            label,
            total: Duration::from_secs(total_secs),
            started: std::time::Instant::now(),
        }
    }

    pub(crate) fn elapsed(&self) -> Duration {
        self.started.elapsed()
    }

    pub(crate) fn remaining(&self) -> Duration {
        self.total.saturating_sub(self.elapsed())
    }

    pub(crate) fn has_budget(&self) -> bool {
        !self.remaining().is_zero()
    }

    pub(crate) fn timeout_for_script(&self, per_script_secs: u64) -> Option<Duration> {
        script_timeout_within_budget(self.remaining(), per_script_secs)
    }

    pub(crate) fn summary(&self, skipped: usize) -> String {
        format!(
            "[{}] stage used {:.1}s of {}s budget{}",
            self.label,
            self.elapsed().as_secs_f64(),
            self.total.as_secs(),
            if skipped > 0 {
                format!(
                    ", skipped {skipped} remaining item(s) because the budget ran out \
                     (boot is not blocked; those modules simply did not run this boot)"
                )
            } else {
                String::new()
            }
        )
    }
}

pub(crate) fn script_timeout_within_budget(
    budget_left: Duration,
    per_script_secs: u64,
) -> Option<Duration> {
    if budget_left.is_zero() {
        return None;
    }
    Some(Duration::from_secs(per_script_secs).min(budget_left))
}

fn wait_bounded(child: &mut std::process::Child, timeout: Duration, what: &str) -> bool {
    match utils::wait_timeout(child, timeout) {
        Ok(Some(_)) => true,
        Ok(None) => {
            warn!("{what} timed out after {:.1}s, process group killed", timeout.as_secs_f64());
            false
        }
        Err(e) => {
            warn!("{what} wait failed: {e}");
            false
        }
    }
}

pub fn on_post_data_fs(superkey: Option<&str>) -> Result<()> {
    utils::umask(0);
    let budget = StageBudget::new("post-fs-data", defs::POST_FS_DATA_BUDGET_SECS);
    let mut skipped_by_budget = 0usize;

    let boot_attempt = bootstate::post_fs_data_start();
    info!("[post-fs-data] boot attempt #{boot_attempt}");
    report_kernel(superkey, "post-fs-data", "before");
    use std::process::Stdio;
    #[cfg(unix)]
    privilege_apd_profile(superkey);

    let sepol_started = std::time::Instant::now();
    match get_policy_main(&["magiskpolicy".to_string(), "--live".to_string()]) {
        Ok(mut sepol) => {
            info!(
                "[post-fs-data] policy load took {:.3}s",
                sepol_started.elapsed().as_secs_f64()
            );
            crate::sepolicy::apply_sproot_rules(&mut sepol);
            let apply_started = std::time::Instant::now();
            let applied = sepol.to_file("/sys/fs/selinux/load");
            let apply_elapsed = apply_started.elapsed();
            match applied {
                Ok(()) => info!(
                    "[post-fs-data] policy apply (write /sys/fs/selinux/load) took {:.3}s \
                     [stage elapsed {:.1}s]",
                    apply_elapsed.as_secs_f64(),
                    budget.elapsed().as_secs_f64()
                ),
                Err(e) => warn!(
                    "[post-fs-data] policy apply FAILED after {:.3}s: {e} — continuing \
                     without new rules (boot is not blocked)",
                    apply_elapsed.as_secs_f64()
                ),
            }
        }
        Err(e) => warn!(
            "[post-fs-data] policy load/live-policy read FAILED after {:.3}s: {e} — \
             continuing without new rules (boot is not blocked)",
            sepol_started.elapsed().as_secs_f64()
        ),
    }

    info!("Re-privilege apd profile after injecting sepolicy");
    privilege_apd_profile(superkey);

    if let Ok(failed) = crate::module_config::clear_all_temp_configs()
        && !failed.is_empty()
    {
        warn!(
            "clear temp configs: {} file(s) survived and keep overriding their module: {}",
            failed.len(),
            failed.join(", ")
        );
    }

    if utils::has_magisk() {
        warn!("Magisk detected, skip post-fs-data!");
        report_kernel(superkey, "post-fs-data", "after");
        info!("{}", budget.summary(0));
        return Ok(());
    }

    if !Path::new(defs::APATCH_LOG_FOLDER).exists() {
        fs::create_dir(defs::APATCH_LOG_FOLDER).context("Failed to create log folder")?;
        let permissions = fs::Permissions::from_mode(0o700);
        fs::set_permissions(defs::APATCH_LOG_FOLDER, permissions)
            .context("Failed to set permissions")?;
    }
    let command_string = format!(
        "rm -rf {}*.old.log; for file in {}*; do mv \"$file\" \"$file.old.log\"; done",
        defs::APATCH_LOG_FOLDER,
        defs::APATCH_LOG_FOLDER
    );
    let mut args = vec!["-c", &command_string];
    let housekeeping_timeout = Duration::from_secs(defs::HOUSEKEEPING_TIMEOUT_SECS);
    match utils::run_command("sh", &args, None) {
        Ok(mut child) => {
            let ok = wait_bounded(&mut child, housekeeping_timeout, "log rotation");
            if ok {
                info!("Successfully deleted .old files.");
            } else {
                info!("Failed to delete .old files.");
            }
        }
        Err(e) => warn!("log rotation spawn failed: {e}"),
    }
    let logcat_path = format!("{}logcat.log", defs::APATCH_LOG_FOLDER);
    let dmesg_path = format!("{}dmesg.log", defs::APATCH_LOG_FOLDER);
    let bootlog = match fs::File::create(&dmesg_path) {
        Ok(f) => f,
        Err(e) => {
            warn!(
                "cannot create dmesg log {dmesg_path}: {e} — skipping remaining log setup \
                 and module stages (boot is not blocked)"
            );
            report_kernel(superkey, "post-fs-data", "after");
            info!("{}", budget.summary(skipped_by_budget));
            return Ok(());
        }
    };
    args = vec![
        "-s",
        "9",
        "45s",
        "logcat",
        "-b",
        "main,system,crash",
        "DrmLibFs:S",
        "-f",
        &logcat_path,
        "logcatcher-bootlog:S",
    ];
    let _ = unsafe {
        Command::new("timeout")
            .process_group(0)
            .pre_exec(|| {
                switch_cgroups();
                Ok(())
            })
            .args(args)
            .spawn()
    };
    args = vec!["-s", "9", "120s", "dmesg", "-w"];
    let _result = unsafe {
        Command::new("timeout")
            .process_group(0)
            .pre_exec(|| {
                switch_cgroups();
                Ok(())
            })
            .args(args)
            .stdout(Stdio::from(bootlog))
            .spawn()
    };

    let key = "KERNELPATCH_VERSION";
    match env::var(key) {
        Ok(value) => println!("{}: {}", key, value),
        Err(_) => println!("{} not found", key),
    }

    let key = "KERNEL_VERSION";
    match env::var(key) {
        Ok(value) => println!("{}: {}", key, value),
        Err(_) => println!("{} not found", key),
    }

    let safe_mode = utils::is_safe_mode(superkey);

    if safe_mode {
        warn!("safe mode, skip common post-fs-data.d scripts");
        if let Err(e) = module::disable_all_modules() {
            warn!("disable all modules failed: {}", e);
        }
    } else {
        let r = exec_budgeted("post-fs-data.d", &budget, &mut skipped_by_budget, true);
        if let Err(e) = r {
            warn!("exec common post-fs-data scripts failed: {}", e);
        }
    }
    let module_update_dir = defs::MODULE_UPDATE_DIR;
    let module_dir = defs::MODULE_DIR;
    let module_update_flag = Path::new(defs::WORKING_DIR).join(defs::UPDATE_FILE_NAME);
    if let Err(e) = assets::ensure_binaries() {
        warn!("ensure_binaries failed: {e} — continuing with degraded module support");
    }

    if Path::new(defs::MODULE_UPDATE_DIR).exists() {
        match module::handle_updated_modules() {
            Ok(()) => {
                if let Err(e) = fs::remove_dir_all(module_update_dir) {
                    warn!("cannot clean modules_update: {e}");
                }
            }
            Err(e) => {
                warn!(
                    "handle_updated_modules failed: {e} — modules_update is KEPT so the \
                     staged module versions are not lost; they will be retried next boot"
                );
            }
        }
    }

    if safe_mode {
        warn!("safe mode, skip post-fs-data scripts and disable all modules!");
        if let Err(e) = module::disable_all_modules() {
            warn!("disable all modules failed: {}", e);
        }
        return Ok(());
    }

    let prune_deadline = std::time::Instant::now() + budget.remaining();
    if let Err(e) = module::prune_modules_bounded(Some(prune_deadline)) {
        warn!("prune modules failed: {}", e);
    }

    if let Err(e) = restorecon::restorecon() {
        warn!("restorecon failed: {}", e);
    }

    let sepol_deadline = std::time::Instant::now() + budget.remaining();
    if module::load_sepolicy_rule_bounded(Some(sepol_deadline)).is_err() {
        warn!("load sepolicy.rule failed");
    }

    let mount_timeout = budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS);
    if let Err(e) = metamodule::exec_mount_script_bounded(module_dir, mount_timeout) {
        warn!("execute metamodule mount failed: {e}");
    }

    if !budget.has_budget() {
        skipped_by_budget += 1;
        warn!(
            "[post-fs-data] budget exhausted ({:.1}s used of {}s) before module scripts — \
             skipping post-fs-data/post-mount module scripts and lua. Boot is NOT blocked; \
             these modules simply did not run on this boot.",
            budget.elapsed().as_secs_f64(),
            budget.total.as_secs()
        );
    } else {
        if let Err(e) = exec_stage_budgeted("post-fs-data", &budget, &mut skipped_by_budget, true) {
            warn!("exec post-fs-data scripts failed: {}", e);
        }
        match budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS) {
            Some(t) => if let Err(e) = lua::exec_stage_lua_bounded("post-fs-data", true, superkey.unwrap_or(""), Some(t)) {
                warn!("Failed to exec post-fs-data lua: {}", e);
            },
            None => {
                skipped_by_budget += 1;
                warn!("[post-fs-data] budget exhausted before lua");
            }
        }
        if let Err(e) = module::load_system_prop() {
            warn!("load system.prop failed: {}", e);
        }
    }

    info!("remove update flag");
    let _ = fs::remove_file(module_update_flag);

    if budget.has_budget() {
        run_stage_budgeted("post-mount", superkey, true, &budget, &mut skipped_by_budget);
    } else {
        warn!("[post-fs-data] budget exhausted, skipping post-mount stage");
    }

    if env::set_current_dir("/").is_err() {
        warn!("failed to chdir to /");
    }
    report_kernel(superkey, "post-fs-data", "after");
    info!("{}", budget.summary(skipped_by_budget));
    Ok(())
}

fn exec_budgeted(
    dir: &str,
    budget: &StageBudget,
    skipped: &mut usize,
    wait: bool,
) -> Result<()> {
    let mut exhausted = false;
    let r = module::exec_common_scripts_bounded(dir, wait, |_path| {
        if exhausted {
            return module::ScriptBudget::Skip;
        }
        match budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS) {
            Some(t) => module::ScriptBudget::Timeout(t),
            None => {
                exhausted = true;
                *skipped += 1;
                module::ScriptBudget::Skip
            }
        }
    });
    if exhausted {
        warn!(
            "[post-fs-data] budget exhausted inside {dir}: remaining scripts were SKIPPED \
             (not failed) — boot proceeds"
        );
    }
    r
}

fn exec_stage_budgeted(
    stage: &str,
    budget: &StageBudget,
    skipped: &mut usize,
    block: bool,
) -> Result<()> {
    let mut exhausted = false;
    let mut skipped_here = 0usize;
    let r = module::exec_stage_script_bounded(stage, block, |_module| {
        if exhausted {
            skipped_here += 1;
            return module::ScriptBudget::Skip;
        }
        match budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS) {
            Some(t) => module::ScriptBudget::Timeout(t),
            None => {
                exhausted = true;
                skipped_here += 1;
                module::ScriptBudget::Skip
            }
        }
    });
    if exhausted {
        *skipped += skipped_here;
        warn!(
            "[post-fs-data] budget exhausted inside stage `{stage}`: skipped {skipped_here} \
             module(s) — they did NOT run and did NOT fail. Boot proceeds."
        );
    }
    r
}

fn run_stage(stage: &str, superkey: Option<&str>, block: bool) {
    utils::umask(0);

    if utils::has_magisk() {
        warn!("Magisk detected, skip {stage}");
        return;
    }

    if utils::is_safe_mode(superkey) {
        warn!("safe mode, skip {stage} scripts");
        if let Err(e) = module::disable_all_modules() {
            warn!("disable all modules failed: {}", e);
        }
        return;
    }

    if let Err(e) = metamodule::exec_stage_script(stage, block) {
        warn!("Failed to exec metamodule {stage} script: {e}");
    }

    if let Err(e) = module::exec_common_scripts(&format!("{stage}.d"), block) {
        warn!("Failed to exec common {stage} scripts: {e}");
    }
    if let Err(e) = module::exec_stage_script(stage, block) {
        warn!("Failed to exec {stage} scripts: {e}");
    }
    if let Err(e) = lua::exec_stage_lua(stage, block, superkey.unwrap_or("")) {
        warn!("Failed to exec {stage} lua: {e}");
    }
}

fn run_stage_budgeted(
    stage: &str,
    superkey: Option<&str>,
    block: bool,
    budget: &StageBudget,
    skipped: &mut usize,
) {
    utils::umask(0);
    if utils::has_magisk() {
        warn!("Magisk detected, skip {stage}");
        return;
    }
    if utils::is_safe_mode(superkey) {
        warn!("safe mode, skip {stage} scripts");
        if let Err(e) = module::disable_all_modules() {
            warn!("disable all modules failed: {}", e);
        }
        return;
    }
    let meta_timeout = budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS);
    if let Err(e) = metamodule::exec_stage_script_bounded(stage, block, meta_timeout) {
        warn!("Failed to exec metamodule {stage} script: {e}");
    }
    let mut exhausted = false;
    let mut skipped_here = 0usize;
    let r = module::exec_common_scripts_bounded(&format!("{stage}.d"), block, |_| {
        if exhausted {
            skipped_here += 1;
            return module::ScriptBudget::Skip;
        }
        match budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS) {
            Some(t) => module::ScriptBudget::Timeout(t),
            None => {
                exhausted = true;
                skipped_here += 1;
                module::ScriptBudget::Skip
            }
        }
    });
    if let Err(e) = r {
        warn!("Failed to exec common {stage} scripts: {e}");
    }
    let r = module::exec_stage_script_bounded(stage, block, |_| {
        if exhausted {
            skipped_here += 1;
            return module::ScriptBudget::Skip;
        }
        match budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS) {
            Some(t) => module::ScriptBudget::Timeout(t),
            None => {
                exhausted = true;
                skipped_here += 1;
                module::ScriptBudget::Skip
            }
        }
    });
    if let Err(e) = r {
        warn!("Failed to exec {stage} scripts: {e}");
    }
    let lua_timeout = budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS);
    if let Some(t) = lua_timeout {
        if let Err(e) = lua::exec_stage_lua_bounded(stage, block, superkey.unwrap_or(""), Some(t)) {
            warn!("Failed to exec {stage} lua: {e}");
        }
    } else {
        skipped_here += 1;
        warn!("budget exhausted before {stage} lua");
    }
    if exhausted || lua_timeout.is_none() {
        *skipped += skipped_here;
        warn!("[post-fs-data] budget exhausted inside {stage}: skipped module(s) — boot proceeds");
    }
}

pub fn on_services(superkey: Option<&str>) -> Result<()> {
    info!("on_services triggered!");
    run_stage("service", superkey, false);

    Ok(())
}

fn _removed_run_uid_monitor() {
}

pub fn on_boot_completed(superkey: Option<&str>) -> Result<()> {
    info!("on_boot_completed triggered!");

    run_stage("boot-completed", superkey, false);

    bootstate::boot_completed();
    Ok(())
}

pub fn start_uid_listener() -> Result<()> {
    info!("start_uid_listener triggered!");
    println!("[start_uid_listener] Registering...");

    const SYS_PACKAGES_LIST_TMP: &str = "/data/system/packages.list.tmp";
    let sys_packages_list_tmp = PathBuf::from(&SYS_PACKAGES_LIST_TMP);
    let dir: PathBuf = sys_packages_list_tmp.parent().unwrap().into();

    let (tx, rx) = std::sync::mpsc::channel();
    let tx_clone = tx.clone();
    let mutex = Arc::new(Mutex::new(()));

    {
        let mutex_clone = mutex.clone();
        thread::spawn(move || {
            let mut signals = Signals::new([SIGTERM, SIGINT, SIGPWR]).unwrap();
            for sig in signals.forever() {
                log::warn!("[shutdown] Caught signal {sig}, refreshing package list...");
                refresh_allow_list(&mutex_clone);
            }
        });
    }

    let mut watcher = INotifyWatcher::new(
        move |ev: notify::Result<Event>| match ev {
            Ok(Event {
                kind: EventKind::Modify(ModifyKind::Name(RenameMode::Both)),
                paths,
                ..
            }) => {
                if paths.contains(&sys_packages_list_tmp) {
                    info!("[uid_monitor] System packages list changed, sending to tx...");
                    tx_clone.send(false).unwrap()
                }
            }
            Err(err) => warn!("inotify error: {err}"),
            _ => (),
        },
        Config::default(),
    )?;

    watcher.watch(dir.as_ref(), RecursiveMode::NonRecursive)?;

    let mut debounce = false;
    while let Ok(delayed) = rx.recv() {
        if delayed {
            debounce = false;
            refresh_allow_list(&mutex);
            report_kernel(None, "uid_listener", "package-list-updated");
        } else if !debounce {
            thread::sleep(Duration::from_secs(1));
            debounce = true;
            tx.send(true)?;
        }
    }

    Ok(())
}

/// Fast half of late post-fs-data: swap `modules_update` into `modules` so
/// installed modules stop reporting "pending reboot". Returns true when a
/// catch-up was needed (caller must then schedule [on_late_post_fs_data_scripts]).
pub fn on_late_post_fs_data_swap() -> bool {
    if bootstate::post_fs_data_ran_this_boot() {
        info!("[late-post-fs-data] post-fs-data already ran this boot; skipping");
        return false;
    }
    info!("[late-post-fs-data] post-fs-data was not observed this boot; swapping staged modules");
    utils::umask(0);
    bootstate::mark_post_fs_data_ran_this_boot();

    if utils::has_magisk() {
        warn!("Magisk detected, skip late post-fs-data!");
        return false;
    }
    if let Err(e) = assets::ensure_binaries() {
        warn!("ensure_binaries failed: {e} — continuing with degraded module support");
    }
    if Path::new(defs::MODULE_UPDATE_DIR).exists() {
        match module::handle_updated_modules() {
            Ok(()) => {
                if let Err(e) = fs::remove_dir_all(defs::MODULE_UPDATE_DIR) {
                    warn!("cannot clean modules_update: {e}");
                }
            }
            Err(e) => {
                warn!(
                    "handle_updated_modules failed: {e} — modules_update is KEPT so the \
                     staged module versions are not lost; they will be retried next boot"
                );
            }
        }
    }
    let _ = fs::remove_file(Path::new(defs::WORKING_DIR).join(defs::UPDATE_FILE_NAME));
    true
}

/// Heavy half of late post-fs-data: run module scripts, mount hooks and prop loads.
/// Safe to run after the daemon reports ready; deliberately skips early-boot
/// SELinux policy injection.
pub fn on_late_post_fs_data_scripts(superkey: Option<&str>) {
    info!("[late-post-fs-data] running late post-fs-data scripts");
    utils::umask(0);
    if utils::is_safe_mode(superkey) {
        warn!("safe mode, skip late post-fs-data module activation");
        if let Err(e) = module::disable_all_modules() {
            warn!("disable all modules failed: {}", e);
        }
        return;
    }
    if let Ok(failed) = crate::module_config::clear_all_temp_configs()
        && !failed.is_empty()
    {
        warn!(
            "clear temp configs: {} file(s) survived and keep overriding their module: {}",
            failed.len(),
            failed.join(", ")
        );
    }
    let budget = StageBudget::new("late-post-fs-data", defs::POST_FS_DATA_BUDGET_SECS);
    let mut skipped_by_budget = 0usize;
    if let Err(e) = module::prune_modules_bounded(Some(std::time::Instant::now() + budget.remaining())) {
        warn!("prune modules failed: {}", e);
    }
    if let Err(e) = restorecon::restorecon() {
        warn!("restorecon failed: {}", e);
    }
    if module::load_sepolicy_rule_bounded(Some(std::time::Instant::now() + budget.remaining())).is_err() {
        warn!("load sepolicy.rule failed");
    }
    let mount_timeout = budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS);
    if let Err(e) = metamodule::exec_mount_script_bounded(defs::MODULE_DIR, mount_timeout) {
        warn!("execute metamodule mount failed: {e}");
    }
    if budget.has_budget() {
        if let Err(e) = exec_stage_budgeted("post-fs-data", &budget, &mut skipped_by_budget, true) {
            warn!("exec post-fs-data scripts failed: {}", e);
        }
        match budget.timeout_for_script(defs::SCRIPT_TIMEOUT_SECS) {
            Some(t) => if let Err(e) =
                lua::exec_stage_lua_bounded("post-fs-data", true, superkey.unwrap_or(""), Some(t))
            {
                warn!("Failed to exec post-fs-data lua: {}", e);
            },
            None => {
                skipped_by_budget += 1;
                warn!("[late-post-fs-data] budget exhausted before lua");
            }
        }
        if let Err(e) = module::load_system_prop() {
            warn!("load system.prop failed: {}", e);
        }
        run_stage_budgeted("post-mount", superkey, true, &budget, &mut skipped_by_budget);
    } else {
        warn!("[late-post-fs-data] budget exhausted, skipping module scripts");
    }
    let _ = env::set_current_dir("/");
    info!("{}", budget.summary(skipped_by_budget));
}

#[cfg(test)]
mod tests {
    use super::*;


    #[test]
    fn budget_returns_per_script_when_ample() {
        let got = script_timeout_within_budget(Duration::from_secs(90), 60);
        assert_eq!(got, Some(Duration::from_secs(60)));
    }

    #[test]
    fn budget_clamps_per_script_when_short() {
        let got = script_timeout_within_budget(Duration::from_secs(10), 60);
        assert_eq!(got, Some(Duration::from_secs(10)));
    }

    #[test]
    fn budget_zero_is_none_not_zero_timeout() {
        let got = script_timeout_within_budget(Duration::ZERO, 60);
        assert_eq!(got, None, "zero budget must skip, not run with a 0s timeout");
        assert_ne!(
            got,
            Some(Duration::ZERO),
            "Some(0) would masquerade as a script timeout"
        );
    }

    #[test]
    fn budget_exhausted_saturates_to_none() {
        let b = StageBudget {
            label: "test",
            total: Duration::from_millis(1),
            started: std::time::Instant::now() - Duration::from_secs(5),
        };
        assert!(b.remaining().is_zero(), "remaining must saturate at zero");
        assert!(!b.has_budget());
        assert_eq!(b.timeout_for_script(60), None);
    }

    #[test]
    fn budget_starts_full() {
        let b = StageBudget::new("test", 90);
        assert!(b.has_budget());
        assert!(b.remaining() <= Duration::from_secs(90));
        assert_eq!(b.timeout_for_script(60), Some(Duration::from_secs(60)));
    }

    #[test]
    fn budget_timeout_is_monotonic_in_budget() {
        let per = 60u64;
        let mut prev = Duration::ZERO;
        for secs in [0u64, 1, 5, 30, 60, 61, 120] {
            let t = script_timeout_within_budget(Duration::from_secs(secs), per);
            match t {
                None => assert_eq!(secs, 0, "only a zero budget may skip"),
                Some(d) => {
                    assert!(d <= Duration::from_secs(per), "must not exceed per-script");
                    assert!(d <= Duration::from_secs(secs), "must not exceed the budget");
                    assert!(d >= prev, "timeout must not shrink as budget grows");
                    prev = d;
                }
            }
        }
    }

    #[test]
    fn budget_subsecond_is_honoured() {
        let got = script_timeout_within_budget(Duration::from_millis(500), 60);
        assert_eq!(got, Some(Duration::from_millis(500)));
        assert_ne!(got, Some(Duration::from_secs(1)));
    }

    #[test]
    fn budget_summary_mentions_skips() {
        let b = StageBudget::new("post-fs-data", 90);
        let clean = b.summary(0);
        assert!(clean.contains("post-fs-data"), "{clean}");
        assert!(!clean.contains("skipped"), "{clean}");
        let skipped = b.summary(3);
        assert!(skipped.contains("skipped 3"), "{skipped}");
        assert!(skipped.contains("did not run"), "{skipped}");
    }

    #[test]
    fn budget_constants_are_sane() {
        assert!(
            defs::POST_FS_DATA_BUDGET_SECS >= defs::SCRIPT_TIMEOUT_SECS,
            "stage budget {} < per-script {} - the per-script limit would be dead code",
            defs::POST_FS_DATA_BUDGET_SECS,
            defs::SCRIPT_TIMEOUT_SECS
        );
        assert!(defs::HOUSEKEEPING_TIMEOUT_SECS < defs::POST_FS_DATA_BUDGET_SECS);
        assert!(
            defs::POST_FS_DATA_BUDGET_SECS <= 300,
            "stage budget {}s is too long for a boot-blocking phase",
            defs::POST_FS_DATA_BUDGET_SECS
        );
    }
}
