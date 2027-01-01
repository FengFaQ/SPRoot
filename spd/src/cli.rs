use crate::{
    auth_list, daemon, defs, deploy, event, lua, module, module_config, secret, selftest,
    supercall, utils,
};
#[cfg(target_os = "android")]
use android_logger::Config;
use anyhow::{Context, Result};
use clap::Parser;
#[cfg(target_os = "android")]
use log::LevelFilter;
use std::path::PathBuf;

/// APatch cli
#[derive(Parser, Debug)]
// `version` is the **APatch-compatible** number, not ours: `apd -V` must print
// `apd <i32 >= 10762>` so NeoZygisk/OnyxZygisk recognise the host as APatch
// (they parse the second whitespace token as i32). Deliberate compatibility
// layer — see `defs::APATCH_COMPAT_VERSION`. Our own version is reported by the
// `version` subcommand (`VERSION_NAME` / `VERSION_CODE`, also `--json`).
#[command(
    name = "apd",
    author,
    version = defs::APATCH_COMPAT_VERSION_STR,
    long_version = defs::KSUD_COMPAT_LONG_VERSION,
    about = "SPRoot AP binary (module manager + resident daemon)",
    long_about = None
)]
struct Args {
    #[arg(
        short,
        long,
        value_name = "KEY",
        help = "Root key (48 chars; the first 47 are the SK execve escalation token, contract v1.1 E1)"
    )]
    superkey: Option<String>,
    /// Read the key from a 0600 file instead of argv (启动时序 §3.3: keeps the
    /// key out of init's cmdline; file is mlock'ed and argv wiped after read).
    #[arg(long, value_name = "PATH", conflicts_with = "superkey")]
    superkey_file: Option<PathBuf>,
    #[command(subcommand)]
    command: Commands,
}

#[derive(clap::Subcommand, Debug)]
enum Commands {
    /// Manage APatch modules
    Module {
        #[command(subcommand)]
        command: Module,
    },

    /// Trigger `post-fs-data` event
    PostFsData,

    /// Trigger `service` event
    Services,

    /// Trigger `boot-complete` event
    BootCompleted,

    /// Start SPRoot after an external temporary-root handoff (no KernelPatch module)
    SprootHandoff,

    /// Load / hand off SPRoot in KernelSU / APatch `late-load` compatible form
    LateLoad {
        /// KMI string accepted for KernelSU compatibility (ignored: SPRoot uses boot patch root)
        #[arg(long)]
        kmi: Option<String>,
        /// Allow shell (uid 2000) to obtain root via SPRoot su
        #[arg(long = "allow-shell")]
        allow_shell: bool,
        /// Accepted for KernelSU `late-load` CLI compatibility
        #[arg(long = "package-name")]
        package_name: Option<String>,
        /// Accepted for KernelSU `late-load` CLI compatibility
        #[arg(long = "package-uid")]
        package_uid: Option<u32>,
        /// Accepted for KernelSU `late-load` CLI compatibility
        #[arg(long = "package-appid")]
        package_appid: Option<String>,
    },

    /// Install SPRoot manager environment from an existing root context (alias of handoff)
    Install {
        /// Accepted for `ksud install` CLI compatibility
        #[arg(long)]
        package_name: Option<String>,
    },

    /// Start uid listener for synchronizing root list (manual/debug; the
    /// resident daemon hosts its own one)
    UidListener,

    /// Resident daemon (init only): services stage + uid-listener + auth socket
    /// + userspace boot-completed detection
    Daemon {
        /// run the read-only self-check and exit instead of daemonising
        #[arg(long)]
        selftest: bool,
        /// fork a detached session, wait (bounded) for readiness, then return;
        /// used by the manager's root-exec launcher. init rc keeps foreground mode.
        #[arg(long)]
        detach: bool,
    },

    /// First-install deployment: install AP/busybox/key/hidden su/allow list.
    /// Run once root is available (the manager calls it via `root-exec`-style
    /// self-escalation; contract v1.1 §7 / NEW-DOC-05 §6.2).
    Deploy {
        /// directory containing the packaged binaries (usually the APK
        /// nativeLibraryDir: libapd.so / libbusybox.so)
        #[arg(long)]
        source: Option<PathBuf>,
    },

