
use std::{
    collections::HashMap,
    os::unix::process::CommandExt,
    path::{Path, PathBuf},
    process::Command,
    time::Duration,
};

use anyhow::{Context, Result, ensure, anyhow};
use log::{info, warn};

use crate::{assets, defs, module::ModuleType::All};

trait WaitBounded {
    fn wait_bounded(&mut self, timeout: Duration) -> Result<std::process::ExitStatus>;
}

impl WaitBounded for std::process::Child {
    fn wait_bounded(&mut self, timeout: Duration) -> Result<std::process::ExitStatus> {
        match crate::utils::wait_timeout(self, timeout)? {
            Some(status) => Ok(status),
            None => Err(anyhow!(
                "metamodule script timed out after {}s",
                timeout.as_secs()
            )),
        }
    }
}

pub fn is_metamodule(props: &HashMap<String, String>) -> bool {
    props.get("metamodule").is_some_and(|s| {
        let trimmed = s.trim();
        trimmed == "1" || trimmed.eq_ignore_ascii_case("true")
    })
}

pub fn get_metamodule_path() -> Option<PathBuf> {
    let path = Path::new(defs::METAMODULE_DIR);

    if path.is_symlink()
        && let Ok(target) = std::fs::read_link(path)
    {
        let resolved = if target.is_absolute() {
            target
        } else {
            path.parent()?.join(target)
        };

        if resolved.exists() && resolved.is_dir() {
            return Some(resolved);
        }
        warn!(
            "Metamodule symlink points to non-existent path: {}",
            resolved.display()
        );
    }

    let mut result = None;
    let _ = crate::module::foreach_module(All, |module_path| {
        if let Ok(props) = crate::module::read_module_prop(module_path)
            && is_metamodule(&props)
        {
            info!(
                "Found metamodule in modules directory: {}",
                module_path.display()
            );
            result = Some(module_path.to_path_buf());
        }
        Ok(())
    });

    result
}

pub fn get_metamodule_id() -> Option<String> {
    get_metamodule_path().and_then(|path| {
        path.file_name()
            .and_then(|os_str| os_str.to_str())
            .map(ToString::to_string)
    })
}

pub fn has_metamodule() -> bool {
    get_metamodule_path().is_some()
}

pub fn check_install_safety() -> Result<(), bool> {
    let Some(metamodule_path) = get_metamodule_path() else {
        return Ok(());
    };

    let has_metainstall = metamodule_path
        .join(defs::METAMODULE_METAINSTALL_SCRIPT)
        .exists()
        || metamodule_path.file_name().is_some_and(|module_id| {
            Path::new(defs::MODULE_UPDATE_DIR)
                .join(module_id)
                .join(defs::METAMODULE_METAINSTALL_SCRIPT)
                .exists()
        });
    if !has_metainstall {
        return Ok(());
    }

    let has_update = metamodule_path.join(defs::UPDATE_FILE_NAME).exists();
    let has_remove = metamodule_path.join(defs::REMOVE_FILE_NAME).exists();
    let has_disable = metamodule_path.join(defs::DISABLE_FILE_NAME).exists();

    if !has_update && !has_remove && !has_disable {
        return Ok(());
    }

    Err(has_disable && !has_update && !has_remove)
}

pub fn ensure_symlink<P>(module_path: P) -> Result<()>
where
    P: AsRef<Path>,
{
    let symlink_path = Path::new(defs::METAMODULE_DIR.trim_end_matches('/'));
    let module_path = module_path.as_ref();

    info!(
        "Creating metamodule symlink: {} -> {}",
        symlink_path.display(),
        module_path.display()
    );

    if symlink_path.exists() || symlink_path.is_symlink() {
        info!("Removing old metamodule symlink/path");
        if symlink_path.is_symlink() {
            std::fs::remove_file(symlink_path).with_context(|| "Failed to remove old symlink")?;
        } else {
            std::fs::remove_dir_all(symlink_path)
                .with_context(|| "Failed to remove old directory")?;
        }
    }

    #[cfg(unix)]
    std::os::unix::fs::symlink(module_path, symlink_path)
        .with_context(|| format!("Failed to create symlink to {}", module_path.display()))?;

    info!("Metamodule symlink created successfully");
    Ok(())
}

pub fn remove_symlink() -> Result<()> {
    let symlink_path = Path::new(defs::METAMODULE_DIR.trim_end_matches('/'));

    if symlink_path.is_symlink() {
        std::fs::remove_file(symlink_path)
            .with_context(|| "Failed to remove metamodule symlink")?;
        info!("Metamodule symlink removed");
    }

    Ok(())
}

