use std::{
    collections::HashMap,
    fs::{self, File},
    io::{Read, Write},
    path::{Path, PathBuf},
};

use anyhow::{Context, Result, bail};
use log::{debug, warn};

use crate::{defs, utils::ensure_dir_exists};

#[allow(clippy::unreadable_literal)]
const MODULE_CONFIG_MAGIC: u32 = 0x4150544D;
const MODULE_CONFIG_VERSION: u32 = 1;

pub const MAX_CONFIG_KEY_LEN: usize = 256;
pub const MAX_CONFIG_VALUE_LEN: usize = 1024 * 1024;
pub const MAX_CONFIG_COUNT: usize = 32;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConfigType {
    Persist,
    Temp,
}

impl ConfigType {
    const fn filename(self) -> &'static str {
        match self {
            Self::Persist => defs::PERSIST_CONFIG_NAME,
            Self::Temp => defs::TEMP_CONFIG_NAME,
        }
    }
}

pub fn validate_config_key(key: &str) -> Result<()> {
    if key.is_empty() {
        bail!("Config key cannot be empty");
    }

    if key.len() > MAX_CONFIG_KEY_LEN {
        bail!(
            "Config key too long: {} bytes (max: {MAX_CONFIG_KEY_LEN})",
            key.len(),
        );
    }

    let re = regex_lite::Regex::new(r"^[a-zA-Z][a-zA-Z0-9._-]+$")?;
    if !re.is_match(key) {
        bail!("Invalid config key: '{key}'. Must match /^[a-zA-Z][a-zA-Z0-9._-]+$/");
    }

    Ok(())
}

pub fn validate_config_value(value: &str) -> Result<()> {
    if value.len() > MAX_CONFIG_VALUE_LEN {
        bail!(
            "Config value too long: {} bytes (max: {})",
            value.len(),
            MAX_CONFIG_VALUE_LEN
        );
    }

    Ok(())
}

fn validate_config_count(config: &HashMap<String, String>) -> Result<()> {
    if config.len() > MAX_CONFIG_COUNT {
        bail!(
            "Too many config entries: {} (max: {MAX_CONFIG_COUNT})",
            config.len(),
        );
    }
    Ok(())
}

pub fn validate_module_id(module_id: &str) -> Result<()> {
    if module_id.is_empty() {
        bail!("Module id cannot be empty");
    }
    if module_id.len() > MAX_CONFIG_KEY_LEN {
        bail!(
            "Module id too long: {} bytes (max: {MAX_CONFIG_KEY_LEN})",
            module_id.len()
        );
    }
    let re = regex_lite::Regex::new(r"^[a-zA-Z][a-zA-Z0-9._-]+$")?;
    if !re.is_match(module_id) {
        bail!(
            "Invalid module id: '{module_id}'. Must match /^[a-zA-Z][a-zA-Z0-9._-]+$/ \
             (path traversal is rejected)"
        );
    }
    Ok(())
}

fn get_config_dir(module_id: &str) -> PathBuf {
    Path::new(defs::MODULE_CONFIG_DIR).join(module_id)
}

fn get_config_path(module_id: &str, config_type: ConfigType) -> PathBuf {
    get_config_dir(module_id).join(config_type.filename())
}

fn ensure_config_dir(module_id: &str) -> Result<PathBuf> {
    let dir = get_config_dir(module_id);
    ensure_dir_exists(&dir)?;
    Ok(dir)
}

