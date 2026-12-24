use crate::module::*;
use crate::utils::*;
use anyhow::Result;
use log::{info, warn};
use mlua::{Function, Lua, Result as LuaResult, Table};
use std::{fs, path::Path};

pub fn save_text<P: AsRef<Path>>(filename: P, content: &str) -> std::io::Result<()> {
    let _ = ensure_dir_exists("/data/adb/config");
    let path = config_path(filename.as_ref())?;
    fs::write(&path, content)?;
    Ok(())
}

pub fn load_text<P: AsRef<Path>>(filename: P) -> std::io::Result<String> {
    let _ = ensure_dir_exists("/data/adb/config");
    let path = config_path(filename.as_ref())?;
    fs::read_to_string(path)
}

fn config_path(filename: &Path) -> std::io::Result<std::path::PathBuf> {
    use std::path::Component;
    let mut comps = filename.components();
    match (comps.next(), comps.next()) {
        (Some(Component::Normal(name)), None) if !name.is_empty() => {
            Ok(std::path::Path::new("/data/adb/config").join(name))
        }
        _ => Err(std::io::Error::new(
            std::io::ErrorKind::InvalidInput,
            "config filename must be a single plain file name",
        )),
    }
}

pub fn load_all_lua_modules(lua: &Lua) -> LuaResult<()> {
    let modules_dir = Path::new("/data/adb/modules");

    let modules: Table = match lua.globals().get("modules") {
        Ok(t) => t,
        Err(_) => {
            let t = lua.create_table()?;
            lua.globals().set("modules", t.clone())?;
            t
        }
    };

    if modules_dir.exists() {
        let Ok(entries) = fs::read_dir(modules_dir) else {
            warn!("cannot read {}, skipping lua module load", modules_dir.display());
            return Ok(());
        };
        for entry in entries.flatten() {
                let path = entry.path();
                if path.is_dir() {
                    if path.join("disable").exists() || path.join("remove").exists() {
                        continue;
                    }
                let id = path.file_name().unwrap().to_string_lossy().to_string();
                let package: Table = lua.globals().get("package")?;
                let old_cpath: String = package.get("cpath")?;
                let new_cpath = format!("{}/?.so;{}", path.to_string_lossy(), old_cpath);
                package.set("cpath", new_cpath)?;

                let lua_file = path.join(format!("{}.lua", id));

                if lua_file.exists() {
                    match fs::read_to_string(&lua_file) {
                        Ok(code) => {
                            match lua
                                .load(&code)
                                .set_name(&*lua_file.to_string_lossy())
                                .eval::<Table>()
                            {
                                Ok(module) => {
                                    modules.set(id.clone(), module.clone())?;
                                }
                                Err(e) => {
                                    eprintln!("Failed to eval Lua {}: {}", lua_file.display(), e);
                                }
                            }
                        }
                        Err(e) => {
                            eprintln!("Failed to read Lua {}: {}", lua_file.display(), e);
                        }
                    }
                }
            }
        }
    }

    Ok(())
}

pub fn info_lua(lua: &Lua) -> LuaResult<Function> {
    lua.create_function(|_, msg: String| {
        info!("[Lua] {}", msg);
        Ok(())
    })
}

pub fn warn_lua(lua: &Lua) -> LuaResult<Function> {
    lua.create_function(|_, msg: String| {
        warn!("[Lua] {}", msg);
        Ok(())
    })
}

pub fn install_module_lua(lua: &Lua) -> LuaResult<Function> {
    lua.create_function(|_, zip: String| {
        install_module(&zip)
            .map_err(|e| mlua::Error::external(format!("install_module failed: {}", e)))
    })
}
pub fn save_text_lua(lua: &Lua) -> LuaResult<Function> {
    lua.create_function(|_, (filename, content): (String, String)| {
        save_text(&filename, &content)
            .map_err(|e| mlua::Error::external(format!("save filed: {}", e)))?;
        Ok(())
    })
}
pub fn read_text_lua(lua: &Lua) -> LuaResult<Function> {
    lua.create_function(|_, filename: String| {
        let content = match load_text(&filename) {
            Ok(s) => s,
            Err(ref e) if e.kind() == std::io::ErrorKind::NotFound => String::new(),
            Err(e) => return Err(mlua::Error::external(format!("read failed: {}", e))),
        };
        Ok(content)
    })
}

pub fn exec_stage_lua(stage: &str, wait: bool, superkey: &str) -> Result<()> {
    let stage_safe = stage.replace('-', "_");
    run_lua(superkey, &stage_safe, true, wait).map_err(|e| anyhow::anyhow!("{}", e))?;
    Ok(())
}