    /// Reverse of deploy: remove AP, hidden su, key and private state
    Undeploy {
        /// keep /data/adb/modules and module configs
        #[arg(long)]
        keep_modules: bool,
    },

    /// Run a command as root. This is the manager's ONLY root entry point
    /// (contract v1.1 §8.2); stdio and exit code are passed through.
    RootExec {
        /// drop to this uid before exec (default: stay root)
        #[arg(long)]
        uid: Option<u32>,
        /// SELinux context for the session (not implemented yet, ignored)
        #[arg(long)]
        scontext: Option<String>,
        /// kill the process group (and exit 124) after this many seconds
        #[arg(long)]
        timeout: Option<u64>,
        #[arg(trailing_var_arg = true, allow_hyphen_values = true, num_args = 1..)]
        command: Vec<String>,
    },

    /// Authorisation table maintenance (contract v1.1 §3.2/§3.6)
    Auth {
        #[command(subcommand)]
        command: AuthCmd,
    },

    /// Machine readable deployment/version status (`--json`)
    Version {
        #[arg(long)]
        json: bool,
    },

    /// Read-only capability/diagnostic self-check (manager capability probe +
    /// QA automation). Exit 0 = all critical checks pass, 1 = failed.
    Selftest {
        #[arg(long)]
        json: bool,
    },

    /// Resetprop - Magisk-compatible system property tool
    #[command(disable_help_flag = true)]
    Resetprop {
        /// Arguments passed to resetprop
        #[arg(trailing_var_arg = true, allow_hyphen_values = true, num_args = 0..)]
        args: Vec<String>,
    },

    /// MagiskPolicy - SELinux Policy Patch Tool
    Sepolicy(crate::sepolicy::Args),
}

#[derive(clap::Subcommand, Debug)]
enum AuthCmd {
    /// List the whitelist authorisation table (JSON)
    List {
        /// Accepted for CLI uniformity; the output is always JSON
        #[arg(long)]
        json: bool,
    },
    /// Set allow/deny and/or the module-exclusion flag of <uid>
    Set {
        #[arg(long)]
        uid: i32,
        /// allow | deny (omit to change only --exclude)
        #[arg(long, value_enum)]
        state: Option<AuthStateArg>,
        /// Exclude from module effects (Zygisk `exclude` column / umount signal).
        /// Bare `--exclude` means true; `--exclude false` clears it.
        #[arg(
            long,
            num_args = 0..=1,
            default_missing_value = "true",
            value_name = "BOOL"
        )]
        exclude: Option<bool>,
        #[arg(long)]
        json: bool,
    },
    /// Show the authorisation audit log (newest first, sanitised)
    Log {
        #[arg(long)]
        json: bool,
        #[arg(long, default_value_t = 100)]
        limit: usize,
    },
    /// Revoke root from <uid> (equivalent to `set --state deny`, row kept)
    Revoke {
        /// Positional form is kept for the v1.1 CLI contract
        uid: Option<i32>,
        /// Preferred form used by the manager: `auth revoke --uid 10086`
        #[arg(long = "uid", value_name = "UID")]
        uid_flag: Option<i32>,
        #[arg(long)]
        json: bool,
    },
    /// Grant root to <uid> (legacy form; equivalent to `set --state allow`)
    Grant {
        uid: i32,
        #[arg(long, default_value = "")]
        pkg: String,
        #[arg(long, default_value_t = 0)]
        to_uid: i32,
        #[arg(long, default_value = "")]
        scontext: String,
    },
    /// Mark <uid> as excluded from module effects
    Exclude { uid: i32 },
    /// Clear the module-exclusion bit of <uid>
    Unexclude { uid: i32 },
}

/// CLI spelling of [`auth_list::AuthState`] (clap value enum).
#[derive(clap::ValueEnum, Clone, Copy, Debug)]
enum AuthStateArg {
    Allow,
    Deny,
}

impl From<AuthStateArg> for auth_list::AuthState {
    fn from(value: AuthStateArg) -> Self {
        match value {
            AuthStateArg::Allow => auth_list::AuthState::Allow,
            AuthStateArg::Deny => auth_list::AuthState::Deny,
        }
    }
}

#[derive(clap::Subcommand, Debug)]
enum Module {
    /// Install module <ZIP>
    Install {
        /// module zip file path
        zip: String,
        /// machine-readable result on stdout; classified failure in the exit code
        #[arg(long)]
        json: bool,
    },