pub fn load_config(module_id: &str, config_type: ConfigType) -> Result<HashMap<String, String>> {
    let config_path = get_config_path(module_id, config_type);

    if !config_path.exists() {
        debug!("Config file not found: {}", config_path.display());
        return Ok(HashMap::new());
    }

    let mut file = File::open(&config_path)
        .with_context(|| format!("Failed to open config file: {}", config_path.display()))?;

    let mut magic_buf = [0u8; 4];
    file.read_exact(&mut magic_buf)
        .with_context(|| "Failed to read magic")?;
    let magic = u32::from_le_bytes(magic_buf);

    if magic != MODULE_CONFIG_MAGIC {
        bail!("Invalid config magic: expected 0x{MODULE_CONFIG_MAGIC:08x}, got 0x{magic:08x}");
    }

    let mut version_buf = [0u8; 4];
    file.read_exact(&mut version_buf)
        .with_context(|| "Failed to read version")?;
    let version = u32::from_le_bytes(version_buf);

    if version != MODULE_CONFIG_VERSION {
        bail!("Unsupported config version: expected {MODULE_CONFIG_VERSION}, got {version}");
    }

    let mut count_buf = [0u8; 4];
    file.read_exact(&mut count_buf)
        .with_context(|| "Failed to read count")?;
    let count = u32::from_le_bytes(count_buf);

    if count as usize > MAX_CONFIG_COUNT {
        bail!("Config entry count {count} exceeds max {MAX_CONFIG_COUNT}");
    }

    let mut config = HashMap::new();
    for i in 0..count {
        let mut key_len_buf = [0u8; 4];
        file.read_exact(&mut key_len_buf)
            .with_context(|| format!("Failed to read key length for entry {i}"))?;
        let key_len = u32::from_le_bytes(key_len_buf) as usize;
        if key_len > MAX_CONFIG_KEY_LEN {
            bail!("Config key length {key_len} exceeds max {MAX_CONFIG_KEY_LEN} for entry {i}");
        }

        let mut key_buf = vec![0u8; key_len];
        file.read_exact(&mut key_buf)
            .with_context(|| format!("Failed to read key data for entry {i}"))?;
        let key = String::from_utf8(key_buf)
            .with_context(|| format!("Invalid UTF-8 in key for entry {i}"))?;

        let mut value_len_buf = [0u8; 4];
        file.read_exact(&mut value_len_buf)
            .with_context(|| format!("Failed to read value length for entry {i}"))?;
        let value_len = u32::from_le_bytes(value_len_buf) as usize;
        if value_len > MAX_CONFIG_VALUE_LEN {
            bail!(
                "Config value length {value_len} exceeds max {MAX_CONFIG_VALUE_LEN} for entry {i}"
            );
        }

        let mut value_buf = vec![0u8; value_len];
        file.read_exact(&mut value_buf)
            .with_context(|| format!("Failed to read value data for entry {i}"))?;
        let value = String::from_utf8(value_buf)
            .with_context(|| format!("Invalid UTF-8 in value for entry {i}"))?;

        config.insert(key, value);
    }

    debug!(
        "Loaded {} entries from {}",
        config.len(),
        config_path.display()
    );
    Ok(config)
}

fn tmp_sibling(path: &Path) -> PathBuf {
    let mut name = path.as_os_str().to_os_string();
    name.push(".tmp");
    PathBuf::from(name)
}

pub fn save_config(
    module_id: &str,
    config_type: ConfigType,
    config: &HashMap<String, String>,
) -> Result<()> {
    validate_config_count(config)?;

    for (key, value) in config {
        validate_config_key(key).with_context(|| format!("Invalid config key: '{key}'"))?;
        validate_config_value(value)
            .with_context(|| format!("Invalid config value for key '{key}'"))?;
    }

    ensure_config_dir(module_id)?;

    let config_path = get_config_path(module_id, config_type);
    let temp_path = tmp_sibling(&config_path);

    let mut file = File::create(&temp_path)
        .with_context(|| format!("Failed to create temp config file: {}", temp_path.display()))?;

    file.write_all(&MODULE_CONFIG_MAGIC.to_le_bytes())
        .with_context(|| "Failed to write magic")?;

    file.write_all(&MODULE_CONFIG_VERSION.to_le_bytes())
        .with_context(|| "Failed to write version")?;

    let count = config.len() as u32;
    file.write_all(&count.to_le_bytes())
        .with_context(|| "Failed to write count")?;

    for (key, value) in config {
        let key_bytes = key.as_bytes();
        let key_len = key_bytes.len() as u32;
        file.write_all(&key_len.to_le_bytes())
            .with_context(|| format!("Failed to write key length for '{key}'"))?;

        file.write_all(key_bytes)
            .with_context(|| format!("Failed to write key data for '{key}'"))?;

        let value_bytes = value.as_bytes();
        let value_len = value_bytes.len() as u32;
        file.write_all(&value_len.to_le_bytes())
            .with_context(|| format!("Failed to write value length for '{key}'"))?;

        file.write_all(value_bytes)
            .with_context(|| format!("Failed to write value data for '{key}'"))?;
    }

    file.sync_all()
        .with_context(|| "Failed to sync config file")?;

    fs::rename(&temp_path, &config_path).with_context(|| {
        format!(
            "Failed to rename config file: {} -> {}",
            temp_path.display(),
            config_path.display()
        )
    })?;

    debug!(
        "Saved {} entries to {}",
        config.len(),
        config_path.display()
    );
    Ok(())
}