pub fn exec_stage_lua_bounded(
    stage: &str,
    wait: bool,
    superkey: &str,
    timeout: Option<std::time::Duration>,
) -> Result<()> {
    let stage_safe = stage.replace('-', "_");
    run_lua_bounded(superkey, &stage_safe, true, wait, timeout).map_err(|e| anyhow::anyhow!("{}", e))?;
    Ok(())
}

pub fn run_lua(id: &str, function: &str, on_each_module: bool, wait: bool) -> mlua::Result<()> {
    run_lua_bounded(id, function, on_each_module, wait, Some(std::time::Duration::from_secs(crate::defs::SCRIPT_TIMEOUT_SECS)))
}

fn run_lua_bounded(
    id: &str,
    function: &str,
    on_each_module: bool,
    wait: bool,
    timeout: Option<std::time::Duration>,
) -> mlua::Result<()> {
    if !wait {
        let id = id.to_string();
        let function = function.to_string();
        std::thread::spawn(move || {
            if let Err(e) = run_lua_now(&id, &function, on_each_module, timeout) {
                warn!("async lua stage `{}` failed: {}", function, e);
            }
        });
        return Ok(());
    }
    run_lua_now(id, function, on_each_module, timeout)
}

fn run_lua_now(
    id: &str,
    function: &str,
    on_each_module: bool,
    timeout: Option<std::time::Duration>,
) -> mlua::Result<()> {
    let lua = unsafe { Lua::unsafe_new() };
    harden_sandbox(&lua)?;
    if let Some(limit) = timeout {
        let deadline = std::time::Instant::now() + limit;
        lua.set_hook(
            mlua::HookTriggers::new().every_nth_instruction(10_000),
            move |_lua, _debug| {
                if std::time::Instant::now() >= deadline {
                    Err(mlua::Error::runtime("lua stage timed out"))
                } else {
                    Ok(mlua::VmState::Continue)
                }
            },
        );
    }

    let func = install_module_lua(&lua)?;
    lua.globals().set("install_module", func)?;
    lua.globals().set("info", info_lua(&lua)?)?;
    lua.globals().set("warn", warn_lua(&lua)?)?;
    lua.globals().set("setConfig", save_text_lua(&lua)?)?;
    lua.globals().set("getConfig", read_text_lua(&lua)?)?;

    load_all_lua_modules(&lua)?;

    let modules: mlua::Table = lua.globals().get("modules")?;
    if on_each_module {
        for pair in modules.pairs::<String, mlua::Table>() {
            let (_, module_table) = pair?;
            if let Ok(func_obj) = module_table.get::<mlua::Function>(function) {
                func_obj.call::<()>(id)?;
            }
        }
    } else {
        let module_table: mlua::Table = modules.get(id)?;
        let func_obj: mlua::Function = module_table.get(function)?;
        func_obj.call::<()>(())?;
    }

    Ok(())
}

fn harden_sandbox(lua: &Lua) -> LuaResult<()> {
    for name in ["coroutine", "debug", "io"] {
        lua.globals().set(name, mlua::Value::Nil)?;
    }
    for name in ["dofile", "loadfile"] {
        lua.globals().set(name, mlua::Value::Nil)?;
    }
    if let Ok(os) = lua.globals().get::<Table>("os") {
        for name in ["execute", "exit", "remove", "rename", "tmpname"] {
            os.set(name, mlua::Value::Nil)?;
        }
    }
    if let Ok(io) = lua.globals().get::<Table>("io") {
        for name in ["popen", "tmpfile"] {
            io.set(name, mlua::Value::Nil)?;
        }
    }
    if let Ok(package) = lua.globals().get::<Table>("package") {
        package.set("loadlib", mlua::Value::Nil)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn config_path_accepts_only_plain_file_names() {
        assert_eq!(
            config_path(Path::new("settings.txt")).unwrap(),
            Path::new("/data/adb/config/settings.txt")
        );
        for bad in ["../auth_list.json", "a/b", "/etc/passwd", ".", "..", ""] {
            assert!(config_path(Path::new(bad)).is_err(), "{bad:?} must be rejected");
        }
    }

    #[test]
    fn sandbox_removes_escape_globals() {
        let lua = unsafe { Lua::unsafe_new() };
        harden_sandbox(&lua).unwrap();
        for name in [
            "io", "coroutine", "debug", "dofile", "loadfile",
        ] {
            let value: mlua::Value = lua.globals().get(name).unwrap();
            assert!(value.is_nil(), "global `{name}` must be removed by sandbox");
        }
        let os: Table = lua.globals().get("os").unwrap();
        for name in ["execute", "exit", "remove", "rename", "tmpname"] {
            let value: mlua::Value = os.get(name).unwrap();
            assert!(value.is_nil(), "os.{name} must be removed by sandbox");
        }
    }
}