    /// Uninstall module <id>
    Uninstall {
        /// module id
        id: String,
        /// machine-readable result on stdout; classified failure in the exit code
        #[arg(long)]
        json: bool,
    },

    /// UudoUninstall module <id>
    UndoUninstall {
        /// module id
        id: String,
    },

    /// enable module <id>
    Enable {
        /// module id
        id: String,
    },

    /// disable module <id>
    Disable {
        // module id
        id: String,
    },

    /// run action for module <id>
    Action {
        // module id
        id: String,
    },
    /// module lua runner
    Lua {
        // module id
        id: String,
        // lua function
        function: String,
    },
    /// list all modules
    List {
        /// stable machine-readable schema (id/name/version/author/description/enabled/update_pending)
        #[arg(long)]
        json: bool,
    },

    /// manage module configuration
    Config {
        /// target internal module name (resolved as internal.<name>)
        #[arg(long)]
        internal: Option<String>,
        #[command(subcommand)]
        command: ModuleConfigCmd,
    },
}

#[derive(clap::Subcommand, Debug)]
enum ModuleConfigCmd {
    /// Get a config value
    Get {
        /// config key
        key: String,
    },

    /// Set a config value
    Set {
        /// config key
        key: String,
        /// config value (omit to read from stdin)
        value: Option<String>,
        /// read value from stdin (default if value not provided)
        #[arg(long)]
        stdin: bool,
        /// use temporary config (cleared on reboot)
        #[arg(short, long)]
        temp: bool,
    },

    /// List all config entries
    List,

    /// Delete a config entry
    Delete {
        /// config key
        key: String,
        /// delete from temporary config
        #[arg(short, long)]
        temp: bool,
    },

    /// Clear all config entries
    Clear {
        /// clear temporary config
        #[arg(short, long)]
        temp: bool,
    },
}