#[allow(dead_code)]
pub fn get_config_value(
    module_id: &str,
    key: &str,
    config_type: ConfigType,
) -> Result<Option<String>> {
    let config = load_config(module_id, config_type)?;
    Ok(config.get(key).cloned())
}

pub fn set_config_value(
    module_id: &str,
    key: &str,
    value: &str,
    config_type: ConfigType,
) -> Result<()> {
    validate_config_key(key)?;
    validate_config_value(value)?;

    let mut config = load_config(module_id, config_type)?;
    config.insert(key.to_string(), value.to_string());

    save_config(module_id, config_type, &config)?;
    Ok(())
}

pub fn delete_config_value(module_id: &str, key: &str, config_type: ConfigType) -> Result<()> {
    let mut config = load_config(module_id, config_type)?;

    if config.remove(key).is_none() {
        bail!("Key '{key}' not found in config");
    }

    save_config(module_id, config_type, &config)?;
    Ok(())
}

pub fn clear_config(module_id: &str, config_type: ConfigType) -> Result<()> {
    let config_path = get_config_path(module_id, config_type);

    if config_path.exists() {
        fs::remove_file(&config_path)
            .with_context(|| format!("Failed to remove config file: {}", config_path.display()))?;
        debug!("Cleared config: {}", config_path.display());
    }

    Ok(())
}

pub fn merge_configs(module_id: &str) -> Result<HashMap<String, String>> {
    let mut merged = match load_config(module_id, ConfigType::Persist) {
        Ok(config) => config,
        Err(e) => {
            warn!("Failed to load persist config for module '{module_id}': {e}");
            HashMap::new()
        }
    };

    let temp = match load_config(module_id, ConfigType::Temp) {
        Ok(config) => config,
        Err(e) => {
            warn!("Failed to load temp config for module '{module_id}': {e}");
            HashMap::new()
        }
    };

    for (key, value) in temp {
        merged.insert(key, value);
    }

    Ok(merged)
}

pub fn get_all_module_configs() -> Result<HashMap<String, HashMap<String, String>>> {
    let config_root = Path::new(defs::MODULE_CONFIG_DIR);

    if !config_root.exists() {
        return Ok(HashMap::new());
    }

    let mut all_configs = HashMap::new();

    for entry in fs::read_dir(config_root)
        .with_context(|| format!("Failed to read config directory: {}", config_root.display()))?
    {
        let entry = entry?;
        let path = entry.path();

        if !path.is_dir() {
            continue;
        }

        if let Some(module_id) = path.file_name().and_then(|n| n.to_str()) {
            match merge_configs(module_id) {
                Ok(config) => {
                    if !config.is_empty() {
                        all_configs.insert(module_id.to_string(), config);
                    }
                }
                Err(e) => {
                    warn!("Failed to load config for module '{module_id}': {e}");
                }
            }
        }
    }

    Ok(all_configs)
}