pub fn get_install_script(
    is_metamodule: bool,
    installer_content: &str,
    install_module_script: &str,
) -> Result<String> {
    let install_script = if is_metamodule {
        info!("Installing metamodule, using default installer");
        install_module_script.to_string()
    } else if let Some(metamodule_path) = get_metamodule_path() {
        if metamodule_path.join(defs::DISABLE_FILE_NAME).exists() {
            info!("Metamodule is disabled, using default installer");
            install_module_script.to_string()
        } else {
            let metainstall_path = metamodule_path.join(defs::METAMODULE_METAINSTALL_SCRIPT);

            if metainstall_path.exists() {
                info!("Using metainstall.sh from metamodule");
                let metamodule_content = std::fs::read_to_string(&metainstall_path)
                    .with_context(|| "Failed to read metamodule metainstall.sh")?;
                format!("{installer_content}\n{metamodule_content}\nexit $?\n")
            } else {
                info!("Metamodule exists but has no metainstall.sh, using default installer");
                install_module_script.to_string()
            }
        }
    } else {
        info!("No metamodule found, using default installer");
        install_module_script.to_string()
    };

    Ok(install_script)
}

fn check_metamodule_script(script_name: &str) -> Option<PathBuf> {
    let metamodule_path = get_metamodule_path()?;

    if metamodule_path.join(defs::DISABLE_FILE_NAME).exists() {
        info!("Metamodule is disabled, skipping {script_name}");
        return None;
    }

    let script_path = metamodule_path.join(script_name);
    if !script_path.exists() {
        return None;
    }

    Some(script_path)
}

pub fn exec_metauninstall_script(module_id: &str) -> Result<()> {
    exec_metauninstall_script_bounded(module_id, Some(Duration::from_secs(defs::SCRIPT_TIMEOUT_SECS)))
}

pub fn exec_metauninstall_script_bounded(module_id: &str, timeout: Option<Duration>) -> Result<()> {
    let Some(metauninstall_path) = check_metamodule_script(defs::METAMODULE_METAUNINSTALL_SCRIPT)
    else {
        return Ok(());
    };
    let Some(timeout) = timeout else {
        warn!("boot budget exhausted, skipping metamodule metauninstall.sh for {module_id}");
        return Ok(());
    };

    info!("Executing metamodule metauninstall.sh for module: {module_id}",);

    let result = Command::new(assets::BUSYBOX_PATH)
        .args(["sh", metauninstall_path.to_str().unwrap()])
        .current_dir(metauninstall_path.parent().unwrap())
        .envs(crate::module::get_common_script_envs(
            get_metamodule_id().as_deref(),
        ))
        .env("MODULE_ID", module_id)
        .process_group(0)
        .spawn()?
        .wait_bounded(timeout)?;

    ensure!(
        result.success(),
        "Metamodule metauninstall.sh failed for module {module_id}: {:?}",
        result
    );

    info!("Metamodule metauninstall.sh executed successfully for {module_id}",);
    Ok(())
}

pub fn exec_mount_script(module_dir: &str) -> Result<()> {
    exec_mount_script_bounded(module_dir, Some(Duration::from_secs(defs::SCRIPT_TIMEOUT_SECS)))
}

pub fn exec_mount_script_bounded(module_dir: &str, timeout: Option<Duration>) -> Result<()> {
    let Some(mount_script) = check_metamodule_script(defs::METAMODULE_MOUNT_SCRIPT) else {
        return Ok(());
    };
    let Some(timeout) = timeout else {
        warn!("boot budget exhausted, skipping metamodule mount script");
        return Ok(());
    };

    info!("Executing mount script for metamodule");

    let result = Command::new(assets::BUSYBOX_PATH)
        .args(["sh", mount_script.to_str().unwrap()])
        .envs(crate::module::get_common_script_envs(
            get_metamodule_id().as_deref(),
        ))
        .env("MODULE_DIR", module_dir)
        .process_group(0)
        .spawn()?
        .wait_bounded(timeout)?;

    ensure!(
        result.success(),
        "Metamodule mount script failed with status: {:?}",
        result
    );

    info!("Metamodule mount script executed successfully");
    Ok(())
}

pub fn exec_stage_script(stage: &str, block: bool) -> Result<()> {
    exec_stage_script_bounded(stage, block, Some(Duration::from_secs(defs::SCRIPT_TIMEOUT_SECS)))
}

pub fn exec_stage_script_bounded(stage: &str, block: bool, timeout: Option<Duration>) -> Result<()> {
    let Some(script_path) = check_metamodule_script(&format!("{stage}.sh")) else {
        return Ok(());
    };
    let Some(timeout) = timeout else {
        warn!("boot budget exhausted, skipping metamodule {stage}.sh");
        return Ok(());
    };

    info!("Executing metamodule {stage}.sh");
    crate::module::exec_script_bounded(&script_path, block, block.then_some(timeout))?;
    info!("Metamodule {stage}.sh executed successfully");
    Ok(())
}