pub fn run() -> Result<()> {
    #[cfg(target_os = "android")]
    android_logger::init_once(
        Config::default()
            .with_max_level(LevelFilter::Trace) // limit log level
            .with_tag("APatchD")
            .with_filter(
                android_logger::FilterBuilder::new()
                    .filter_level(LevelFilter::Trace)
                    .filter_module("notify", LevelFilter::Warn)
                    .build(),
            ),
    );

    #[cfg(not(target_os = "android"))]
    env_logger::init();

    // the kernel executes su with argv[0] basename dispatching. Contract
    // v1.1 §3.4: only the `su` branch remains — the SK deploy form puts this
    // binary in the hidden dir; `kp` had no SK counterpart and is removed.
    // Match the basename exactly (not `ends_with`) so e.g. a binary called
    // "kasu" cannot accidentally enter the root shell path.
    let arg0 = std::env::args().next().unwrap_or_default();
    let arg0_base = std::path::Path::new(&arg0)
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("");
    if arg0_base == "su" {
        return crate::apd::root_shell();
    }
    // Kernel sucompat redirect rewrites the exec path to SU_CLIENT_PATH while
    // preserving caller argv[0]; if a caller passed a custom argv[0] (e.g. "sh"),
    // still dispatch non-root executions of the client binary to root_shell.
    if unsafe { libc::getuid() } != 0 {
        let self_exe = std::fs::read_link("/proc/self/exe").ok();
        let is_su_client_exe = self_exe
            .as_deref()
            .map(|p| {
                p == std::path::Path::new(defs::SU_CLIENT_PATH)
                    || p == std::path::Path::new("/system/bin/su")
                    || p == std::path::Path::new("/system/xbin/su")
            })
            .unwrap_or(false);
        if is_su_client_exe {
            return crate::apd::root_shell();
        }
    }
    if arg0_base == "resetprop" {
        let all_args: Vec<String> = std::env::args().collect();
        crate::resetprop::resetprop_main(&all_args)
    }
    if arg0_base == "magiskpolicy" {
        let all_args: Vec<String> = std::env::args().collect();
        crate::sepolicy::policy_main(&all_args)
    }

    let mut cli = Args::parse();

    // Key material (P2): as soon as the key enters the process it is wrapped in
    // a `SecretKey` — mlock'ed pages + volatile wipe on drop. The argv copy is
    // wiped immediately after wrapping (only the path is non-secret).
    let mut superkey = match cli.superkey.take() {
        Some(mut raw) => {
            let key = secret::SecretKey::new(&raw);
            secret::wipe_string(&mut raw);
            Some(key)
        }
        None => None,
    };
    // --superkey-file (启动时序 §3.3): read the key from a 0600 file so the key
    // never appears in init's cmdline.
    if superkey.is_none()
        && let Some(ref path) = cli.superkey_file
    {
        superkey = secret::read_key_file(path);
        if superkey.is_none() {
            // Silent-degrade: rc may retry later (启动时序 §3.2 window). A
            // missing key is not an error surface; never log the path content.
            log::warn!("[superkey-file] unavailable (key not loaded)");
        }
    }

    // deploy needs the key *path* (it copies the key to the root-only store),
    // and it must not end up in any generated file — transport it via env.
    if let Some(path) = cli.superkey_file.clone() {
        let _ = crate::deploy::set_key_source_env(&path);
    }

    log::info!("command: {:?}", cli.command);

    // 新机制：始终走 manager-UID 自动认证；旧的 superkey 参数仅作部署目录兼容保留，不再参与鉴权。
    supercall::privilege_apd_profile(superkey.as_ref().map(secret::SecretKey::as_str));

    let result = match cli.command {
        Commands::PostFsData => {
            event::on_post_data_fs(superkey.as_ref().map(secret::SecretKey::as_str))
        }

        Commands::BootCompleted => {
            event::on_boot_completed(superkey.as_ref().map(secret::SecretKey::as_str))
        }

        Commands::UidListener => event::start_uid_listener(),

        Commands::SprootHandoff => crate::handoff::run_manager_handoff(None, false, None, None),

        Commands::LateLoad {
            kmi,
            allow_shell,
            package_name,
            package_uid,
            package_appid,
        } => {
            let package_uid = package_uid
                .or_else(|| package_appid.as_deref().and_then(|s| s.parse::<u32>().ok()));
            let package_name = package_name
                .or_else(|| package_appid.filter(|s| s.parse::<u32>().is_err()));
            crate::handoff::run_manager_handoff(kmi, allow_shell, package_name, package_uid)
        }

        Commands::Install { package_name } => {
            if supercall::is_root() || supercall::escalate_manager() {
                crate::handoff::run_manager_handoff(None, true, package_name, None)
            } else {
                eprintln!("install: requires uid 0 (run from temporary root or patched kernel)");
                std::process::exit(125);
            }
        }

        Commands::Daemon { selftest, detach } => {
            if selftest {
                selftest::run(false)
            } else if detach {
                daemon::run_detached(superkey.clone())
            } else {
                daemon::run(superkey.clone())
            }
        }

        Commands::Deploy { source } => deploy::deploy(source),

        Commands::Undeploy { keep_modules } => deploy::undeploy(keep_modules),

        Commands::RootExec {
            uid,
            scontext,
            timeout,
            command,
        } => run_root_exec(uid, scontext, timeout, command),

        Commands::Auth { command } => run_auth(command),

        Commands::Version { json } => print_version(json),

        Commands::Selftest { json } => selftest::run(json),

        Commands::Module { command } => {
            #[cfg(any(target_os = "linux", target_os = "android"))]
            {
                utils::switch_mnt_ns(1)?;
            }
            match command {
                Module::Install { zip, json } => {
                    if json {
                        module::install_module_json(&zip)
                    } else {
                        module::install_module(&zip)
                    }
                }
                Module::Uninstall { id, json } => {
                    if json {
                        module::uninstall_module_json(&id)
                    } else {
                        module::uninstall_module(&id)
                    }
                }
                Module::UndoUninstall { id } => module::undo_uninstall_module(&id),
                Module::Action { id } => module::run_action(&id),
                Module::Lua { id, function } => {
                    lua::run_lua(&id, &function, false, true).map_err(|e| anyhow::anyhow!("{}", e))
                }
                Module::Enable { id } => module::enable_module(&id),
                Module::Disable { id } => module::disable_module(&id),
                Module::List { json } => {
                    if json {
                        module::list_modules_json()
                    } else {
                        module::list_modules()
                    }
                }
                Module::Config { internal, command } => {
                    // BUG-APD-10 fix (2026-11-12): the internal name becomes a
                    // directory component under MODULE_CONFIG_DIR, so it must
                    // pass the same id rule as module.prop ids (module.rs) —
                    // the previous raw `format!("internal.{name}")` let
                    // `--internal ../../x` traverse out of the config root.
                    if let Some(internal_name) = &internal {
                        module_config::validate_module_id(internal_name)?;
                    }
                    let module_id = match internal {
                        Some(internal_name) => format!("internal.{internal_name}"),
                        None => std::env::var("AP_MODULE").map_err(|_| {
                            anyhow::anyhow!(
                                "This command must be run in the context of a module or passed --internal <name>"
                            )
                        })
                        .and_then(|id| module_config::validate_module_id(&id).map(|_| id))?,
                    };

                    match command {
                        ModuleConfigCmd::Get { key } => {
                            // Use merge_configs to respect priority (temp overrides persist)
                            let config = module_config::merge_configs(&module_id)?;
                            match config.get(&key) {
                                Some(value) => {
                                    println!("{value}");
                                    Ok(())
                                }
                                None => anyhow::bail!("Key '{key}' not found"),
                            }
                        }
                        ModuleConfigCmd::Set {
                            key,
                            value,
                            stdin,
                            temp,
                        } => {
                            // Validate key at CLI layer for better user experience
                            module_config::validate_config_key(&key)?;

                            // Read value from stdin or argument
                            let value_str = match value {
                                Some(v) if !stdin => v,
                                _ => {
                                    // Read value from stdin
                                    use std::io::Read;
                                    let mut buffer = String::new();
                                    std::io::stdin()
                                        .read_to_string(&mut buffer)
                                        .context("Failed to read from stdin")?;
                                    buffer
                                }
                            };

                            // Validate value
                            module_config::validate_config_value(&value_str)?;

                            let config_type = if temp {
                                module_config::ConfigType::Temp
                            } else {
                                module_config::ConfigType::Persist
                            };
                            module_config::set_config_value(
                                &module_id,
                                &key,
                                &value_str,
                                config_type,
                            )
                        }
                        ModuleConfigCmd::List => {
                            let config = module_config::merge_configs(&module_id)?;
                            if config.is_empty() {
                                println!("No config entries found");
                            } else {
                                for (key, value) in config {
                                    println!("{key}={value}");
                                }
                            }
                            Ok(())
                        }
                        ModuleConfigCmd::Delete { key, temp } => {
                            let config_type = if temp {
                                module_config::ConfigType::Temp
                            } else {
                                module_config::ConfigType::Persist
                            };
                            module_config::delete_config_value(&module_id, &key, config_type)
                        }
                        ModuleConfigCmd::Clear { temp } => {
                            let config_type = if temp {
                                module_config::ConfigType::Temp
                            } else {
                                module_config::ConfigType::Persist
                            };
                            module_config::clear_config(&module_id, config_type)
                        }
                    }
                }
            }
        }

        Commands::Services => {
            event::on_services(superkey.as_ref().map(secret::SecretKey::as_str))
        }

        Commands::Resetprop { args } => {
            let mut full_args = vec!["resetprop".to_string()];
            full_args.extend(args);
            crate::resetprop::resetprop_main(&full_args)
        }

        Commands::Sepolicy(sepolicy_args) => crate::sepolicy::execute(&sepolicy_args),
    };

    if let Err(e) = &result {
        log::error!("Error: {:?}", e);
    }
    result
}