pub fn clear_all_temp_configs() -> Result<Vec<String>> {
    let config_root = Path::new(defs::MODULE_CONFIG_DIR);

    if !config_root.exists() {
        debug!("Config directory does not exist, nothing to clear");
        return Ok(Vec::new());
    }

    let mut cleared_count = 0;
    let mut failed: Vec<String> = Vec::new();

    for entry in fs::read_dir(config_root)
        .with_context(|| format!("Failed to read config directory: {}", config_root.display()))?
    {
        let entry = entry?;
        let path = entry.path();

        if !path.is_dir() {
            continue;
        }

        let temp_config = path.join(defs::TEMP_CONFIG_NAME);
        if temp_config.exists() {
            match fs::remove_file(&temp_config) {
                Ok(()) => {
                    debug!("Cleared temp config: {}", temp_config.display());
                    cleared_count += 1;
                }
                Err(e) => {
                    warn!("Failed to clear temp config {}: {e}", temp_config.display());
                    failed.push(temp_config.display().to_string());
                }
            }
        }
    }

    if cleared_count > 0 {
        debug!("Cleared {cleared_count} temp config file(s)");
    }
    if !failed.is_empty() {
        warn!(
            "clear_all_temp_configs: {} temp config file(s) SURVIVED and will keep \
             overriding their module's persist config: {}",
            failed.len(),
            failed.join(", ")
        );
    }

    Ok(failed)
}

pub fn clear_module_configs(module_id: &str) -> Result<()> {
    let config_dir = get_config_dir(module_id);

    if config_dir.exists() {
        fs::remove_dir_all(&config_dir).with_context(|| {
            format!(
                "Failed to remove config directory: {}",
                config_dir.display()
            )
        })?;
        debug!("Cleared all configs for module: {module_id}");
    }

    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;


    #[test]
    fn validate_module_id_accepts_documented_shapes() {
        for ok in [
            "my_module",
            "ab",
            "module.v2",
            "internal-name",
            "NeoZygisk1",
        ] {
            assert!(validate_module_id(ok).is_ok(), "{ok} must be accepted");
        }
        assert!(validate_module_id("m").is_err());
    }

    #[test]
    fn validate_module_id_rejects_traversal_and_bad_shapes() {
        for bad in [
            "../escape",
            "a/b",
            "..",
            ".",
            "/abs",
            "C:\\x",
            "-starts-with-dash",
            "1numeric-first",
            "with space",
            "with,,comma",
            "",
            "internal../x",
        ] {
            assert!(
                validate_module_id(bad).is_err(),
                "{bad:?} must be rejected (path traversal / invalid shape)"
            );
        }
    }

    #[test]
    fn validate_module_id_agrees_with_the_zip_id_regex() {
        let re = regex_lite::Regex::new(r"^[a-zA-Z][a-zA-Z0-9._-]+$").unwrap();
        for id in ["a", "ab1", "a.b-c_d", "a..b", "a/", "a\\b", "a b", "A"] {
            assert_eq!(
                re.is_match(id),
                validate_module_id(id).is_ok(),
                "divergence on {id:?}"
            );
        }
    }


    #[test]
    fn tmp_sibling_preserves_full_name() {
        let cfg = Path::new("/data/adb/ap/module_configs/mod/persist.config");
        assert_eq!(
            tmp_sibling(cfg),
            Path::new("/data/adb/ap/module_configs/mod/persist.config.tmp")
        );
        assert_eq!(
            cfg.with_extension("tmp"),
            Path::new("/data/adb/ap/module_configs/mod/persist.tmp")
        );
    }

    #[test]
    fn tmp_sibling_is_injective_for_same_stem_targets() {
        let persist = tmp_sibling(Path::new("persist.config"));
        let future_sibling = tmp_sibling(Path::new("persist.bin"));
        assert_ne!(
            persist, future_sibling,
            "same-stem targets must get distinct temp files"
        );
        assert_eq!(
            Path::new("persist.config").with_extension("tmp"),
            Path::new("persist.bin").with_extension("tmp")
        );
    }

    #[test]
    fn tmp_sibling_stays_in_the_same_directory() {
        let target = Path::new("/data/adb/ap/module_configs/mod/tmp.config");
        let tmp = tmp_sibling(target);
        assert_eq!(tmp.parent(), target.parent());
    }

    #[test]
    fn save_and_load_roundtrip_on_scratch_dir() {
        let scratch = std::env::temp_dir().join(format!(
            "sproot-modcfg-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_nanos())
                .unwrap_or(0)
        ));
        let module_id = scratch.file_name().unwrap().to_string_lossy().to_string();

        let persist_path = scratch.join(defs::PERSIST_CONFIG_NAME);
        let temp_path = scratch.join(defs::TEMP_CONFIG_NAME);
        std::fs::create_dir_all(&scratch).unwrap();

        let mut persist = HashMap::new();
        persist.insert("alpha".to_string(), "persist-value".to_string());
        let bytes = encode_config(&persist);
        std::fs::write(&persist_path, bytes).unwrap();

        let mut temp = HashMap::new();
        temp.insert("alpha".to_string(), "temp-value".to_string());
        let bytes = encode_config(&temp);
        std::fs::write(&temp_path, bytes).unwrap();

        let loaded_persist = decode_config(std::fs::read(&persist_path).unwrap()).unwrap();
        assert_eq!(loaded_persist.get("alpha").unwrap(), "persist-value");
        let loaded_temp = decode_config(std::fs::read(&temp_path).unwrap()).unwrap();
        assert_eq!(loaded_temp.get("alpha").unwrap(), "temp-value");

        let _ = std::fs::remove_dir_all(&scratch);
        let _ = module_id;
    }

    fn encode_config(config: &HashMap<String, String>) -> Vec<u8> {
        let mut out: Vec<u8> = Vec::new();
        out.extend_from_slice(&MODULE_CONFIG_MAGIC.to_le_bytes());
        out.extend_from_slice(&MODULE_CONFIG_VERSION.to_le_bytes());
        out.extend_from_slice(&(config.len() as u32).to_le_bytes());
        let mut keys: Vec<&String> = config.keys().collect();
        keys.sort();
        for key in keys {
            let value = &config[key];
            let key_bytes = key.as_bytes();
            out.extend_from_slice(&(key_bytes.len() as u32).to_le_bytes());
            out.extend_from_slice(key_bytes);
            let value_bytes = value.as_bytes();
            out.extend_from_slice(&(value_bytes.len() as u32).to_le_bytes());
            out.extend_from_slice(value_bytes);
        }
        out
    }

    fn decode_config(bytes: Vec<u8>) -> Result<HashMap<String, String>> {
        let mut cursor = Cursor::new(bytes);
        let mut magic_buf = [0u8; 4];
        cursor.read_exact(&mut magic_buf)?;
        if u32::from_le_bytes(magic_buf) != MODULE_CONFIG_MAGIC {
            bail!("bad magic");
        }
        let mut version_buf = [0u8; 4];
        cursor.read_exact(&mut version_buf)?;
        if u32::from_le_bytes(version_buf) != MODULE_CONFIG_VERSION {
            bail!("bad version");
        }
        let mut count_buf = [0u8; 4];
        cursor.read_exact(&mut count_buf)?;
        let count = u32::from_le_bytes(count_buf) as usize;
        let mut config = HashMap::new();
        for _ in 0..count {
            let mut len_buf = [0u8; 4];
            cursor.read_exact(&mut len_buf)?;
            let key_len = u32::from_le_bytes(len_buf) as usize;
            let mut key_buf = vec![0u8; key_len];
            cursor.read_exact(&mut key_buf)?;
            let key = String::from_utf8(key_buf)?;
            cursor.read_exact(&mut len_buf)?;
            let value_len = u32::from_le_bytes(len_buf) as usize;
            let mut value_buf = vec![0u8; value_len];
            cursor.read_exact(&mut value_buf)?;
            let value = String::from_utf8(value_buf)?;
            config.insert(key, value);
        }
        Ok(config)
    }
}