// ---------------------------------------------------------------------------
// root-exec (contract v1.1 §8.2): the manager's only root entry point.
// ---------------------------------------------------------------------------

fn run_root_exec(
    uid: Option<u32>,
    scontext: Option<String>,
    timeout: Option<u64>,
    argv: Vec<String>,
) -> Result<()> {
    // Caller identity: AP self-escalated from `--superkey-file` before dispatch.
    if !supercall::is_root() {
        // 125 = escalation failed (contract §8.5); stay silent otherwise.
        std::process::exit(125);
    }
    if argv.is_empty() {
        eprintln!("root-exec: empty command");
        std::process::exit(2);
    }
    // P2: real per-session SELinux context (no libselinux dependency — the
    // helper writes /proc/self/attr/current with raw libc calls, which is
    // async-signal-safe enough for `pre_exec`).
    let context = match scontext {
        Some(ctx) => match std::ffi::CString::new(ctx.clone()) {
            Ok(con) => Some(con),
            Err(_) => {
                eprintln!("root-exec: invalid scontext");
                std::process::exit(2);
            }
        },
        None => None,
    };

    let mut command = std::process::Command::new(&argv[0]);
    command.args(&argv[1..]);
    // Session leader so a timeout can kill the whole process group.
    use std::os::unix::process::CommandExt;
    command.process_group(0);
    unsafe {
        command.pre_exec(move || {
            // Order matters: switch context while still privileged, then drop.
            if let Some(con) = context.as_ref() {
                crate::selinux::setcon_raw(con)?;
            }
            if let Some(target_uid) = uid
                && (libc::setgroups(0, std::ptr::null()) != 0
                    || libc::setgid(target_uid) != 0
                    || libc::setuid(target_uid) != 0)
            {
                return Err(std::io::Error::last_os_error());
            }
            Ok(())
        });
    }

    let mut child = command
        .spawn()
        .with_context(|| format!("spawn {}", argv[0]))?;
    let code = match timeout {
        Some(secs) => match utils::wait_timeout(&mut child, std::time::Duration::from_secs(secs))? {
            Some(status) => status.code().unwrap_or(1),
            None => {
                log::warn!("root-exec: timed out after {secs}s, process group killed");
                124
            }
        },
        None => child.wait()?.code().unwrap_or(1),
    };
    std::process::exit(code);
}

// ---------------------------------------------------------------------------
// auth (contract v1.1 §3.2/§8.3): single writer, flock protected.
// ---------------------------------------------------------------------------

fn run_auth(command: AuthCmd) -> Result<()> {
    if !supercall::is_root() {
        std::process::exit(125);
    }
    match command {
        AuthCmd::List { .. } => println!("{}", auth_list::list_json()?),
        AuthCmd::Set {
            uid,
            state,
            exclude,
            json,
        } => {
            let change = auth_list::set_auth(uid, state.map(Into::into), exclude)?;
            print_change(&change, json);
        }
        AuthCmd::Log { json, limit } => {
            if json {
                println!("{}", auth_list::log_json(limit)?);
            } else {
                let events = auth_list::log_events(limit)?;
                if events.is_empty() {
                    println!("auth log: empty");
                }
                for event in events {
                    println!(
                        "{} uid={} pkg={} event={} decision={} previous={} cmd={} args={}",
                        event.iso,
                        event.uid,
                        event.package.as_deref().unwrap_or("-"),
                        event.event,
                        event.decision.as_deref().unwrap_or("-"),
                        event.previous.as_deref().unwrap_or("-"),
                        event.cmd_name.as_deref().unwrap_or("-"),
                        event.cmd_args.map(|n| n.to_string()).unwrap_or_else(|| "-".into()),
                    );
                }
            }
        }
        AuthCmd::Revoke { uid, uid_flag, json } => {
            let Some(uid) = uid_flag.or(uid) else {
                anyhow::bail!("auth revoke needs --uid <UID>");
            };
            let change = auth_list::revoke(uid)?;
            print_change(&change, json);
        }
        AuthCmd::Grant {
            uid,
            pkg,
            to_uid,
            scontext,
        } => {
            let change = auth_list::grant(uid, &pkg, to_uid, &scontext)?;
            print_change(&change, false);
        }
        AuthCmd::Exclude { uid } => auth_list::set_exclude(uid, true)?,
        AuthCmd::Unexclude { uid } => auth_list::set_exclude(uid, false)?,
    }
    Ok(())
}

/// `auth set/revoke --json` payload (stable ABI for the manager UI; the
/// `exclude` field is new in the Zygisk-compat round — additive).
fn print_change(change: &auth_list::Change, json: bool) {
    if json {
        let payload = serde_json::json!({
            "ok": true,
            "uid": change.uid,
            "state": change.state,
            "previous": change.previous,
            "exclude": change.exclude,
            "previous_exclude": change.previous_exclude,
            "package": change.package,
            "changed": change.changed,
        });
        println!("{}", serde_json::to_string_pretty(&payload).unwrap_or_default());
    } else {
        println!(
            "uid {}: {} -> {}, exclude {} -> {} ({})",
            change.uid,
            change.previous,
            change.state,
            change.previous_exclude,
            change.exclude,
            change.package.as_deref().unwrap_or("unknown package")
        );
    }
}

// ---------------------------------------------------------------------------
// version --json (contract v1.1 §8.3): machine readable, no key material.
// ---------------------------------------------------------------------------

fn print_version(json: bool) -> Result<()> {
    let state = deploy::read_state();
    let binary_present = std::path::Path::new(defs::DAEMON_PATH).exists();
    let deployed = state.is_some() && binary_present;
    // APD-3 ③-1: expose the intermediate state instead of letting callers
    // infer it. `deploy` writes the marker before its first write and removes it
    // after state.json; while it exists, files may be present that state.json
    // does not describe. Without this field a manager sees `deployed=false` and
    // concludes "never deployed", which is wrong and unactionable.
    let deploy_incomplete = deploy::deploy_is_incomplete();
    // The three states must be distinguishable; "incomplete" wins over the
    // simple presence check because it is the more specific fact.
    let deploy_status = if deploy_incomplete {
        "incomplete"
    } else if deployed {
        "deployed"
    } else if binary_present {
        // Binary on disk but no state.json and no marker: written by an older
        // build that did not use markers. Still not a healthy deployment.
        "inconsistent"
    } else {
        "not_deployed"
    };
    // key_prefix_sha256 (contract §8.3): an integrity marker, never the key or
    // any fragment of it. Only computable when root can read the key file —
    // otherwise the field is null (the contract's "身份要求: 任意").
    let key_prefix_sha256 = secret::read_key_file(std::path::Path::new(defs::SPROOT_KEY_FILE))
        .and_then(|key| {
            let prefix: String = key.as_str().chars().take(16).collect();
            utils::sha256_hex_stdin(prefix.as_bytes())
        });
    if !json {
        println!("{} ({})", defs::VERSION_NAME.trim(), defs::VERSION_CODE.trim());
        println!("deployed: {deployed}");
        if deploy_status != "deployed" && deploy_status != "not_deployed" {
            println!("deploy_status: {deploy_status}");
        }
        return Ok(());
    }
    let payload = serde_json::json!({
        "version": defs::VERSION_NAME.trim(),
        "version_code": defs::VERSION_CODE.trim(),
        "commit": defs::VERSION_COMMIT.trim(),
        "deployed": deployed,
        // APD-3 ③-1 (additive): deployed | incomplete | inconsistent | not_deployed
        "deploy_status": deploy_status,
        "deploy_incomplete": deploy_incomplete,
        "deploy_marker": deploy::read_deploy_marker(),
        "key_prefix_sha256": key_prefix_sha256,
        "daemon_pid": daemon::daemon_pid(),
        "boot_stage_done": daemon::boot_stage_done(),
        "deployed_at": state.as_ref().map(|s| s.deployed_at),
        "hidden_file": state.as_ref().map(|s| s.hidden_file.clone()),
    });
    println!("{}", serde_json::to_string_pretty(&payload)?);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn handoff_accepts_canonical_name_and_late_load_subcommand() {
        let args = Args::try_parse_from(["apd", "sproot-handoff"]).expect("sproot-handoff parses");
        assert!(matches!(args.command, Commands::SprootHandoff));

        let plain = Args::try_parse_from(["apd", "late-load"]).expect("late-load parses");
        assert!(matches!(
            plain.command,
            Commands::LateLoad {
                kmi: None,
                allow_shell: false,
                package_name: None,
                ..
            }
        ));

        let kmi = Args::try_parse_from([
            "apd",
            "late-load",
            "--kmi",
            "android14-6.1",
            "--allow-shell",
            "--package-name",
            "com.sproot.manager",
        ])
        .expect("late-load full flags parse");
        assert!(matches!(
            kmi.command,
            Commands::LateLoad {
                kmi: Some(ref k),
                allow_shell: true,
                ref package_name,
                ..
            } if k == "android14-6.1" && package_name.as_deref() == Some("com.sproot.manager")
        ));

        let inst = Args::try_parse_from(["apd", "install", "--package-name", "x.y"]).expect("install parses");
        assert!(matches!(inst.command, Commands::Install { .. }));
    }
}
